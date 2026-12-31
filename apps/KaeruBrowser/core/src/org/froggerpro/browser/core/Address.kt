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
            if (h != null && (isLocal(h) || looksLikeName(h))) return (if (isLocal(h)) "http://" else "https://") + text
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
        val h = if (rest.startsWith("[")) rest.substringBefore(']') + "]" else rest.substringBefore(':')
        h.lowercase().trimEnd('.').takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() || c in "\\%<>\"" } }
    }.getOrNull()

    private fun isIpv4(h: String) = h.split('.').let { p -> p.size == 4 && p.all { n -> n.length in 1..3 && n.all { it in '0'..'9' } && n.toInt() <= 255 } }

    /** The phone itself and the home network, where encryption is rarely offered. */
    fun isLocal(h: String): Boolean {
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        if (h == "[::1]" || h.startsWith("[fe80:") || h.startsWith("[fd") || h.startsWith("[fc")) return true
        if (!isIpv4(h)) return false
        val (a, b) = h.split('.').map { it.toInt() }
        return a == 10 || a == 127 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 169 && b == 254
    }

    fun isOnion(h: String) = h.endsWith(".onion")

    /** https for everything except the home network and .onion, which is encrypted by Tor itself. */
    fun upgrade(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val h = host(url) ?: return url
        // A port that was meant for http would not answer https.
        val port = Regex("^http://[^/?#]*:(\\d+)([/?#]|$)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)
        return if (isLocal(h) || isOnion(h) || (port != null && port != "80")) url else "https://" + url.substring(7).replaceFirst(":80", "")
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
        val rule = match(host) ?: return false
        return page == null || match(page) != rule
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
