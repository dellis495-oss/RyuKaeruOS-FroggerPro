// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline OSINT forensics analyzers: bulk IOC extractor, email header parser, URL anatomy &
// safe-link unwrapper, defang/refang, CIDR calculator, OUI vendor table, UUIDv1 & IPv6 EUI-64
// extractors, HTML/header tech fingerprinting, and extended CyberChef-style codecs.
package org.froggerpro.osint

import java.net.IDN
import java.net.URL
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object OsintAnalyzers {

    // ----------------------------- Bulk IOC Extractor -----------------------------

    data class ExtractedIocs(
        val urls: List<String>,
        val domains: List<String>,
        val ipv4s: List<String>,
        val ipv6s: List<String>,
        val emails: List<String>,
        val hashes: List<Pair<String, String>>, // algo label -> hash
        val cves: List<String>,
        val asns: List<String>,
        val crypto: List<Pair<String, String>>, // chain -> address
        val awsKeys: List<String>,
        val jwts: List<String>,
        val macs: List<String>,
    ) {
        val totalCount: Int
            get() = urls.size + domains.size + ipv4s.size + ipv6s.size + emails.size +
                hashes.size + cves.size + asns.size + crypto.size + awsKeys.size + jwts.size + macs.size

        fun isEmpty(): Boolean = totalCount == 0

        fun toPlainList(defanged: Boolean = false): String = buildString {
            fun addGroup(title: String, items: List<String>) {
                if (items.isEmpty()) return
                appendLine("## $title (${items.size})")
                items.forEach { appendLine(if (defanged) defang(it) else it) }
                appendLine()
            }
            addGroup("URLs", urls)
            addGroup("Domains", domains)
            addGroup("IPv4", ipv4s)
            addGroup("IPv6", ipv6s)
            addGroup("Emails", emails)
            addGroup("CVEs", cves)
            addGroup("ASNs", asns)
            addGroup("Hashes", hashes.map { "${it.first}: ${it.second}" })
            addGroup("Crypto", crypto.map { "${it.first}: ${it.second}" })
            addGroup("AWS Keys", awsKeys)
            addGroup("JWTs", jwts)
            addGroup("MACs", macs)
        }.trim()
    }

    private val RE_URL = Regex("""(?i)\bhttps?://[^\s<>"')\]\}]+""")
    private val RE_EMAIL = Regex("""(?i)\b[a-z0-9._%+-]{1,64}@[a-z0-9.-]{1,253}\.[a-z]{2,24}\b""")
    private val RE_IPV4 = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\b""")
    private val RE_IPV6 = Regex("""(?i)(?<![0-9a-f:])(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![0-9a-f:])""")
    private val RE_DOMAIN = Regex("""(?i)\b(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|net|org|io|gov|edu|mil|co|uk|de|fr|jp|au|ca|nl|ch|se|no|fi|ru|cn|in|br|es|it|pl|ua|cz|kr|tw|hk|sg|ae|il|me|tv|cc|info|biz|xyz|app|dev|ai|cloud|tech|online|site|top|pro|onion|arpa|gg|sh|ly|to|eu|us|nz|za|at|be|dk|ie|pt)\b""")
    private val RE_CVE = Regex("""(?i)\bCVE-(?:1999|20\d{2})-\d{4,7}\b""")
    private val RE_ASN = Regex("""(?i)\bAS\d{1,10}\b""")
    private val RE_JWT = Regex("""\beyJ[A-Za-z0-9_-]{6,}\.eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\b""")
    private val RE_AWS = Regex("""\b(?:AKIA|ASIA|AGPA|AIDA|AROA|AIPA|ANPA|ANVA)[A-Z0-9]{16}\b""")
    private val RE_MAC = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
    private val RE_HEX_TOKEN = Regex("""\b[0-9a-fA-F]{32,128}\b""")
    private val RE_BTC_BECH32 = Regex("""\bbc1[ac-hj-np-z02-9]{25,62}\b""")
    private val RE_BTC_LEGACY = Regex("""\b[13][a-km-zA-HJ-NP-Z1-9]{25,34}\b""")
    private val RE_ETH = Regex("""\b0x[0-9a-fA-F]{40}\b""")
    private val RE_XMR = Regex("""\b4[0-9AB][1-9A-HJ-NP-Za-km-z]{93}\b""")

    /** Extracts and deduplicates all OSINT indicators from raw or defanged text. */
    fun extractIocs(rawText: String): ExtractedIocs {
        val text = refang(rawText)
        val urls = RE_URL.findAll(text).map { it.value.trimEnd('.', ',', ';', '!', '?') }.distinct().toList()
        val emails = RE_EMAIL.findAll(text).map { it.value.lowercase(Locale.US) }.distinct().toList()
        val ipv4s = RE_IPV4.findAll(text).map { it.value }.distinct().toList()
        val macs = RE_MAC.findAll(text).map { it.value.replace('-', ':').uppercase(Locale.US) }.distinct().toList()
        val macSet = macs.map { it.lowercase(Locale.US) }.toSet()
        val ipv6s = RE_IPV6.findAll(text)
            .map { it.value.lowercase(Locale.US) }
            .filter { it !in macSet && expandIpv6(it) != null }
            .distinct().toList()

        val emailDomains = emails.map { it.substringAfter('@') }.toSet()
        val urlHosts = urls.mapNotNull { runCatching { URL(it).host.lowercase(Locale.US) }.getOrNull() }.toSet()
        val domains = (RE_DOMAIN.findAll(text).map { it.value.lowercase(Locale.US) } + urlHosts + emailDomains)
            .filter { !OsintEngine.isIpAddress(it) }
            .distinct()
            .toList()

        val cves = RE_CVE.findAll(text).map { it.value.uppercase(Locale.US) }.distinct().toList()
        val asns = RE_ASN.findAll(text)
            .map { it.value.uppercase(Locale.US) }
            .filter { parseAsn(it) != null }
            .distinct().toList()
        val jwts = RE_JWT.findAll(text).map { it.value }.distinct().toList()
        val awsKeys = RE_AWS.findAll(text).map { it.value }.distinct().toList()

        val hashes = RE_HEX_TOKEN.findAll(text).mapNotNull { m ->
            val h = m.value.lowercase(Locale.US)
            when (h.length) {
                32 -> "MD5" to h
                40 -> "SHA-1" to h
                56 -> "SHA-224" to h
                64 -> "SHA-256" to h
                96 -> "SHA-384" to h
                128 -> "SHA-512" to h
                else -> null
            }
        }.distinctBy { it.second }.toList()

        val crypto = buildList {
            RE_BTC_BECH32.findAll(text).map { it.value }.distinct().forEach { add("BTC (Bech32)" to it) }
            RE_ETH.findAll(text).map { it.value }.distinct().forEach { add("ETH" to it) }
            RE_XMR.findAll(text).map { it.value }.distinct().forEach { add("XMR" to it) }
            RE_BTC_LEGACY.findAll(text).map { it.value }.distinct()
                .filter { cand -> hashes.none { it.second.equals(cand, true) } }
                .forEach { add("BTC (Base58)" to it) }
        }.distinctBy { it.second }

        return ExtractedIocs(urls, domains, ipv4s, ipv6s, emails, hashes, cves, asns, crypto, awsKeys, jwts, macs)
    }

    // ----------------------------- Defang & Refang -----------------------------

    fun defang(input: String): String {
        var s = input
        s = Regex("""(?i)\bhttps://""").replace(s, "hxxps[://]")
        s = Regex("""(?i)\bhttp://""").replace(s, "hxxp[://]")
        s = Regex("""\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b""").replace(s) { m ->
            "${m.groupValues[1]}[.]${m.groupValues[2]}[.]${m.groupValues[3]}[.]${m.groupValues[4]}"
        }
        s = Regex("""(?i)([a-z0-9._%+-]+)@([a-z0-9.-]+\.[a-z]{2,})""").replace(s) { m ->
            "${m.groupValues[1]}[@]${m.groupValues[2].replace(".", "[.]")}"
        }
        // Defang URL hosts without lookbehind edge cases or touching query/path
        s = Regex("""(?i)(hxxps?\[://\])([^/\s?#]+)""").replace(s) { m ->
            m.groupValues[1] + m.groupValues[2].replace(".", "[.]")
        }
        // Defang remaining bare domains without double-defanging already bracketed dots
        s = Regex("""(?i)\b([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)\.(com|net|org|io|gov|edu|co|uk|de|fr|ru|cn|xyz|top|info|biz|app|dev|ai|cloud|onion)\b""").replace(s) { m ->
            "${m.groupValues[1]}[.]${m.groupValues[2]}"
        }
        return s
    }

    fun refang(input: String): String {
        var s = input
        s = Regex("""(?i)hxxps\s*\[\s*://\s*\]|hxxps://""").replace(s, "https://")
        s = Regex("""(?i)hxxp\s*\[\s*://\s*\]|hxxp://""").replace(s, "http://")
        s = s.replace("[://]", "://")
            .replace("[.]", ".")
            .replace("(.)", ".")
            .replace("[@]", "@")
            .replace("(@)", "@")
            .replace("[at]", "@", ignoreCase = true)
            .replace("[dot]", ".", ignoreCase = true)
        return s
    }

    // ----------------------------- Email Header Analyzer -----------------------------

    data class EmailHeaderHop(
        val index: Int,
        val from: String,
        val by: String,
        val ips: List<String>,
        val timestamp: String,
    )

    data class EmailHeaderReport(
        val summary: List<Pair<String, String>>,
        val authVerdicts: List<Pair<String, String>>,
        val hops: List<EmailHeaderHop>,
        val originatingIps: List<String>,
        val warnings: List<String>,
    )

    /** Parses raw RFC 5322 email headers (including folded continuation lines) offline. */
    fun analyzeEmailHeaders(raw: String): EmailHeaderReport {
        val unfolded = mutableListOf<Pair<String, String>>()
        for (line in raw.replace("\r\n", "\n").split('\n')) {
            if (line.isBlank()) break
            if ((line.startsWith(" ") || line.startsWith("\t")) && unfolded.isNotEmpty()) {
                val (k, v) = unfolded.removeAt(unfolded.lastIndex)
                unfolded += k to (v + " " + line.trim())
            } else {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    unfolded += line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                }
            }
        }
        fun firstHeader(name: String): String? =
            unfolded.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
        fun allHeaders(name: String): List<String> =
            unfolded.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

        val summary = mutableListOf<Pair<String, String>>()
        val fromHdr = firstHeader("From")
        val returnPath = firstHeader("Return-Path")
        val replyTo = firstHeader("Reply-To")
        val toHdr = firstHeader("To")
        val subject = firstHeader("Subject")
        val dateHdr = firstHeader("Date")
        val msgId = firstHeader("Message-ID")
        val mailer = firstHeader("X-Mailer") ?: firstHeader("User-Agent")
        val origIpHdr = firstHeader("X-Originating-IP") ?: firstHeader("X-Sender-IP")

        fromHdr?.let { summary += "From" to it }
        returnPath?.let { summary += "Return-Path" to it }
        replyTo?.let { summary += "Reply-To" to it }
        toHdr?.let { summary += "To" to it }
        subject?.let { summary += "Subject" to it }
        dateHdr?.let { summary += "Date" to it }
        msgId?.let { summary += "Message-ID" to it }
        mailer?.let { summary += "Client / Mailer" to it }
        origIpHdr?.let { summary += "Originating-IP Header" to it }

        val authVerdicts = mutableListOf<Pair<String, String>>()
        val authHeaders = allHeaders("Authentication-Results") + allHeaders("ARC-Authentication-Results") + allHeaders("Received-SPF")
        for (ah in authHeaders) {
            Regex("""(?i)\b(spf|dkim|dmarc|compauth)\s*=\s*([a-z0-9_-]+)""").findAll(ah).forEach { m ->
                val mech = m.groupValues[1].uppercase(Locale.US)
                val verdict = m.groupValues[2].lowercase(Locale.US)
                if (authVerdicts.none { it.first == mech && it.second == verdict }) {
                    authVerdicts += mech to verdict
                }
            }
        }
        allHeaders("DKIM-Signature").forEach { dkim ->
            val d = Regex("""(?i)\bd=([^;\s]+)""").find(dkim)?.groupValues?.get(1)
            val s = Regex("""(?i)\bs=([^;\s]+)""").find(dkim)?.groupValues?.get(1)
            if (d != null) authVerdicts += "DKIM Signer" to if (s != null) "$d (selector: $s)" else d
        }

        // Received headers are top-to-bottom (newest first); reverse to show origin -> destination.
        val received = allHeaders("Received").reversed()
        val allIps = linkedSetOf<String>()
        origIpHdr?.let { hdr ->
            RE_IPV4.findAll(hdr).forEach { allIps += it.value }
        }
        val hops = received.mapIndexed { idx, rec ->
            val fromPart = Regex("""(?i)\bfrom\s+(.+?)(?=\s+\bby\b|\s+\bwith\b|;|$)""").find(rec)?.groupValues?.get(1)?.trim().orEmpty()
            val byPart = Regex("""(?i)\bby\s+(.+?)(?=\s+\bwith\b|\s+\bvia\b|\s+\bfor\b|;|$)""").find(rec)?.groupValues?.get(1)?.trim().orEmpty()
            val ts = rec.substringAfterLast(';', "").trim()
            val ips = RE_IPV4.findAll(rec).map { it.value }.distinct().toList()
            allIps += ips
            EmailHeaderHop(idx + 1, fromPart.ifBlank { "(unknown)" }, byPart.ifBlank { "(unknown)" }, ips, ts)
        }

        val warnings = mutableListOf<String>()
        fun domainOf(s: String?): String? =
            s?.let { RE_EMAIL.find(it)?.value?.substringAfter('@')?.lowercase(Locale.US) }

        val fromDom = domainOf(fromHdr)
        val rpDom = domainOf(returnPath)
        val rtDom = domainOf(replyTo)
        if (fromDom != null && rpDom != null && fromDom != rpDom && !rpDom.endsWith(".$fromDom")) {
            warnings += "From domain ($fromDom) differs from Return-Path ($rpDom)"
        }
        if (fromDom != null && rtDom != null && fromDom != rtDom) {
            warnings += "Reply-To domain ($rtDom) differs from From ($fromDom)"
        }
        if (authVerdicts.any { it.second in setOf("fail", "softfail", "permerror", "temperror") }) {
            warnings += "Authentication failure detected in SPF/DKIM/DMARC headers"
        }
        val msgIdDom = msgId?.substringAfter('@', "")?.trimEnd('>', ' ')?.lowercase(Locale.US)
        if (fromDom != null && !msgIdDom.isNullOrBlank() && fromDom != msgIdDom && !msgIdDom.endsWith(".$fromDom")) {
            warnings += "Message-ID domain ($msgIdDom) differs from From ($fromDom)"
        }

        return EmailHeaderReport(summary, authVerdicts, hops, allIps.toList(), warnings)
    }

    // ----------------------------- URL Forensics & Unwrapper -----------------------------

    data class UrlAnatomy(
        val normalized: String,
        val fields: List<Pair<String, String>>,
        val queryParams: List<Triple<String, String, String?>>, // key, decodedValue, hint
        val unwrappedTarget: String?,
        val warnings: List<String>,
    )

    private val WRAPPER_PARAM_KEYS = setOf("url", "u", "q", "target", "dest", "destination", "redirect", "redirect_url", "redir", "next", "continue", "r", "link", "to")

    /** Unwraps Proofpoint, Microsoft SafeLinks, Google, and Facebook redirect wrappers offline. */
    fun unwrapRedirectUrl(raw: String): String? {
        val clean = refang(raw.trim())
        val u = runCatching { URL(clean) }.getOrNull() ?: return null
        val host = u.host.lowercase(Locale.US)
        val query = u.query.orEmpty()

        // Proofpoint v3 format: /v3/__https://example.com/...__;!!...
        if (host.contains("urldefense") && u.path.contains("/v3/__")) {
            val inner = u.path.substringAfter("/v3/__").substringBefore("__;")
            if (inner.startsWith("http://", true) || inner.startsWith("https://", true)) return inner
        }
        // Proofpoint v2: u=https-3A__example.com_path
        if (host.contains("urldefense") && query.contains("u=")) {
            val rawU = query.split('&').firstOrNull { it.startsWith("u=") }?.substringAfter("u=")
            if (!rawU.isNullOrBlank()) {
                val decoded = rawU.replace('_', '/').replace(Regex("""-([0-9A-Fa-f]{2})""")) { m ->
                    m.groupValues[1].toInt(16).toChar().toString()
                }
                if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) return decoded
            }
        }
        // Standard redirect/SafeLinks query parameters
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val k = pair.substringBefore('=').lowercase(Locale.US)
            val v = runCatching { URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
            if (k in WRAPPER_PARAM_KEYS && (v.startsWith("http://", true) || v.startsWith("https://", true))) {
                return v
            }
        }
        return null
    }

    /** Breaks down a URL into components, homograph/IDN checks, query params, and nested payloads. */
    fun inspectUrl(raw: String): UrlAnatomy? {
        val clean = refang(raw.trim())
        val normalized = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) clean else return null
        val u = runCatching { URL(normalized) }.getOrNull() ?: return null
        val fields = mutableListOf<Pair<String, String>>()
        val warnings = mutableListOf<String>()

        fields += "Scheme" to u.protocol.lowercase(Locale.US)
        if (!u.userInfo.isNullOrEmpty()) {
            fields += "Embedded Credentials" to u.userInfo
            warnings += "URL contains embedded userinfo (@) — common credential-phishing / host-spoofing trick"
        }
        val host = u.host
        fields += "Host" to host
        val asciiHost = runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
        val unicodeHost = runCatching { IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
        if (asciiHost != host || unicodeHost != host || host.contains("xn--", ignoreCase = true)) {
            fields += "Punycode (ASCII)" to asciiHost
            fields += "IDN (Unicode)" to unicodeHost
            warnings += "Internationalized Domain Name (IDN / punycode) — inspect carefully for homograph spoofing"
        }
        if (OsintEngine.isIpAddress(host)) {
            warnings += "Host is a raw IP address rather than a domain name"
        }
        if (u.port != -1) fields += "Port" to u.port.toString()
        fields += "Path" to (u.path.ifEmpty { "/" })
        if (!u.ref.isNullOrEmpty()) fields += "Fragment (#)" to u.ref

        val params = mutableListOf<Triple<String, String, String?>>()
        if (!u.query.isNullOrEmpty()) {
            for (part in u.query.split('&')) {
                if (part.isEmpty()) continue
                val k = runCatching { URLDecoder.decode(part.substringBefore('='), "UTF-8") }.getOrDefault(part.substringBefore('='))
                val v = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrDefault(part.substringAfter('=', ""))
                val kl = k.lowercase(Locale.US)
                val hint = when {
                    kl.startsWith("utm_") || kl in setOf("fbclid", "gclid", "msclkid", "ttclid", "twclid", "mc_cid", "mc_eid", "si", "igshid", "ref", "ref_src") -> "TRACKER"
                    v.startsWith("http://", true) || v.startsWith("https://", true) -> "NESTED URL"
                    v.startsWith("eyJ") && v.count { it == '.' } == 2 -> "JWT"
                    v.length >= 16 && v.matches(Regex("^[A-Za-z0-9+/=_-]+$")) && v.length % 4 == 0 -> "BASE64?"
                    else -> null
                }
                params += Triple(k, v, hint)
            }
        }
        val unwrapped = unwrapRedirectUrl(normalized)
        if (unwrapped != null) {
            warnings += "Redirect wrapper detected — embedded destination extracted"
        }
        if (u.protocol.equals("http", ignoreCase = true)) {
            warnings += "Cleartext HTTP (no TLS encryption)"
        }
        return UrlAnatomy(normalized, fields, params, unwrapped, warnings)
    }

    // ----------------------------- CIDR / Subnet Calculator -----------------------------

    fun analyzeCidr(raw: String): List<Pair<String, String>>? {
        val m = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})/(\d{1,2})$""").matchEntire(raw.trim()) ?: return null
        val octets = (1..4).map { m.groupValues[it].toIntOrNull() ?: return null }
        val prefix = m.groupValues[5].toIntOrNull() ?: return null
        if (octets.any { it !in 0..255 } || prefix !in 0..32) return null

        val ipInt = (octets[0].toLong() shl 24) or (octets[1].toLong() shl 16) or (octets[2].toLong() shl 8) or octets[3].toLong()
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val wildcard = mask.inv() and 0xFFFFFFFFL
        val network = ipInt and mask
        val broadcast = network or wildcard
        val totalAddrs = 1L shl (32 - prefix)
        val usable = when {
            prefix == 32 -> 1L
            prefix == 31 -> 2L
            else -> (totalAddrs - 2L).coerceAtLeast(0L)
        }
        fun fmt(v: Long): String = "${(v ushr 24) and 255}.${(v ushr 16) and 255}.${(v ushr 8) and 255}.${v and 255}"
        val firstUsable = if (prefix >= 31) network else network + 1
        val lastUsable = if (prefix >= 31) broadcast else broadcast - 1
        return listOf(
            "Type" to "IPv4 CIDR Block (/$prefix)",
            "Network" to "${fmt(network)}/$prefix",
            "Netmask" to fmt(mask),
            "Wildcard" to fmt(wildcard),
            "Broadcast" to fmt(broadcast),
            "Usable Range" to "${fmt(firstUsable)} - ${fmt(lastUsable)}",
            "Host Capacity" to "$usable usable / $totalAddrs total",
        )
    }

    // ----------------------------- UUIDv1 & IPv6 EUI-64 & Offline OUI -----------------------------

    /** Extracts timestamp and node MAC from a RFC 4122 UUID version 1. */
    fun analyzeUuid(raw: String): List<Pair<String, String>>? {
        val m = Regex("""^([0-9a-fA-F]{8})-([0-9a-fA-F]{4})-([0-9a-fA-F]{4})-([0-9a-fA-F]{4})-([0-9a-fA-F]{12})$""")
            .matchEntire(raw.trim()) ?: return null
        val version = m.groupValues[3][0].digitToInt(16)
        val out = mutableListOf<Pair<String, String>>()
        out += "Type" to "UUID (RFC 4122 v$version)"
        if (version == 1) {
            val timeLow = m.groupValues[1].toLong(16)
            val timeMid = m.groupValues[2].toLong(16)
            val timeHi = m.groupValues[3].substring(1).toLong(16)
            val ticks100ns = (timeHi shl 48) or (timeMid shl 32) or timeLow
            // UUID epoch (1582-10-15) to Unix epoch (1970-01-01) offset in 100ns ticks
            val unixMs = (ticks100ns - 0x01B21DD213814000L) / 10_000L
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS 'UTC'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            out += "UUIDv1 Timestamp" to fmt.format(Date(unixMs))
            val nodeHex = m.groupValues[5].uppercase(Locale.US)
            val mac = nodeHex.chunked(2).joinToString(":")
            out += "UUIDv1 Node MAC" to mac
            lookupOuiVendor(mac)?.let { out += "Node OUI Vendor" to it }
        } else if (version == 7) {
            val unixMs = (m.groupValues[1] + m.groupValues[2]).toLong(16)
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS 'UTC'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            out += "UUIDv7 Timestamp" to fmt.format(Date(unixMs))
        }
        return out
    }

    /** Extracts embedded IEEE EUI-64 MAC address from SLAAC IPv6 addresses containing ff:fe. */
    fun extractEui64Mac(ipv6: String): String? {
        val exp = expandIpv6(ipv6) ?: return null
        val g = exp.split(':')
        if (g.size != 8) return null
        // Interface ID is g[4]:g[5]:g[6]:g[7]; EUI-64 has 'ff' as lower byte of g[5] and 'fe' as upper byte of g[6]
        if (!g[5].endsWith("ff", ignoreCase = true) || !g[6].startsWith("fe", ignoreCase = true)) return null
        val b0 = g[4].substring(0, 2).toInt(16) xor 0x02
        val b1 = g[4].substring(2, 4).toInt(16)
        val b2 = g[5].substring(0, 2).toInt(16)
        val b3 = g[6].substring(2, 4).toInt(16)
        val b4 = g[7].substring(0, 2).toInt(16)
        val b5 = g[7].substring(2, 4).toInt(16)
        return "%02X:%02X:%02X:%02X:%02X:%02X".format(b0, b1, b2, b3, b4, b5)
    }

    private val OUI_VENDORS = mapOf(
        "00:03:93" to "Apple", "00:05:02" to "Apple", "00:0A:95" to "Apple", "00:1C:B3" to "Apple",
        "28:CF:E9" to "Apple", "3C:06:30" to "Apple", "A4:83:E7" to "Apple", "F0:18:98" to "Apple",
        "00:1A:11" to "Google", "3C:5A:B4" to "Google", "54:60:09" to "Google", "F4:F5:D8" to "Google",
        "00:12:FB" to "Samsung", "00:16:32" to "Samsung", "34:23:BA" to "Samsung", "8C:77:12" to "Samsung",
        "00:00:0C" to "Cisco", "00:01:42" to "Cisco", "00:1B:D5" to "Cisco", "F4:CF:E2" to "Cisco",
        "00:15:6D" to "Ubiquiti", "04:18:D6" to "Ubiquiti", "24:A4:3C" to "Ubiquiti", "78:8A:20" to "Ubiquiti",
        "B8:27:EB" to "Raspberry Pi", "DC:A6:32" to "Raspberry Pi", "E4:5F:01" to "Raspberry Pi", "28:CD:C1" to "Raspberry Pi",
        "24:0A:C4" to "Espressif (ESP32/8266)", "30:AE:A4" to "Espressif (ESP32/8266)", "A4:CF:12" to "Espressif", "7C:DF:A1" to "Espressif",
        "00:50:56" to "VMware", "00:0C:29" to "VMware", "00:05:69" to "VMware",
        "08:00:27" to "Oracle VirtualBox", "52:54:00" to "QEMU / KVM", "00:16:3E" to "Xen Virtual",
        "00:15:5D" to "Microsoft Hyper-V", "00:03:FF" to "Microsoft", "28:18:78" to "Microsoft",
        "00:1B:21" to "Intel", "00:1E:67" to "Intel", "3C:97:0E" to "Intel", "A4:C3:F0" to "Intel",
        "00:0E:C6" to "ASIX / USB-Ethernet", "00:E0:4C" to "Realtek", "52:54:AB" to "Realtek",
        "00:10:18" to "Broadcom", "00:90:4C" to "Broadcom", "00:03:7F" to "Qualcomm Atheros",
        "AC:37:43" to "HTC / Nothing / Qualcomm", "2C:BE:EB" to "Nothing Technology",
        "00:25:9E" to "Huawei", "00:46:4B" to "Huawei", "48:46:FB" to "Huawei",
        "00:9E:C8" to "Xiaomi", "28:6C:07" to "Xiaomi", "64:CC:2E" to "Xiaomi",
        "14:CC:20" to "TP-Link", "50:C7:BF" to "TP-Link", "C0:25:E9" to "TP-Link",
        "00:14:6C" to "Netgear", "20:4E:7F" to "Netgear", "A0:40:A0" to "Netgear",
        "00:1D:7E" to "Cisco-Linksys", "00:18:F8" to "Cisco-Linksys",
        "00:14:22" to "Dell", "18:03:73" to "Dell", "00:17:A4" to "HP", "3C:D9:2B" to "HP",
        "00:21:CC" to "Lenovo", "28:D2:44" to "Lenovo", "00:04:1F" to "Sony", "7C:BB:8A" to "Nintendo",
        "80:E1:26" to "STMicroelectronics / Flipper",
    )

    fun lookupOuiVendor(mac: String): String? {
        val norm = mac.trim().replace('-', ':').uppercase(Locale.US)
        if (norm.length < 8) return null
        return OUI_VENDORS[norm.take(8)]
    }

    // ----------------------------- Web Tech Stack Fingerprinting -----------------------------

    fun fingerprintWebStack(headers: List<Pair<String, String>>, htmlSnippet: String = ""): List<String> {
        val out = linkedSetOf<String>()
        val hMap = headers.groupBy { it.first.lowercase(Locale.US) }.mapValues { e -> e.value.joinToString("; ") { it.second } }
        val server = hMap["server"].orEmpty().lowercase(Locale.US)
        val powered = hMap["x-powered-by"].orEmpty().lowercase(Locale.US)
        val via = hMap["via"].orEmpty().lowercase(Locale.US)
        val generator = hMap["x-generator"].orEmpty()
        val html = htmlSnippet.lowercase(Locale.US)

        if (server.contains("cloudflare") || hMap.containsKey("cf-ray")) out += "Cloudflare"
        if (server.contains("nginx")) out += "Nginx"
        if (server.contains("apache")) out += "Apache HTTPd"
        if (server.contains("caddy")) out += "Caddy"
        if (server.contains("openresty")) out += "OpenResty"
        if (server.contains("litespeed")) out += "LiteSpeed"
        if (server.contains("iis")) out += "Microsoft IIS"
        if (server.contains("envoy")) out += "Envoy Proxy"
        if (server.contains("gws") || server.contains("gse")) out += "Google Web Server"
        if (server.contains("amazons3")) out += "Amazon S3"
        if (via.contains("cloudfront") || hMap.containsKey("x-amz-cf-id")) out += "AWS CloudFront"
        if (via.contains("varnish") || hMap.containsKey("x-varnish")) out += "Varnish Cache"
        if (hMap.containsKey("x-served-by") && hMap["x-served-by"].orEmpty().contains("cache-", true)) out += "Fastly CDN"
        if (hMap.containsKey("x-vercel-id") || server.contains("vercel")) out += "Vercel"
        if (hMap.containsKey("x-nf-request-id") || server.contains("netlify")) out += "Netlify"
        if (hMap.containsKey("x-github-request-id") || server.contains("github.com")) out += "GitHub Pages"
        if (hMap.containsKey("x-shopify-stage") || html.contains("cdn.shopify.com")) out += "Shopify"
        if (powered.contains("php")) out += "PHP"
        if (powered.contains("express")) out += "Express.js (Node)"
        if (powered.contains("next.js") || html.contains("/_next/static")) out += "Next.js"
        if (powered.contains("asp.net")) out += "ASP.NET"
        if (generator.isNotBlank()) out += "Generator: $generator"
        if (html.contains("/wp-content/") || html.contains("wp-includes")) out += "WordPress"
        if (html.contains("drupal-settings-json") || html.contains("/sites/default/files")) out += "Drupal"
        if (html.contains("gatsby-chunk-mapping")) out += "Gatsby"
        if (html.contains("hugo-generator") || html.contains("content=\"hugo")) out += "Hugo"
        if (html.contains("ghost/portal") || html.contains("content=\"ghost")) out += "Ghost CMS"
        if (hMap.containsKey("onion-location")) out += "Tor Onion-Location advertised"
        return out.toList()
    }

    // ----------------------------- Extended Offline Codecs -----------------------------

    fun hexEncode(s: String): String =
        s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    fun hexDecode(s: String): String {
        val clean = s.trim().replace(Regex("""^(0x|\\x)"""), "").replace(Regex("""[\s:,-]+"""), "")
        if (clean.isEmpty() || clean.length % 2 != 0 || !clean.all { it in "0123456789abcdefABCDEF" }) {
            return "Decode error: expected even-length hexadecimal string"
        }
        val bytes = ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    fun rot13(s: String): String = buildString(s.length) {
        for (c in s) {
            append(
                when (c) {
                    in 'a'..'z' -> ('a'.code + (c.code - 'a'.code + 13) % 26).toChar()
                    in 'A'..'Z' -> ('A'.code + (c.code - 'A'.code + 13) % 26).toChar()
                    else -> c
                }
            )
        }
    }

    fun htmlEncode(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    fun htmlDecode(s: String): String {
        var out = s
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
        out = Regex("""&#x([0-9a-fA-F]{1,6});""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = Regex("""&#(\d{1,7});""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out.replace("&amp;", "&")
    }

    fun unicodeUnescape(s: String): String =
        Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }

    fun punycodeEncode(s: String): String =
        runCatching { IDN.toASCII(s.trim(), IDN.ALLOW_UNASSIGNED) }.getOrElse { "Error: ${it.message}" }

    fun punycodeDecode(s: String): String =
        runCatching { IDN.toUnicode(s.trim(), IDN.ALLOW_UNASSIGNED) }.getOrElse { "Error: ${it.message}" }

    fun hashSuite(s: String): String {
        val bytes = s.toByteArray(Charsets.UTF_8)
        return buildString {
            appendLine("Input: ${s.length} chars / ${bytes.size} bytes")
            appendLine("MD5:     ${OsintEngine.shaHex(bytes, "MD5")}")
            appendLine("SHA-1:   ${OsintEngine.shaHex(bytes, "SHA-1")}")
            appendLine("SHA-256: ${OsintEngine.shaHex(bytes, "SHA-256")}")
            appendLine("SHA-384: ${OsintEngine.shaHex(bytes, "SHA-384")}")
            appendLine("SHA-512: ${OsintEngine.shaHex(bytes, "SHA-512")}")
        }.trim()
    }

    fun casebookTemplate(target: String, kind: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        val t = target.trim().ifBlank { "<target>" }
        return when (kind) {
            "pivot" -> "[$stamp] PIVOT · $t\n- Source:\n- Artifact:\n- Confidence: Low / Med / High\n- Next step:"
            else -> "# Case: $t\n- Opened: $stamp\n- Scope:\n- Indicators:\n  - Domains / IPs:\n  - Accounts / Emails:\n- Findings:\n- Timeline:\n- Open Questions:"
        }
    }
}
