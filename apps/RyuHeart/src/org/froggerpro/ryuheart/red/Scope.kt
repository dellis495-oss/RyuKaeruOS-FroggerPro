// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red


/** Strict target parsing. Anything outside a small safe alphabet is rejected before any parsing. */
object TargetParse {
    private val SAFE = Regex("^[A-Za-z0-9.:/_\\-\\[\\]%?=&#~+]+$")
    private val HEX = Regex("^[0-9A-Fa-f]{1,4}$")
    private val ZONE = Regex("^[A-Za-z0-9_.\\-]{1,32}$")
    private val LABEL = Regex("^[A-Za-z0-9]([A-Za-z0-9_-]{0,61}[A-Za-z0-9])?$")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*)://(.*)$")

    fun detect(input: String): TargetType? {
        val s = input.trim()
        if (s.isEmpty() || !SAFE.matches(s)) return null
        if (isCidr(s)) return TargetType.CIDR
        if (isIp(s)) return TargetType.IP
        if (parseUrl(s) != null) return TargetType.URL
        if (isDomain(s)) return TargetType.DOMAIN
        return null
    }

    fun normalize(input: String, type: TargetType): String {
        val s = input.trim()
        return when (type) {
            TargetType.DOMAIN -> s.trimEnd('.').lowercase()
            TargetType.URL -> {
                val m = SCHEME.matchEntire(s) ?: return s
                val rest = m.groupValues[2]
                val cut = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
                val auth = if (cut < 0) rest else rest.substring(0, cut)
                val tail = if (cut < 0) "" else rest.substring(cut)
                m.groupValues[1].lowercase() + "://" + auth.lowercase() + tail
            }
            else -> s.lowercase()
        }
    }

    internal fun isIpv4(s: String): Boolean {
        val p = s.split('.')
        return p.size == 4 && p.all {
            it.length in 1..3 && it.all(Char::isDigit) && (it.length == 1 || it[0] != '0') && it.toInt() in 0..255
        }
    }

    internal fun isIpv6(s: String): Boolean = ipv6Bytes(s) != null

    /** Parses an IPv6 literal into 16 bytes by hand (never DNS). Optional trailing dotted IPv4 and %zone. */
    internal fun ipv6Bytes(input: String): ByteArray? {
        var s = input
        val z = s.indexOf('%')
        if (z >= 0) {
            if (!ZONE.matches(s.substring(z + 1))) return null
            s = s.substring(0, z)
        }
        if (!s.contains(':') || s.contains(":::")) return null
        val lc = s.lastIndexOf(':')
        val last = s.substring(lc + 1)
        if (last.contains('.')) {
            if (!isIpv4(last)) return null
            val q = last.split('.').map { it.toInt() }
            s = s.substring(0, lc + 1) + "%x:%x".format(q[0] * 256 + q[1], q[2] * 256 + q[3])
        }
        val halves = s.split("::")
        if (halves.size > 2) return null
        fun groups(h: String): List<Int>? {
            if (h.isEmpty()) return emptyList()
            val g = h.split(':')
            if (!g.all { HEX.matches(it) }) return null
            return g.map { it.toInt(16) }
        }
        val head = groups(halves[0]) ?: return null
        val all: List<Int> = if (halves.size == 1) {
            if (head.size != 8) return null
            head
        } else {
            val tail = groups(halves[1]) ?: return null
            if (head.size + tail.size > 7) return null
            head + List(8 - head.size - tail.size) { 0 } + tail
        }
        val out = ByteArray(16)
        all.forEachIndexed { i, v -> out[2 * i] = (v shr 8).toByte(); out[2 * i + 1] = v.toByte() }
        return out
    }

    internal fun isIp(s: String) = isIpv4(s) || isIpv6(s)

    internal fun isCidr(s: String): Boolean {
        val i = s.indexOf('/')
        if (i <= 0 || s.indexOf('/', i + 1) >= 0) return false
        val addr = s.substring(0, i)
        val pfx = s.substring(i + 1)
        if (pfx.isEmpty() || pfx.length > 3 || !pfx.all(Char::isDigit)) return false
        return when {
            isIpv4(addr) -> pfx.toInt() in 0..32
            isIpv6(addr) -> pfx.toInt() in 0..128
            else -> false
        }
    }

    internal fun isDomain(s: String): Boolean {
        val d = s.trimEnd('.')
        if (d.isEmpty() || d.length > 253) return false
        val labels = d.split('.')
        if (!labels.all { LABEL.matches(it) }) return false
        return !labels.last().all(Char::isDigit)
    }

    /** Returns the lowercased host of a URL, or null when the URL is malformed. */
    internal fun parseUrl(s: String): String? {
        val m = SCHEME.matchEntire(s) ?: return null
        val rest = m.groupValues[2]
        val cut = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val auth = if (cut < 0) rest else rest.substring(0, cut)
        if (auth.isEmpty() || auth.contains('@')) return null
        val host: String
        var port: String? = null
        if (auth.startsWith("[")) {
            val e = auth.indexOf(']')
            if (e < 0) return null
            host = auth.substring(1, e)
            val after = auth.substring(e + 1)
            if (after.isNotEmpty()) { if (!after.startsWith(":")) return null; port = after.substring(1) }
            if (!isIpv6(host)) return null
        } else {
            val c = auth.lastIndexOf(':')
            if (c >= 0) { host = auth.substring(0, c); port = auth.substring(c + 1) } else host = auth
            if (!(isIpv4(host) || isDomain(host))) return null
        }
        if (port != null && (port.isEmpty() || port.length > 5 || !port.all(Char::isDigit) || port.toInt() !in 1..65535)) return null
        return host.trimEnd('.').lowercase()
    }
}

object Scope {
    fun hostOf(value: String, type: TargetType): String {
        val s = value.trim()
        return when (type) {
            TargetType.URL -> TargetParse.parseUrl(s) ?: ""
            TargetType.CIDR -> s.substringBefore('/').lowercase()
            TargetType.DOMAIN -> s.trimEnd('.').lowercase()
            TargetType.IP -> s.lowercase()
        }
    }

    fun inScope(value: String, type: TargetType, scope: List<String>): Boolean {
        val host = hostOf(value, type)
        if (host.isEmpty()) return false
        val cidr = if (type == TargetType.CIDR) value.trim() else null
        for (raw in scope) {
            val entry = raw.trim()
            val et = TargetParse.detect(entry) ?: continue
            val ok = when {
                cidr != null -> when (et) {
                    TargetType.CIDR -> cidrInside(cidr, entry)
                    else -> false
                }
                TargetParse.isIp(host) -> when (et) {
                    TargetType.CIDR -> cidrInside("$host/${if (TargetParse.isIpv4(host)) 32 else 128}", entry)
                    TargetType.IP -> sameIp(host, entry)
                    TargetType.URL -> TargetParse.parseUrl(entry)?.let { TargetParse.isIp(it) && sameIp(host, it) } ?: false
                    else -> false
                }
                else -> {
                    val sd = when (et) {
                        TargetType.DOMAIN -> entry.trimEnd('.').lowercase()
                        TargetType.URL -> TargetParse.parseUrl(entry)
                        else -> null
                    }
                    sd != null && !TargetParse.isIp(sd) && (host == sd || host.endsWith(".$sd"))
                }
            }
            if (ok) return true
        }
        return false
    }

    private fun bytes(ip: String): ByteArray? = when {
        TargetParse.isIpv4(ip) -> ip.split('.').map { it.toInt().toByte() }.toByteArray()
        else -> TargetParse.ipv6Bytes(ip)
    }

    private fun sameIp(a: String, b: String): Boolean {
        val x = bytes(a) ?: return false
        val y = bytes(b) ?: return false
        return x.contentEquals(y)
    }

    private fun prefixMatches(a: ByteArray, b: ByteArray, bits: Int): Boolean {
        if (a.size != b.size) return false
        for (i in 0 until bits) {
            val m = 0x80 shr (i % 8)
            if ((a[i / 8].toInt() and m) != (b[i / 8].toInt() and m)) return false
        }
        return true
    }

    /** True when every address of [inner] lies within [outer] (same family, longer-or-equal prefix, same network). */
    private fun cidrInside(inner: String, outer: String): Boolean {
        val ia = inner.substringBefore('/')
        val oa = outer.substringBefore('/')
        if (TargetParse.isIpv4(ia) != TargetParse.isIpv4(oa)) return false
        val ib = bytes(ia) ?: return false
        val ob = bytes(oa) ?: return false
        val ip = inner.substringAfter('/').toIntOrNull() ?: return false
        val op = outer.substringAfter('/').toIntOrNull() ?: return false
        return ip >= op && prefixMatches(ib, ob, op)
    }

    /**
     * Of the engagement variables TARGET, URL, DOMAIN, ONION that [cmd] references
     * (`$NAME` or `${NAME…`), the names whose value is non-blank and either unparseable or out of
     * [scope]. ONION values are checked as a domain. Guards tools run from any role or mode.
     */
    fun varsOutOfScope(cmd: String, vars: Map<String, String>, scope: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (n in listOf("TARGET", "URL", "DOMAIN", "ONION")) {
            if (!Regex("\\$\\{?$n\\b").containsMatchIn(cmd)) continue
            val v = vars[n]?.trim().orEmpty()
            if (v.isEmpty()) continue
            val type = if (n == "ONION") TargetType.DOMAIN else TargetParse.detect(v)
            if (type == null || !inScope(v, type, scope)) out += n
        }
        return out
    }
}
