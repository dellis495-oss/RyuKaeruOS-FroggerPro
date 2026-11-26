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
    private const val UA = "Mozilla/5.0 (Android; RyuKaeruOS-OSINT)"

    private fun openConn(urlStr: String, useTor: Boolean, timeoutMs: Int = 10000): HttpURLConnection {
        val url = URL(urlStr)
        val conn = if (useTor) {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9050))
            url.openConnection(proxy) as HttpURLConnection
        } else {
            url.openConnection() as HttpURLConnection
        }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", UA)
        return conn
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
        var conn: HttpURLConnection? = null
        return try {
            conn = openConn(url, useTor, 8000).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/dns-json")
            }
            if (conn.responseCode != 200) return emptyList()
            val json = JSONObject(readBody(conn, 128 * 1024))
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
        } finally {
            conn?.disconnect()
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
        var conn: HttpURLConnection? = null
        try {
            conn = openConn(endpoint, useTor, 12000).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/rdap+json, application/json")
            }
            val code = conn.responseCode
            val body = readBody(conn, 256 * 1024)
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
        } finally {
            conn?.disconnect()
        }
    }

    // ----------------------------- crt.sh Subdomains -----------------------------

    data class CrtReport(val domain: String, val subdomains: List<String>, val error: String? = null)

    suspend fun lookupCrtSh(target: String, useTor: Boolean): CrtReport = withContext(Dispatchers.IO) {
        val host = extractHost(target)
        if (host.isBlank() || isIpAddress(host)) {
            return@withContext CrtReport(host, emptyList(), "Enter a domain name for crt.sh")
        }
        var conn: HttpURLConnection? = null
        try {
            val q = URLEncoder.encode("%.$host", "UTF-8")
            conn = openConn("https://crt.sh/?q=$q&output=json", useTor, 18000).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != 200) {
                return@withContext CrtReport(host, emptyList(), "crt.sh HTTP ${conn.responseCode}")
            }
            val body = readBody(conn, 1024 * 1024)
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
        } finally {
            conn?.disconnect()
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
        val url = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        var conn: HttpURLConnection? = null
        try {
            conn = openConn(url, useTor, 10000).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            val msg = conn.responseMessage ?: ""
            val headers = conn.headerFields
                .filterKeys { it != null }
                .flatMap { (k, vals) -> vals.map { k!! to it } }
                .sortedBy { it.first.lowercase(Locale.US) }
            val lowerNames = headers.map { it.first.lowercase(Locale.US) }.toSet()
            val secAudit = SEC_HEADERS.map { h -> h to (h in lowerNames) }
            val tls = mutableListOf<Pair<String, String>>()
            if (conn is HttpsURLConnection) {
                tls += "Cipher" to (conn.cipherSuite ?: "?")
                conn.serverCertificates.filterIsInstance<X509Certificate>().forEachIndexed { idx, cert ->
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
            HttpAudit(conn.url.toString(), code, msg, secAudit, headers, tls)
        } catch (e: Exception) {
            HttpAudit(url, -1, "", emptyList(), emptyList(), emptyList(), "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            conn?.disconnect()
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
        val start = input.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
        val hops = mutableListOf<RedirectHop>()
        var current = start
        var err: String? = null
        try {
            for (step in 0 until 12) {
                var conn: HttpURLConnection? = null
                try {
                    conn = openConn(current, useTor, 8000).apply {
                        requestMethod = "HEAD"
                        instanceFollowRedirects = false
                    }
                    val code = conn.responseCode
                    val loc = conn.getHeaderField("Location")
                    hops += RedirectHop(code, current, loc)
                    if (code in 300..399 && !loc.isNullOrBlank()) {
                        current = URL(URL(current), loc).toString()
                    } else {
                        break
                    }
                } finally {
                    conn?.disconnect()
                }
            }
        } catch (e: Exception) {
            err = "${e.javaClass.simpleName}: ${e.message}"
        }
        val (cleaned, removed) = stripTrackingParams(current)
        UrlTrace(start, hops, current, cleaned, removed, err)
    }

    // ----------------------------- Username & Email OSINT -----------------------------

    data class ProfileHit(val platform: String, val url: String, val found: Boolean, val status: String)

    private val PLATFORMS = listOf(
        "GitHub" to "https://github.com/%s",
        "GitLab" to "https://gitlab.com/%s",
        "Reddit" to "https://www.reddit.com/user/%s/about.json",
        "HackerNews" to "https://hacker-news.firebaseio.com/v0/user/%s.json",
        "Keybase" to "https://keybase.io/%s",
        "PyPI" to "https://pypi.org/user/%s/",
        "npm" to "https://www.npmjs.com/~%s",
        "DockerHub" to "https://hub.docker.com/v2/users/%s/",
        "Fosstodon" to "https://fosstodon.org/@%s",
        "Mastodon.social" to "https://mastodon.social/@%s",
        "Codeberg" to "https://codeberg.org/%s",
        "Gravatar" to "https://en.gravatar.com/%s.json",
    )

    suspend fun checkUsername(rawHandle: String, useTor: Boolean): List<ProfileHit> = withContext(Dispatchers.IO) {
        val handle = rawHandle.trim().removePrefix("@")
        if (handle.isBlank()) return@withContext emptyList()
        val enc = URLEncoder.encode(handle, "UTF-8")
        val gate = Semaphore(4)
        coroutineScope {
            PLATFORMS.map { (name, tmpl) ->
                async {
                    gate.withPermit {
                        val url = tmpl.format(enc)
                        var conn: HttpURLConnection? = null
                        try {
                            conn = openConn(url, useTor, 7000).apply {
                                requestMethod = if (name == "HackerNews") "GET" else "HEAD"
                                instanceFollowRedirects = true
                            }
                            val code = conn.responseCode
                            val found = when (name) {
                                "HackerNews" -> code == 200 && readBody(conn, 1024).trim() != "null"
                                else -> code in 200..299
                            }
                            ProfileHit(name, url, found, "HTTP $code")
                        } catch (e: Exception) {
                            ProfileHit(name, url, false, e.javaClass.simpleName)
                        } finally {
                            conn?.disconnect()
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
        val mx = queryDohSingle(domain, "MX", useTor).map { it.data }
        val txt = queryDohSingle(domain, "TXT", useTor).map { it.data }
        val spf = txt.filter { it.contains("v=spf1", ignoreCase = true) }
        val dmarc = queryDohSingle("_dmarc.$domain", "TXT", useTor).map { it.data }
        val gravatar = try {
            val c = openConn("https://gravatar.com/avatar/$hash?d=404", useTor, 6000)
            c.requestMethod = "HEAD"
            val ok = c.responseCode == 200
            c.disconnect()
            ok
        } catch (_: Exception) {
            false
        }
        EmailIntel(
            email = email,
            validSyntax = true,
            domain = domain,
            mxRecords = mx,
            spfRecords = spf,
            dmarcRecords = dmarc,
            gravatarFound = gravatar,
            gravatarHash = hash,
            disposableHint = domain in DISPOSABLE_DOMAINS,
        )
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
                s.startsWith("100.") -> "CGNAT (RFC6598)"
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
        if (Regex("""^\d{10,13}$""").matches(s)) {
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
