// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline IOC extractor, defanger, and cross-case correlator (byte-for-byte compatible with kaeru_osint_core.py).
package org.froggerpro.osint

import java.net.URI

object IocCorrelator {
    private val RE_URL = Regex("""(?i)\bhttps?://[^\s<>"')\]\}]+""")
    private val RE_IPV4 = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\b""")
    private val RE_IPV6 = Regex("""(?i)(?<![0-9a-f:])(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![0-9a-f:])""")
    private val RE_DOMAIN = Regex(
        """(?i)\b(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|net|org|io|gov|edu|mil|co|uk|de|fr|jp|au|ca|nl|ch|se|no|fi|ru|cn|in|br|es|it|pl|ua|cz|kr|tw|hk|sg|ae|il|me|tv|cc|info|biz|xyz|app|dev|ai|cloud|tech|online|site|top|pro|onion|arpa|gg|sh|ly|to|eu|us|nz|za|at|be|dk|ie|pt|zip|mov)\b""",
    )
    private val RE_EMAIL = Regex("""(?i)\b[a-z0-9._%+-]{1,64}@[a-z0-9.-]{1,253}\.[a-z]{2,24}\b""")
    private val RE_CVE = Regex("""(?i)\bCVE-(?:1999|20\d{2})-\d{4,7}\b""")
    private val RE_MAC = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
    private val RE_HEX = Regex("""\b[0-9a-fA-F]{32,128}\b""")
    private val RE_BTC_BECH32 = Regex("""\bbc1[ac-hj-np-z02-9]{25,62}\b""")
    private val RE_BTC_LEGACY = Regex("""\b[13][a-km-zA-HJ-NP-Z1-9]{25,34}\b""")
    private val RE_XMR = Regex("""\b4[0-9AB][1-9A-HJ-NP-Za-km-z]{93}\b""")

    data class OverlapEntry(
        val kind: String,
        val value: String,
        val defanged: String,
        val cases: List<String>,
    )

    data class CorrelationReport(
        val caseCount: Int,
        val overlapCount: Int,
        val overlaps: List<OverlapEntry>,
    ) {
        fun toCanonicalJson(): String = buildString {
            append("{\"case_count\":").append(caseCount)
            append(",\"overlap_count\":").append(overlapCount)
            append(",\"overlaps\":[")
            overlaps.forEachIndexed { idx, ov ->
                if (idx > 0) append(',')
                append("{\"cases\":[")
                ov.cases.forEachIndexed { ci, cid ->
                    if (ci > 0) append(',')
                    append('"').append(esc(cid)).append('"')
                }
                append("],\"defanged\":\"").append(esc(ov.defanged))
                append("\",\"kind\":\"").append(esc(ov.kind))
                append("\",\"value\":\"").append(esc(ov.value))
                append("\"}")
            }
            append("]}")
        }

        fun toMarkdown(): String = buildString {
            append("## Cross-Case IOC Overlap (").append(overlapCount).append(")\n")
            append("Cases analyzed: ").append(caseCount).append("\n\n")
            if (overlaps.isEmpty()) {
                append("No overlapping indicators found across cases.")
            } else {
                overlaps.forEachIndexed { idx, ov ->
                    if (idx > 0) append('\n')
                    append("- **").append(ov.kind).append("**: `").append(ov.defanged)
                    append("` (").append(ov.cases.size).append(" cases: ")
                    append(ov.cases.joinToString(", ")).append(')')
                }
            }
        }
    }

    fun refang(raw: String): String = raw
        .replace(Regex("""(?i)hxxps\s*\[\s*://\s*\]|hxxps://"""), "https://")
        .replace(Regex("""(?i)hxxp\s*\[\s*://\s*\]|hxxp://"""), "http://")
        .replace("[://]", "://")
        .replace("[.]", ".")
        .replace("(.)", ".")
        .replace("[@]", "@")
        .replace("(@)", "@")
        .replace(Regex("""(?i)\[at\]"""), "@")
        .replace(Regex("""(?i)\[dot\]"""), ".")

    fun defangIoc(kind: String, value: String): String {
        return when (kind.lowercase()) {
            "url" -> {
                val low = value.lowercase()
                val (scheme, rest) = when {
                    low.startsWith("https://") -> "hxxps://" to value.substring(8)
                    low.startsWith("http://") -> "hxxp://" to value.substring(7)
                    else -> "" to value
                }
                val cut = listOf('/', '?', '#').map { rest.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: rest.length
                scheme + rest.substring(0, cut).replace(".", "[.]") + rest.substring(cut)
            }
            "domain", "ipv4" -> value.replace(".", "[.]")
            else -> value
        }
    }

    private fun isValidIpv4(s: String): Boolean = RE_IPV4.matches(s)

    private fun isValidIpv6(s: String): Boolean {
        if (!s.contains(':') || s.contains(":::")) return false
        val parts = s.split("::")
        if (parts.size > 2) return false
        val left = if (parts[0].isEmpty()) emptyList() else parts[0].split(':')
        val right = if (parts.size == 2 && parts[1].isNotEmpty()) parts[1].split(':') else emptyList()
        if (parts.size == 1 && left.size != 8) return false
        if (parts.size == 2 && left.size + right.size >= 8) return false
        val hex4 = Regex("""^[0-9a-fA-F]{1,4}$""")
        return (left + right).all { hex4.matches(it) }
    }

    fun extractTypedIocs(rawText: String): Map<String, List<String>> {
        val text = refang(rawText)
        val urls = RE_URL.findAll(text).map { it.value.trimEnd('.', ',', ';', '!', '?') }.toSortedSet()
        val emails = RE_EMAIL.findAll(text).map { it.value.lowercase() }.toSortedSet()
        val ipv4s = RE_IPV4.findAll(text).map { it.value }.toSortedSet()
        val macs = RE_MAC.findAll(text).map { it.value.replace('-', ':').uppercase() }.toSortedSet()
        val macLow = macs.map { it.lowercase() }.toSet()
        val ipv6s = RE_IPV6.findAll(text)
            .map { it.value.lowercase() }
            .filter { it !in macLow && isValidIpv6(it) }
            .toSortedSet()

        val domains = sortedSetOf<String>()
        RE_DOMAIN.findAll(text).map { it.value.lowercase() }.filter { !isValidIpv4(it) }.forEach { domains.add(it) }
        for (u in urls) {
            val host = runCatching { URI(u).host?.lowercase() }.getOrNull()
            if (!host.isNullOrEmpty() && !isValidIpv4(host) && !host.contains(':')) {
                domains.add(host)
            }
        }
        for (e in emails) {
            val d = e.substringAfter('@', "")
            if (d.isNotEmpty()) domains.add(d)
        }

        val cves = RE_CVE.findAll(text).map { it.value.uppercase() }.toSortedSet()
        val md5s = sortedSetOf<String>()
        val sha1s = sortedSetOf<String>()
        val sha256s = sortedSetOf<String>()
        val seenHashes = hashSetOf<String>()
        for (m in RE_HEX.findAll(text)) {
            val h = m.value.lowercase()
            when (h.length) {
                32 -> { md5s.add(h); seenHashes.add(h) }
                40 -> { sha1s.add(h); seenHashes.add(h) }
                64 -> { sha256s.add(h); seenHashes.add(h) }
            }
        }
        val btcs = sortedSetOf<String>()
        RE_BTC_BECH32.findAll(text).forEach { btcs.add(it.value) }
        RE_BTC_LEGACY.findAll(text).map { it.value }.filter { it.lowercase() !in seenHashes }.forEach { btcs.add(it) }
        val xmrs = RE_XMR.findAll(text).map { it.value }.toSortedSet()

        return linkedMapOf(
            "btc" to btcs.toList(),
            "cve" to cves.toList(),
            "domain" to domains.toList(),
            "ipv4" to ipv4s.toList(),
            "ipv6" to ipv6s.toList(),
            "mac" to macs.toList(),
            "md5" to md5s.toList(),
            "sha1" to sha1s.toList(),
            "sha256" to sha256s.toList(),
            "url" to urls.toList(),
            "xmr" to xmrs.toList(),
        )
    }

    /** Splits on `=== case-name ===` lines. A name used twice is one case; blank text before the first line is none. */
    fun splitCases(raw: String): Map<String, String> {
        val cases = LinkedHashMap<String, MutableList<String>>()
        var cur: String? = null
        for (line in raw.lineSequence()) {
            val s = line.trim()
            if (s.startsWith("===") && s.endsWith("===") && s.length > 6) {
                val id = s.trim('=').trim().ifEmpty { "case-${cases.size + 1}" }
                cases.getOrPut(id) { ArrayList() }
                cur = id
            } else if (cur != null || s.isNotEmpty()) {
                val id = cur ?: "case-1".also { cur = it }
                cases.getOrPut(id) { ArrayList() }.add(line)
            }
        }
        return cases.mapValues { it.value.joinToString("\n") }
    }

    fun correlate(cases: Map<String, String>): CorrelationReport {
        val index = HashMap<Pair<String, String>, MutableSet<String>>()
        val validCases = ArrayList<String>()
        for ((rawId, text) in cases.toSortedMap()) {
            val cid = rawId.trim()
            if (cid.isEmpty()) continue
            validCases.add(cid)
            val typed = extractTypedIocs(text)
            for ((kind, values) in typed) {
                for (value in values) {
                    index.getOrPut(kind to value) { sortedSetOf() }.add(cid)
                }
            }
        }
        val overlaps = index.entries
            .filter { it.value.size >= 2 }
            .map { (kv, cids) ->
                OverlapEntry(
                    kind = kv.first,
                    value = kv.second,
                    defanged = defangIoc(kv.first, kv.second),
                    cases = cids.sorted(),
                )
            }
            .sortedWith(compareByDescending<OverlapEntry> { it.cases.size }.thenBy { it.kind }.thenBy { it.value })
        return CorrelationReport(
            caseCount = validCases.size,
            overlapCount = overlaps.size,
            overlaps = overlaps,
        )
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }
}
