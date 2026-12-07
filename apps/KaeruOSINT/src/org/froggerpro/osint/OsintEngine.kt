// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Passive OSINT engine for Ryū KaeruOS: DoH DNS, RDAP/WHOIS, crt.sh Certificate Transparency,
// HTTP/TLS security & cert inspection, email/username/phone/IOC/JWT analysis, URL unshortener,
// tracker-parameter stripping, and offline encoder/decoder/hasher.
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
import java.net.Proxy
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

    /** True if a Tor SOCKS listener (Orbot / Kaeru Dark) accepts connections on 127.0.0.1:9050. */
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
        var conn: HttpURLConnection? = null
        try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = method
                instanceFollowRedirects = followRedirects
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.5")
                for ((k, v) in extraHeaders) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            val msg = conn.responseMessage ?: ""
            val headers = conn.headerFields
                .filterKeys { it != null }
                .flatMap { (k, vals) -> vals.map { k!! to it } }
                .sortedBy { it.first.lowercase(Locale.US) }
            val body = if (method.equals("HEAD", ignoreCase = true)) "" else readBody(conn, maxBodyBytes)
            val cipher = if (conn is HttpsURLConnection) conn.cipherSuite else null
            val certs = if (conn is HttpsURLConnection) {
                runCatching { conn.serverCertificates.filterIsInstance<X509Certificate>() }.getOrDefault(emptyList())
            } else emptyList()
            return SimpleHttpResponse(code, msg, headers, body, cipher, certs)
        } finally {
            conn?.disconnect()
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
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
        } else if (b.size == 16) {
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            // IPv6 ULA fc00::/7 and link-local fe80::/10
            if ((b0 and 0xFE) == 0xFC) return true
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
            // IPv4-mapped IPv6 ::ffff:0:0/96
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
        val s = input.trim()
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

    // ----------------------------- DoH DNS -----------------------------

    data class DnsRecord(val type: String, val name: String, val ttl: Int, val data: String)
    data class DnsReport(
        val domain: String,
        val records: Map<String, List<DnsRecord>>,
        val localIps: List<String>,
        val error: String? = null,
    )

    private val DOH_TYPES = listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "CAA")

    private fun queryDohSingle(name: String, type: String, useTor: Boolean): List<DnsRecord> {
        val enc = URLEncoder.encode(name, "UTF-8")
        val url = "https://dns.quad9.net:5053/dns-query?name=$enc&type=$type"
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

    suspend fun lookupDns(target: String, useTor: Boolean): DnsReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank()) return@withContext DnsReport("", emptyMap(), emptyList(), "Enter a domain or IP")
        try {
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
            coroutineScope {
                val jobs = DOH_TYPES.map { t -> async { t to queryDohSingle(host, t, useTor) } } +
                    listOf(async { "DMARC" to queryDohSingle("_dmarc.$host", "TXT", useTor) })
                for ((k, recs) in jobs.awaitAll()) {
                    if (recs.isNotEmpty()) map[k] = recs
                }
            }
            DnsReport(host, map, localIps)
        } catch (e: Exception) {
            DnsReport(host, emptyMap(), emptyList(), e.message ?: e.toString())
        }
    }

    // ----------------------------- RDAP / WHOIS -----------------------------

    data class RdapReport(
        val target: String,
        val fields: List<Pair<String, String>>,
        val error: String? = null,
    )

    suspend fun lookupRdap(target: String, useTor: Boolean): RdapReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank()) return@withContext RdapReport("", emptyList(), "Enter a domain or IP")
        val endpoint = if (isIpAddress(host)) {
            "https://rdap.org/ip/${URLEncoder.encode(host, "UTF-8")}"
        } else {
            "https://rdap.org/domain/${URLEncoder.encode(host, "UTF-8")}"
        }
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
                return@withContext RdapReport(host, emptyList(), "RDAP HTTP $code")
            }
            val j = JSONObject(body)
            val fields = mutableListOf<Pair<String, String>>()
            j.optString("ldhName").takeIf { it.isNotBlank() }?.let { fields += "Domain" to it }
            j.optString("handle").takeIf { it.isNotBlank() }?.let { fields += "Handle" to it }
            j.optString("name").takeIf { it.isNotBlank() }?.let { fields += "Network" to it }
            j.optString("country").takeIf { it.isNotBlank() }?.let { fields += "Country" to it }
            j.optString("type").takeIf { it.isNotBlank() }?.let { fields += "Type" to it }
            val start = j.optString("startAddress")
            val end = j.optString("endAddress")
            if (start.isNotBlank() && end.isNotBlank()) fields += "Range" to "$start - $end"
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
            j.optJSONArray("entities")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 6)) {
                    val ent = arr.optJSONObject(i) ?: continue
                    val rolesArr = ent.optJSONArray("roles")
                    val roles = if (rolesArr != null) {
                        (0 until rolesArr.length()).mapNotNull { rolesArr.optString(it).takeIf(String::isNotBlank) }.joinToString("/")
                    } else "entity"
                    val vcard = ent.optJSONArray("vcardArray")?.optJSONArray(1)
                    var fn = ent.optString("handle")
                    if (vcard != null) {
                        for (k in 0 until vcard.length()) {
                            val item = vcard.optJSONArray(k) ?: continue
                            if (item.optString(0) == "fn") {
                                val v = item.optString(3)
                                if (v.isNotBlank()) { fn = v; break }
                            }
                        }
                    }
                    if (fn.isNotBlank()) fields += "Entity ($roles)" to fn
                }
            }
            RdapReport(host, fields)
        } catch (e: Exception) {
            RdapReport(host, emptyList(), e.message ?: e.toString())
        }
    }

    // ----------------------------- crt.sh Subdomains -----------------------------

    data class CrtReport(val domain: String, val subdomains: List<String>, val error: String? = null)

    suspend fun lookupCrtSh(target: String, useTor: Boolean): CrtReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank() || isIpAddress(host)) {
            return@withContext CrtReport(host, emptyList(), "Enter a domain name for crt.sh")
        }
        try {
            val q = URLEncoder.encode("%.$host", "UTF-8")
            val resp = fetchHttp(
                urlStr = "https://crt.sh/?q=$q&output=json",
                useTor = useTor,
                method = "GET",
                extraHeaders = mapOf("Accept" to "application/json"),
                timeoutMs = 18000,
                maxBodyBytes = 1024 * 1024,
            )
            if (resp.code != 200) {
                return@withContext CrtReport(host, emptyList(), "crt.sh HTTP ${resp.code}")
            }
            val body = resp.body
            val arr = JSONArray(body)
            val set = sortedSetOf<String>()
            for (i in 0 until arr.length()) {
                val nv = arr.optJSONObject(i)?.optString("name_value") ?: continue
                for (line in nv.split('\n')) {
                    val clean = line.trim().removePrefix("*.").lowercase(Locale.US)
                    if (clean.isNotBlank() && (clean == host || clean.endsWith(".$host"))) {
                        set += clean
                    }
                }
            }
            CrtReport(host, set.toList())
        } catch (e: Exception) {
            CrtReport(host, emptyList(), e.message ?: e.toString())
        }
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
    )

    private val SEC_HEADERS = listOf(
        "strict-transport-security",
        "content-security-policy",
        "x-frame-options",
        "x-content-type-options",
        "referrer-policy",
        "permissions-policy",
    )

    suspend fun auditHttpTls(target: String, useTor: Boolean): HttpAudit = withContext(Dispatchers.IO) {
        val t = target.trim()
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
                val resp = fetchHttp(current, useTor, method = "HEAD", timeoutMs = 10000, followRedirects = false)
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
                return@withContext HttpAudit(current, code, msg, secAudit, headers, tls)
            }
            @Suppress("UNREACHABLE_CODE")
            HttpAudit(current, -1, "", emptyList(), emptyList(), emptyList(), "Unexpected redirect loop exit")
        } catch (e: Exception) {
            HttpAudit(current, -1, "", emptyList(), emptyList(), emptyList(), "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ----------------------------- URL Unshortener & Tracker Strip -----------------------------

    data class RedirectHop(val code: Int, val url: String, val location: String?)
    data class UrlTrace(
        val original: String,
        val hops: List<RedirectHop>,
        val finalUrl: String,
        val cleanedUrl: String,
        val removedParams: List<String>,
        val error: String? = null,
    )

    private val TRACKER_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid",
        "yclid", "mc_cid", "mc_eid", "igshid", "igsh", "si", "s", "ref", "ref_src",
        "ref_url", "spm", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id",
        "_hsenc", "_hsmi", "hsctatracking", "wickedid", "rb_clickid", "s_cid",
    )

    fun stripTrackingParams(rawUrl: String): Pair<String, List<String>> {
        return try {
            val u = URL(rawUrl.trim())
            val q = u.query ?: return rawUrl.trim() to emptyList()
            val kept = mutableListOf<String>()
            val removed = mutableListOf<String>()
            for (part in q.split('&')) {
                if (part.isEmpty()) continue
                val key = part.substringBefore('=').lowercase(Locale.US)
                if (key.startsWith("utm_") || key in TRACKER_PARAMS) {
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
            rawUrl.trim() to emptyList()
        }
    }

    suspend fun traceUrl(input: String, useTor: Boolean): UrlTrace = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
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
        try {
            val startUrl = URL(current)
            checkRedirectTargetSafe(startUrl, useTor)
            for (step in 0 until 12) {
                val resp = fetchHttp(current, useTor, method = "HEAD", timeoutMs = 8000, followRedirects = false)
                val code = resp.code
                val loc = resp.header("Location")
                hops += RedirectHop(code, current, loc)
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    val nextUrl = URL(URL(current), loc)
                    checkRedirectTargetSafe(nextUrl, useTor)
                    current = nextUrl.toString()
                } else {
                    break
                }
            }
        } catch (e: Exception) {
            err = "${e.javaClass.simpleName}: ${e.message}"
        }
        val (cleaned, removed) = if (runCatching { isHttpUrl(URL(current)) }.getOrDefault(false)) {
            stripTrackingParams(current)
        } else {
            "" to emptyList()
        }
        UrlTrace(start, hops, current, cleaned, removed, err)
    }

    // ----------------------------- Username & Email OSINT -----------------------------

    /** [found] = profile exists; [unknown] = the site did not give a usable answer (rate limit, block, error). */
    data class ProfileHit(val platform: String, val url: String, val found: Boolean, val status: String, val unknown: Boolean = false)

    /** How a platform answers for an existing vs. missing user. */
    enum class Rule {
        /** 200 = exists, 404 = missing, anything else = unknown. */
        STATUS,
        /** 200 with a JSON array body: "[]" = missing, non-empty = exists. */
        JSON_ARRAY_NONEMPTY,
        /** 200 with body "null" = missing (Firebase). */
        NOT_NULL_BODY,
        /** Keybase lookup: "them":[null] = missing. */
        KEYBASE,
    }

    data class Platform(val name: String, val apiUrl: String, val profileUrl: String, val rule: Rule)

    /** Prefer each site's API: HTML profile pages often answer 200 for any name or block HEAD. */
    val PLATFORMS = listOf(
        Platform("GitHub", "https://api.github.com/users/%s", "https://github.com/%s", Rule.STATUS),
        Platform("GitLab", "https://gitlab.com/api/v4/users?username=%s", "https://gitlab.com/%s", Rule.JSON_ARRAY_NONEMPTY),
        Platform("Reddit", "https://www.reddit.com/user/%s/about.json", "https://www.reddit.com/user/%s", Rule.STATUS),
        Platform("HackerNews", "https://hacker-news.firebaseio.com/v0/user/%s.json", "https://news.ycombinator.com/user?id=%s", Rule.NOT_NULL_BODY),
        Platform("Keybase", "https://keybase.io/_/api/1.0/user/lookup.json?usernames=%s", "https://keybase.io/%s", Rule.KEYBASE),
        Platform("PyPI", "https://pypi.org/user/%s/", "https://pypi.org/user/%s/", Rule.STATUS),
        Platform("npm", "https://registry.npmjs.org/-/user/org.couchdb.user:%s", "https://www.npmjs.com/~%s", Rule.STATUS),
        Platform("DockerHub", "https://hub.docker.com/v2/users/%s/", "https://hub.docker.com/u/%s", Rule.STATUS),
        Platform("Fosstodon", "https://fosstodon.org/api/v1/accounts/lookup?acct=%s", "https://fosstodon.org/@%s", Rule.STATUS),
        Platform("Mastodon.social", "https://mastodon.social/api/v1/accounts/lookup?acct=%s", "https://mastodon.social/@%s", Rule.STATUS),
        Platform("Codeberg", "https://codeberg.org/api/v1/users/%s", "https://codeberg.org/%s", Rule.STATUS),
        Platform("Gravatar", "https://en.gravatar.com/%s.json", "https://gravatar.com/%s", Rule.STATUS),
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
        }
    }

    private val HANDLE_RE = Regex("^[A-Za-z0-9._-]{1,64}$")

    suspend fun checkUsername(rawHandle: String, useTor: Boolean): List<ProfileHit> = withContext(Dispatchers.IO) {
        val handle = rawHandle.trim().removePrefix("@")
        if (handle.isBlank()) return@withContext emptyList()
        if (!HANDLE_RE.matches(handle)) {
            return@withContext listOf(ProfileHit("-", "", false, "Handles may only use letters, digits, . _ -", unknown = true))
        }
        val enc = URLEncoder.encode(handle, "UTF-8")
        val gate = Semaphore(4)
        coroutineScope {
            PLATFORMS.map { pf ->
                async {
                    gate.withPermit {
                        val profile = pf.profileUrl.format(enc)
                        try {
                            val resp = fetchHttp(
                                urlStr = pf.apiUrl.format(enc),
                                useTor = useTor,
                                method = "GET",
                                extraHeaders = mapOf("Accept" to "application/json, text/html;q=0.8"),
                                timeoutMs = 8000,
                                maxBodyBytes = if (pf.rule == Rule.STATUS) 0 else 16 * 1024,
                                followRedirects = true,
                            )
                            val (found, status) = judge(pf.rule, resp.code, resp.body)
                            ProfileHit(pf.name, profile, found == true, status, unknown = found == null)
                        } catch (e: Exception) {
                            ProfileHit(pf.name, profile, false, e.javaClass.simpleName, unknown = true)
                        }
                    }
                }
            }.awaitAll()
        }
    }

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
    )

    private val DISPOSABLE_DOMAINS = setOf(
        "mailinator.com", "guerrillamail.com", "10minutemail.com", "tempmail.com",
        "yopmail.com", "sharklasers.com", "trashmail.com", "throwawaymail.com",
        "getnada.com", "dispostable.com", "maildrop.cc", "temp-mail.org",
    )

    suspend fun inspectEmail(raw: String, useTor: Boolean): EmailIntel = withContext(Dispatchers.IO) {
        val email = raw.trim().lowercase(Locale.US)
        val valid = Regex("""^[a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,}$""").matches(email)
        val domain = email.substringAfter('@', "")
        val hash = shaHex(email.toByteArray(Charsets.UTF_8), "SHA-256")
        if (!valid || domain.isBlank()) {
            return@withContext EmailIntel(email, false, domain, emptyList(), emptyList(), emptyList(), false, hash, false)
        }
        coroutineScope {
            val mxJob = async { queryDohSingle(domain, "MX", useTor).map { it.data } }
            val txtJob = async { queryDohSingle(domain, "TXT", useTor).map { it.data } }
            val dmarcJob = async { queryDohSingle("_dmarc.$domain", "TXT", useTor).map { it.data } }
            val gravJob = async {
                try {
                    fetchHttp("https://gravatar.com/avatar/$hash?d=404", useTor, method = "HEAD", timeoutMs = 6000).code == 200
                } catch (_: Exception) {
                    false
                }
            }
            val spf = txtJob.await().filter { it.contains("v=spf1", ignoreCase = true) }
            EmailIntel(
                email = email,
                validSyntax = true,
                domain = domain,
                mxRecords = mxJob.await(),
                spfRecords = spf,
                dmarcRecords = dmarcJob.await(),
                gravatarFound = gravJob.await(),
                gravatarHash = hash,
                disposableHint = domain in DISPOSABLE_DOMAINS,
            )
        }
    }

    // ----------------------------- Offline IOC, Phone, JWT & Codec -----------------------------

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
        val s = raw.trim()
        if (s.isBlank()) return emptyList()
        val out = mutableListOf<Pair<String, String>>()

        // JWT check
        if (s.count { it == '.' } == 2 && s.startsWith("eyJ")) {
            out += "Type" to "JSON Web Token (JWT)"
            val parts = s.split('.')
            try {
                val hdr = String(Base64.decode(parts[0], Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
                val pay = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
                out += "JWT Header" to hdr
                out += "JWT Payload" to pay
                val jo = JSONObject(pay)
                if (jo.has("exp")) {
                    val exp = jo.optLong("exp") * 1000L
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val expired = exp < System.currentTimeMillis()
                    out += "JWT Expiry" to "${fmt.format(Date(exp))} (${if (expired) "EXPIRED" else "active"})"
                }
            } catch (e: Exception) {
                out += "JWT Decode Error" to (e.message ?: "invalid base64url")
            }
            return out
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
        }
        if (Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(s)) {
            val oui = s.replace("-", ":").uppercase(Locale.US).take(8)
            val firstByte = oui.take(2).toIntOrNull(16) ?: 0
            out += "Type" to "MAC Address"
            out += "OUI Prefix" to oui
            out += "Addressing" to if ((firstByte and 0x02) != 0) "Locally administered / randomized" else "Globally unique (IEEE OUI)"
        }
        if (isIpAddress(s)) {
            out += "Type" to if (s.contains(':')) "IPv6 Address" else "IPv4 Address"
            val scope = when {
                s.startsWith("10.") || s.startsWith("192.168.") || s.startsWith("127.") ||
                    Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(s) -> "Private / Loopback (RFC1918)"
                Regex("^100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.").containsMatchIn(s) -> "CGNAT (RFC6598)"
                else -> "Public / Routable"
            }
            out += "Scope" to scope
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

    // ----------------------------- OSINT Dorks -----------------------------

    data class DorkLink(val label: String, val description: String, val url: String)

    fun buildDorks(rawTarget: String): List<DorkLink> {
        val t = rawTarget.trim()
        if (t.isBlank()) return emptyList()
        val host = extractHost(t)
        val encT = URLEncoder.encode(t, "UTF-8")
        val encH = URLEncoder.encode(host, "UTF-8")
        return listOf(
            DorkLink("crt.sh Subdomains", "All TLS certificates issued for *.$host", "https://crt.sh/?q=%25.$encH"),
            DorkLink("Shodan Search", "Exposed services & banners for $host", "https://www.shodan.io/search?query=hostname%3A$encH"),
            DorkLink("Censys Hosts", "TLS/service telemetry for $host", "https://search.censys.io/search?resource=hosts&q=$encH"),
            DorkLink("URLScan.io", "Historical DOM/network scans for $host", "https://urlscan.io/search/#domain:$encH"),
            DorkLink("VirusTotal", "Reputation, DNS & passive relations", "https://www.virustotal.com/gui/domain/$encH"),
            DorkLink("Wayback Machine", "Archived snapshots of $host", "https://web.archive.org/web/*/$encH/*"),
            DorkLink("DDG Exposed Docs", "PDF/DOCX/XLSX/ENV indexed on $host", "https://duckduckgo.com/?q=site%3A$encH+(filetype%3Apdf+OR+filetype%3Axlsx+OR+filetype%3Adocx+OR+filetype%3Atxt)"),
            DorkLink("DDG Login/Admin", "Admin & login portals on $host", "https://duckduckgo.com/?q=site%3A$encH+(inurl%3Aadmin+OR+inurl%3Alogin+OR+intitle%3A%22index+of%22)"),
            DorkLink("DDG Exact Mention", "Mentions of \"$t\" across the web", "https://duckduckgo.com/?q=%22$encT%22"),
        )
    }
}
