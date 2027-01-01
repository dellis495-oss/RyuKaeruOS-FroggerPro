// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Passive OSINT engine for Ryū KaeruOS: multi-provider DoH DNS, RDAP/WHOIS/ASN, BGP/InternetDB/
// RIPEstat/PeeringDB IP intel, multi-source subdomain discovery (crt.sh, HackerTarget, Wayback CDX,
// URLScan), HTTP/TLS & web surface audit, Wayback timeline, 26+ API username checks with profile
// metadata, deep email intelligence (DNS auth, Gravatar, OpenPGP/Ubuntu keyservers, GitHub,
// EmailRep), offline & opt-in online IOC enrichment, URL unshortener/forensics, and multi-engine dorks.
package org.froggerpro.osint

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HttpsURLConnection

object OsintEngine {
    /**
     * Generic Firefox ESR / Tor Browser User-Agent. Never send a product-specific UA: it would
     * identify this phone to every target, even over Tor.
     */
    const val UA = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"

    const val TOR_HOST = "127.0.0.1"
    const val TOR_SOCKS_PORT = 9050

    /** True if a Tor SOCKS listener (Veil / Orbot / Kaeru Dark) accepts connections on 127.0.0.1:9050. */
    suspend fun torReachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            java.net.Socket().use { it.connect(InetSocketAddress(TOR_HOST, TOR_SOCKS_PORT), 800) }
            true
        }.getOrDefault(false)
    }

    private fun fetchHttp(
        urlStr: String,
        useTor: Boolean,
        method: String = "GET",
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10000,
        maxBodyBytes: Int = 256 * 1024,
        followRedirects: Boolean = false,
    ): SimpleHttpResponse {
        if (useTor) {
            // Raw RFC 1928 SOCKS5h (ATYP=0x03) client: guarantees hostnames are resolved only
            // by Tor, never by Android's local DNS resolver.
            return Socks5hHttp.request(
                urlStr = urlStr,
                method = method,
                extraHeaders = extraHeaders,
                timeoutMs = timeoutMs,
                maxBodyBytes = maxBodyBytes,
                followRedirects = followRedirects,
            )
        }
        var current = urlStr
        var headersToSend = extraHeaders
        val maxRedirects = if (followRedirects) 6 else 0
        var hops = 0
        while (true) {
            val url = URL(current)
            checkRedirectTargetSafe(url, useTor = false)
            var conn: HttpURLConnection? = null
            try {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    requestMethod = method
                    // Follow redirects manually so every hop passes checkRedirectTargetSafe().
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.5")
                    for ((k, v) in headersToSend) setRequestProperty(k, v)
                }
                val code = conn.responseCode
                val msg = conn.responseMessage ?: ""
                val headers = conn.headerFields
                    .filterKeys { it != null }
                    .flatMap { (k, vals) -> vals.map { k!! to it } }
                    .sortedBy { it.first.lowercase(Locale.US) }
                if (followRedirects && code in 300..399) {
                    val loc = headers.firstOrNull { it.first.equals("Location", ignoreCase = true) }?.second
                    if (!loc.isNullOrBlank()) {
                        if (hops >= maxRedirects) throw IllegalStateException("Too many redirects")
                        val nextUrl = URL(url, loc)
                        checkRedirectTargetSafe(nextUrl, useTor = false)
                        val sameOrigin = url.protocol.equals(nextUrl.protocol, ignoreCase = true) &&
                            url.host.equals(nextUrl.host, ignoreCase = true) &&
                            (if (url.port != -1) url.port else url.defaultPort) ==
                            (if (nextUrl.port != -1) nextUrl.port else nextUrl.defaultPort)
                        if (!sameOrigin && headersToSend.isNotEmpty()) {
                            headersToSend = headersToSend.filterKeys {
                                !it.equals("Authorization", ignoreCase = true) &&
                                    !it.equals("Cookie", ignoreCase = true)
                            }
                        }
                        current = nextUrl.toString()
                        hops++
                        continue
                    }
                }
                val body = if (method.equals("HEAD", ignoreCase = true) || maxBodyBytes <= 0) "" else readBody(conn, maxBodyBytes)
                val cipher = if (conn is HttpsURLConnection) conn.cipherSuite else null
                val certs = if (conn is HttpsURLConnection) {
                    runCatching { conn.serverCertificates.filterIsInstance<X509Certificate>() }.getOrDefault(emptyList())
                } else emptyList()
                return SimpleHttpResponse(code, msg, headers, body, cipher, certs)
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun isHttpUrl(url: URL): Boolean {
        val p = url.protocol.lowercase(Locale.US)
        return p == "http" || p == "https"
    }

    private fun isRestrictedAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress
        ) return true
        val b = addr.address
        if (b.size == 4) {
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            if (b0 == 127 || b0 == 0 || b0 == 10) return true
            if (b0 == 100 && (b1 and 0xC0) == 0x40) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
        } else if (b.size == 16) {
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
            val isV4Mapped = (0..9).all { b[it] == 0.toByte() } &&
                b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()
            if (isV4Mapped) {
                val v4 = InetAddress.getByAddress(b.copyOfRange(12, 16))
                if (isRestrictedAddress(v4)) return true
            }
        }
        return false
    }

    private fun checkRedirectTargetSafe(url: URL, useTor: Boolean) {
        if (!isHttpUrl(url)) {
            throw SecurityException("Blocked non-HTTP(S) redirect scheme: ${url.protocol}")
        }
        if (!useTor) {
            val host = url.host
            if (host.isNullOrBlank()) throw SecurityException("Blocked redirect with empty host")
            val addrs = InetAddress.getAllByName(host)
            if (addrs.any { isRestrictedAddress(it) }) {
                throw SecurityException("Blocked redirect to local/private address ($host)")
            }
        }
    }

    private fun readBody(conn: HttpURLConnection, maxBytes: Int = 512 * 1024): String {
        val stream = if (conn.responseCode in 200..399) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return stream.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (total < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toString("UTF-8")
        }
    }

    fun extractHost(input: String): String {
        val s = OsintAnalyzers.refang(input.trim())
        val noScheme = if (s.contains("://")) s.substringAfter("://") else s
        val authority = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPart = if (authority.contains('@')) authority.substringAfterLast('@') else authority
        return if (hostPart.startsWith("[")) {
            hostPart.substringAfter('[').substringBefore(']')
        } else if (hostPart.count { it == ':' } == 1) {
            hostPart.substringBefore(':')
        } else {
            hostPart
        }.lowercase(Locale.US)
    }

    fun isIpAddress(s: String): Boolean {
        val v = s.trim()
        val ipv4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
        if (ipv4.matches(v)) {
            return v.split('.').all { it.toIntOrNull() in 0..255 }
        }
        return v.contains(':') && v.all { it in "0123456789abcdefABCDEF:." }
    }

    fun isIpv4(s: String): Boolean {
        val v = s.trim()
        return Regex("""^(\d{1,3}\.){3}\d{1,3}$""").matches(v) &&
            v.split('.').all { it.toIntOrNull() in 0..255 }
    }

    // ----------------------------- DoH DNS -----------------------------

    data class DnsRecord(val type: String, val name: String, val ttl: Int, val data: String)
    data class DnsReport(
        val domain: String,
        val records: Map<String, List<DnsRecord>>,
        val localIps: List<String>,
        val error: String? = null,
        val provider: String = DohProvider.QUAD9.label,
        val profile: String = DnsProfile.STANDARD.label,
        val services: List<String> = emptyList(),
    )

    private fun queryDohSingle(
        name: String,
        type: String,
        useTor: Boolean,
        provider: DohProvider = DohProvider.QUAD9,
    ): List<DnsRecord> {
        val url = provider.queryUrl(name, type)
        return try {
            val resp = fetchHttp(
                urlStr = url,
                useTor = useTor,
                method = "GET",
                extraHeaders = mapOf("Accept" to "application/dns-json"),
                timeoutMs = 8000,
                maxBodyBytes = 128 * 1024,
            )
            if (resp.code != 200) return emptyList()
            val json = JSONObject(resp.body)
            val ans = json.optJSONArray("Answer") ?: return emptyList()
            buildList {
                for (i in 0 until ans.length()) {
                    val o = ans.optJSONObject(i) ?: continue
                    add(
                        DnsRecord(
                            type = type,
                            name = o.optString("name", name),
                            ttl = o.optInt("TTL", 0),
                            data = o.optString("data", ""),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** DNS reply code for a name (0 exists, 3 does not), or null when there was no usable answer. */
    suspend fun dnsStatus(domain: String, useTor: Boolean, provider: DohProvider): Int? = withContext(Dispatchers.IO) {
        try {
            val resp = fetchHttp(
                urlStr = provider.queryUrl(domain, "NS"),
                useTor = useTor,
                method = "GET",
                extraHeaders = mapOf("Accept" to "application/dns-json"),
                timeoutMs = 8000,
                maxBodyBytes = 64 * 1024,
            )
            if (resp.code != 200) null else JSONObject(resp.body).let { if (it.has("Status")) it.getInt("Status") else null }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun lookupDns(
        target: String,
        useTor: Boolean,
        provider: DohProvider = DohProvider.QUAD9,
        profile: DnsProfile = DnsProfile.STANDARD,
    ): DnsReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank()) return@withContext DnsReport("", emptyMap(), emptyList(), "Enter a domain or IP", provider.label, profile.label)
        try {
            // If target is an IP address, perform reverse-DNS PTR lookup over DoH!
            if (isIpAddress(host)) {
                val arpa = toReverseDnsName(host)
                    ?: return@withContext DnsReport(host, emptyMap(), emptyList(), "Invalid IP address", provider.label, profile.label)
                val ptr = queryDohSingle(arpa, "PTR", useTor, provider)
                val map = linkedMapOf<String, List<DnsRecord>>()
                if (ptr.isNotEmpty()) map["PTR"] = ptr
                return@withContext DnsReport(host, map, listOf(host), null, provider.label, "Reverse PTR")
            }

            val localIps = if (!useTor) {
                try {
                    InetAddress.getAllByName(host).mapNotNull { it.hostAddress }.distinct()
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }
            val map = linkedMapOf<String, List<DnsRecord>>()
            val gate = Semaphore(6)
            coroutineScope {
                val baseJobs = profile.recordTypes.map { t ->
                    async { gate.withPermit { t to queryDohSingle(host, t, useTor, provider) } }
                } + listOf(
                    async { gate.withPermit { "DMARC" to queryDohSingle("_dmarc.$host", "TXT", useTor, provider) } }
                )
                val extraJobs = buildList {
                    if (profile.includeMailExtras) {
                        add(async { gate.withPermit { "MTA-STS" to queryDohSingle("_mta-sts.$host", "TXT", useTor, provider) } })
                        add(async { gate.withPermit { "BIMI" to queryDohSingle("default._bimi.$host", "TXT", useTor, provider) } })
                    }
                    if (profile.includeTlsa) {
                        add(async { gate.withPermit { "TLSA (443)" to queryDohSingle("_443._tcp.$host", "TLSA", useTor, provider) } })
                    }
                    if (profile.includeDkimProbe) {
                        for (sel in DnsProfile.COMMON_DKIM_SELECTORS) {
                            add(async { gate.withPermit { "DKIM ($sel)" to queryDohSingle("$sel._domainkey.$host", "TXT", useTor, provider) } })
                        }
                    }
                }
                for ((k, recs) in (baseJobs + extraJobs).awaitAll()) {
                    if (recs.isNotEmpty()) map[k] = recs
                }
            }
            val services = fingerprintDnsServices(map)
            DnsReport(host, map, localIps, null, provider.label, profile.label, services)
        } catch (e: Exception) {
            DnsReport(host, emptyMap(), emptyList(), e.message ?: e.toString(), provider.label, profile.label)
        }
    }

    // ----------------------------- RDAP / WHOIS / ASN -----------------------------

    data class RdapReport(
        val target: String,
        val fields: List<Pair<String, String>>,
        val error: String? = null,
        val server: String = RdapServer.AUTO.label,
    )

    suspend fun lookupRdap(
        target: String,
        useTor: Boolean,
        server: RdapServer = RdapServer.AUTO,
    ): RdapReport = withContext(Dispatchers.IO) {
        val raw = target.trim()
        val asn = parseAsn(raw)
        val clean = if (asn != null) "AS$asn" else extractHost(raw)
        if (clean.isBlank()) return@withContext RdapReport("", emptyList(), "Enter a domain, IP, or ASN", server.label)
        val endpoint = server.endpointFor(clean)
        try {
            val resp = fetchHttp(
                urlStr = endpoint,
                useTor = useTor,
                method = "GET",
                extraHeaders = mapOf("Accept" to "application/rdap+json, application/json"),
                timeoutMs = 12000,
                maxBodyBytes = 256 * 1024,
                followRedirects = true,
            )
            val code = resp.code
            val body = resp.body
            if (code !in 200..299) {
                return@withContext RdapReport(clean, emptyList(), "RDAP HTTP $code (${server.label})", server.label)
            }
            val j = JSONObject(body)
            val fields = mutableListOf<Pair<String, String>>()
            j.optString("ldhName").takeIf { it.isNotBlank() }?.let { fields += "Domain" to it }
            j.optString("handle").takeIf { it.isNotBlank() }?.let { fields += "Handle" to it }
            j.optString("name").takeIf { it.isNotBlank() }?.let { fields += "Name / Org" to it }
            j.optString("country").takeIf { it.isNotBlank() }?.let { fields += "Country" to it }
            j.optString("type").takeIf { it.isNotBlank() }?.let { fields += "Type" to it }
            val start = j.optString("startAddress")
            val end = j.optString("endAddress")
            if (start.isNotBlank() && end.isNotBlank()) fields += "IP Range" to "$start - $end"
            if (j.has("startAutnum") && j.has("endAutnum")) {
                fields += "ASN Range" to "AS${j.optLong("startAutnum")} - AS${j.optLong("endAutnum")}"
            }
            j.optJSONArray("status")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                if (list.isNotEmpty()) fields += "Status" to list.joinToString(", ")
            }
            j.optJSONArray("events")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val ev = arr.optJSONObject(i) ?: continue
                    val act = ev.optString("eventAction")
                    val dt = ev.optString("eventDate")
                    if (act.isNotBlank() && dt.isNotBlank()) fields += "Event ($act)" to dt
                }
            }
            j.optJSONArray("nameservers")?.let { arr ->
                val ns = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("ldhName")?.takeIf(String::isNotBlank) }
                if (ns.isNotEmpty()) fields += "Nameservers" to ns.joinToString(", ")
            }
            j.optJSONObject("secureDNS")?.let { dnssec ->
                fields += "DNSSEC Signed" to if (dnssec.optBoolean("delegationSigned", false)) "Yes" else "No"
            }
            j.optJSONArray("entities")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 8)) {
                    val ent = arr.optJSONObject(i) ?: continue
                    val rolesArr = ent.optJSONArray("roles")
                    val roles = if (rolesArr != null) {
                        (0 until rolesArr.length()).mapNotNull { rolesArr.optString(it).takeIf(String::isNotBlank) }.joinToString("/")
                    } else "entity"
                    val vcard = ent.optJSONArray("vcardArray")?.optJSONArray(1)
                    var fn = ent.optString("handle")
                    var email = ""
                    if (vcard != null) {
                        for (k in 0 until vcard.length()) {
                            val item = vcard.optJSONArray(k) ?: continue
                            when (item.optString(0)) {
                                "fn" -> item.optString(3).takeIf { it.isNotBlank() }?.let { fn = it }
                                "email" -> item.optString(3).takeIf { it.isNotBlank() }?.let { email = it }
                            }
                        }
                    }
                    val label = if (email.isNotBlank() && !fn.contains(email)) "$fn <$email>" else fn
                    if (label.isNotBlank()) fields += "Entity ($roles)" to label
                }
            }
            RdapReport(clean, fields, null, server.label)
        } catch (e: Exception) {
            RdapReport(clean, emptyList(), e.message ?: e.toString(), server.label)
        }
    }

    // ----------------------------- IP / BGP / ASN Intelligence -----------------------------

    data class IpIntelReport(
        val target: String,
        val resolvedIp: String?,
        val asn: String?,
        val prefix: String?,
        val rpkiStatus: String?,
        val ports: List<Int>,
        val vulns: List<String>,
        val tags: List<String>,
        val hostnames: List<String>,
        val cpes: List<String>,
        val fields: List<Pair<String, String>>,
        val warnings: List<String> = emptyList(),
        val error: String? = null,
    )

    suspend fun lookupIpIntel(
        target: String,
        useTor: Boolean,
        sources: Set<IpIntelSource> = IpIntelSource.fromIds(IpIntelSource.DEFAULT_IDS),
        dnsProvider: DohProvider = DohProvider.QUAD9,
    ): IpIntelReport = withContext(Dispatchers.IO) {
        val raw = target.trim()
        val asnNum = parseAsn(raw)
        val host = if (asnNum != null) "AS$asnNum" else extractHost(raw)
        if (host.isBlank()) {
            return@withContext IpIntelReport("", null, null, null, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), error = "Enter a domain, IP, or ASN")
        }

        val warnings = mutableListOf<String>()
        val fields = mutableListOf<Pair<String, String>>()
        var resolvedIp: String? = if (isIpAddress(host)) host else null
        var discoveredAsn: Long? = asnNum
        var prefix: String? = null
        var rpkiStatus: String? = null
        var ports = emptyList<Int>()
        var vulns = emptyList<String>()
        var tags = emptyList<String>()
        var hostnames = emptyList<String>()
        var cpes = emptyList<String>()

        // If given a domain, resolve its A record via the selected DoH provider first.
        if (asnNum == null && resolvedIp == null) {
            val aRecs = queryDohSingle(host, "A", useTor, dnsProvider)
            resolvedIp = aRecs.firstOrNull { isIpv4(it.data) }?.data
            if (resolvedIp == null) {
                val aaaaRecs = queryDohSingle(host, "AAAA", useTor, dnsProvider)
                resolvedIp = aaaaRecs.firstOrNull { isIpAddress(it.data) }?.data
            }
            if (resolvedIp == null) {
                return@withContext IpIntelReport(host, null, null, null, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), error = "No A/AAAA IP resolved via ${dnsProvider.label}")
            }
            fields += "Resolved IP (${dnsProvider.label})" to resolvedIp
        }

        val ip = resolvedIp
        coroutineScope {
            val internetDbJob = if (ip != null && isIpv4(ip) && IpIntelSource.INTERNETDB in sources) {
                async {
                    runCatching {
                        val resp = fetchHttp("https://internetdb.shodan.io/$ip", useTor, timeoutMs = 9000, maxBodyBytes = 64 * 1024)
                        if (resp.code == 200) JSONObject(resp.body)
                        else if (resp.code == 404) null
                        else { warnings += "InternetDB HTTP ${resp.code}"; null }
                    }.onFailure { warnings += "InternetDB: ${it.message}" }.getOrNull()
                }
            } else null

            val ripeNetJob = if (IpIntelSource.RIPESTAT_NET in sources) {
                async {
                    runCatching {
                        val resource = if (ip != null) ip else "AS$asnNum"
                        val endpoint = if (ip != null) {
                            "https://stat.ripe.net/data/network-info/data.json?resource=${URLEncoder.encode(resource, "UTF-8")}"
                        } else {
                            "https://stat.ripe.net/data/as-overview/data.json?resource=AS$asnNum"
                        }
                        val resp = fetchHttp(endpoint, useTor, timeoutMs = 10000, maxBodyBytes = 128 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("data") else { warnings += "RIPEstat BGP HTTP ${resp.code}"; null }
                    }.onFailure { warnings += "RIPEstat BGP: ${it.message}" }.getOrNull()
                }
            } else null

            val ripePrefixesJob = if (asnNum != null && IpIntelSource.RIPESTAT_NET in sources) {
                async {
                    runCatching {
                        val resp = fetchHttp("https://stat.ripe.net/data/announced-prefixes/data.json?resource=AS$asnNum", useTor, timeoutMs = 10000, maxBodyBytes = 256 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("data")?.optJSONArray("prefixes") else null
                    }.getOrNull()
                }
            } else null

            val ripeGeoJob = if (ip != null && IpIntelSource.RIPESTAT_GEO in sources) {
                async {
                    runCatching {
                        val resp = fetchHttp("https://stat.ripe.net/data/maxmind-geo-lite/data.json?resource=${URLEncoder.encode(ip, "UTF-8")}", useTor, timeoutMs = 9000, maxBodyBytes = 64 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("data") else null
                    }.getOrNull()
                }
            } else null

            val ripeAbuseJob = if (IpIntelSource.RIPESTAT_ABUSE in sources) {
                async {
                    runCatching {
                        val res = ip ?: "AS$asnNum"
                        val resp = fetchHttp("https://stat.ripe.net/data/abuse-contact-finder/data.json?resource=${URLEncoder.encode(res, "UTF-8")}", useTor, timeoutMs = 9000, maxBodyBytes = 64 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("data") else null
                    }.getOrNull()
                }
            } else null

            internetDbJob?.await()?.let { j ->
                j.optJSONArray("ports")?.let { a -> ports = (0 until a.length()).map { a.optInt(it) }.sorted() }
                j.optJSONArray("vulns")?.let { a -> vulns = (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.distinct().sorted() }
                j.optJSONArray("tags")?.let { a -> tags = (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }
                j.optJSONArray("hostnames")?.let { a -> hostnames = (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }
                j.optJSONArray("cpes")?.let { a -> cpes = (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }
            }

            ripeNetJob?.await()?.let { d ->
                if (ip != null) {
                    val asns = d.optJSONArray("asns")
                    val asnList = if (asns != null) (0 until asns.length()).mapNotNull { asns.optString(it).takeIf(String::isNotBlank) } else emptyList()
                    if (asnList.isNotEmpty()) {
                        discoveredAsn = asnList.first().toLongOrNull()
                        fields += "Origin ASN" to asnList.joinToString(", ") { "AS$it" }
                    }
                    d.optString("prefix").takeIf { it.isNotBlank() }?.let {
                        prefix = it
                        fields += "BGP Prefix" to it
                    }
                } else {
                    d.optString("holder").takeIf { it.isNotBlank() }?.let { fields += "AS Holder" to it }
                    d.optBoolean("announced", false).let { fields += "Announced" to if (it) "Yes" else "No" }
                    d.optJSONObject("block")?.optString("desc")?.takeIf { it.isNotBlank() }?.let { fields += "Registry Block" to it }
                }
            }

            ripePrefixesJob?.await()?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("prefix")?.takeIf(String::isNotBlank) }
                if (list.isNotEmpty()) {
                    fields += "Announced Prefixes (${list.size})" to list.take(15).joinToString(", ")
                }
            }

            ripeGeoJob?.await()?.let { d ->
                val locs = d.optJSONArray("located_resources")
                val firstLoc = locs?.optJSONObject(0)?.optJSONArray("locations")?.optJSONObject(0)
                if (firstLoc != null) {
                    val country = firstLoc.optString("country")
                    val city = firstLoc.optString("city")
                    val lat = firstLoc.optDouble("latitude", Double.NaN)
                    val lon = firstLoc.optDouble("longitude", Double.NaN)
                    val label = listOf(city, country).filter { it.isNotBlank() }.joinToString(", ")
                    if (label.isNotBlank()) fields += "GeoLite Location" to label
                    if (!lat.isNaN() && !lon.isNaN()) fields += "Coordinates (approx)" to "%.4f, %.4f".format(Locale.US, lat, lon)
                }
            }

            ripeAbuseJob?.await()?.let { d ->
                val contacts = d.optJSONArray("abuse_contacts")
                val list = if (contacts != null) (0 until contacts.length()).mapNotNull { contacts.optString(it).takeIf(String::isNotBlank) } else emptyList()
                if (list.isNotEmpty()) fields += "Abuse Contact" to list.joinToString(", ")
                d.optString("holder_info").takeIf { it.isNotBlank() }?.let { fields += "Holder Info" to it }
            }

            // Secondary queries that need discovered ASN / prefix: RPKI validation + PeeringDB
            val rpkiJob = if (discoveredAsn != null && prefix != null && IpIntelSource.RIPESTAT_NET in sources) {
                async {
                    runCatching {
                        val encP = URLEncoder.encode(prefix, "UTF-8")
                        val resp = fetchHttp("https://stat.ripe.net/data/rpki-validation/data.json?resource=$discoveredAsn&prefix=$encP", useTor, timeoutMs = 8000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("data")?.optString("status") else null
                    }.getOrNull()
                }
            } else null

            val peerJob = if (discoveredAsn != null && IpIntelSource.PEERINGDB in sources) {
                async {
                    runCatching {
                        val resp = fetchHttp("https://www.peeringdb.com/api/net?asn=$discoveredAsn", useTor, timeoutMs = 9000, maxBodyBytes = 64 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONArray("data")?.optJSONObject(0) else null
                    }.onFailure { warnings += "PeeringDB: ${it.message}" }.getOrNull()
                }
            } else null

            rpkiJob?.await()?.takeIf { it.isNotBlank() }?.let {
                rpkiStatus = it
                fields += "RPKI Validation" to it.uppercase(Locale.US)
            }
            peerJob?.await()?.let { p ->
                p.optString("name").takeIf { it.isNotBlank() }?.let { fields += "PeeringDB Org" to it }
                p.optString("info_type").takeIf { it.isNotBlank() }?.let { fields += "Network Type" to it }
                p.optString("policy_general").takeIf { it.isNotBlank() }?.let { fields += "Peering Policy" to it }
                p.optString("irr_as_set").takeIf { it.isNotBlank() }?.let { fields += "IRR AS-SET" to it }
                p.optString("info_traffic").takeIf { it.isNotBlank() }?.let { fields += "Traffic Profile" to it }
                p.optString("website").takeIf { it.isNotBlank() }?.let { fields += "Org Website" to it }
                p.optString("looking_glass").takeIf { it.isNotBlank() }?.let { fields += "Looking Glass" to it }
            }
        }

        IpIntelReport(
            target = host,
            resolvedIp = resolvedIp,
            asn = discoveredAsn?.let { "AS$it" },
            prefix = prefix,
            rpkiStatus = rpkiStatus,
            ports = ports,
            vulns = vulns,
            tags = tags,
            hostnames = hostnames,
            cpes = cpes,
            fields = fields,
            warnings = warnings,
        )
    }

    // ----------------------------- Multi-Source Subdomains (crt.sh + HackerTarget + Wayback + URLScan) -----------------------------

    data class CrtReport(
        val domain: String,
        val subdomains: List<String>,
        val error: String? = null,
        val bySource: Map<String, Int> = emptyMap(),
        val hostSources: Map<String, Set<String>> = emptyMap(),
        val warnings: List<String> = emptyList(),
    )

    suspend fun lookupCrtSh(target: String, useTor: Boolean): CrtReport =
        lookupSubdomains(target, useTor, setOf(SubdomainSource.CRT_SH))

    suspend fun lookupSubdomains(
        target: String,
        useTor: Boolean,
        sources: Set<SubdomainSource> = SubdomainSource.fromIds(SubdomainSource.DEFAULT_IDS),
    ): CrtReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank() || isIpAddress(host) || parseAsn(target) != null) {
            return@withContext CrtReport(host, emptyList(), "Enter a domain name for subdomain discovery")
        }
        val activeSources = sources.ifEmpty { setOf(SubdomainSource.CRT_SH) }
        val warnings = mutableListOf<String>()
        val perSource = linkedMapOf<String, Set<String>>()

        fun acceptSub(raw: String): String? {
            val clean = raw.trim().removePrefix("*.").trimEnd('.').lowercase(Locale.US)
            if (clean.isBlank() || clean.contains(' ') || clean.contains('/')) return null
            return if (clean == host || clean.endsWith(".$host")) clean else null
        }

        coroutineScope {
            val jobs = activeSources.map { src ->
                async {
                    src to runCatching {
                        when (src) {
                            SubdomainSource.CRT_SH -> {
                                val q = URLEncoder.encode("%.$host", "UTF-8")
                                val resp = fetchHttp("https://crt.sh/?q=$q&output=json", useTor, extraHeaders = mapOf("Accept" to "application/json"), timeoutMs = 18000, maxBodyBytes = 1024 * 1024)
                                if (resp.code != 200) throw IllegalStateException("HTTP ${resp.code}")
                                val arr = JSONArray(resp.body)
                                buildSet {
                                    for (i in 0 until arr.length()) {
                                        val nv = arr.optJSONObject(i)?.optString("name_value") ?: continue
                                        nv.split('\n').forEach { line -> acceptSub(line)?.let(::add) }
                                    }
                                }
                            }
                            SubdomainSource.HACKERTARGET -> {
                                val enc = URLEncoder.encode(host, "UTF-8")
                                val resp = fetchHttp("https://api.hackertarget.com/hostsearch/?q=$enc", useTor, timeoutMs = 12000, maxBodyBytes = 256 * 1024)
                                if (resp.code != 200) throw IllegalStateException("HTTP ${resp.code}")
                                val body = resp.body.trim()
                                if (body.startsWith("error", ignoreCase = true) || body.contains("API count exceeded", ignoreCase = true)) {
                                    throw IllegalStateException(body.take(80))
                                }
                                buildSet {
                                    body.lines().forEach { line ->
                                        val sub = line.substringBefore(',').trim()
                                        acceptSub(sub)?.let(::add)
                                    }
                                }
                            }
                            SubdomainSource.WAYBACK_CDX -> {
                                val enc = URLEncoder.encode("*.$host/*", "UTF-8")
                                val resp = fetchHttp("https://web.archive.org/cdx/search/cdx?url=$enc&output=json&fl=original&collapse=urlkey&limit=400", useTor, timeoutMs = 15000, maxBodyBytes = 512 * 1024)
                                if (resp.code != 200) throw IllegalStateException("HTTP ${resp.code}")
                                val arr = JSONArray(resp.body)
                                buildSet {
                                    for (i in 1 until arr.length()) {
                                        val orig = arr.optJSONArray(i)?.optString(0) ?: continue
                                        acceptSub(extractHost(orig))?.let(::add)
                                    }
                                }
                            }
                            SubdomainSource.URLSCAN -> {
                                val enc = URLEncoder.encode("domain:$host", "UTF-8")
                                val resp = fetchHttp("https://urlscan.io/api/v1/search/?q=$enc&size=60", useTor, extraHeaders = mapOf("Accept" to "application/json"), timeoutMs = 12000, maxBodyBytes = 512 * 1024)
                                if (resp.code != 200) throw IllegalStateException("HTTP ${resp.code}")
                                val results = JSONObject(resp.body).optJSONArray("results") ?: JSONArray()
                                buildSet {
                                    for (i in 0 until results.length()) {
                                        val obj = results.optJSONObject(i) ?: continue
                                        obj.optJSONObject("page")?.optString("domain")?.let { acceptSub(it)?.let(::add) }
                                        obj.optJSONObject("task")?.optString("domain")?.let { acceptSub(it)?.let(::add) }
                                    }
                                }
                            }
                        }
                    }
                }
            }.awaitAll()

            for ((src, res) in jobs) {
                res.onSuccess { set -> perSource[src.label] = set }
                    .onFailure { err -> warnings += "${src.label}: ${err.message ?: err.javaClass.simpleName}" }
            }
        }

        val hostSources = linkedMapOf<String, MutableSet<String>>()
        for ((srcLabel, set) in perSource) {
            for (h in set) {
                hostSources.getOrPut(h) { linkedSetOf() }.add(srcLabel)
            }
        }
        val merged = hostSources.keys.sorted()
        val bySource = perSource.mapValues { it.value.size }
        val error = if (perSource.isEmpty() && warnings.isNotEmpty()) warnings.joinToString(" · ") else null
        CrtReport(host, merged, error, bySource, hostSources, warnings)
    }

    // ----------------------------- HTTP & TLS Audit -----------------------------

    data class HttpAudit(
        val finalUrl: String,
        val statusCode: Int,
        val statusMsg: String,
        val securityAudit: List<Pair<String, Boolean>>,
        val headers: List<Pair<String, String>>,
        val tls: List<Pair<String, String>>,
        val error: String? = null,
        val techHints: List<String> = emptyList(),
        val interestingHeaders: List<Pair<String, String>> = emptyList(),
    )

    private val SEC_HEADERS = listOf(
        "strict-transport-security",
        "content-security-policy",
        "x-frame-options",
        "x-content-type-options",
        "referrer-policy",
        "permissions-policy",
    )

    private val INTERESTING_HEADERS = setOf(
        "server", "x-powered-by", "via", "cf-ray", "x-generator", "onion-location",
        "alt-svc", "access-control-allow-origin", "x-robots-tag",
        "cross-origin-opener-policy", "cross-origin-embedder-policy", "cross-origin-resource-policy",
    )

    suspend fun auditHttpTls(target: String, useTor: Boolean, useGet: Boolean = false): HttpAudit = withContext(Dispatchers.IO) {
        val t = OsintAnalyzers.refang(target.trim())
        val url = if (t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)) {
            t
        } else if (t.contains("://")) {
            return@withContext HttpAudit(t, -1, "", emptyList(), emptyList(), emptyList(), "Only http:// and https:// URLs are supported")
        } else {
            "https://$t"
        }
        var current = url
        try {
            checkRedirectTargetSafe(URL(current), useTor)
            var hops = 0
            while (true) {
                val resp = fetchHttp(
                    current,
                    useTor,
                    method = if (useGet) "GET" else "HEAD",
                    timeoutMs = 10000,
                    maxBodyBytes = if (useGet) 48 * 1024 else 0,
                    followRedirects = false,
                )
                val code = resp.code
                val loc = resp.header("Location")
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    if (hops >= 10) throw IllegalStateException("Too many redirects")
                    val nextUrl = URL(URL(current), loc)
                    checkRedirectTargetSafe(nextUrl, useTor)
                    current = nextUrl.toString()
                    hops++
                    continue
                }
                val msg = resp.message
                val headers = resp.headers
                val lowerNames = headers.map { it.first.lowercase(Locale.US) }.toSet()
                val secAudit = SEC_HEADERS.map { h -> h to (h in lowerNames) }
                val interesting = headers.filter { it.first.lowercase(Locale.US) in INTERESTING_HEADERS }
                val techHints = OsintAnalyzers.fingerprintWebStack(headers, resp.body)
                val tls = mutableListOf<Pair<String, String>>()
                if (resp.cipherSuite != null || resp.serverCerts.isNotEmpty()) {
                    tls += "Cipher" to (resp.cipherSuite ?: "?")
                    resp.serverCerts.forEachIndexed { idx, cert ->
                        val tag = if (idx == 0) "Leaf" else "Chain $idx"
                        tls += "$tag Subject" to cert.subjectX500Principal.name
                        tls += "$tag Issuer" to cert.issuerX500Principal.name
                        tls += "$tag Valid" to "${cert.notBefore} -> ${cert.notAfter}"
                        if (idx == 0) {
                            val sha256 = shaHex(cert.encoded, "SHA-256")
                            tls += "Leaf SHA-256" to sha256
                            val sans = cert.subjectAlternativeNames
                                ?.mapNotNull { it.getOrNull(1)?.toString() }
                                ?.distinct()
                            if (!sans.isNullOrEmpty()) tls += "Leaf SANs" to sans.joinToString(", ")
                        }
                    }
                }
                return@withContext HttpAudit(current, code, msg, secAudit, headers, tls, null, techHints, interesting)
            }
            @Suppress("UNREACHABLE_CODE")
            HttpAudit(current, -1, "", emptyList(), emptyList(), emptyList(), "Unexpected redirect loop exit")
        } catch (e: Exception) {
            HttpAudit(current, -1, "", emptyList(), emptyList(), emptyList(), "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ----------------------------- Web Surface & Well-Known Discovery -----------------------------

    data class WebFootprintReport(
        val origin: String,
        val techStack: List<String>,
        val pageMeta: List<Pair<String, String>>,
        val robotsEntries: List<String>,
        val securityTxt: List<Pair<String, String>>,
        val mtaSts: List<String>,
        val sitemapUrls: List<String>,
        val probeStatuses: List<Pair<String, String>>,
        val error: String? = null,
    )

    private fun extractHtmlMeta(html: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        Regex("""(?is)<title[^>]*>(.*?)</title>""").find(html)?.groupValues?.get(1)?.trim()?.take(160)
            ?.replace(Regex("\\s+"), " ")
            ?.takeIf { it.isNotEmpty() }
            ?.let { out += "Title" to OsintAnalyzers.htmlDecode(it) }

        fun findMeta(attrValue: String, label: String) {
            val re1 = Regex("""(?is)<meta[^>]+(?:name|property)\s*=\s*["']${Regex.escape(attrValue)}["'][^>]+content\s*=\s*["']([^"']{1,240})["']""")
            val re2 = Regex("""(?is)<meta[^>]+content\s*=\s*["']([^"']{1,240})["'][^>]+(?:name|property)\s*=\s*["']${Regex.escape(attrValue)}["']""")
            val v = (re1.find(html) ?: re2.find(html))?.groupValues?.get(1)?.trim()
            if (!v.isNullOrBlank()) out += label to OsintAnalyzers.htmlDecode(v)
        }
        findMeta("generator", "Generator")
        findMeta("description", "Description")
        findMeta("og:site_name", "OG Site")
        findMeta("og:title", "OG Title")
        findMeta("og:url", "OG URL")

        Regex("""(?is)<link[^>]+rel\s*=\s*["']canonical["'][^>]+href\s*=\s*["']([^"']{1,300})["']""")
            .find(html)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { out += "Canonical" to it }

        Regex("""(?is)<meta[^>]+http-equiv\s*=\s*["']refresh["'][^>]+content\s*=\s*["'][^"']*url\s*=\s*([^"'\s;]+)""")
            .find(html)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { out += "Meta Refresh" to it }
        return out
    }

    suspend fun auditWebFootprint(
        target: String,
        useTor: Boolean,
        probes: Set<WebProbe> = WebProbe.fromIds(WebProbe.DEFAULT_IDS),
    ): WebFootprintReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank() || parseAsn(target) != null) {
            return@withContext WebFootprintReport("", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "Enter a domain or host")
        }
        val origin = "https://$host"
        try {
            checkRedirectTargetSafe(URL(origin), useTor)
        } catch (e: Exception) {
            return@withContext WebFootprintReport(origin, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), e.message)
        }

        val probeStatuses = mutableListOf<Pair<String, String>>()
        val techStack = linkedSetOf<String>()
        var pageMeta = emptyList<Pair<String, String>>()
        var robotsEntries = emptyList<String>()
        var securityTxt = emptyList<Pair<String, String>>()
        var mtaSts = emptyList<String>()
        var sitemapUrls = emptyList<String>()

        coroutineScope {
            val jobs = probes.map { probe ->
                async {
                    val url = if (probe == WebProbe.MTA_STS) "https://mta-sts.$host${probe.path}" else "$origin${probe.path}"
                    probe to runCatching {
                        checkRedirectTargetSafe(URL(url), useTor)
                        fetchHttp(url, useTor, method = "GET", timeoutMs = 9000, maxBodyBytes = 64 * 1024, followRedirects = true)
                    }
                }
            }.awaitAll()

            for ((probe, res) in jobs) {
                res.onFailure { err ->
                    probeStatuses += probe.label to (err.javaClass.simpleName)
                }.onSuccess { resp ->
                    probeStatuses += probe.label to "HTTP ${resp.code}"
                    if (resp.code !in 200..299) return@onSuccess
                    when (probe) {
                        WebProbe.ROBOTS_TXT -> {
                            robotsEntries = resp.body.lines()
                                .map { it.substringBefore('#').trim() }
                                .filter {
                                    it.startsWith("Disallow:", true) ||
                                        it.startsWith("Allow:", true) ||
                                        it.startsWith("Sitemap:", true) ||
                                        it.startsWith("User-agent:", true)
                                }
                                .take(40)
                        }
                        WebProbe.SECURITY_TXT -> {
                            securityTxt = resp.body.lines()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains(':') }
                                .map { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
                                .take(20)
                        }
                        WebProbe.MTA_STS -> {
                            mtaSts = resp.body.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(15)
                        }
                        WebProbe.SITEMAP_XML -> {
                            sitemapUrls = Regex("""(?is)<loc>\s*(https?://[^<\s]+)\s*</loc>""")
                                .findAll(resp.body)
                                .map { it.groupValues[1] }
                                .distinct()
                                .take(30)
                                .toList()
                        }
                        WebProbe.PAGE_META -> {
                            pageMeta = extractHtmlMeta(resp.body)
                            techStack += OsintAnalyzers.fingerprintWebStack(resp.headers, resp.body)
                            resp.header("Onion-Location")?.let { pageMeta = pageMeta + ("Onion-Location" to it) }
                        }
                    }
                }
            }
        }
        WebFootprintReport(origin, techStack.toList(), pageMeta, robotsEntries, securityTxt, mtaSts, sitemapUrls, probeStatuses)
    }

    // ----------------------------- Wayback Archive Timeline -----------------------------

    data class WaybackSnapshot(
        val timestamp: String,
        val dateLabel: String,
        val statusCode: String,
        val mimeType: String,
        val originalUrl: String,
        val archiveUrl: String,
    )

    data class WaybackReport(
        val target: String,
        val snapshots: List<WaybackSnapshot>,
        val error: String? = null,
    )

    private fun formatWaybackTs(ts: String): String {
        if (ts.length < 8) return ts
        val y = ts.substring(0, 4)
        val m = ts.substring(4, 6)
        val d = ts.substring(6, 8)
        return "$y-$m-$d"
    }

    suspend fun lookupWayback(target: String, useTor: Boolean): WaybackReport = withContext(Dispatchers.IO) {
        val clean = OsintAnalyzers.refang(target.trim())
        val queryTarget = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) clean else extractHost(clean)
        if (queryTarget.isBlank()) return@withContext WaybackReport("", emptyList(), "Enter a domain or URL")
        try {
            val enc = URLEncoder.encode(queryTarget, "UTF-8")
            val resp = fetchHttp(
                "https://web.archive.org/cdx/search/cdx?url=$enc&output=json&fl=timestamp,original,statuscode,mimetype&collapse=timestamp:6&limit=35",
                useTor,
                timeoutMs = 14000,
                maxBodyBytes = 256 * 1024,
            )
            if (resp.code != 200) return@withContext WaybackReport(queryTarget, emptyList(), "Wayback HTTP ${resp.code}")
            val arr = JSONArray(resp.body)
            val list = buildList {
                for (i in 1 until arr.length()) {
                    val row = arr.optJSONArray(i) ?: continue
                    val ts = row.optString(0)
                    val orig = row.optString(1)
                    val code = row.optString(2)
                    val mime = row.optString(3)
                    if (ts.isNotBlank() && orig.isNotBlank()) {
                        add(
                            WaybackSnapshot(
                                timestamp = ts,
                                dateLabel = formatWaybackTs(ts),
                                statusCode = code,
                                mimeType = mime,
                                originalUrl = orig,
                                archiveUrl = "https://web.archive.org/web/$ts/$orig",
                            )
                        )
                    }
                }
            }
            WaybackReport(queryTarget, list)
        } catch (e: Exception) {
            WaybackReport(queryTarget, emptyList(), e.message ?: e.toString())
        }
    }

    // ----------------------------- URL Unshortener, Tracker Strip & Online URL Intel -----------------------------

    data class RedirectHop(val code: Int, val url: String, val location: String?)
    data class UrlTrace(
        val original: String,
        val hops: List<RedirectHop>,
        val finalUrl: String,
        val cleanedUrl: String,
        val removedParams: List<String>,
        val error: String? = null,
        val pageMeta: List<Pair<String, String>> = emptyList(),
    )

    data class UrlIntelReport(
        val target: String,
        val waybackAvailable: String?,
        val waybackTimestamp: String?,
        val urlScanHits: List<Triple<String, String, String>>, // domain/url, ip/asn, reportUrl
        val warnings: List<String> = emptyList(),
    )

    private val TRACKER_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid",
        "yclid", "mc_cid", "mc_eid", "igshid", "igsh", "si", "s", "ref", "ref_src",
        "ref_url", "spm", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id",
        "_hsenc", "_hsmi", "hsctatracking", "wickedid", "rb_clickid", "s_cid",
    )

    private val AGGRESSIVE_TRACKER_PARAMS = TRACKER_PARAMS + setOf(
        "source", "src", "campaign", "medium", "affiliate", "aff", "partner",
        "click_id", "clickid", "tracking", "track", "trkid", "feature", "pp",
        "share_id", "share", "context", "referrer", "via", "icid", "ncid",
        "srsltid", "ved", "ei", "usg", "uact", "oq", "gs_lcp",
    )

    fun stripTrackingParams(rawUrl: String, aggressive: Boolean = false): Pair<String, List<String>> {
        val refanged = OsintAnalyzers.refang(rawUrl.trim())
        val paramsSet = if (aggressive) AGGRESSIVE_TRACKER_PARAMS else TRACKER_PARAMS
        return try {
            val u = URL(refanged)
            val q = u.query ?: return refanged to emptyList()
            val kept = mutableListOf<String>()
            val removed = mutableListOf<String>()
            for (part in q.split('&')) {
                if (part.isEmpty()) continue
                val key = part.substringBefore('=').lowercase(Locale.US)
                if (key.startsWith("utm_") || key.startsWith("mtm_") || key.startsWith("pk_") || key in paramsSet) {
                    removed += key
                } else {
                    kept += part
                }
            }
            val base = buildString {
                append(u.protocol).append("://").append(u.authority)
                append(u.path ?: "")
                if (kept.isNotEmpty()) append('?').append(kept.joinToString("&"))
                if (!u.ref.isNullOrEmpty()) append('#').append(u.ref)
            }
            base to removed
        } catch (_: Exception) {
            refanged to emptyList()
        }
    }

    suspend fun traceUrl(
        input: String,
        useTor: Boolean,
        useGet: Boolean = false,
        maxHops: Int = 12,
        aggressiveStrip: Boolean = false,
    ): UrlTrace = withContext(Dispatchers.IO) {
        val trimmed = OsintAnalyzers.refang(input.trim())
        val start = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else if (trimmed.contains("://")) {
            return@withContext UrlTrace(trimmed, emptyList(), "", "", emptyList(), "Only http:// and https:// URLs are supported")
        } else {
            "https://$trimmed"
        }
        val hops = mutableListOf<RedirectHop>()
        var current = start
        var err: String? = null
        var pageMeta = emptyList<Pair<String, String>>()
        val limit = maxHops.coerceIn(1, 20)
        try {
            val startUrl = URL(current)
            checkRedirectTargetSafe(startUrl, useTor)
            for (step in 0 until limit) {
                val resp = fetchHttp(
                    current,
                    useTor,
                    method = if (useGet) "GET" else "HEAD",
                    timeoutMs = 8000,
                    maxBodyBytes = if (useGet) 48 * 1024 else 0,
                    followRedirects = false,
                )
                val code = resp.code
                val loc = resp.header("Location")
                hops += RedirectHop(code, current, loc)
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    val nextUrl = URL(URL(current), loc)
                    checkRedirectTargetSafe(nextUrl, useTor)
                    current = nextUrl.toString()
                } else {
                    if (useGet && resp.body.isNotEmpty()) {
                        pageMeta = extractHtmlMeta(resp.body)
                    }
                    break
                }
            }
        } catch (e: Exception) {
            err = "${e.javaClass.simpleName}: ${e.message}"
        }
        val (cleaned, removed) = if (runCatching { isHttpUrl(URL(current)) }.getOrDefault(false)) {
            stripTrackingParams(current, aggressiveStrip)
        } else {
            "" to emptyList()
        }
        UrlTrace(start, hops, current, cleaned, removed, err, pageMeta)
    }

    /** Passive archive & URLScan lookup for a URL (does NOT submit or contact the target host). */
    suspend fun lookupUrlIntel(
        input: String,
        useTor: Boolean,
        checkWayback: Boolean = true,
        checkUrlScan: Boolean = true,
    ): UrlIntelReport = withContext(Dispatchers.IO) {
        val clean = OsintAnalyzers.refang(input.trim())
        val targetUrl = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) clean else "https://$clean"
        val host = extractHost(targetUrl)
        val warnings = mutableListOf<String>()
        var wbUrl: String? = null
        var wbTs: String? = null
        var scans = emptyList<Triple<String, String, String>>()

        coroutineScope {
            val wbJob = if (checkWayback) {
                async {
                    runCatching {
                        val enc = URLEncoder.encode(targetUrl, "UTF-8")
                        val resp = fetchHttp("https://archive.org/wayback/available?url=$enc", useTor, timeoutMs = 10000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONObject("archived_snapshots")?.optJSONObject("closest") else null
                    }.onFailure { warnings += "Wayback: ${it.message}" }.getOrNull()
                }
            } else null

            val usJob = if (checkUrlScan && host.isNotBlank()) {
                async {
                    runCatching {
                        val enc = URLEncoder.encode("domain:$host", "UTF-8")
                        val resp = fetchHttp("https://urlscan.io/api/v1/search/?q=$enc&size=10", useTor, extraHeaders = mapOf("Accept" to "application/json"), timeoutMs = 10000, maxBodyBytes = 128 * 1024)
                        if (resp.code == 200) JSONObject(resp.body).optJSONArray("results") else { warnings += "URLScan HTTP ${resp.code}"; null }
                    }.onFailure { warnings += "URLScan: ${it.message}" }.getOrNull()
                }
            } else null

            wbJob?.await()?.let { closest ->
                if (closest.optBoolean("available", false)) {
                    wbUrl = closest.optString("url").takeIf { it.isNotBlank() }
                    wbTs = closest.optString("timestamp").takeIf { it.isNotBlank() }?.let(::formatWaybackTs)
                }
            }
            usJob?.await()?.let { arr ->
                scans = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val page = o.optJSONObject("page")
                        val task = o.optJSONObject("task")
                        val u = page?.optString("url")?.takeIf { it.isNotBlank() } ?: task?.optString("url") ?: continue
                        val meta = listOfNotNull(
                            page?.optString("ip")?.takeIf { it.isNotBlank() },
                            page?.optString("asn")?.takeIf { it.isNotBlank() },
                            page?.optString("server")?.takeIf { it.isNotBlank() },
                            task?.optString("time")?.take(10)?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        val reportUrl = o.optString("result").takeIf { it.isNotBlank() }?.replace("/api/v1/result/", "/result/") ?: ""
                        add(Triple(u, meta, reportUrl))
                    }
                }
            }
        }
        UrlIntelReport(targetUrl, wbUrl, wbTs, scans, warnings)
    }

    // ----------------------------- Username & Profile Metadata OSINT -----------------------------

    /** [found] = profile exists; [unknown] = the site did not give a usable answer (rate limit, block, error). */
    data class ProfileHit(
        val platform: String,
        val url: String,
        val found: Boolean,
        val status: String,
        val unknown: Boolean = false,
        val category: PlatformCategory = PlatformCategory.DEV,
        val displayName: String? = null,
        val details: List<Pair<String, String>> = emptyList(),
    )

    /** How a platform answers for an existing vs. missing user. */
    enum class Rule {
        /** 200 = exists, 404/410 = missing, anything else = unknown. */
        STATUS,
        /** 200 with a JSON array body: "[]" = missing, non-empty = exists. */
        JSON_ARRAY_NONEMPTY,
        /** 200 with body "null" = missing (Firebase). */
        NOT_NULL_BODY,
        /** Keybase lookup: "them":[null] = missing. */
        KEYBASE,
        /** Wikipedia MediaWiki API: users[0] contains "missing" = absent, "userid" = exists. */
        WIKIPEDIA,
        /** 200 with JSON object "{}" = missing, non-empty object = exists (Archive.org). */
        JSON_NONEMPTY_OBJECT,
        /** 200 with JSON containing "status":"success" or non-empty data (TryHackMe). */
        JSON_STATUS_OK,
        /** 200 with JSON containing "users":[...] non-empty (Duolingo). */
        JSON_USERS_NONEMPTY,
        /** Telegram t.me HTML preview page: real users/channels include tgme_page_extra or custom title. */
        TELEGRAM,
        /** Steam community HTML profile: missing profiles show "The specified profile could not be found". */
        STEAM,
        /** Twitch public page: avoids 200 soft-404 by verifying profile-specific metadata. */
        TWITCH,
        /** Public HTML social media profile: 404/soft-404 = absent, auth/login/challenge wall = unknown. */
        HTML_PROFILE,
    }

    data class Platform(
        val name: String,
        val apiUrl: String,
        val profileUrl: String,
        val rule: Rule,
        val category: PlatformCategory = PlatformCategory.DEV,
        val readBodyForMeta: Boolean = false,
    )

    /** Public JSON APIs and passive HTML social profile checks (login/challenge walls cleanly report Unknown). */
    val PLATFORMS = listOf(
        // Mainstream Social Media
        Platform("YouTube", "https://www.youtube.com/@%s", "https://www.youtube.com/@%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("X (Twitter)", "https://x.com/%s", "https://x.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Instagram", "https://www.instagram.com/%s/", "https://www.instagram.com/%s/", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("TikTok", "https://www.tiktok.com/@%s", "https://www.tiktok.com/@%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Facebook", "https://www.facebook.com/%s", "https://www.facebook.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("LinkedIn", "https://www.linkedin.com/in/%s", "https://www.linkedin.com/in/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Threads", "https://www.threads.net/@%s", "https://www.threads.net/@%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Snapchat", "https://www.snapchat.com/add/%s", "https://www.snapchat.com/add/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Telegram", "https://t.me/%s", "https://t.me/%s", Rule.TELEGRAM, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Twitch", "https://www.twitch.tv/%s", "https://www.twitch.tv/%s", Rule.TWITCH, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Kick", "https://kick.com/api/v2/channels/%s", "https://kick.com/%s", Rule.STATUS, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Pinterest", "https://www.pinterest.com/%s/", "https://www.pinterest.com/%s/", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Tumblr", "https://www.tumblr.com/%s", "https://www.tumblr.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Medium", "https://medium.com/@%s", "https://medium.com/@%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Substack", "https://substack.com/@%s", "https://substack.com/@%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Linktree", "https://linktr.ee/%s", "https://linktr.ee/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Patreon", "https://www.patreon.com/%s", "https://www.patreon.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("SoundCloud", "https://soundcloud.com/%s", "https://soundcloud.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Vimeo", "https://vimeo.com/%s", "https://vimeo.com/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        Platform("Rumble", "https://rumble.com/user/%s", "https://rumble.com/user/%s", Rule.HTML_PROFILE, PlatformCategory.MAINSTREAM_SOCIAL, true),
        // Fediverse & Forums
        Platform("Reddit", "https://www.reddit.com/user/%s/about.json", "https://www.reddit.com/user/%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Bluesky", "https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=%s", "https://bsky.app/profile/%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Mastodon.social", "https://mastodon.social/api/v1/accounts/lookup?acct=%s", "https://mastodon.social/@%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Fosstodon", "https://fosstodon.org/api/v1/accounts/lookup?acct=%s", "https://fosstodon.org/@%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Infosec.exchange", "https://infosec.exchange/api/v1/accounts/lookup?acct=%s", "https://infosec.exchange/@%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Hachyderm", "https://hachyderm.io/api/v1/accounts/lookup?acct=%s", "https://hachyderm.io/@%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Lemmy.world", "https://lemmy.world/api/v3/user?username=%s", "https://lemmy.world/u/%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        Platform("Keybase", "https://keybase.io/_/api/1.0/user/lookup.json?usernames=%s", "https://keybase.io/%s", Rule.KEYBASE, PlatformCategory.SOCIAL, true),
        Platform("Gravatar", "https://en.gravatar.com/%s.json", "https://gravatar.com/%s", Rule.STATUS, PlatformCategory.SOCIAL, true),
        // Code & Dev
        Platform("GitHub", "https://api.github.com/users/%s", "https://github.com/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("GitLab", "https://gitlab.com/api/v4/users?username=%s", "https://gitlab.com/%s", Rule.JSON_ARRAY_NONEMPTY, PlatformCategory.DEV, true),
        Platform("Codeberg", "https://codeberg.org/api/v1/users/%s", "https://codeberg.org/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("PyPI", "https://pypi.org/user/%s/", "https://pypi.org/user/%s/", Rule.STATUS, PlatformCategory.DEV, false),
        Platform("npm", "https://registry.npmjs.org/-/user/org.couchdb.user:%s", "https://www.npmjs.com/~%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("DockerHub", "https://hub.docker.com/v2/users/%s/", "https://hub.docker.com/u/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("Crates.io", "https://crates.io/api/v1/users/%s", "https://crates.io/users/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("RubyGems", "https://rubygems.org/api/v1/profiles/%s.json", "https://rubygems.org/profiles/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("Dev.to", "https://dev.to/api/users/by_username?url=%s", "https://dev.to/%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("HackerNews", "https://hacker-news.firebaseio.com/v0/user/%s.json", "https://news.ycombinator.com/user?id=%s", Rule.NOT_NULL_BODY, PlatformCategory.DEV, true),
        Platform("Lobsters", "https://lobste.rs/~%s.json", "https://lobste.rs/~%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("Launchpad", "https://api.launchpad.net/1.0/~%s", "https://launchpad.net/~%s", Rule.STATUS, PlatformCategory.DEV, true),
        Platform("HuggingFace", "https://huggingface.co/api/users/%s/overview", "https://huggingface.co/%s", Rule.STATUS, PlatformCategory.DEV, true),
        // Wiki, Sec & Gaming
        Platform("Steam", "https://steamcommunity.com/id/%s", "https://steamcommunity.com/id/%s", Rule.STEAM, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Wikipedia", "https://en.wikipedia.org/w/api.php?action=query&list=users&ususers=%s&usprop=editcount|registration|groups&format=json", "https://en.wikipedia.org/wiki/User:%s", Rule.WIKIPEDIA, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Archive.org", "https://archive.org/metadata/@%s", "https://archive.org/details/@%s", Rule.JSON_NONEMPTY_OBJECT, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("TryHackMe", "https://tryhackme.com/api/v2/public-profile?username=%s", "https://tryhackme.com/p/%s", Rule.JSON_STATUS_OK, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Chess.com", "https://api.chess.com/pub/player/%s", "https://www.chess.com/member/%s", Rule.STATUS, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Lichess", "https://lichess.org/api/user/%s", "https://lichess.org/@/%s", Rule.STATUS, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Scratch", "https://api.scratch.mit.edu/users/%s", "https://scratch.mit.edu/users/%s/", Rule.STATUS, PlatformCategory.KNOWLEDGE_SEC, true),
        Platform("Duolingo", "https://www.duolingo.com/2017-06-30/users?username=%s", "https://www.duolingo.com/profile/%s", Rule.JSON_USERS_NONEMPTY, PlatformCategory.KNOWLEDGE_SEC, true),
    )

    private val LOGIN_OR_GATE_MARKERS = listOf(
        "accounts/login",
        "login_required",
        "authwall",
        "checkpoint/challenge",
        "just a moment...",
        "cf-browser-verification",
        "challenge-platform",
        "verify you are human",
        "before you continue to youtube",
        "consent.youtube.com",
        "please log in to continue",
        "sign in to x",
        "log in to facebook",
        "login • instagram",
        "join linkedin",
    )

    private val SOFT_404_MARKERS = listOf(
        "this page isn't available",
        "this page isn&#039;t available",
        "couldn't find this account",
        "this account doesn't exist",
        "this account doesn&#39;t exist",
        "the specified profile could not be found",
        "page not found",
        "profile not found",
        "user not found",
        "404 - not found",
        "the page you were looking for doesn't exist",
        "we couldn't find that page",
        "sorry, this content isn't available",
    )

    /** Decides found / missing / unknown from an HTTP answer. Pure, for tests. */
    fun judge(rule: Rule, code: Int, body: String): Pair<Boolean?, String> {
        val b = body.trim()
        return when (rule) {
            Rule.STATUS -> when (code) {
                200 -> true to "HTTP 200"
                404, 410 -> false to "HTTP $code"
                else -> null to "HTTP $code"
            }
            Rule.JSON_ARRAY_NONEMPTY -> when {
                code != 200 -> null to "HTTP $code"
                b == "[]" -> false to "no match"
                b.startsWith("[") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.NOT_NULL_BODY -> when {
                code != 200 -> null to "HTTP $code"
                b == "null" || b.isEmpty() -> false to "null"
                else -> true to "HTTP 200"
            }
            Rule.KEYBASE -> when {
                code != 200 -> null to "HTTP $code"
                b.contains("\"them\":[null]") -> false to "no match"
                b.contains("\"them\":[{") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.WIKIPEDIA -> when {
                code != 200 -> null to "HTTP $code"
                b.contains("\"missing\"") || b.contains("\"invalid\"") -> false to "no user"
                b.contains("\"userid\"") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.JSON_NONEMPTY_OBJECT -> when {
                code != 200 -> null to "HTTP $code"
                b == "{}" || b.isEmpty() -> false to "empty"
                b.startsWith("{") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.JSON_STATUS_OK -> when {
                code == 404 -> false to "HTTP 404"
                code != 200 -> null to "HTTP $code"
                b.contains("\"error\"") || b.contains("\"data\":null") -> false to "no match"
                b.contains("\"status\":\"success\"") || b.contains("\"username\"") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.JSON_USERS_NONEMPTY -> when {
                code != 200 -> null to "HTTP $code"
                b.contains("\"users\":[]") -> false to "no match"
                b.contains("\"users\":[{") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.TELEGRAM -> when {
                code == 404 -> false to "HTTP 404"
                code != 200 -> null to "HTTP $code"
                b.contains("tgme_page_extra") -> true to "HTTP 200"
                b.contains("tgme_page_title") && !b.contains("Telegram: Contact @", ignoreCase = true) -> true to "HTTP 200"
                b.contains("tgme_page_icon") || b.contains("Telegram: Contact @", ignoreCase = true) -> false to "no public profile"
                else -> null to "unexpected body"
            }
            Rule.STEAM -> when {
                code == 404 -> false to "HTTP 404"
                code != 200 -> null to "HTTP $code"
                b.contains("The specified profile could not be found", ignoreCase = true) -> false to "no profile"
                b.contains("actual_persona_name") || b.contains("profile_header") -> true to "HTTP 200"
                else -> null to "unexpected body"
            }
            Rule.TWITCH -> when {
                code == 404 -> false to "HTTP 404"
                code in setOf(401, 403, 429) -> null to "auth/rate limit ($code)"
                code != 200 -> null to "HTTP $code"
                b.contains("isLiveBroadcast") || b.contains(" - Twitch\"") || b.contains(" - Twitch<") -> true to "HTTP 200"
                b.contains("time machine", ignoreCase = true) || b.contains("<title>Twitch</title>", ignoreCase = true) -> false to "no channel"
                else -> null to "gated / unverified"
            }
            Rule.HTML_PROFILE -> {
                val lower = b.lowercase(Locale.US)
                when {
                    code == 404 || code == 410 -> false to "HTTP $code"
                    code in setOf(401, 403, 429, 999) -> null to "auth/rate limit ($code)"
                    code != 200 -> null to "HTTP $code"
                    b.length < 128 -> null to "empty/gated"
                    LOGIN_OR_GATE_MARKERS.any { lower.contains(it) } -> null to "login/gate wall"
                    SOFT_404_MARKERS.any { lower.contains(it) } -> false to "not found"
                    lower.contains("og:title") || lower.contains("<title") -> true to "HTTP 200"
                    else -> null to "unverified HTML"
                }
            }
        }
    }

    private fun extractMetaTag(html: String, propertyOrName: String): String? {
        val esc = Regex.escape(propertyOrName)
        val p1 = Regex("""<meta\s+[^>]*(?:property|name)=["']$esc["'][^>]*content=["']([^"']{1,300})["']""", RegexOption.IGNORE_CASE)
        val p2 = Regex("""<meta\s+[^>]*content=["']([^"']{1,300})["'][^>]*(?:property|name)=["']$esc["']""", RegexOption.IGNORE_CASE)
        val raw = p1.find(html)?.groupValues?.getOrNull(1) ?: p2.find(html)?.groupValues?.getOrNull(1) ?: return null
        return OsintAnalyzers.htmlDecode(raw).replace(Regex("\\s+"), " ").trim().takeIf { it.isNotBlank() }
    }

    /** Extracts structured OSINT metadata (name, bio, location, links, stats, dates) from a found JSON or HTML profile. */
    fun extractProfileMeta(platformName: String, body: String): Pair<String?, List<Pair<String, String>>> {
        val b = body.trim()
        if (b.isEmpty()) return null to emptyList()
        val details = mutableListOf<Pair<String, String>>()
        var displayName: String? = null
        fun stripTags(s: String): String = OsintAnalyzers.htmlDecode(s.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim())
        fun addIf(label: String, v: String?) {
            val clean = v?.trim()?.take(180)
            if (!clean.isNullOrBlank() && clean != "null") details += label to clean
        }

        if (!b.startsWith("{") && !b.startsWith("[")) {
            runCatching {
                val ogTitle = extractMetaTag(b, "og:title")
                val ogDesc = extractMetaTag(b, "og:description") ?: extractMetaTag(b, "description")
                val htmlTitle = Regex("""<title[^>]*>([^<]{1,200})</title>""", RegexOption.IGNORE_CASE)
                    .find(b)?.groupValues?.getOrNull(1)?.let { stripTags(it) }?.takeIf { it.isNotBlank() }

                when (platformName) {
                    "Telegram" -> {
                        displayName = ogTitle?.removePrefix("Telegram: Contact @")?.takeIf { it.isNotBlank() }
                        val extra = Regex("""class=["']tgme_page_extra["'][^>]*>([^<]{1,120})<""", RegexOption.IGNORE_CASE)
                            .find(b)?.groupValues?.getOrNull(1)?.let { stripTags(it) }
                        addIf("Audience / Handle", extra)
                        addIf("Bio", ogDesc)
                    }
                    "Steam" -> {
                        val persona = Regex("""class=["']actual_persona_name["'][^>]*>([^<]{1,120})<""", RegexOption.IGNORE_CASE)
                            .find(b)?.groupValues?.getOrNull(1)?.let { stripTags(it) }
                        displayName = persona ?: ogTitle?.removePrefix("Steam Community :: ")
                        addIf("Summary", ogDesc)
                    }
                    else -> {
                        displayName = (ogTitle ?: htmlTitle)
                            ?.removeSuffix(" - YouTube")
                            ?.removeSuffix(" - Twitch")
                            ?.removeSuffix(" | Linktree")
                            ?.removeSuffix(" – Medium")
                            ?.removeSuffix(" - Medium")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() && !it.equals(platformName, ignoreCase = true) }
                        addIf("Bio / Meta", ogDesc)
                    }
                }
            }
            return displayName to details
        }

        runCatching {
            when (platformName) {
                "Kick" -> {
                    val j = JSONObject(b)
                    val user = j.optJSONObject("user")
                    displayName = user?.optString("username")?.takeIf { it.isNotBlank() } ?: j.optString("slug").takeIf { it.isNotBlank() }
                    addIf("Bio", user?.optString("bio"))
                    addIf("Followers", j.optInt("followers_count").toString())
                    if (j.optBoolean("verified", false)) addIf("Verified", "Yes")
                    val live = j.optJSONObject("livestream")
                    if (live != null) addIf("Live Now", live.optString("session_title").ifBlank { "Streaming" })
                }
                "GitHub" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    addIf("Bio", j.optString("bio"))
                    addIf("Company", j.optString("company"))
                    addIf("Location", j.optString("location"))
                    addIf("Blog", j.optString("blog"))
                    addIf("Email", j.optString("email"))
                    addIf("Twitter", j.optString("twitter_username").takeIf { it.isNotBlank() && it != "null" }?.let { "@$it" })
                    addIf("Stats", "${j.optInt("public_repos")} repos · ${j.optInt("followers")} followers")
                    addIf("Created", j.optString("created_at").take(10))
                }
                "GitLab" -> {
                    val j = JSONArray(b).optJSONObject(0) ?: return null to emptyList()
                    displayName = j.optString("name").takeIf { it.isNotBlank() }
                    addIf("State", j.optString("state"))
                    addIf("Web URL", j.optString("web_url"))
                }
                "Codeberg" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("full_name").takeIf { it.isNotBlank() }
                    addIf("Bio", j.optString("description"))
                    addIf("Location", j.optString("location"))
                    addIf("Website", j.optString("website"))
                    addIf("Created", j.optString("created").take(10))
                }
                "Bluesky" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("displayName").takeIf { it.isNotBlank() }
                    addIf("Handle", j.optString("handle"))
                    addIf("DID", j.optString("did"))
                    addIf("Bio", j.optString("description"))
                    addIf("Stats", "${j.optInt("followersCount")} followers · ${j.optInt("postsCount")} posts")
                }
                "Reddit" -> {
                    val d = JSONObject(b).optJSONObject("data") ?: return null to emptyList()
                    val sub = d.optJSONObject("subreddit")
                    displayName = sub?.optString("title")?.takeIf { it.isNotBlank() }
                    addIf("Bio", sub?.optString("public_description"))
                    addIf("Karma", "${d.optInt("link_karma")} post · ${d.optInt("comment_karma")} comment")
                    val created = d.optLong("created_utc", 0L)
                    if (created > 0) {
                        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                        addIf("Created", fmt.format(Date(created * 1000L)))
                    }
                }
                "HackerNews" -> {
                    val j = JSONObject(b)
                    addIf("Karma", j.optInt("karma").toString())
                    addIf("About", stripTags(j.optString("about")))
                    val created = j.optLong("created", 0L)
                    if (created > 0) {
                        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                        addIf("Created", fmt.format(Date(created * 1000L)))
                    }
                }
                "Dev.to" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("name").takeIf { it.isNotBlank() }
                    addIf("Bio", j.optString("summary"))
                    addIf("Location", j.optString("location"))
                    addIf("Website", j.optString("website_url"))
                    addIf("GitHub", j.optString("github_username"))
                    addIf("Twitter", j.optString("twitter_username"))
                    addIf("Joined", j.optString("joined_at"))
                }
                "Lobsters" -> {
                    val j = JSONObject(b)
                    addIf("About", j.optString("about"))
                    addIf("GitHub", j.optString("github_username"))
                    addIf("Karma", j.optInt("karma").toString())
                    addIf("Created", j.optString("created_at").take(10))
                }
                "Keybase" -> {
                    val them = JSONObject(b).optJSONArray("them")?.optJSONObject(0) ?: return null to emptyList()
                    val prof = them.optJSONObject("profile")
                    displayName = prof?.optString("full_name")?.takeIf { it.isNotBlank() }
                    addIf("Bio", prof?.optString("bio"))
                    addIf("Location", prof?.optString("location"))
                    val proofs = them.optJSONObject("proofs_summary")?.optJSONArray("all")
                    if (proofs != null && proofs.length() > 0) {
                        val links = (0 until minOf(proofs.length(), 8)).mapNotNull { i ->
                            val p = proofs.optJSONObject(i) ?: return@mapNotNull null
                            "${p.optString("proof_type")}:${p.optString("nametag")}"
                        }
                        if (links.isNotEmpty()) addIf("Verified Proofs", links.joinToString(", "))
                    }
                }
                "Wikipedia" -> {
                    val u = JSONObject(b).optJSONObject("query")?.optJSONArray("users")?.optJSONObject(0) ?: return null to emptyList()
                    addIf("Edits", u.optInt("editcount").toString())
                    addIf("Registered", u.optString("registration").take(10))
                }
                "Chess.com" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("name").takeIf { it.isNotBlank() }
                    addIf("Location", j.optString("location"))
                    addIf("Status", j.optString("status"))
                    addIf("Followers", j.optInt("followers").toString())
                }
                "Lichess" -> {
                    val j = JSONObject(b)
                    val p = j.optJSONObject("profile")
                    displayName = listOfNotNull(p?.optString("firstName")?.takeIf { it.isNotBlank() }, p?.optString("lastName")?.takeIf { it.isNotBlank() }).joinToString(" ").ifBlank { null }
                    addIf("Bio", p?.optString("bio"))
                    addIf("Location", p?.optString("location"))
                    addIf("Links", p?.optString("links"))
                }
                "Gravatar" -> {
                    val entry = JSONObject(b).optJSONArray("entry")?.optJSONObject(0) ?: return null to emptyList()
                    displayName = entry.optString("displayName").takeIf { it.isNotBlank() }
                    addIf("About", entry.optString("aboutMe"))
                    addIf("Location", entry.optString("currentLocation"))
                    val urls = entry.optJSONArray("urls")
                    if (urls != null && urls.length() > 0) {
                        val list = (0 until minOf(urls.length(), 5)).mapNotNull { urls.optJSONObject(it)?.optString("value") }
                        if (list.isNotEmpty()) addIf("Links", list.joinToString(", "))
                    }
                }
                "Crates.io" -> {
                    val u = JSONObject(b).optJSONObject("user") ?: return null to emptyList()
                    displayName = u.optString("name").takeIf { it.isNotBlank() }
                    addIf("GitHub", u.optString("url"))
                }
                "HuggingFace" -> {
                    val j = JSONObject(b)
                    displayName = j.optString("fullname").takeIf { it.isNotBlank() }
                    addIf("Details", j.optString("details"))
                    addIf("Models / Repos", "${j.optInt("numModels")} models · ${j.optInt("numDatasets")} datasets")
                }
                "Scratch" -> {
                    val j = JSONObject(b)
                    val prof = j.optJSONObject("profile")
                    addIf("Country", prof?.optString("country"))
                    addIf("Bio", prof?.optString("bio"))
                    addIf("Joined", j.optJSONObject("history")?.optString("joined")?.take(10))
                }
                else -> {
                    // Mastodon / Fediverse compatible JSON (including custom instances!)
                    val j = JSONObject(b)
                    if (j.has("acct") || j.has("display_name")) {
                        displayName = j.optString("display_name").takeIf { it.isNotBlank() }
                        addIf("Acct", j.optString("acct"))
                        addIf("Bio", stripTags(j.optString("note")))
                        if (j.has("followers_count")) {
                            addIf("Stats", "${j.optInt("followers_count")} followers · ${j.optInt("statuses_count")} posts")
                        }
                        addIf("Created", j.optString("created_at").take(10))
                        j.optJSONArray("fields")?.let { arr ->
                            for (i in 0 until minOf(arr.length(), 4)) {
                                val f = arr.optJSONObject(i) ?: continue
                                val k = f.optString("name")
                                val v = stripTags(f.optString("value"))
                                if (k.isNotBlank() && v.isNotBlank()) addIf(k, v)
                            }
                        }
                    }
                }
            }
        }
        return displayName to details
    }

    private val HANDLE_RE = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val HOST_RE = Regex("^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9-]{1,63})+$")

    suspend fun checkUsername(
        rawHandle: String,
        useTor: Boolean,
        selectedPlatformNames: Set<String>? = null,
        customFediverseHost: String? = null,
    ): List<ProfileHit> = withContext(Dispatchers.IO) {
        val handle = rawHandle.trim().removePrefix("@")
        if (handle.isBlank()) return@withContext emptyList()
        if (!HANDLE_RE.matches(handle)) {
            return@withContext listOf(ProfileHit("-", "", false, "Handles may only use letters, digits, . _ -", unknown = true))
        }
        val baseList = if (selectedPlatformNames.isNullOrEmpty()) {
            PLATFORMS
        } else {
            PLATFORMS.filter { it.name in selectedPlatformNames }
        }
        val customHost = customFediverseHost?.trim()?.lowercase(Locale.US)
            ?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')
        val activePlatforms = buildList {
            addAll(baseList)
            if (!customHost.isNullOrBlank() && HOST_RE.matches(customHost) && baseList.none { it.name.equals(customHost, true) }) {
                add(
                    Platform(
                        name = customHost,
                        apiUrl = "https://$customHost/api/v1/accounts/lookup?acct=%s",
                        profileUrl = "https://$customHost/@%s",
                        rule = Rule.STATUS,
                        category = PlatformCategory.SOCIAL,
                        readBodyForMeta = true,
                    )
                )
            }
        }
        val gate = Semaphore(5)
        coroutineScope {
            activePlatforms.map { pf ->
                async {
                    gate.withPermit {
                        val effectiveHandle = if (pf.name == "Bluesky" && !handle.contains('.')) "$handle.bsky.social" else handle
                        val enc = URLEncoder.encode(effectiveHandle, "UTF-8")
                        val profile = pf.profileUrl.format(enc)
                        try {
                            val isHtmlRule = pf.rule in setOf(Rule.TELEGRAM, Rule.STEAM, Rule.TWITCH, Rule.HTML_PROFILE)
                            val needBody = pf.rule != Rule.STATUS || pf.readBodyForMeta
                            val resp = fetchHttp(
                                urlStr = pf.apiUrl.format(enc),
                                useTor = useTor,
                                method = "GET",
                                extraHeaders = mapOf(
                                    "Accept" to if (isHtmlRule) "text/html,application/xhtml+xml;q=0.9,application/json;q=0.8" else "application/json, text/html;q=0.8",
                                ),
                                timeoutMs = 8000,
                                maxBodyBytes = when {
                                    !needBody -> 0
                                    isHtmlRule -> 64 * 1024
                                    else -> 32 * 1024
                                },
                                followRedirects = true,
                            )
                            val (found, status) = judge(pf.rule, resp.code, resp.body)
                            val (displayName, details) = if (found == true && pf.readBodyForMeta) {
                                extractProfileMeta(pf.name, resp.body)
                            } else {
                                null to emptyList()
                            }
                            ProfileHit(pf.name, profile, found == true, status, unknown = found == null, category = pf.category, displayName = displayName, details = details)
                        } catch (e: Exception) {
                            ProfileHit(pf.name, profile, false, e.javaClass.simpleName, unknown = true, category = pf.category)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    // ----------------------------- Deep Email Intelligence -----------------------------

    data class EmailIntel(
        val email: String,
        val validSyntax: Boolean,
        val domain: String,
        val mxRecords: List<String>,
        val spfRecords: List<String>,
        val dmarcRecords: List<String>,
        val gravatarFound: Boolean,
        val gravatarHash: String,
        val disposableHint: Boolean,
        val md5Hash: String = "",
        val providerHint: String? = null,
        val isRoleAccount: Boolean = false,
        val plusTag: String? = null,
        val dkimSelectorsFound: List<String> = emptyList(),
        val mtaSts: List<String> = emptyList(),
        val bimi: List<String> = emptyList(),
        val gravatarProfile: List<Pair<String, String>> = emptyList(),
        val pgpKeys: List<Pair<String, String>> = emptyList(),
        val githubMatches: List<String> = emptyList(),
        val emailRep: List<Pair<String, String>> = emptyList(),
        val warnings: List<String> = emptyList(),
    )

    private val DISPOSABLE_DOMAINS = setOf(
        "mailinator.com", "guerrillamail.com", "guerrillamail.net", "10minutemail.com", "tempmail.com",
        "yopmail.com", "sharklasers.com", "trashmail.com", "throwawaymail.com", "grr.la",
        "getnada.com", "dispostable.com", "maildrop.cc", "temp-mail.org", "mohmal.com",
        "mailnesia.com", "mintemail.com", "mytemp.email", "fakeinbox.com", "discard.email",
        "burnermail.io", "tempail.com", "emailondeck.com", "getairmail.com", "harakirimail.com",
        "inboxkitten.com", "mailcatch.com", "mailsac.com", "moakt.com", "nada.email",
        "spamgourmet.com", "tempinbox.com", "tempr.email", "tmpmail.org", "tmpmail.net",
        "cock.li", "anonaddy.me", "simplelogin.co", "duck.com", "relay.firefox.com",
    )

    private val ROLE_LOCALS = setOf(
        "admin", "administrator", "root", "postmaster", "hostmaster", "webmaster",
        "abuse", "security", "noc", "info", "support", "help", "sales", "billing",
        "contact", "noreply", "no-reply", "privacy", "legal", "press", "hr", "jobs",
    )

    private fun detectMailProvider(domain: String, mxRecords: List<String>): String? {
        val mx = mxRecords.joinToString(" ").lowercase(Locale.US)
        return when {
            domain == "gmail.com" || mx.contains("google.com") || mx.contains("googlemail.com") -> "Google / Google Workspace"
            domain in setOf("outlook.com", "hotmail.com", "live.com") || mx.contains("outlook.com") -> "Microsoft 365 / Outlook"
            domain in setOf("proton.me", "protonmail.com", "pm.me") || mx.contains("protonmail.ch") -> "Proton Mail"
            domain in setOf("tuta.com", "tutanota.com", "tuta.io") || mx.contains("tutanota.de") -> "Tuta Mail"
            domain == "fastmail.com" || mx.contains("messagingengine.com") -> "Fastmail"
            domain in setOf("icloud.com", "me.com") || mx.contains("icloud.com") -> "Apple iCloud Mail"
            mx.contains("pphosted.com") -> "Proofpoint Gateway"
            mx.contains("mimecast.com") -> "Mimecast Gateway"
            mx.contains("zoho.") -> "Zoho Mail"
            mx.contains("cloudflare.net") -> "Cloudflare Email Routing"
            mx.contains("amazonaws.com") -> "Amazon WorkMail / SES"
            mx.contains("yahoodns.net") -> "Yahoo Mail"
            mx.contains("yandex.") -> "Yandex Mail"
            mx.contains("migadu.com") -> "Migadu"
            mx.contains("mailbox.org") -> "mailbox.org"
            else -> null
        }
    }

    suspend fun inspectEmail(
        raw: String,
        useTor: Boolean,
        sources: Set<EmailSource> = EmailSource.fromIds(EmailSource.DEFAULT_IDS),
        dnsProvider: DohProvider = DohProvider.QUAD9,
    ): EmailIntel = withContext(Dispatchers.IO) {
        val email = OsintAnalyzers.refang(raw.trim()).lowercase(Locale.US)
        val valid = Regex("""^[a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,}$""").matches(email)
        val local = email.substringBefore('@', "")
        val domain = email.substringAfter('@', "")
        val sha256Hash = shaHex(email.toByteArray(Charsets.UTF_8), "SHA-256")
        val md5Hash = shaHex(email.toByteArray(Charsets.UTF_8), "MD5")
        val plusTag = if ('+' in local) local.substringAfter('+') else null
        val baseLocal = local.substringBefore('+')
        val isRole = baseLocal in ROLE_LOCALS
        if (!valid || domain.isBlank()) {
            return@withContext EmailIntel(email, false, domain, emptyList(), emptyList(), emptyList(), false, sha256Hash, false, md5Hash)
        }
        val warnings = mutableListOf<String>()
        coroutineScope {
            val doDns = EmailSource.DNS_AUTH in sources
            val mxJob = if (doDns) async { queryDohSingle(domain, "MX", useTor, dnsProvider).map { it.data } } else null
            val txtJob = if (doDns) async { queryDohSingle(domain, "TXT", useTor, dnsProvider).map { it.data } } else null
            val dmarcJob = if (doDns) async { queryDohSingle("_dmarc.$domain", "TXT", useTor, dnsProvider).map { it.data } } else null
            val mtaStsJob = if (doDns) async { queryDohSingle("_mta-sts.$domain", "TXT", useTor, dnsProvider).map { it.data } } else null
            val bimiJob = if (doDns) async { queryDohSingle("default._bimi.$domain", "TXT", useTor, dnsProvider).map { it.data } } else null
            val dkimJob = if (doDns) {
                async {
                    val gate = Semaphore(4)
                    DnsProfile.COMMON_DKIM_SELECTORS.map { sel ->
                        async { gate.withPermit { if (queryDohSingle("$sel._domainkey.$domain", "TXT", useTor, dnsProvider).isNotEmpty()) sel else null } }
                    }.awaitAll().filterNotNull()
                }
            } else null

            val gravJob = if (EmailSource.GRAVATAR in sources) {
                async {
                    val avatarOk = runCatching {
                        fetchHttp("https://gravatar.com/avatar/$sha256Hash?d=404", useTor, method = "HEAD", timeoutMs = 6000, maxBodyBytes = 0).code == 200
                    }.getOrDefault(false)
                    val profile = runCatching {
                        val resp = fetchHttp("https://en.gravatar.com/$md5Hash.json", useTor, timeoutMs = 7000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) {
                            val (dn, det) = extractProfileMeta("Gravatar", resp.body)
                            (if (dn != null) listOf("Display Name" to dn) else emptyList()) + det
                        } else emptyList()
                    }.getOrDefault(emptyList())
                    avatarOk to profile
                }
            } else null

            val openPgpJob = if (EmailSource.OPENPGP in sources) {
                async<List<Pair<String, String>>> {
                    runCatching {
                        val enc = URLEncoder.encode(email, "UTF-8")
                        val resp = fetchHttp("https://keys.openpgp.org/vks/v1/by-email/$enc", useTor, timeoutMs = 8000, maxBodyBytes = 8 * 1024)
                        when (resp.code) {
                            200 -> listOf("keys.openpgp.org" to "Public PGP key published (${resp.body.length} bytes ASCII-armored)")
                            404 -> emptyList()
                            else -> { warnings += "OpenPGP HTTP ${resp.code}"; emptyList() }
                        }
                    }.onFailure { warnings += "OpenPGP: ${it.message}" }.getOrDefault(emptyList())
                }
            } else null

            val ubuntuPgpJob = if (EmailSource.UBUNTU_PGP in sources) {
                async<List<Pair<String, String>>> {
                    runCatching {
                        val enc = URLEncoder.encode(email, "UTF-8")
                        val resp = fetchHttp("https://keyserver.ubuntu.com/pks/lookup?op=index&options=mr&search=$enc", useTor, timeoutMs = 9000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) {
                            val out = mutableListOf<Pair<String, String>>()
                            for (line in resp.body.lines()) {
                                if (line.startsWith("pub:")) {
                                    val p = line.split(':')
                                    val keyId = p.getOrNull(1).orEmpty()
                                    val created = p.getOrNull(4)?.toLongOrNull()?.let { ts ->
                                        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ts * 1000L))
                                    } ?: ""
                                    if (keyId.isNotBlank()) out += "PGP Key (Ubuntu)" to "$keyId${if (created.isNotBlank()) " (created $created)" else ""}"
                                } else if (line.startsWith("uid:")) {
                                    val uid = runCatching { URLDecoder.decode(line.split(':').getOrNull(1).orEmpty(), "UTF-8") }.getOrDefault("")
                                    if (uid.isNotBlank()) out += "PGP UID" to uid
                                }
                            }
                            out.take(12)
                        } else emptyList()
                    }.onFailure { warnings += "Ubuntu Keyserver: ${it.message}" }.getOrDefault(emptyList())
                }
            } else null

            val githubJob = if (EmailSource.GITHUB in sources) {
                async<List<String>> {
                    runCatching {
                        val enc = URLEncoder.encode("$email in:email", "UTF-8")
                        val resp = fetchHttp("https://api.github.com/search/users?q=$enc", useTor, extraHeaders = mapOf("Accept" to "application/vnd.github+json"), timeoutMs = 8000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) {
                            val items = JSONObject(resp.body).optJSONArray("items") ?: JSONArray()
                            (0 until minOf(items.length(), 5)).mapNotNull { i ->
                                val o = items.optJSONObject(i) ?: return@mapNotNull null
                                val login = o.optString("login")
                                val htmlUrl = o.optString("html_url")
                                if (login.isNotBlank()) "$login ($htmlUrl)" else null
                            }
                        } else {
                            if (resp.code == 403 || resp.code == 429) warnings += "GitHub Search rate-limited (HTTP ${resp.code})"
                            emptyList()
                        }
                    }.getOrDefault(emptyList())
                }
            } else null

            val emailRepJob = if (EmailSource.EMAILREP in sources) {
                async<List<Pair<String, String>>> {
                    runCatching {
                        val enc = URLEncoder.encode(email, "UTF-8")
                        val resp = fetchHttp("https://emailrep.io/$enc", useTor, extraHeaders = mapOf("Accept" to "application/json"), timeoutMs = 9000, maxBodyBytes = 32 * 1024)
                        if (resp.code == 200) {
                            val j = JSONObject(resp.body)
                            val out = mutableListOf<Pair<String, String>>()
                            j.optString("reputation").takeIf { it.isNotBlank() }?.let { out += "Reputation" to it }
                            out += "Suspicious" to j.optBoolean("suspicious", false).toString()
                            out += "References" to j.optInt("references", 0).toString()
                            j.optJSONObject("details")?.let { d ->
                                out += "Data Breach Flag" to d.optBoolean("data_breach", false).toString()
                                out += "Credentials Leaked" to d.optBoolean("credentials_leaked", false).toString()
                                out += "Domain Exists / Free" to "${d.optBoolean("domain_exists")} / ${d.optBoolean("free_provider")}"
                                d.optJSONArray("profiles")?.let { arr ->
                                    val profs = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                                    if (profs.isNotEmpty()) out += "Known Profiles" to profs.joinToString(", ")
                                }
                            }
                            out
                        } else {
                            warnings += "EmailRep HTTP ${resp.code} (public tier rate limit)"
                            emptyList()
                        }
                    }.onFailure { warnings += "EmailRep: ${it.message}" }.getOrDefault(emptyList())
                }
            } else null

            val mx = mxJob?.await().orEmpty()
            val spf = txtJob?.await().orEmpty().filter { it.contains("v=spf1", ignoreCase = true) }
            val dmarc = dmarcJob?.await().orEmpty()
            val (gravOk, gravProfile) = gravJob?.await() ?: (false to emptyList())
            val pgp = openPgpJob?.await().orEmpty() + ubuntuPgpJob?.await().orEmpty()

            EmailIntel(
                email = email,
                validSyntax = true,
                domain = domain,
                mxRecords = mx,
                spfRecords = spf,
                dmarcRecords = dmarc,
                gravatarFound = gravOk || gravProfile.isNotEmpty(),
                gravatarHash = sha256Hash,
                disposableHint = domain in DISPOSABLE_DOMAINS,
                md5Hash = md5Hash,
                providerHint = detectMailProvider(domain, mx),
                isRoleAccount = isRole,
                plusTag = plusTag,
                dkimSelectorsFound = dkimJob?.await().orEmpty(),
                mtaSts = mtaStsJob?.await().orEmpty(),
                bimi = bimiJob?.await().orEmpty(),
                gravatarProfile = gravProfile,
                pgpKeys = pgp,
                githubMatches = githubJob?.await().orEmpty(),
                emailRep = emailRepJob?.await().orEmpty(),
                warnings = warnings,
            )
        }
    }

    // ----------------------------- Offline IOC, Phone, JWT, Crypto, CIDR & Online IOC Enrichment -----------------------------

    private val CALLING_CODES = listOf(
        "1" to "US / Canada / NANP",
        "7" to "Russia / Kazakhstan",
        "20" to "Egypt",
        "27" to "South Africa",
        "31" to "Netherlands",
        "32" to "Belgium",
        "33" to "France",
        "34" to "Spain",
        "39" to "Italy",
        "41" to "Switzerland",
        "44" to "United Kingdom",
        "45" to "Denmark",
        "46" to "Sweden",
        "47" to "Norway",
        "48" to "Poland",
        "49" to "Germany",
        "52" to "Mexico",
        "55" to "Brazil",
        "61" to "Australia",
        "65" to "Singapore",
        "81" to "Japan",
        "82" to "South Korea",
        "86" to "China",
        "90" to "Turkey",
        "91" to "India",
        "351" to "Portugal",
        "353" to "Ireland",
        "358" to "Finland",
        "380" to "Ukraine",
        "420" to "Czechia",
        "852" to "Hong Kong",
        "886" to "Taiwan",
        "971" to "UAE",
        "972" to "Israel",
    ).sortedByDescending { it.first.length }

    fun classifyIoc(raw: String): List<Pair<String, String>> {
        val s = OsintAnalyzers.refang(raw.trim())
        if (s.isBlank()) return emptyList()
        val out = mutableListOf<Pair<String, String>>()

        // CIDR check
        OsintAnalyzers.analyzeCidr(s)?.let { cidr ->
            out += cidr
            return out
        }

        // UUID check (extracts v1 timestamp + node MAC + OUI vendor, or v7 timestamp!)
        OsintAnalyzers.analyzeUuid(s)?.let { uuid ->
            out += uuid
            return out
        }

        // JWT check
        if (s.count { it == '.' } == 2 && s.startsWith("eyJ")) {
            out += "Type" to "JSON Web Token (JWT)"
            val parts = s.split('.')
            try {
                val hdr = String(Base64.decode(parts[0], Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
                val pay = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
                out += "JWT Header" to hdr
                out += "JWT Payload" to pay
                val jh = JSONObject(hdr)
                val alg = jh.optString("alg")
                if (alg.equals("none", ignoreCase = true)) {
                    out += "Security Warning" to "alg=none (unsigned JWT!)"
                }
                val jo = JSONObject(pay)
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                jo.optString("iss").takeIf { it.isNotBlank() }?.let { out += "Issuer (iss)" to it }
                jo.optString("sub").takeIf { it.isNotBlank() }?.let { out += "Subject (sub)" to it }
                jo.optString("aud").takeIf { it.isNotBlank() }?.let { out += "Audience (aud)" to it }
                if (jo.has("iat")) out += "Issued (iat)" to fmt.format(Date(jo.optLong("iat") * 1000L))
                if (jo.has("nbf")) out += "Not Before (nbf)" to fmt.format(Date(jo.optLong("nbf") * 1000L))
                if (jo.has("exp")) {
                    val exp = jo.optLong("exp") * 1000L
                    val expired = exp < System.currentTimeMillis()
                    out += "JWT Expiry" to "${fmt.format(Date(exp))} (${if (expired) "EXPIRED" else "active"})"
                }
                out += "Signature Length" to "${parts[2].length} base64url chars"
            } catch (e: Exception) {
                out += "JWT Decode Error" to (e.message ?: "invalid base64url")
            }
            return out
        }

        // CVE & ASN & AWS Keys & Crypto
        if (Regex("""(?i)^CVE-(?:1999|20\d{2})-\d{4,7}$""").matches(s)) {
            out += "Type" to "CVE Vulnerability Identifier"
            out += "Normalized" to s.uppercase(Locale.US)
            out += "Year" to s.substring(4, 8)
        }
        parseAsn(s)?.let { num ->
            out += "Type" to "Autonomous System Number (ASN)"
            out += "ASN" to "AS$num"
            out += "Range" to when {
                num in 64512L..65534L || num in 4200000000L..4294967294L -> "Private Use (RFC 6996)"
                num == 23456L -> "AS_TRANS (RFC 6793)"
                else -> "Public / Routable"
            }
        }
        if (Regex("""^(?:AKIA|ASIA|AGPA|AIDA|AROA|AIPA|ANPA|ANVA)[A-Z0-9]{16}$""").matches(s)) {
            out += "Type" to "AWS IAM Key Identifier (${s.take(4)})"
            out += "Key Class" to when (s.take(4)) {
                "AKIA" -> "Long-term Access Key ID"
                "ASIA" -> "Temporary STS Session Key ID"
                "AIDA" -> "IAM User Unique ID"
                "AROA" -> "IAM Role Unique ID"
                else -> "AWS Unique ID"
            }
        }
        if (Regex("""^bc1[ac-hj-np-z02-9]{25,62}$""").matches(s)) {
            out += "Type" to "Bitcoin Address (Bech32 / SegWit)"
        } else if (Regex("""^[13][a-km-zA-HJ-NP-Z1-9]{25,34}$""").matches(s)) {
            out += "Type" to if (s.startsWith("1")) "Bitcoin Address (P2PKH Legacy)" else "Bitcoin Address (P2SH)"
        } else if (Regex("""^0x[0-9a-fA-F]{40}$""").matches(s)) {
            out += "Type" to "Ethereum / EVM Address (20-byte)"
        } else if (Regex("""^4[0-9AB][1-9A-HJ-NP-Za-km-z]{93}$""").matches(s)) {
            out += "Type" to "Monero (XMR) Standard Address"
        }

        // Hash classifiers
        val hex = Regex("^[0-9a-fA-F]+$")
        if (hex.matches(s)) {
            when (s.length) {
                32 -> out += "Type" to "MD5 / NTLM / MD4 (128-bit hex)"
                40 -> out += "Type" to "SHA-1 / RIPEMD-160 (160-bit hex)"
                56 -> out += "Type" to "SHA-224 (224-bit hex)"
                64 -> out += "Type" to "SHA-256 / BLAKE2s (256-bit hex)"
                96 -> out += "Type" to "SHA-384 (384-bit hex)"
                128 -> out += "Type" to "SHA-512 / Whirlpool (512-bit hex)"
            }
        }
        if (s.startsWith("\$2a\$") || s.startsWith("\$2b\$") || s.startsWith("\$2y\$")) {
            out += "Type" to "bcrypt password hash"
        } else if (s.startsWith("\$argon2")) {
            out += "Type" to "Argon2 password hash"
        }
        if (Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(s)) {
            val oui = s.replace("-", ":").uppercase(Locale.US).take(8)
            val firstByte = oui.take(2).toIntOrNull(16) ?: 0
            out += "Type" to "MAC Address"
            out += "OUI Prefix" to oui
            OsintAnalyzers.lookupOuiVendor(s)?.let { out += "Offline Vendor" to it }
            out += "Addressing" to if ((firstByte and 0x02) != 0) "Locally administered / randomized" else "Globally unique (IEEE OUI)"
            out += "Cast" to if ((firstByte and 0x01) != 0) "Multicast" else "Unicast"
        }
        if (isIpAddress(s)) {
            val isV6 = s.contains(':')
            out += "Type" to if (isV6) "IPv6 Address" else "IPv4 Address"
            val scope = when {
                s.startsWith("10.") || s.startsWith("192.168.") || s.startsWith("127.") ||
                    Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(s) -> "Private / Loopback (RFC1918)"
                Regex("^100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.").containsMatchIn(s) -> "CGNAT (RFC6598)"
                s.startsWith("fe80:", true) -> "IPv6 Link-Local"
                s.startsWith("fc", true) || s.startsWith("fd", true) -> "IPv6 Unique Local (ULA)"
                else -> "Public / Routable"
            }
            out += "Scope" to scope
            toReverseDnsName(s)?.let { out += "Reverse PTR Zone" to it }
            if (isV6) {
                expandIpv6(s)?.let { out += "Expanded IPv6" to it }
                OsintAnalyzers.extractEui64Mac(s)?.let { mac ->
                    out += "Embedded EUI-64 MAC" to mac
                    OsintAnalyzers.lookupOuiVendor(mac)?.let { out += "EUI-64 Vendor" to it }
                }
            }
        }
        if (Regex("""^\+?\d[\d\s\-()]{6,18}\d$""").matches(s)) {
            val digits = s.filter { it.isDigit() }
            out += "Type" to "Phone Number (E.164 candidate)"
            out += "Normalized" to "+$digits"
            val cc = CALLING_CODES.firstOrNull { digits.startsWith(it.first) }
            if (cc != null) out += "Region" to "+${cc.first} (${cc.second})"
            out += "Length" to "${digits.length} digits"
        }
        if (Regex("""^\d{10}$|^\d{13}$""").matches(s)) {
            val ms = if (s.length == 10) s.toLong() * 1000L else s.toLong()
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            out += "Unix Timestamp" to fmt.format(Date(ms))
        }
        if (out.isEmpty()) {
            out += "Length" to "${s.length} chars / ${s.toByteArray(Charsets.UTF_8).size} bytes"
        }
        val rawBytes = s.toByteArray(Charsets.UTF_8)
        out += "MD5" to shaHex(rawBytes, "MD5")
        out += "SHA-1" to shaHex(rawBytes, "SHA-1")
        out += "SHA-256" to shaHex(rawBytes, "SHA-256")
        return out
    }

    data class OnlineIocReport(
        val target: String,
        val kind: String,
        val fields: List<Pair<String, String>>,
        val warnings: List<String> = emptyList(),
        val error: String? = null,
    )

    /** Opt-in online IOC enrichment for CVEs, IPv4, ASNs, BTC addresses, and MAC addresses. */
    suspend fun lookupOnlineIoc(
        raw: String,
        useTor: Boolean,
        sources: Set<IocOnlineSource> = IocOnlineSource.fromIds(IocOnlineSource.DEFAULT_IDS),
    ): OnlineIocReport = withContext(Dispatchers.IO) {
        val s = OsintAnalyzers.refang(raw.trim())
        if (s.isBlank()) return@withContext OnlineIocReport("", "None", emptyList(), error = "Enter a CVE, IP, ASN, BTC address, or MAC")
        val fields = mutableListOf<Pair<String, String>>()
        val warnings = mutableListOf<String>()

        // 1. CVE lookup (CIRCL CVE + OSV.dev)
        if (Regex("""(?i)^CVE-(?:1999|20\d{2})-\d{4,7}$""").matches(s)) {
            val cve = s.uppercase(Locale.US)
            coroutineScope {
                val circlJob = if (IocOnlineSource.CVE_CIRCL in sources) {
                    async {
                        runCatching {
                            val resp = fetchHttp("https://cve.circl.lu/api/cve/$cve", useTor, timeoutMs = 10000, maxBodyBytes = 128 * 1024)
                            if (resp.code == 200 && resp.body.trim().startsWith("{")) JSONObject(resp.body) else null
                        }.onFailure { warnings += "CIRCL: ${it.message}" }.getOrNull()
                    }
                } else null
                val osvJob = if (IocOnlineSource.OSV_DEV in sources) {
                    async {
                        runCatching {
                            val resp = fetchHttp("https://api.osv.dev/v1/vulns/$cve", useTor, timeoutMs = 10000, maxBodyBytes = 128 * 1024)
                            if (resp.code == 200 && resp.body.trim().startsWith("{")) JSONObject(resp.body) else null
                        }.onFailure { warnings += "OSV: ${it.message}" }.getOrNull()
                    }
                } else null

                circlJob?.await()?.let { j ->
                    val cna = j.optJSONObject("containers")?.optJSONObject("cna")
                    val summary = j.optString("summary").ifBlank {
                        cna?.optJSONArray("descriptions")?.optJSONObject(0)?.optString("value").orEmpty()
                    }
                    if (summary.isNotBlank()) fields += "CIRCL Summary" to summary.take(400)
                    val cvss = j.optDouble("cvss", Double.NaN)
                    if (!cvss.isNaN()) fields += "CVSS Score" to cvss.toString()
                    j.optString("Published").takeIf { it.isNotBlank() }?.let { fields += "Published" to it }
                    cna?.optString("title")?.takeIf { it.isNotBlank() }?.let { fields += "Title" to it }
                }
                osvJob?.await()?.let { j ->
                    j.optString("summary").takeIf { it.isNotBlank() }?.let { fields += "OSV Summary" to it }
                    j.optString("details").takeIf { it.isNotBlank() }?.let { fields += "OSV Details" to it.take(360) }
                    j.optString("published").takeIf { it.isNotBlank() }?.let { fields += "OSV Published" to it }
                    val affected = j.optJSONArray("affected")
                    if (affected != null && affected.length() > 0) {
                        val pkgs = (0 until minOf(affected.length(), 6)).mapNotNull { i ->
                            val pkg = affected.optJSONObject(i)?.optJSONObject("package") ?: return@mapNotNull null
                            "${pkg.optString("ecosystem")}:${pkg.optString("name")}"
                        }.distinct()
                        if (pkgs.isNotEmpty()) fields += "Affected Packages" to pkgs.joinToString(", ")
                    }
                }
            }
            return@withContext OnlineIocReport(cve, "CVE Advisory", fields, warnings, if (fields.isEmpty()) "No CVE record returned from selected sources" else null)
        }

        // 2. IPv4 or ASN lookup (InternetDB + RIPEstat)
        if (isIpAddress(s) || parseAsn(s) != null) {
            val ipSources = buildSet {
                if (IocOnlineSource.INTERNETDB in sources) add(IpIntelSource.INTERNETDB)
                if (IocOnlineSource.RIPESTAT in sources) {
                    add(IpIntelSource.RIPESTAT_NET)
                    add(IpIntelSource.RIPESTAT_GEO)
                    add(IpIntelSource.RIPESTAT_ABUSE)
                }
            }
            val r = lookupIpIntel(s, useTor, ipSources)
            val out = mutableListOf<Pair<String, String>>()
            out += r.fields
            if (r.ports.isNotEmpty()) out += "Open Ports (InternetDB)" to r.ports.joinToString(", ")
            if (r.vulns.isNotEmpty()) out += "Known CVEs" to r.vulns.joinToString(", ")
            if (r.tags.isNotEmpty()) out += "Tags" to r.tags.joinToString(", ")
            if (r.hostnames.isNotEmpty()) out += "Hostnames" to r.hostnames.joinToString(", ")
            return@withContext OnlineIocReport(s, if (parseAsn(s) != null) "ASN Intel" else "IP Intel", out, r.warnings, r.error)
        }

        // 3. Bitcoin address (Mempool.space)
        if (Regex("""^(?:bc1[ac-hj-np-z02-9]{25,62}|[13][a-km-zA-HJ-NP-Z1-9]{25,34})$""").matches(s)) {
            if (IocOnlineSource.MEMPOOL !in sources) {
                return@withContext OnlineIocReport(s, "Bitcoin", emptyList(), error = "Enable Mempool.space in Identity options")
            }
            return@withContext runCatching {
                val resp = fetchHttp("https://mempool.space/api/address/$s", useTor, timeoutMs = 10000, maxBodyBytes = 32 * 1024)
                if (resp.code != 200) throw IllegalStateException("Mempool HTTP ${resp.code}")
                val j = JSONObject(resp.body)
                val chain = j.optJSONObject("chain_stats")
                val mem = j.optJSONObject("mempool_stats")
                val out = mutableListOf<Pair<String, String>>()
                if (chain != null) {
                    val funded = chain.optLong("funded_txo_sum", 0L)
                    val spent = chain.optLong("spent_txo_sum", 0L)
                    val bal = funded - spent
                    out += "Confirmed Tx Count" to chain.optLong("tx_count", 0L).toString()
                    out += "Total Received" to "%.8f BTC (%d sats)".format(Locale.US, funded / 1e8, funded)
                    out += "Total Sent" to "%.8f BTC (%d sats)".format(Locale.US, spent / 1e8, spent)
                    out += "Confirmed Balance" to "%.8f BTC (%d sats)".format(Locale.US, bal / 1e8, bal)
                }
                if (mem != null && mem.optLong("tx_count", 0L) > 0) {
                    out += "Unconfirmed Mempool Tx" to mem.optLong("tx_count", 0L).toString()
                }
                OnlineIocReport(s, "Bitcoin (Mempool.space)", out)
            }.getOrElse { OnlineIocReport(s, "Bitcoin", emptyList(), error = it.message) }
        }

        // 4. MAC OUI online fallback (MACVendors)
        if (Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(s)) {
            if (IocOnlineSource.MACVENDORS !in sources) {
                return@withContext OnlineIocReport(s, "MAC OUI", emptyList(), error = "Enable MACVendors in Identity options (or check Offline IOC)")
            }
            val oui = s.replace("-", ":").uppercase(Locale.US).take(8)
            return@withContext runCatching {
                val resp = fetchHttp("https://api.macvendors.com/${URLEncoder.encode(oui, "UTF-8")}", useTor, timeoutMs = 8000, maxBodyBytes = 4 * 1024)
                if (resp.code == 200) {
                    OnlineIocReport(s, "MAC OUI (MACVendors)", listOf("OUI Prefix" to oui, "Vendor" to resp.body.trim()))
                } else {
                    OnlineIocReport(s, "MAC OUI", emptyList(), error = "MACVendors HTTP ${resp.code}")
                }
            }.getOrElse { OnlineIocReport(s, "MAC OUI", emptyList(), error = it.message) }
        }

        OnlineIocReport(s, "Unsupported", emptyList(), error = "Online IOC enrichment supports CVE-IDs, IPv4/IPv6, ASNs, BTC addresses, and MAC addresses")
    }

    fun shaHex(bytes: ByteArray, algo: String): String =
        MessageDigest.getInstance(algo).digest(bytes).joinToString("") { "%02x".format(it) }

    fun b64Encode(s: String): String = Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    fun b64Decode(s: String): String = try {
        String(Base64.decode(s.trim(), Base64.DEFAULT), Charsets.UTF_8)
    } catch (_: Exception) {
        try {
            String(Base64.decode(s.trim(), Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
        } catch (e: Exception) {
            "Decode error: ${e.message}"
        }
    }

    fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")
    fun urlDecode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: Exception) {
        "Decode error: ${e.message}"
    }

    // ----------------------------- Multi-Engine OSINT Dorks & External Pivots -----------------------------

    data class DorkLink(
        val label: String,
        val description: String,
        val url: String,
        val category: DorkCategory = DorkCategory.INFRA_INTEL,
        val queryPreview: String? = null,
    )

    fun buildDorks(rawTarget: String): List<DorkLink> =
        buildDorks(rawTarget, SearchEngine.DUCKDUCKGO, DorkCategory.values().toSet())

    fun buildDorks(
        rawTarget: String,
        engine: SearchEngine,
        categories: Set<DorkCategory> = DorkCategory.values().toSet(),
    ): List<DorkLink> {
        val t = OsintAnalyzers.refang(rawTarget.trim())
        if (t.isBlank()) return emptyList()
        val host = extractHost(t)
        val encT = URLEncoder.encode(t, "UTF-8")
        val encH = URLEncoder.encode(host, "UTF-8")
        val isIp = isIpAddress(host)
        val asn = parseAsn(t)
        val engLabel = engine.label

        fun searchDork(label: String, desc: String, query: String, cat: DorkCategory): DorkLink =
            DorkLink("$engLabel · $label", desc, engine.searchUrl(query), cat, query)

        val all = buildList {
            // Social Media OSINT Dorks & Cross-Platform Sweeps
            if (DorkCategory.SOCIAL_MEDIA in categories) {
                val handle = t.removePrefix("@")
                add(searchDork("All Major Socials", "Sweep X, Instagram, TikTok, Facebook & Threads for \"$handle\"", "(site:x.com OR site:instagram.com OR site:tiktok.com OR site:facebook.com OR site:threads.net) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("X / Twitter", "Profiles, replies & mentions on X / Twitter", "(site:x.com OR site:twitter.com) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("Instagram & Threads", "Instagram & Threads profiles, captions & tagged mentions", "(site:instagram.com OR site:threads.net) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("TikTok & YouTube", "TikTok handles, YouTube channels & video mentions", "(site:tiktok.com OR site:youtube.com) (\"@$handle\" OR \"$handle\")", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("Facebook & LinkedIn", "Facebook pages/profiles & LinkedIn people/companies", "(site:facebook.com OR site:linkedin.com) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("Telegram & Messaging", "Public Telegram channels/users & Discord invites", "(site:t.me OR site:snapchat.com/add OR site:discord.gg) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("Link-in-Bio & Creators", "Linktree, Substack, Medium, Patreon & SoundCloud hubs", "(site:linktr.ee OR site:substack.com OR site:medium.com OR site:patreon.com OR site:soundcloud.com) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(searchDork("Streaming & Gaming", "Twitch, Kick, Rumble, Reddit & Steam profiles", "(site:twitch.tv OR site:kick.com OR site:rumble.com OR site:reddit.com OR site:steamcommunity.com) \"$handle\"", DorkCategory.SOCIAL_MEDIA))
                add(DorkLink("Wayback Social Snapshots", "Archived social profiles for \"$handle\" on Wayback", "https://web.archive.org/web/*/*$encT*", DorkCategory.SOCIAL_MEDIA))
            }

            // Infrastructure & Threat Intelligence pivots
            if (DorkCategory.INFRA_INTEL in categories) {
                if (!isIp && asn == null) {
                    add(DorkLink("crt.sh Subdomains", "All TLS certificates issued for *.$host", "https://crt.sh/?q=%25.$encH", DorkCategory.INFRA_INTEL))
                    add(DorkLink("SecurityTrails", "Historical DNS & subdomains for $host", "https://securitytrails.com/domain/$encH/dns", DorkCategory.INFRA_INTEL))
                }
                add(
                    DorkLink(
                        "Shodan Search",
                        if (isIp) "Host banner & open ports for $host" else "Exposed services & banners for $host",
                        if (isIp) "https://www.shodan.io/host/$encH" else "https://www.shodan.io/search?query=hostname%3A$encH",
                        DorkCategory.INFRA_INTEL,
                    )
                )
                add(DorkLink("Censys Hosts", "TLS & service telemetry for $host", "https://search.censys.io/search?resource=hosts&q=$encH", DorkCategory.INFRA_INTEL))
                add(
                    DorkLink(
                        "URLScan.io",
                        "Historical DOM & network scans for $host",
                        if (isIp) "https://urlscan.io/search/#ip:$encH" else "https://urlscan.io/search/#domain:$encH",
                        DorkCategory.INFRA_INTEL,
                    )
                )
                add(
                    DorkLink(
                        "VirusTotal",
                        "Reputation, passive DNS & relations",
                        if (isIp) "https://www.virustotal.com/gui/ip-address/$encH" else "https://www.virustotal.com/gui/domain/$encH",
                        DorkCategory.INFRA_INTEL,
                    )
                )
                if (isIp) {
                    add(DorkLink("GreyNoise", "Internet scanner / benign vs malicious IP context", "https://viz.greynoise.io/ip/$encH", DorkCategory.INFRA_INTEL))
                    add(DorkLink("AbuseIPDB", "Community abuse reports for $host", "https://www.abuseipdb.com/check/$encH", DorkCategory.INFRA_INTEL))
                }
                add(
                    DorkLink(
                        "BGP.he.net",
                        "Routing, ASN peers & prefixes for ${asn?.let { "AS$it" } ?: host}",
                        if (asn != null) "https://bgp.he.net/AS$asn" else "https://bgp.he.net/search?search%5Bsearch%5D=$encH&commit=Search",
                        DorkCategory.INFRA_INTEL,
                    )
                )
            }

            // Archives & Cached Snapshots
            if (DorkCategory.ARCHIVES in categories) {
                add(DorkLink("Wayback Machine", "Archived snapshots of $host", "https://web.archive.org/web/*/$encH/*", DorkCategory.ARCHIVES))
                add(DorkLink("archive.today", "Independent web page captures for $host", "https://archive.ph/$encH", DorkCategory.ARCHIVES))
                add(DorkLink("Common Crawl Index", "Web crawl index for *.$host", "https://index.commoncrawl.org/", DorkCategory.ARCHIVES))
            }

            // Engine-aware Search Dorks
            if (DorkCategory.SEARCH_DORKS in categories) {
                add(searchDork("Exposed Docs", "PDF/DOCX/XLSX/CSV/PPTX indexed on $host", "site:$host (filetype:pdf OR filetype:xlsx OR filetype:docx OR filetype:csv OR filetype:pptx)", DorkCategory.SEARCH_DORKS))
                add(searchDork("Login & Admin", "Admin panels, portals & open directories on $host", "site:$host (inurl:admin OR inurl:login OR inurl:portal OR intitle:\"index of\")", DorkCategory.SEARCH_DORKS))
                add(searchDork("Subdomains", "Indexed subdomains excluding www.$host", "site:$host -inurl:www.$host", DorkCategory.SEARCH_DORKS))
                add(searchDork("API & Swagger", "API specs, GraphQL & OpenAPI endpoints on $host", "site:$host (inurl:api OR inurl:swagger OR inurl:graphql OR inurl:openapi)", DorkCategory.SEARCH_DORKS))
                add(searchDork("Exact Mention", "Exact web mentions of \"$t\"", "\"$t\"", DorkCategory.SEARCH_DORKS))
            }

            // Cloud Storage, Configs & Leak Dorks
            if (DorkCategory.LEAKS_CLOUD in categories) {
                add(searchDork("Configs & Backups", "Exposed env/yaml/sql/bak/log/conf files on $host", "site:$host (filetype:env OR filetype:yml OR filetype:sql OR filetype:bak OR filetype:log OR filetype:conf)", DorkCategory.LEAKS_CLOUD))
                add(searchDork("Cloud Buckets", "S3, GCS & Azure Blob storage referencing $host", "(site:s3.amazonaws.com OR site:storage.googleapis.com OR site:blob.core.windows.net) \"$host\"", DorkCategory.LEAKS_CLOUD))
                add(searchDork("Paste & Snippet Leaks", "Pastebin, Gist & Trello mentions of \"$t\"", "(site:pastebin.com OR site:gist.github.com OR site:trello.com OR site:gitlab.com) \"$t\"", DorkCategory.LEAKS_CLOUD))
            }

            // People, Email, Corporate & Code Pivots
            if (DorkCategory.PEOPLE_CODE in categories) {
                add(DorkLink("GitHub Code Search", "Public repositories & code mentioning \"$t\"", "https://github.com/search?type=code&q=%22$encT%22", DorkCategory.PEOPLE_CODE))
                add(DorkLink("OpenPGP Keyserver", "PGP public keys matching $t", "https://keys.openpgp.org/search?q=$encT", DorkCategory.PEOPLE_CODE))
                add(DorkLink("Have I Been Pwned", "Breach exposure check (opens in browser)", "https://haveibeenpwned.com/", DorkCategory.PEOPLE_CODE))
                add(DorkLink("OpenCorporates", "Global corporate registry search for \"$t\"", "https://opencorporates.com/companies?q=$encT", DorkCategory.PEOPLE_CODE))
                add(DorkLink("SEC EDGAR", "US SEC corporate filings mentioning \"$t\"", "https://www.sec.gov/edgar/search/#/q=$encT", DorkCategory.PEOPLE_CODE))
                add(searchDork("Social Profiles", "LinkedIn, GitHub, Reddit & X mentions of \"$t\"", "(site:linkedin.com OR site:github.com OR site:reddit.com OR site:x.com) \"$t\"", DorkCategory.PEOPLE_CODE))
            }
        }
        return all
    }
}
