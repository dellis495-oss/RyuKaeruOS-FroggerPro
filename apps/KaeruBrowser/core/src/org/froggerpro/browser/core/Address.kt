// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser.core

import java.net.URLEncoder

enum class Search(val label: String, val url: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query="),
    BRAVE("Brave", "https://search.brave.com/search?q="),
    MOJEEK("Mojeek", "https://www.mojeek.com/search?q="),
}

/** Decisions about addresses. No Android calls, so all of it is tested on the PC. */
object Address {
    /** What the address bar opens: a page, or a search when the text is not an address. */
    fun fromInput(raw: String, search: Search): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(text)?.groupValues?.get(1)?.lowercase()
        if (scheme == "http" || scheme == "https") return if (host(text) != null) upgrade(text) else find(text, search)
        // "localhost:8080" and "192.168.0.1:80" look like a scheme or have none; other schemes are searched for.
        if (text.none { it.isWhitespace() }) {
            val h = host("https://$text")
            if (h != null && (isLocal(h) || looksLikeName(h))) {
                // Tor encrypts .onion pages itself, and many of them don't answer to https.
                return (if (isLocal(h) || isOnion(h)) "http://" else "https://") + text
            }
        }
        return find(text, search)
    }

    private fun find(text: String, search: Search) = search.url + URLEncoder.encode(text, "UTF-8")

    private fun looksLikeName(h: String): Boolean {
        val last = h.substringAfterLast('.', "")
        return h.contains('.') && ".." !in h && (last.length >= 2 && last.all { it.isLetter() } || last.startsWith("xn--") || isIpv4(h))
    }

    fun host(url: String): String? = runCatching {
        val rest = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val h = if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close <= 1) return null
            rest.substring(0, close + 1)
        } else rest.substringBefore(':')
        h.lowercase().trimEnd('.').takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c in "\\%<>\"" } }
    }.getOrNull()

    private fun isIpv4(h: String) = h.split('.').let { p -> p.size == 4 && p.all { n -> n.length in 1..3 && n.all { it in '0'..'9' } && n.toInt() <= 255 } }

    private fun isLocalIpv4Bytes(a: Int, b: Int): Boolean =
        a == 0 || a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)

    /** Pure-Kotlin IPv6 literal parser (no DNS lookups). Accepts bracketed literals like "[::1]". */
    private fun parseIpv6Bytes(bracketed: String): ByteArray? {
        if (!bracketed.startsWith('[') || !bracketed.endsWith(']')) return null
        val inner = bracketed.substring(1, bracketed.length - 1).substringBefore('%')
        if (inner.isEmpty()) return null
        val doubleIdx = inner.indexOf("::")
        if (doubleIdx >= 0 && inner.indexOf("::", doubleIdx + 2) >= 0) return null
        val leftParts = if (doubleIdx >= 0) inner.substring(0, doubleIdx).split(':').filter { it.isNotEmpty() } else inner.split(':')
        val rightParts = if (doubleIdx >= 0) inner.substring(doubleIdx + 2).split(':').filter { it.isNotEmpty() } else emptyList()

        fun parseGroup(tok: String): Int? =
            if (tok.length in 1..4 && tok.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) tok.toInt(16) else null

        val out = ByteArray(16)
        var tailBytes: IntArray? = null
        val effRight = if (rightParts.isNotEmpty() && '.' in rightParts.last()) {
            val parts = rightParts.last().split('.')
            if (parts.size != 4 || parts.any { n -> n.length !in 1..3 || n.any { it !in '0'..'9' } || n.toInt() > 255 }) return null
            tailBytes = parts.map { it.toInt() }.toIntArray()
            rightParts.dropLast(1)
        } else rightParts

        val effLeft = if (doubleIdx < 0 && leftParts.isNotEmpty() && '.' in leftParts.last()) {
            val parts = leftParts.last().split('.')
            if (parts.size != 4 || parts.any { n -> n.length !in 1..3 || n.any { it !in '0'..'9' } || n.toInt() > 255 }) return null
            tailBytes = parts.map { it.toInt() }.toIntArray()
            leftParts.dropLast(1)
        } else leftParts

        val tailGroups = if (tailBytes != null) 2 else 0
        val totalGroups = effLeft.size + effRight.size + tailGroups
        if (doubleIdx >= 0) {
            if (totalGroups >= 8) return null
        } else {
            if (totalGroups != 8) return null
        }
        var idx = 0
        for (tok in effLeft) {
            val g = parseGroup(tok) ?: return null
            out[idx++] = (g ushr 8).toByte()
            out[idx++] = g.toByte()
        }
        if (doubleIdx >= 0) {
            idx += (8 - totalGroups) * 2
        }
        for (tok in effRight) {
            val g = parseGroup(tok) ?: return null
            out[idx++] = (g ushr 8).toByte()
            out[idx++] = g.toByte()
        }
        if (tailBytes != null) {
            for (v in tailBytes) out[idx++] = v.toByte()
        }
        return out
    }

    fun isThisPhone(h: String): Boolean {
        val host = h.lowercase().trimEnd('.')
        return host == "localhost" || host.endsWith(".localhost") || host == "[::1]" || Regex("127(\\.\\d{1,3}){3}").matches(host)
    }

    /** The phone itself and the home network, where encryption is rarely offered. */
    fun isLocal(h: String): Boolean {
        val host = h.lowercase().trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        if (host.startsWith('[')) {
            val b = parseIpv6Bytes(host) ?: return false
            val u = { i: Int -> b[i].toInt() and 0xFF }
            // :: (unspecified) and ::1 (loopback)
            val allZeroPrefix15 = (0 until 15).all { u(it) == 0 }
            if (allZeroPrefix15 && (u(15) == 0 || u(15) == 1)) return true
            // fe80::/10 (link-local) and fc00::/7 (unique local)
            if (u(0) == 0xFE && (u(1) and 0xC0) == 0x80) return true
            if ((u(0) and 0xFE) == 0xFC) return true
            // ::ffff:0:0/96 (IPv4-mapped IPv6)
            val mapped = (0 until 10).all { u(it) == 0 } && u(10) == 0xFF && u(11) == 0xFF
            if (mapped) return isLocalIpv4Bytes(u(12), u(13))
            return false
        }
        if (!isIpv4(host)) return false
        val (a, b) = host.split('.').map { it.toInt() }
        return isLocalIpv4Bytes(a, b)
    }

    fun isOnion(h: String) = h.lowercase().trimEnd('.').endsWith(".onion")

    /** https for everything except the home network and .onion, which is encrypted by Tor itself. */
    fun upgrade(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val h = host(url) ?: return url
        val rest = url.substring(7)
        val cut = rest.indexOfAny(charArrayOf('/', '?', '#')).takeIf { it >= 0 } ?: rest.length
        val authority = rest.substring(0, cut)
        val tail = rest.substring(cut)
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at + 1) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val port = if (hostPort.startsWith('[')) {
            val close = hostPort.indexOf(']')
            if (close >= 0 && close + 1 < hostPort.length && hostPort[close + 1] == ':') hostPort.substring(close + 2) else null
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0) hostPort.substring(colon + 1) else null
        }
        if (isLocal(h) || isOnion(h) || (port != null && port != "80")) return url
        val cleanHostPort = if (port == "80") hostPort.substring(0, hostPort.length - 3) else hostPort
        return "https://$userInfo$cleanHostPort$tail"
    }

    /** Strips path separators, traversal sequences, and control chars from a suggested download filename. */
    fun safeDownloadName(raw: String): String {
        val noCtrl = buildString(raw.length) {
            for (c in raw) if (c.code >= 0x20 && c.code != 0x7F && c != '/' && c != '\\') append(c) else append('_')
        }
        val noTrav = noCtrl.replace(Regex("\\.{2,}"), ".")
        val cleaned = noTrav.trim().trimStart('.', ' ').take(180).trimEnd(' ')
        return if (cleaned.isEmpty() || cleaned.all { it == '_' || it == '.' || it == ' ' }) "download" else cleaned
    }

    private val TRACKING = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "wbraid", "gbraid", "msclkid", "yclid", "twclid", "ttclid", "igshid", "igsh",
        "mc_cid", "mc_eid", "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id", "s_cid", "srsltid",
    )

    /** Removes the parts of a link that only follow people around. */
    fun withoutTracking(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#').takeIf { it > q } ?: url.length
        val parts = url.substring(q + 1, hash).split('&')
        val kept = parts.filterNot { p -> p.substringBefore('=').lowercase().let { it.startsWith("utm_") || it in TRACKING } }
        if (kept.size == parts.size) return url
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(hash)
    }
}

/** Blocks requests to companies that follow people from site to site. */
class Blocker(lines: Sequence<String>) {
    private val hosts: Set<String> = lines.map { it.substringBefore('#').trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
    val size get() = hosts.size

    /** [page] is the site in the address bar: visiting a listed site directly still works. */
    fun blocks(host: String, page: String?): Boolean {
        val h = host.lowercase().trimEnd('.')
        val p = page?.lowercase()?.trimEnd('.')
        val rule = match(h) ?: return false
        return p == null || match(p) != rule
    }

    private fun match(host: String): String? {
        var h = host
        while (true) {
            if (h in hosts) return h
            val dot = h.indexOf('.')
            if (dot < 0) return null
            h = h.substring(dot + 1)
        }
    }
}
