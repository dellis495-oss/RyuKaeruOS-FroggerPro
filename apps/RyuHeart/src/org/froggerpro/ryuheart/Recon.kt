// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Recon tab: OSINT and audit tools that run on Android itself (DoH DNS, HTTP/TLS + Security
// Header Grader, EXIF inspection & lossless stripping, offline E.164 phone intel, sockets
// filter/search, port profiles + banner grabbing, device audit), with one-tap hand-off to
// Red Board, Kaeru OSINT, and chroot tools (whois, nmap, PhoneInfoga).
package org.froggerpro.ryuheart

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.froggerpro.common.FeatureTile
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScanPipeline
import org.froggerpro.common.ScanStep
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StepState
import org.froggerpro.ryuheart.Root.q
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

val RECON_TABS = listOf("Domain / IP", "EXIF", "Phone", "Sockets", "Ports", "Audit", "Wireless / RF")
const val RECON_EXIF = 1
const val RECON_PORTS = 4

// ------------------------------------------------------------------------------- logic

object Recon {
    val COMMON_PORTS = linkedMapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "HTTP",
        110 to "POP3", 111 to "RPC", 135 to "MSRPC", 139 to "NetBIOS", 143 to "IMAP",
        443 to "HTTPS", 445 to "SMB", 993 to "IMAPS", 995 to "POP3S", 1433 to "MSSQL",
        1883 to "MQTT", 3306 to "MySQL", 3389 to "RDP", 5037 to "ADB-Server", 5432 to "PostgreSQL",
        5555 to "ADB", 5900 to "VNC", 6379 to "Redis", 8080 to "HTTP-Alt", 8443 to "HTTPS-Alt",
        9200 to "Elasticsearch", 27017 to "MongoDB",
    )

    enum class DohResolver(val label: String, val endpoint: String) {
        QUAD9("Quad9", "https://dns.quad9.net:5053/dns-query"),
        QUAD9_RAW("Quad9 Raw", "https://dns10.quad9.net:5053/dns-query"),
        CLOUDFLARE("Cloudflare", "https://cloudflare-dns.com/dns-query"),
        GOOGLE("Google", "https://dns.google/resolve"),
    }

    enum class DnsRecordType(val label: String, val qtype: String) {
        A("A", "A"),
        AAAA("AAAA", "AAAA"),
        MX("MX", "MX"),
        NS("NS", "NS"),
        TXT("TXT", "TXT"),
        CNAME("CNAME", "CNAME"),
        SOA("SOA", "SOA"),
        CAA("CAA", "CAA"),
        DMARC("DMARC", "TXT"),
        PTR("PTR", "PTR"),
    }

    enum class PortProfile(val label: String, val ports: List<Int>) {
        QUICK_10("Quick 10", listOf(21, 22, 25, 53, 80, 110, 143, 443, 3389, 8080)),
        TOP_WEB_10("Top Web 10", listOf(80, 443, 3000, 5000, 8000, 8080, 8081, 8443, 8888, 9000)),
        INFRA_ADMIN_14("Infra / Admin 14", listOf(22, 23, 53, 88, 111, 135, 139, 389, 445, 636, 2049, 3389, 5900, 5985)),
        DATABASES_10("Databases 10", listOf(1433, 1521, 3306, 5432, 5984, 6379, 9042, 9200, 11211, 27017)),
        ANDROID_IOT_10("Android / IoT 10", listOf(53, 80, 443, 554, 1883, 5037, 5555, 7547, 8080, 8883)),
        COMMON_28("Common 28", COMMON_PORTS.keys.toList()),
        CUSTOM("Custom", emptyList()),
    }

    enum class SocketFilter(val label: String) {
        ALL("All"),
        LISTEN("LISTEN"),
        ESTABLISHED("ESTABLISHED"),
        TCP("TCP"),
        UDP("UDP"),
        IPV4("IPv4"),
        IPV6("IPv6"),
    }

    data class DnsRecord(val type: String, val name: String, val ttl: Int, val data: String)

    data class DohReport(
        val host: String,
        val resolver: DohResolver,
        val records: Map<String, List<DnsRecord>>,
        val errors: List<String> = emptyList(),
    )

    data class Dns(
        val host: String,
        val canonical: String,
        val addresses: List<String>,
        val reverse: Map<String, String>,
        val error: String? = null,
    )

    enum class HeaderStatus { PASS, WARN, FAIL }

    data class HeaderCheck(val name: String, val status: HeaderStatus, val detail: String)

    data class HeaderGrade(
        val score: Int,
        val grade: String,
        val checks: List<HeaderCheck>,
        val leaks: List<Pair<String, String>>,
    )

    data class Http(
        val url: String,
        val code: Int = -1,
        val message: String = "",
        val headers: List<Pair<String, String>> = emptyList(),
        val tls: List<Pair<String, String>> = emptyList(),
        val error: String? = null,
        val redirects: List<String> = emptyList(),
        val grade: HeaderGrade? = null,
        val method: String = "HEAD",
    )

    data class Sock(
        val proto: String,
        val local: String,
        val remote: String,
        val state: String,
        val program: String,
    )

    data class Port(val port: Int, val open: Boolean, val service: String, val banner: String = "")

    data class CleanImage(val bytes: ByteArray, val mimeType: String, val extension: String, val lossless: Boolean)

    data class PhoneIntel(
        val raw: String,
        val e164: String,
        val digitsOnly: String,
        val countryCode: String?,
        val countryName: String,
        val regionHint: String,
        val category: String,
        val validLength: Boolean,
        val lengthNote: String,
        val internationalFormat: String,
        val rfc3966: String,
    )

    private val EXTRA_PORT_NAMES = mapOf(
        88 to "Kerberos", 389 to "LDAP", 554 to "RTSP", 636 to "LDAPS", 1521 to "Oracle",
        2049 to "NFS", 3000 to "HTTP-Dev", 5000 to "HTTP-App", 5984 to "CouchDB", 5985 to "WinRM",
        7547 to "TR-069", 8000 to "HTTP-Alt", 8081 to "HTTP-Proxy", 8883 to "MQTTS",
        8888 to "HTTP-Alt", 9000 to "HTTP-Alt", 9042 to "Cassandra", 11211 to "Memcached",
    )

    fun portName(port: Int): String = COMMON_PORTS[port] ?: EXTRA_PORT_NAMES[port] ?: ""

    private val IPV4_RE = Regex("^(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
    private val IPV6_RE = Regex("^[0-9a-fA-F:]+$")

    /** Host part of a URL, host, host:port or IP. */
    fun host(target: String): String = target.trim()
        .substringAfter("://").substringBefore('/').substringBefore('?')
        .let {
            if (it.startsWith("[")) it.substringAfter('[').substringBefore(']')
            else if (it.count { c -> c == ':' } == 1) it.substringBefore(':') else it
        }

    fun isIpv4(s: String): Boolean = IPV4_RE.matches(s.trim())

    fun isIpv6(s: String): Boolean {
        val t = s.trim()
        return t.contains(':') && t.length in 2..45 && IPV6_RE.matches(t)
    }

    fun isIpAddress(s: String): Boolean = isIpv4(s) || isIpv6(s)

    /** Converts IPv4 (`1.2.3.4` -> `4.3.2.1.in-addr.arpa`) or IPv6 into its reverse PTR query name. */
    fun reversePtrName(ip: String): String? {
        val t = ip.trim()
        if (isIpv4(t)) {
            return t.split('.').reversed().joinToString(".") + ".in-addr.arpa"
        }
        if (isIpv6(t)) {
            val expanded = expandIpv6(t) ?: return null
            return expanded.replace(":", "").lowercase().reversed().toCharArray().joinToString(".") + ".ip6.arpa"
        }
        return null
    }

    private fun expandIpv6(ip: String): String? {
        val halves = ip.split("::")
        if (halves.size > 2) return null
        val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val right = if (halves.size == 1 || halves[1].isEmpty()) emptyList() else halves[1].split(':')
        val missing = 8 - (left.size + right.size)
        if (halves.size == 1 && missing != 0) return null
        if (halves.size == 2 && missing < 1) return null
        val groups = buildList {
            addAll(left)
            repeat(missing) { add("0") }
            addAll(right)
        }
        if (groups.size != 8) return null
        if (groups.any { it.isEmpty() || it.length > 4 || !it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' } }) {
            return null
        }
        return groups.joinToString(":") { it.padStart(4, '0') }
    }

    /** Builds a DNS-over-HTTPS JSON query URL for [resolver], [targetHost], and [type]. */
    fun buildDohUrl(resolver: DohResolver, targetHost: String, type: DnsRecordType): String {
        val cleanHost = host(targetHost).trimEnd('.')
        val qname = when (type) {
            DnsRecordType.DMARC -> if (cleanHost.lowercase().startsWith("_dmarc.")) cleanHost else "_dmarc.$cleanHost"
            DnsRecordType.PTR -> reversePtrName(cleanHost) ?: cleanHost
            else -> cleanHost
        }
        val encName = URLEncoder.encode(qname, "UTF-8")
        val encType = URLEncoder.encode(type.qtype, "UTF-8")
        return "${resolver.endpoint}?name=$encName&type=$encType"
    }

    private val DNS_TYPE_CODES = mapOf(
        1 to "A", 2 to "NS", 5 to "CNAME", 6 to "SOA", 12 to "PTR", 15 to "MX",
        16 to "TXT", 28 to "AAAA", 257 to "CAA",
    )

    /** Parses a standard DoH JSON response (`Answer` array) into [DnsRecord] items. */
    fun parseDohJson(json: String, fallbackType: String): List<DnsRecord> {
        val root = JSONObject(json)
        val answers = root.optJSONArray("Answer") ?: return emptyList()
        val out = mutableListOf<DnsRecord>()
        for (i in 0 until answers.length()) {
            val a = answers.optJSONObject(i) ?: continue
            val data = a.optString("data").trim()
            if (data.isEmpty()) continue
            val name = a.optString("name").trimEnd('.')
            val ttl = a.optInt("TTL", 0)
            val tCode = a.optInt("type", -1)
            val typeLabel = DNS_TYPE_CODES[tCode] ?: fallbackType
            out += DnsRecord(typeLabel, name, ttl, data)
        }
        return out
    }

    suspend fun dohQuery(
        target: String,
        resolver: DohResolver,
        selectedTypes: Set<DnsRecordType>,
    ): DohReport = withContext(Dispatchers.IO) {
        val h = host(target)
        val effectiveTypes = if (isIpAddress(h)) {
            linkedSetOf(DnsRecordType.PTR)
        } else {
            selectedTypes.ifEmpty { setOf(DnsRecordType.A, DnsRecordType.AAAA) }
        }
        val results = linkedMapOf<String, List<DnsRecord>>()
        val errors = mutableListOf<String>()
        coroutineScope {
            val jobs = effectiveTypes.map { rt ->
                async<Triple<DnsRecordType, List<DnsRecord>, String?>> {
                    var c: HttpURLConnection? = null
                    try {
                        val url = buildDohUrl(resolver, h, rt)
                        c = (URL(url).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 5000
                            readTimeout = 5000
                            setRequestProperty("Accept", "application/dns-json")
                            setRequestProperty("User-Agent", "RyuHeart/1.0")
                        }
                        val code = c.responseCode
                        if (code !in 200..299) {
                            Triple(rt, emptyList(), "${rt.label}: HTTP $code")
                        } else {
                            val body = c.inputStream.bufferedReader().use { it.readText() }
                            Triple(rt, parseDohJson(body, rt.qtype), null)
                        }
                    } catch (e: Exception) {
                        Triple(rt, emptyList(), "${rt.label}: ${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim())
                    } finally {
                        c?.disconnect()
                    }
                }
            }
            for ((rt, recs, err) in jobs.awaitAll()) {
                if (recs.isNotEmpty()) results[rt.label] = recs
                if (err != null) errors += err
            }
        }
        DohReport(h, resolver, results, errors)
    }

    suspend fun dns(target: String): Dns = withContext(Dispatchers.IO) {
        val h = host(target)
        try {
            val all = InetAddress.getAllByName(h)
            val addrs = all.mapNotNull { it.hostAddress }.distinct()
            val rev = all.associate { (it.hostAddress ?: "") to it.canonicalHostName }
                .filter { (ip, name) -> name != ip }
            Dns(h, all.firstOrNull()?.canonicalHostName ?: h, addrs, rev)
        } catch (e: Exception) {
            Dns(h, "", emptyList(), emptyMap(), e.message ?: e.toString())
        }
    }

    /** Grades standard HTTP security headers (0..100 + letter grade) and flags server version leaks. */
    fun gradeSecurityHeaders(headers: List<Pair<String, String>>, isHttps: Boolean): HeaderGrade {
        val map = headers.groupBy { it.first.lowercase() }.mapValues { (_, v) -> v.joinToString("; ") { it.second } }
        val checks = mutableListOf<HeaderCheck>()
        var score = 0

        fun addCheck(headerKey: String, label: String, weight: Int, validator: (String) -> Pair<HeaderStatus, String>) {
            val value = map[headerKey]
            if (value.isNullOrBlank()) {
                checks += HeaderCheck(label, HeaderStatus.FAIL, "Missing")
            } else {
                val (st, detail) = validator(value)
                checks += HeaderCheck(label, st, detail)
                score += when (st) {
                    HeaderStatus.PASS -> weight
                    HeaderStatus.WARN -> weight / 2
                    HeaderStatus.FAIL -> 0
                }
            }
        }

        if (isHttps) {
            addCheck("strict-transport-security", "HSTS", 25) { v ->
                val maxAge = Regex("max-age=(\\d+)", RegexOption.IGNORE_CASE).find(v)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                when {
                    maxAge >= 15_552_000L -> HeaderStatus.PASS to v.take(90)
                    maxAge > 0L -> HeaderStatus.WARN to "Short max-age ($maxAge s): ${v.take(60)}"
                    else -> HeaderStatus.FAIL to "Invalid/zero max-age: ${v.take(60)}"
                }
            }
        } else {
            checks += HeaderCheck("HSTS", HeaderStatus.FAIL, "Plain HTTP — TLS not in use")
        }

        addCheck("content-security-policy", "CSP", 25) { v ->
            val lower = v.lowercase()
            when {
                "unsafe-inline" in lower && "unsafe-eval" in lower -> HeaderStatus.WARN to "Weak (unsafe-inline + unsafe-eval)"
                "unsafe-inline" in lower || "unsafe-eval" in lower -> HeaderStatus.WARN to "Contains unsafe directive"
                else -> HeaderStatus.PASS to v.take(90)
            }
        }

        addCheck("x-frame-options", "X-Frame-Options", 15) { v ->
            val u = v.uppercase()
            if ("DENY" in u || "SAMEORIGIN" in u) HeaderStatus.PASS to v.take(60)
            else HeaderStatus.WARN to v.take(60)
        }

        addCheck("x-content-type-options", "X-Content-Type-Options", 15) { v ->
            if (v.lowercase().contains("nosniff")) HeaderStatus.PASS to v.take(60)
            else HeaderStatus.WARN to v.take(60)
        }

        addCheck("referrer-policy", "Referrer-Policy", 10) { v ->
            val l = v.lowercase()
            if (l.contains("no-referrer") || l.contains("strict-origin") || l.contains("same-origin")) {
                HeaderStatus.PASS to v.take(60)
            } else {
                HeaderStatus.WARN to v.take(60)
            }
        }

        addCheck("permissions-policy", "Permissions-Policy", 10) { v ->
            HeaderStatus.PASS to v.take(90)
        }

        val leaks = mutableListOf<Pair<String, String>>()
        for (k in listOf("server", "x-powered-by", "x-aspnet-version", "x-aspnetmvc-version")) {
            val v = map[k]
            if (!v.isNullOrBlank()) {
                leaks += k to v
                if (v.any { it.isDigit() }) score = (score - 5).coerceAtLeast(0)
            }
        }

        val finalScore = score.coerceIn(0, 100)
        val letter = when {
            finalScore >= 95 && leaks.none { it.second.any(Char::isDigit) } -> "A+"
            finalScore >= 85 -> "A"
            finalScore >= 70 -> "B"
            finalScore >= 55 -> "C"
            finalScore >= 40 -> "D"
            else -> "F"
        }
        return HeaderGrade(finalScore, letter, checks, leaks)
    }

    /** HEAD or GET request with optional manual redirect chain tracking, TLS cert inspection and header grading. */
    suspend fun http(
        target: String,
        method: String = "HEAD",
        followRedirects: Boolean = true,
    ): Http = withContext(Dispatchers.IO) {
        val t = target.trim()
        var currentUrl = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        val reqMethod = if (method.equals("GET", ignoreCase = true)) "GET" else "HEAD"
        val redirects = mutableListOf<String>()
        var c: HttpURLConnection? = null
        try {
            val result: Http
            var hops = 0
            while (true) {
                c?.disconnect()
                c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = reqMethod
                    connectTimeout = 6000
                    readTimeout = 6000
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                    )
                }
                val code = c.responseCode
                val loc = c.getHeaderField("Location")
                if (followRedirects && code in listOf(301, 302, 303, 307, 308) && !loc.isNullOrBlank() && hops < 6) {
                    val nextUrl = URL(URL(currentUrl), loc).toString()
                    redirects += "$code $currentUrl → $nextUrl"
                    currentUrl = nextUrl
                    hops++
                    continue
                }
                val headers = c.headerFields.filterKeys { it != null }
                    .flatMap { (k, v) -> v.map { k!! to it } }
                    .sortedBy { it.first.lowercase() }
                val tls = mutableListOf<Pair<String, String>>()
                if (c is HttpsURLConnection) {
                    tls += "Cipher" to (c.cipherSuite ?: "?")
                    c.serverCertificates.filterIsInstance<X509Certificate>().forEachIndexed { i, x ->
                        val tag = if (i == 0) "Leaf" else "Chain $i"
                        tls += "$tag subject" to x.subjectX500Principal.name
                        tls += "$tag issuer" to x.issuerX500Principal.name
                        tls += "$tag valid" to "${x.notBefore} → ${x.notAfter}"
                        if (i == 0) x.subjectAlternativeNames?.mapNotNull { it.getOrNull(1)?.toString() }
                            ?.takeIf { it.isNotEmpty() }?.let { tls += "Leaf SANs" to it.joinToString(", ") }
                    }
                }
                val finalUrl = c.url.toString()
                val grade = gradeSecurityHeaders(headers, finalUrl.startsWith("https://", ignoreCase = true))
                result = Http(
                    url = finalUrl,
                    code = code,
                    message = c.responseMessage ?: "",
                    headers = headers,
                    tls = tls,
                    redirects = redirects,
                    grade = grade,
                    method = reqMethod,
                )
                break
            }
            result
        } catch (e: Exception) {
            Http(currentUrl, error = (e.javaClass.simpleName + ": " + (e.message ?: "")).trim(), redirects = redirects, method = reqMethod)
        } finally {
            c?.disconnect()
        }
    }

    /** "22,80,8000-8100" -> ports; null on a bad spec. Capped so a typo can't start 65k sockets. */
    fun parsePorts(spec: String, cap: Int = 2048): List<Int>? {
        if (spec.isBlank()) return COMMON_PORTS.keys.toList()
        val out = linkedSetOf<Int>()
        for (part in spec.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }) {
            val r = part.split('-')
            if (r.size > 2) return null
            val a = r[0].toIntOrNull() ?: return null
            val b = (if (r.size == 2) r[1].toIntOrNull() else a) ?: return null
            if (a !in 1..65535 || b !in a..65535) return null
            for (p in a..b) {
                out += p
                if (out.size > cap) return null
            }
        }
        return out.toList()
    }

    /** Sanitizes raw TCP banner bytes to single-line printable ASCII for safe display. */
    fun sanitizeBanner(raw: String, maxLen: Int = 140): String {
        val sb = StringBuilder()
        var lastSpace = false
        for (ch in raw) {
            val printable = ch.code in 32..126
            if (printable) {
                sb.append(ch)
                lastSpace = ch == ' '
            } else if ((ch == '\n' || ch == '\r' || ch == '\t') && !lastSpace && sb.isNotEmpty()) {
                sb.append(' ')
                lastSpace = true
            }
            if (sb.length >= maxLen) break
        }
        return sb.toString().trim()
    }

    private val HTTP_BANNER_PORTS = setOf(80, 3000, 5000, 8000, 8080, 8081, 8888, 9000, 9200)
    private val TLS_BANNER_PORTS = setOf(443, 636, 993, 995, 8443, 8883)

    private fun grabBanner(host: String, port: Int, timeoutMs: Int): String {
        val readTimeout = timeoutMs.coerceIn(400, 2000)
        if (port in TLS_BANNER_PORTS) {
            val tlsSummary = runCatching {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                (factory.createSocket() as SSLSocket).use { s ->
                    s.connect(InetSocketAddress(host, port), readTimeout)
                    s.soTimeout = readTimeout
                    s.startHandshake()
                    val leaf = s.session.peerCertificates.firstOrNull() as? X509Certificate
                    val cn = leaf?.subjectX500Principal?.name
                        ?.split(',')
                        ?.firstOrNull { it.trim().startsWith("CN=", ignoreCase = true) }
                        ?.trim()
                        .orEmpty()
                    val server = if (port == 443 || port == 8443) {
                        runCatching {
                            val out = s.outputStream
                            out.write("HEAD / HTTP/1.0\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                            val buf = ByteArray(1024)
                            val n = s.inputStream.read(buf)
                            if (n > 0) extractHttpBanner(String(buf, 0, n, Charsets.ISO_8859_1)) else ""
                        }.getOrDefault("")
                    } else ""
                    listOf(cn, server).filter { it.isNotBlank() }.joinToString(" · ")
                }
            }.getOrDefault("")
            if (tlsSummary.isNotBlank()) return sanitizeBanner(tlsSummary)
        }
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), readTimeout)
                s.soTimeout = readTimeout
                if (port in HTTP_BANNER_PORTS) {
                    val out = s.getOutputStream()
                    out.write("HEAD / HTTP/1.0\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    val buf = ByteArray(1024)
                    val n = s.getInputStream().read(buf)
                    if (n > 0) sanitizeBanner(extractHttpBanner(String(buf, 0, n, Charsets.ISO_8859_1))) else ""
                } else {
                    val buf = ByteArray(512)
                    val n = s.getInputStream().read(buf)
                    if (n > 0) sanitizeBanner(String(buf, 0, n, Charsets.ISO_8859_1)) else ""
                }
            }
        }.getOrDefault("")
    }

    private fun extractHttpBanner(raw: String): String {
        val lines = raw.lines()
        val status = lines.firstOrNull { it.startsWith("HTTP/") }?.trim().orEmpty()
        val server = lines.firstOrNull { it.startsWith("Server:", ignoreCase = true) }?.trim().orEmpty()
        return listOf(status, server).filter { it.isNotBlank() }.joinToString(" | ")
    }

    suspend fun scan(
        target: String,
        ports: List<Int>,
        timeoutMs: Int = 700,
        grabBanner: Boolean = false,
    ): List<Port> = withContext(Dispatchers.IO) {
        val h = host(target)
        val timeout = timeoutMs.coerceIn(200, 5000)
        val gate = Semaphore(64)
        coroutineScope {
            ports.map { p ->
                async<Port> {
                    gate.withPermit {
                        val open = try {
                            Socket().use { it.connect(InetSocketAddress(h, p), timeout); true }
                        } catch (_: Exception) {
                            false
                        }
                        val banner = if (open && grabBanner) grabBanner(h, p, timeout) else ""
                        Port(p, open, portName(p), banner)
                    }
                }
            }.awaitAll()
        }
    }

    fun formatPortReport(target: String, results: List<Port>): String {
        val open = results.filter { it.open }
        return buildString {
            appendLine("Port Scan Report — ${host(target)}")
            appendLine("Open: ${open.size} / ${results.size}")
            for (p in open) {
                append("• ${p.port}/tcp")
                if (p.service.isNotBlank()) append(" (${p.service})")
                if (p.banner.isNotBlank()) append(" — ${p.banner}")
                appendLine()
            }
        }.trim()
    }

    /** Filters [list] by [SocketFilter] and free-text query (port, IP, state or process/UID). */
    fun filterSockets(list: List<Sock>, filter: SocketFilter, query: String): List<Sock> {
        val q = query.trim().lowercase()
        return list.filter { s ->
            val matchesFilter = when (filter) {
                SocketFilter.ALL -> true
                SocketFilter.LISTEN -> s.state.equals("LISTEN", ignoreCase = true)
                SocketFilter.ESTABLISHED -> s.state.equals("ESTABLISHED", ignoreCase = true)
                SocketFilter.TCP -> s.proto.startsWith("tcp", ignoreCase = true)
                SocketFilter.UDP -> s.proto.startsWith("udp", ignoreCase = true)
                SocketFilter.IPV4 -> !s.proto.endsWith("6")
                SocketFilter.IPV6 -> s.proto.endsWith("6")
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            s.proto.lowercase().contains(q) ||
                s.local.lowercase().contains(q) ||
                s.remote.lowercase().contains(q) ||
                s.state.lowercase().contains(q) ||
                s.program.lowercase().contains(q)
        }
    }

    /** toybox netstat as root (`-tunap`, with PID/program) or via Shizuku (`-tuna`, all sockets). */
    suspend fun sockets(): Result<List<Sock>> {
        val isRoot = Root.isRootCached()
        val r = when {
            isRoot -> Root.run("netstat -tunap 2>&1", 30)
            ShizukuBridge.currentBinder() != null -> ShizukuBridge.run("netstat -tuna 2>&1", 30)
            else -> return Result.failure(Exception("Authorize Shizuku under Linux (or root) to inspect device sockets."))
        }
        if (!r.ok && r.out.isBlank()) return Result.failure(Exception((r.err + r.out).trim().ifEmpty { "netstat failed" }))
        val list = r.out.lines().mapNotNull { line ->
            val p = line.trim().split(Regex("\\s+"))
            if (p.size < 5 || !(p[0].startsWith("tcp") || p[0].startsWith("udp"))) return@mapNotNull null
            val tcp = p[0].startsWith("tcp")
            Sock(
                p[0], p[3], p[4], if (tcp) p.getOrElse(5) { "" } else "",
                (if (tcp) p.drop(6) else p.drop(5)).joinToString(" "),
            )
        }
        return Result.success(list.sortedWith(compareBy({ it.state != "LISTEN" }, { it.proto }, { it.local })))
    }

    data class Exif(
        val name: String,
        val lat: Double?,
        val lon: Double?,
        val tags: List<Pair<String, String>>,
        val error: String? = null,
    )

    private val EXIF_TAGS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_UNIQUE_ID, "CameraOwnerName",
        "BodySerialNumber", "LensMake", "LensModel",
        ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH, ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
    )

    /**
     * Losslessly strips EXIF/XMP (APP1), IPTC/Photoshop (APP13), APP12 and COM comment segments
     * from a JPEG byte stream without decoding or recompressing image pixels. Returns null if
     * [bytes] is not a valid JPEG.
     */
    fun stripJpegMetadata(bytes: ByteArray): ByteArray? {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return null
        }
        val out = ByteArrayOutputStream(bytes.size)
        out.write(0xFF)
        out.write(0xD8)
        var pos = 2
        while (pos < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) return null
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= bytes.size) break
            val marker = bytes[pos].toInt() and 0xFF
            pos++
            // Start of Scan (0xDA) or End of Image (0xD9): copy remaining stream verbatim.
            if (marker == 0xDA) {
                out.write(0xFF)
                out.write(marker)
                out.write(bytes, pos, bytes.size - pos)
                return out.toByteArray()
            }
            if (marker == 0xD9) {
                out.write(0xFF)
                out.write(marker)
                return out.toByteArray()
            }
            // Standalone markers without payload (RST0..RST7, TEM, SOI).
            if (marker == 0x01 || marker in 0xD0..0xD8) {
                out.write(0xFF)
                out.write(marker)
                continue
            }
            if (pos + 2 > bytes.size) return null
            val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > bytes.size) return null
            val strip = marker == 0xE1 || marker == 0xEC || marker == 0xED || marker == 0xFE
            if (!strip) {
                out.write(0xFF)
                out.write(marker)
                out.write(bytes, pos, segLen)
            }
            pos += segLen
        }
        return out.toByteArray()
    }

    /** Strips EXIF/GPS/comment metadata from [uri] locally (lossless for JPEG, clean PNG for other formats). */
    suspend fun stripImageMetadata(ctx: Context, uri: Uri): Result<CleanImage> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read image stream.")
            val strippedJpeg = stripJpegMetadata(raw)
            if (strippedJpeg != null) {
                CleanImage(strippedJpeg, "image/jpeg", "jpg", lossless = true)
            } else {
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                    ?: throw IllegalStateException("Unsupported or unreadable image format.")
                val out = ByteArrayOutputStream()
                try {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                } finally {
                    bmp.recycle()
                }
                CleanImage(out.toByteArray(), "image/png", "png", lossless = false)
            }
        }
    }

    /** Saves a cleaned image into Download/RyuClean/ using MediaStore (API 29+) or public Downloads (API 26-28). */
    suspend fun saveCleanToDownloads(ctx: Context, baseName: String, clean: CleanImage): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val stem = baseName.substringBeforeLast('.').filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "image" }
            val filename = "${stem}-clean-${System.currentTimeMillis() / 1000}.${clean.extension}"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, filename)
                    put(MediaStore.Downloads.MIME_TYPE, clean.mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/RyuClean")
                }
                val dstUri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create file in Downloads/RyuClean.")
                ctx.contentResolver.openOutputStream(dstUri)?.use { it.write(clean.bytes) }
                    ?: throw IllegalStateException("Could not write cleaned image.")
                "Download/RyuClean/$filename"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RyuClean")
                dir.mkdirs()
                val dst = File(dir, filename)
                dst.writeBytes(clean.bytes)
                dst.absolutePath
            }
        }
    }

    suspend fun exif(ctx: Context, uri: Uri): Exif = withContext(Dispatchers.IO) {
        if (uri.scheme != android.content.ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrEmpty()) {
            return@withContext Exif("image", null, null, emptyList(), "Select an image from an Android content provider.")
        }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "image"
        try {
            ctx.contentResolver.openInputStream(uri)?.use { s ->
                val e = ExifInterface(s)
                val ll = FloatArray(2)
                val has = @Suppress("DEPRECATION") e.getLatLong(ll)
                Exif(
                    name, if (has) ll[0].toDouble() else null, if (has) ll[1].toDouble() else null,
                    EXIF_TAGS.mapNotNull { t -> e.getAttribute(t)?.takeIf { it.isNotBlank() }?.let { t to it } },
                )
            } ?: Exif(name, null, null, emptyList(), "Could not open the image")
        } catch (e: Exception) {
            Exif(name, null, null, emptyList(), e.message ?: e.toString())
        }
    }

    // ---------------------------------------------------------------- offline E.164 phone intelligence

    private val COUNTRY_CODES = linkedMapOf(
        "1" to "United States / Canada (NANP)",
        "7" to "Russia / Kazakhstan",
        "20" to "Egypt",
        "27" to "South Africa",
        "30" to "Greece",
        "31" to "Netherlands",
        "32" to "Belgium",
        "33" to "France",
        "34" to "Spain",
        "36" to "Hungary",
        "39" to "Italy",
        "40" to "Romania",
        "41" to "Switzerland",
        "43" to "Austria",
        "44" to "United Kingdom",
        "45" to "Denmark",
        "46" to "Sweden",
        "47" to "Norway",
        "48" to "Poland",
        "49" to "Germany",
        "51" to "Peru",
        "52" to "Mexico",
        "54" to "Argentina",
        "55" to "Brazil",
        "56" to "Chile",
        "57" to "Colombia",
        "60" to "Malaysia",
        "61" to "Australia",
        "62" to "Indonesia",
        "63" to "Philippines",
        "64" to "New Zealand",
        "65" to "Singapore",
        "66" to "Thailand",
        "81" to "Japan",
        "82" to "South Korea",
        "84" to "Vietnam",
        "86" to "China",
        "90" to "Turkey",
        "91" to "India",
        "92" to "Pakistan",
        "212" to "Morocco",
        "234" to "Nigeria",
        "254" to "Kenya",
        "351" to "Portugal",
        "353" to "Ireland",
        "354" to "Iceland",
        "358" to "Finland",
        "380" to "Ukraine",
        "420" to "Czechia",
        "852" to "Hong Kong",
        "886" to "Taiwan",
        "966" to "Saudi Arabia",
        "971" to "United Arab Emirates",
        "972" to "Israel",
    )

    private val NANP_TOLL_FREE = setOf("800", "833", "844", "855", "866", "877", "888")
    private val NANP_CANADA = setOf(
        "204", "226", "236", "249", "250", "289", "306", "343", "365", "403", "416", "418",
        "431", "437", "438", "450", "506", "514", "519", "579", "581", "587", "604", "613",
        "639", "647", "705", "709", "778", "780", "782", "807", "819", "825", "867", "873", "902", "905",
    )

    /** Pure offline E.164 phone number normalization, country detection, NANP check and formatting. */
    fun analyzePhone(raw: String): PhoneIntel {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val rawDigits = trimmed.filter { it.isDigit() }
        val normalizedDigits = when {
            hasPlus -> rawDigits
            rawDigits.startsWith("00") && rawDigits.length > 6 -> rawDigits.drop(2)
            rawDigits.length == 10 && rawDigits[0] in '2'..'9' -> "1$rawDigits" // assume NANP 10-digit
            else -> rawDigits
        }
        val e164 = if (normalizedDigits.isNotEmpty()) "+$normalizedDigits" else ""
        val isShortcode = !hasPlus && rawDigits.length in 3..6

        var cc: String? = null
        var country = "Unknown"
        if (!isShortcode && normalizedDigits.length >= 4) {
            for (len in 3 downTo 1) {
                val pref = normalizedDigits.take(len)
                val match = COUNTRY_CODES[pref]
                if (match != null) {
                    cc = pref
                    country = match
                    break
                }
            }
        }

        val subscriber = if (cc != null) normalizedDigits.drop(cc.length) else normalizedDigits
        var regionHint = if (cc != null) "Calling code +$cc" else "Unrecognized calling code"
        var category = if (isShortcode) "SMS / Service Shortcode" else "Standard / Subscriber"

        if (cc == "1" && subscriber.length == 10) {
            val npa = subscriber.substring(0, 3)
            val nxx = subscriber.substring(3, 6)
            when {
                npa in NANP_TOLL_FREE -> {
                    category = "NANP Toll-Free ($npa)"
                    regionHint = "North America Toll-Free"
                }
                npa == "900" -> {
                    category = "NANP Premium Rate (900)"
                    regionHint = "North America Premium"
                }
                npa == "555" || nxx == "555" -> {
                    category = "Fictional / Directory Assistance (555)"
                    regionHint = "NANP Area Code $npa"
                }
                npa in NANP_CANADA -> {
                    country = "Canada (NANP)"
                    regionHint = "Canada · Area code $npa"
                }
                else -> {
                    country = "United States / NANP"
                    regionHint = "NANP Area code $npa"
                }
            }
        } else if (isShortcode) {
            country = "Local Shortcode"
            regionHint = "${rawDigits.length}-digit shortcode"
        }

        val validLen = if (isShortcode) true else normalizedDigits.length in 7..15
        val lengthNote = when {
            isShortcode -> "Shortcode (${rawDigits.length} digits)"
            normalizedDigits.length < 7 -> "Too short for E.164 (${normalizedDigits.length} digits; min 7)"
            normalizedDigits.length > 15 -> "Exceeds E.164 max 15 digits (${normalizedDigits.length})"
            cc == "1" && subscriber.length != 10 -> "NANP numbers require 10 subscriber digits (got ${subscriber.length})"
            else -> "Valid E.164 length (${normalizedDigits.length} digits)"
        }

        val intlFormat = when {
            isShortcode -> rawDigits
            cc == "1" && subscriber.length == 10 ->
                "+1 (${subscriber.substring(0, 3)}) ${subscriber.substring(3, 6)}-${subscriber.substring(6)}"
            cc != null && subscriber.isNotEmpty() ->
                "+$cc ${subscriber.chunked(3).joinToString(" ")}"
            else -> e164
        }
        val rfc3966 = if (isShortcode) "tel:$rawDigits" else if (e164.isNotEmpty()) "tel:$e164" else ""

        return PhoneIntel(
            raw = raw,
            e164 = e164,
            digitsOnly = normalizedDigits,
            countryCode = cc,
            countryName = country,
            regionHint = regionHint,
            category = category,
            validLength = validLen && !(cc == "1" && subscriber.length != 10),
            lengthNote = lengthNote,
            internationalFormat = intlFormat,
            rfc3966 = rfc3966,
        )
    }

    data class AuditItem(val label: String, val value: String, val warn: Boolean = false)

    suspend fun audit(ctx: Context, model: AppModel): List<AuditItem> {
        val props = Root.runReadOnly(
            "getenforce 2>/dev/null; for p in ro.kaeru.name ro.kaeru.version ro.lineage.version " +
                "ro.boot.verifiedbootstate ro.boot.flash.locked ro.boot.vbmeta.device_state " +
                "ro.debuggable ro.adb.secure; do echo \"\$p=\$(getprop \$p 2>/dev/null)\"; done; " +
                "echo \"adb_enabled=\$(settings get global adb_enabled 2>/dev/null)\"", 20,
        )
        val lines = props.out.lines()
        val p = lines.drop(1).mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 } }
            .associate { it[0] to it[1].trim() }
        val root = model.rootOk.value == true
        val shizuku = if (!root) ShizukuBridge.statusAsync(ctx) else null
        val selinux = lines.firstOrNull()?.trim().orEmpty().ifEmpty { "unknown" }
        val adb = p["adb_enabled"]?.takeIf { it == "0" || it == "1" }?.let { it == "1" }
            ?: runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 }.getOrDefault(false)
        val listening = sockets().getOrNull()?.count { it.state == "LISTEN" || it.proto.startsWith("udp") }
        val romLabel = when {
            !p["ro.kaeru.name"].isNullOrBlank() -> "${p["ro.kaeru.name"]} ${p["ro.kaeru.version"].orEmpty()}".trim()
            !p["ro.lineage.version"].isNullOrBlank() -> "LineageOS ${p["ro.lineage.version"]}"
            else -> "${Build.MANUFACTURER} ${Build.DISPLAY}"
        }
        val vbState = p["ro.boot.verifiedbootstate"].orEmpty().ifBlank { "?" }
        val lockStr = when (p["ro.boot.flash.locked"]) {
            "1" -> "locked"
            "0" -> "unlocked"
            else -> "unknown"
        }
        return buildList {
            add(AuditItem("ROM / OS", romLabel))
            add(AuditItem("Android / patch", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), " +
                "security patch ${Build.VERSION.SECURITY_PATCH}"))
            add(AuditItem("Kernel", System.getProperty("os.version") ?: "?"))
            if (root) {
                add(AuditItem("Privilege", "Root granted to RyuHeart (uid 0)", false))
            } else {
                val shizTxt = when (shizuku?.state) {
                    ShizukuState.READY -> "Rootless PRoot + Shizuku (uid=${shizuku.uid})"
                    ShizukuState.NEED_PERMISSION -> "Rootless PRoot (Shizuku needs authorization)"
                    ShizukuState.STOPPED -> "Rootless PRoot (Shizuku stopped)"
                    else -> "Rootless PRoot (no root required)"
                }
                add(AuditItem("Mode", shizTxt, false))
            }
            add(AuditItem("SELinux", selinux, !selinux.equals("Enforcing", true) && selinux != "unknown"))
            add(AuditItem("Verified boot", "$vbState, bootloader $lockStr", vbState != "green" && vbState != "?"))
            add(AuditItem("Debuggable build", if (p["ro.debuggable"] == "1") "yes (userdebug)" else "no", p["ro.debuggable"] == "1"))
            add(AuditItem("USB debugging", if (adb) "on" else "off", adb))
            add(AuditItem("Listening sockets", listening?.toString() ?: "authorize Shizuku (or root) to inspect"))
            for (c in Chroot.values()) {
                val s = model.status[c]
                add(AuditItem("${c.label} ${if (root) "chroot" else "PRoot"}", when {
                    s == null -> "checking…"
                    !s.exists -> "not bootstrapped"
                    else -> (if (root) (if (s.mounted) "mounted" else "not mounted") else "ready") +
                        (if (s.packages >= 0) ", ${s.packages} packages" else "")
                }, false))
            }
            add(AuditItem("Device", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), board ${Build.BOARD}"))
            add(AuditItem("Fingerprint", Build.FINGERPRINT))
        }
    }
}

// ------------------------------------------------------------------------------- UI

@Composable
fun ReconScreen(model: AppModel) {
    var showUtils by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ChoiceChips(
            RECON_TABS.indices.toList(), model.reconTab.value, { RECON_TABS[it] },
            Modifier.padding(horizontal = 16.dp).padding(top = 8.dp),
        ) { model.reconTab.value = it }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            when (model.reconTab.value) {
                0 -> DomainTab(model, onOpenUtils = { showUtils = true })
                1 -> ExifTab(model)
                2 -> PhoneTab(model)
                3 -> SocketsTab()
                4 -> {
                    LanAccessNotice("Without it, scans of your own network find nothing.")
                    PortsTab(model)
                }
                6 -> WirelessSuiteTab()
                else -> AuditTab(model)
            }
        }
    }
    if (showUtils) OfflineUtilityDialog(model) { showUtils = false }
}

/** Opens the built-in Wireless/RF suite (formerly the separate KaeruRecon app). */
@Composable
private fun WirelessSuiteTab() {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HeroPanel(
            eyebrow = "WIRELESS & RF RECON SUITE",
            title = "Spectrum, BLE Radar & Cell Intel",
            body = "Wi-Fi spectrum and security survey, BLE tracker radar (AirTag, Tile, SmartTag, Flipper), " +
                "cell tower and 2G downgrade inspector, GNSS constellation monitor and LAN banner recon.",
            accent = KaeruTokens.Amber,
        ) {
            FeatureTile(
                icon = Icons.Default.Radar,
                title = "Open Wireless & RF suite",
                subtitle = "Launch KaeruRecon with live radar plots, spectrum charts and signal bars",
                accent = KaeruTokens.Amber,
                onClick = {
                    ctx.startActivity(Intent().setClassName(ctx, "org.froggerpro.recon.MainActivity"))
                },
            )
        }
    }
}

@Composable
private fun ReconCardHeader(icon: ImageVector, title: String, accent: Color = KaeruTokens.Emerald, badge: String? = null, badgeColor: Color = accent) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
        }
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (badge != null) StatusPill(badge, badgeColor)
    }
}

@Composable
private fun InfoCard(title: String, highlight: Boolean = false, content: @Composable () -> Unit) {
    Panel(title, tone = if (highlight) Tone.GOOD else null) {
        content()
    }
}

@Composable
private fun Mono(text: String, color: Color = Color.Unspecified) =
    Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun TargetField(model: AppModel, label: String) = OutlinedTextField(
    value = model.reconTarget.value, onValueChange = { model.reconTarget.value = it },
    label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(18.dp)) },
    trailingIcon = if (model.reconTarget.value.isNotEmpty()) {
        {
            IconButton(onClick = { model.reconTarget.value = "" }) {
                Icon(Icons.Default.Close, contentDescription = "Clear target", modifier = Modifier.size(18.dp))
            }
        }
    } else null,
)

private fun copyReconText(ctx: Context, label: String, text: String) {
    org.froggerpro.common.copyText(ctx, label, text)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DomainTab(model: AppModel, onOpenUtils: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var dns by remember { mutableStateOf<Recon.Dns?>(null) }
    var doh by remember { mutableStateOf<Recon.DohReport?>(null) }
    var http by remember { mutableStateOf<Recon.Http?>(null) }
    var resolver by remember { mutableStateOf(Recon.DohResolver.QUAD9) }
    var selectedTypes by remember {
        mutableStateOf(setOf(Recon.DnsRecordType.A, Recon.DnsRecordType.AAAA, Recon.DnsRecordType.MX, Recon.DnsRecordType.TXT, Recon.DnsRecordType.DMARC))
    }
    var httpMethod by remember { mutableStateOf("HEAD") }
    var followRedirects by remember { mutableStateOf(true) }

    val target = model.reconTarget.value.trim()
    val savedTarget = model.vars["TARGET"].orEmpty().trim()
    val presets = remember(savedTarget) {
        buildList {
            if (savedTarget.isNotBlank()) add(savedTarget)
            add("example.com")
            add("1.1.1.1")
            add("github.com")
        }.distinct()
    }
    var started by remember { mutableStateOf(false) }

    TargetField(model, "Domain, IP or URL")

    // Quick-preset chips
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Presets:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (preset in presets) {
            AssistChip(
                onClick = { model.reconTarget.value = preset },
                label = { Text(preset, fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
            )
        }
    }

    // DoH resolver + HTTP method quick selectors.
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("DoH:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (r in Recon.DohResolver.values()) {
            FilterChip(selected = resolver == r, onClick = { resolver = r }, label = { Text(r.label) })
        }
        AssistChip(
            onClick = onOpenUtils,
            leadingIcon = { Icon(Icons.Default.Build, null, Modifier.size(16.dp)) },
            label = { Text("Offline Utils") },
        )
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Records:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val selectable = listOf(
            Recon.DnsRecordType.A, Recon.DnsRecordType.AAAA, Recon.DnsRecordType.MX,
            Recon.DnsRecordType.NS, Recon.DnsRecordType.TXT, Recon.DnsRecordType.CNAME,
            Recon.DnsRecordType.SOA, Recon.DnsRecordType.CAA, Recon.DnsRecordType.DMARC,
        )
        for (rt in selectable) {
            val isOn = rt in selectedTypes
            FilterChip(
                selected = isOn,
                onClick = {
                    selectedTypes = if (isOn && selectedTypes.size > 1) selectedTypes - rt else selectedTypes + rt
                },
                label = { Text(rt.label) },
            )
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(selected = httpMethod == "HEAD", onClick = { httpMethod = "HEAD" }, label = { Text("HEAD") })
        FilterChip(selected = httpMethod == "GET", onClick = { httpMethod = "GET" }, label = { Text("GET") })
        FilterChip(
            selected = followRedirects,
            onClick = { followRedirects = !followRedirects },
            label = { Text(if (followRedirects) "Redirects: Follow" else "Redirects: Stop") },
        )
    }

    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy && target.isNotEmpty(), modifier = Modifier.weight(1f), onClick = {
            busy = true
            started = true
            dns = null; doh = null; http = null
            scope.launch {
                try {
                    val d = async<Recon.Dns> { Recon.dns(target) }
                    val qDoh = async<Recon.DohReport> { Recon.dohQuery(target, resolver, selectedTypes) }
                    val h = async<Recon.Http> { Recon.http(target, httpMethod, followRedirects) }
                    dns = d.await()
                    doh = qDoh.await()
                    http = h.await()
                } finally {
                    busy = false
                }
            }
        }) { Text(stringResource(R.string.dns_http_tls)) }
        OutlinedButton(enabled = target.isNotEmpty(), onClick = {
            model.run(Chroot.KALI, "whois ${Recon.host(target)}", "whois " + q(Recon.host(target)))
        }) { Text(stringResource(R.string.whois)) }
        OutlinedButton(enabled = target.isNotEmpty(), onClick = {
            model.run(Chroot.KALI, "nmap ${Recon.host(target)}", "nmap -sV -T4 " + q(Recon.host(target)))
        }) { Text(stringResource(R.string.nmap)) }
    }
    if (started || busy || dns != null || doh != null || http != null) {
        Spacer(Modifier.height(8.dp))
        ScanPipeline(
            steps = listOf(
                ScanStep(
                    "System DNS",
                    when {
                        dns?.error != null -> StepState.FAILED
                        dns != null -> StepState.DONE
                        busy -> StepState.RUNNING
                        else -> StepState.PENDING
                    },
                ),
                ScanStep(
                    "DoH (${resolver.label})",
                    when {
                        doh != null && doh!!.records.isEmpty() && doh!!.errors.isNotEmpty() -> StepState.FAILED
                        doh != null -> StepState.DONE
                        busy -> StepState.RUNNING
                        else -> StepState.PENDING
                    },
                ),
                ScanStep(
                    "HTTP ($httpMethod)",
                    when {
                        http?.error != null -> StepState.FAILED
                        http != null -> StepState.DONE
                        busy -> StepState.RUNNING
                        else -> StepState.PENDING
                    },
                ),
                ScanStep(
                    "TLS Cert",
                    when {
                        http?.tls?.isNotEmpty() == true -> StepState.DONE
                        http != null && http!!.error != null -> StepState.FAILED
                        http != null -> StepState.PENDING
                        busy -> StepState.RUNNING
                        else -> StepState.PENDING
                    },
                ),
            ),
        )
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (dns == null && doh == null && http == null && !busy) {
                item(key = "hero") {
                    HeroPanel(
                        eyebrow = stringResource(R.string.recon_hero_eyebrow),
                        title = stringResource(R.string.recon_hero_title),
                        body = stringResource(R.string.recon_hero_body),
                        accent = MaterialTheme.colorScheme.primary,
                    ) {
                        FeatureTile(
                            icon = Icons.Default.TravelExplore,
                            title = stringResource(R.string.recon_osint_title),
                            subtitle = stringResource(R.string.recon_osint_sub),
                            accent = KaeruTokens.Violet,
                            onClick = {
                                if (!KaeruIntents.openInOsint(ctx, target)) {
                                    model.message.value = ctx.getString(R.string.recon_osint_missing)
                                }
                            },
                        )
                    }
                }
            }
            if (dns != null || doh != null || http != null) {
                item(key = "handoff") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        dns?.addresses?.size?.let { n ->
                            StatusPill(stringResource(R.string.recon_n_addresses, n), MaterialTheme.colorScheme.primary)
                        }
                        http?.takeIf { it.error == null }?.let { h ->
                            StatusPill("HTTP ${h.code}", if (h.code in 200..399) KaeruTokens.Emerald else KaeruTokens.Amber)
                        }
                        http?.grade?.let { g ->
                            val gradeColor = when (g.grade) {
                                "A+", "A" -> KaeruTokens.Emerald
                                "B", "C" -> KaeruTokens.Amber
                                else -> MaterialTheme.colorScheme.error
                            }
                            StatusPill("Headers ${g.grade} (${g.score}/100)", gradeColor)
                        }
                        AssistChip(
                            onClick = {
                                val note = buildString {
                                    http?.grade?.let { appendLine("HTTP ${http?.code} · Security Header Grade: ${it.grade} (${it.score}/100)") }
                                    dns?.addresses?.takeIf { it.isNotEmpty() }?.let { appendLine("IPs: ${it.joinToString(", ")}") }
                                }.trim().ifBlank { null }
                                model.sendTargetToRedBoard(target, "Recon snapshot", note)
                            },
                            label = { Text("Add to Red Board") },
                        )
                        AssistChip(
                            onClick = {
                                if (!KaeruIntents.openInOsint(ctx, target)) model.message.value = ctx.getString(R.string.recon_osint_missing)
                            },
                            label = { Text(stringResource(R.string.recon_open_osint)) },
                        )
                    }
                }
            }
            doh?.let { report ->
                item(key = "doh") {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        val totalRecs = report.records.values.sumOf { it.size }
                        ReconCardHeader(Icons.Default.Dns, "DoH Records · ${report.resolver.label}", KaeruTokens.Cyan, "$totalRecs REC")
                        Spacer(Modifier.height(8.dp))
                        if (report.records.isEmpty() && report.errors.isEmpty()) {
                            Text("No records returned for selected types.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        for ((typeLabel, recs) in report.records) {
                            Spacer(Modifier.height(6.dp))
                            StatusPill(typeLabel, KaeruTokens.Cyan)
                            Spacer(Modifier.height(4.dp))
                            for (r in recs) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF070B0F))
                                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(r.data, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                                    StatusPill("${r.ttl}s", KaeruTokens.SlateMuted)
                                }
                            }
                        }
                        for (err in report.errors) {
                            Text(err, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            dns?.let { d ->
                item(key = "sysdns") {
                    KaeruCard(accent = if (d.error != null) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                        ReconCardHeader(
                            Icons.Default.Hub,
                            "System DNS",
                            if (d.error != null) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            if (d.error != null) "ERR" else "${d.addresses.size} IP",
                        )
                        Spacer(Modifier.height(6.dp))
                        KvRow("Host", d.host)
                        d.error?.let {
                            Text(it, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall)
                        } ?: run {
                            if (d.canonical.isNotEmpty() && d.canonical != d.host && d.canonical !in d.addresses) {
                                KvRow("Canonical", d.canonical)
                            }
                            d.addresses.forEach { ip ->
                                KvRow(
                                    d.reverse[ip] ?: "Address",
                                    ip,
                                    KaeruTokens.Emerald,
                                    onCopy = { copyReconText(ctx, "IP Address", ip) },
                                )
                            }
                        }
                    }
                }
            }
            http?.grade?.let { g ->
                val gradeColor = when (g.grade) {
                    "A+", "A" -> KaeruTokens.Emerald
                    "B", "C" -> KaeruTokens.Amber
                    else -> KaeruTokens.Crimson
                }
                item(key = "grade") {
                    KaeruCard(accent = gradeColor) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ScoreRing(
                                score = g.score,
                                label = "GRADE ${g.grade}",
                                color = gradeColor,
                                size = 86.dp,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Security Header Audit", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    "${g.checks.count { it.status == Recon.HeaderStatus.PASS }} pass · " +
                                        "${g.checks.count { it.status == Recon.HeaderStatus.WARN }} warn · " +
                                        "${g.checks.count { it.status == Recon.HeaderStatus.FAIL }} fail",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        for (chk in g.checks) {
                            val col = when (chk.status) {
                                Recon.HeaderStatus.PASS -> KaeruTokens.Emerald
                                Recon.HeaderStatus.WARN -> KaeruTokens.Amber
                                Recon.HeaderStatus.FAIL -> KaeruTokens.Crimson
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(col.copy(alpha = 0.08f))
                                    .border(1.dp, col.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusPill(chk.status.name, col)
                                Column(Modifier.weight(1f)) {
                                    Text(chk.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text(chk.detail, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (g.leaks.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            StatusPill("STACK DISCLOSURE", KaeruTokens.Amber)
                            g.leaks.forEach { (k, v) -> KvRow(k, v, KaeruTokens.Amber) }
                        }
                    }
                }
            }
            http?.let { h ->
                item(key = "http") {
                    val codeColor = when {
                        h.error != null -> KaeruTokens.Crimson
                        h.code in 200..299 -> KaeruTokens.Emerald
                        h.code in 300..399 -> KaeruTokens.Cyan
                        else -> KaeruTokens.Amber
                    }
                    KaeruCard(accent = codeColor) {
                        ReconCardHeader(
                            Icons.Default.Http,
                            "HTTP (${h.method})",
                            codeColor,
                            if (h.error != null) "ERR" else "${h.code}",
                        )
                        Spacer(Modifier.height(6.dp))
                        KvRow("URL", h.url)
                        if (h.redirects.isNotEmpty()) {
                            Text("Redirect chain (${h.redirects.size} hop${if (h.redirects.size == 1) "" else "s"})", style = MaterialTheme.typography.labelSmall, color = KaeruTokens.Cyan)
                            h.redirects.forEach { hop -> Mono("↳ $hop", KaeruTokens.Cyan) }
                        }
                        h.error?.let { Text(it, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall) }
                            ?: Text("${h.code} ${h.message}", fontWeight = FontWeight.SemiBold, color = codeColor)
                        Spacer(Modifier.height(4.dp))
                        h.headers.forEach { (k, v) ->
                            KvRow(k, v)
                            HorizontalDivider(color = KaeruTokens.BorderSubtle)
                        }
                    }
                }
            }
            http?.tls?.takeIf { it.isNotEmpty() }?.let { tls ->
                item(key = "tls") {
                    KaeruCard(accent = KaeruTokens.Violet) {
                        ReconCardHeader(Icons.Default.Lock, "TLS Certificate", KaeruTokens.Violet, "HTTPS")
                        Spacer(Modifier.height(6.dp))
                        tls.forEach { (k, v) ->
                            KvRow(k, v)
                            HorizontalDivider(color = KaeruTokens.BorderSubtle)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExifTab(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Recon.Exif?>(null) }
    var stripping by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Recon.CleanImage?>(null) }
    val image = model.reconImage.value
    LaunchedEffect(image) { result = image?.let { Recon.exif(ctx, it) } }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) model.reconImage.value = uri
    }
    val createCleanDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dstUri ->
        val clean = pendingSave
        pendingSave = null
        if (dstUri != null && clean != null) {
            scope.launch(Dispatchers.IO) {
                val res = runCatching {
                    ctx.contentResolver.openOutputStream(dstUri)?.use { it.write(clean.bytes) }
                        ?: throw IllegalStateException("Could not open destination file.")
                }
                withContext(Dispatchers.Main) {
                    model.message.value = res.fold(
                        onSuccess = {
                            if (clean.lossless) "Saved lossless EXIF-stripped JPEG."
                            else "Saved metadata-stripped PNG copy."
                        },
                        onFailure = { "Save failed: ${it.message}" },
                    )
                }
            }
        }
    }

    Button({ pick.launch("image/*") }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pick_an_image)) }
    Text(
        stringResource(R.string.or_share_an_image_to_ryuheart_from_any_a),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    if (image != null) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                enabled = !stripping,
                modifier = Modifier.weight(1f),
                onClick = {
                    stripping = true
                    scope.launch {
                        val stripped = Recon.stripImageMetadata(ctx, image)
                        stripped.onSuccess { clean ->
                            val saved = Recon.saveCleanToDownloads(ctx, result?.name ?: "image", clean)
                            model.message.value = saved.fold(
                                onSuccess = { path ->
                                    val mode = if (clean.lossless) "lossless JPEG" else "clean PNG"
                                    "Stripped EXIF ($mode) → $path"
                                },
                                onFailure = { "Save failed: ${it.message}" },
                            )
                        }.onFailure { err ->
                            model.message.value = "Strip EXIF failed: ${err.message}"
                        }
                        stripping = false
                    }
                },
            ) {
                Icon(Icons.Default.CleaningServices, null, Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Strip → Download/RyuClean", maxLines = 1)
            }
            OutlinedButton(
                enabled = !stripping,
                onClick = {
                    stripping = true
                    scope.launch {
                        val stripped = Recon.stripImageMetadata(ctx, image)
                        stripping = false
                        stripped.onSuccess { clean ->
                            pendingSave = clean
                            val stem = (result?.name ?: "image").substringBeforeLast('.')
                            createCleanDoc.launch("${stem}-clean.${clean.extension}")
                        }.onFailure { err ->
                            model.message.value = "Strip EXIF failed: ${err.message}"
                        }
                    }
                },
            ) {
                Icon(Icons.Default.Download, null, Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text("Save As")
            }
        }
    }
    if (stripping) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
    Spacer(Modifier.height(8.dp))
    val r = result ?: return
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (r.lat != null && r.lon != null) item {
                KaeruCard(accent = KaeruTokens.Amber) {
                    ReconCardHeader(Icons.Default.LocationOn, "Location found", KaeruTokens.Amber, "GPS")
                    Spacer(Modifier.height(6.dp))
                    KvRow("Coordinates", "%.6f, %.6f".format(r.lat, r.lon), KaeruTokens.Amber)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton({
                        try {
                            ctx.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("geo:${r.lat},${r.lon}?q=${r.lat},${r.lon}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        } catch (_: ActivityNotFoundException) {
                            model.message.value = "No maps app installed to open coordinates (${"%.6f".format(r.lat)}, ${"%.6f".format(r.lon)})."
                        }
                    }) { Text(stringResource(R.string.open_in_maps)) }
                }
            }
            item {
                KaeruCard {
                    ReconCardHeader(Icons.Default.Image, r.name, KaeruTokens.Cyan, "${r.tags.size} TAGS")
                    Spacer(Modifier.height(6.dp))
                    r.error?.let { Text(it, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall) }
                    if (r.tags.isEmpty() && r.error == null) Text(stringResource(R.string.no_exif_metadata_stripped_or_not_a_camer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    r.tags.forEach { (k, v) ->
                        KvRow(k, v)
                        HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneTab(model: AppModel) {
    val ctx = LocalContext.current
    var number by remember { mutableStateOf(model.vars["PHONE"].orEmpty()) }
    val intel = remember(number) { if (number.isNotBlank()) Recon.analyzePhone(number) else null }

    OutlinedTextField(
        number,
        { number = it },
        label = { Text(stringResource(R.string.phone_number_international_e_g_155512345)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = number.isNotBlank(),
            modifier = Modifier.weight(1f),
            onClick = {
                val n = q((intel?.e164?.takeIf { it.isNotBlank() } ?: number.trim()))
                model.run(
                    Chroot.KALI, "PhoneInfoga", "command -v phoneinfoga >/dev/null || " +
                        "{ echo 'phoneinfoga is not installed in Kali: apt install phoneinfoga'; exit 127; }; " +
                        "phoneinfoga scan -n $n",
                )
            },
        ) { Text("PhoneInfoga (Kali)") }
        OutlinedButton(
            enabled = intel != null && intel.e164.isNotBlank(),
            onClick = {
                val target = intel?.e164 ?: number.trim()
                if (!KaeruIntents.openInOsint(ctx, target)) {
                    model.message.value = ctx.getString(R.string.recon_osint_missing)
                }
            },
        ) { Text("Kaeru OSINT") }
    }

    Spacer(Modifier.height(10.dp))
    if (intel == null) {
        InfoCard("Offline E.164 Phone Intelligence") {
            Text(
                "Enter any international or local phone number above for instant offline E.164 normalization, " +
                    "country calling code lookup (50+ countries), NANP area-code & toll-free detection, " +
                    "length validation, and RFC 3966 formatting — zero chroot or network needed.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        return
    }

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                KaeruCard(accent = if (intel.validLength) KaeruTokens.Emerald else KaeruTokens.Amber) {
                    ReconCardHeader(
                        Icons.Default.Phone,
                        "Offline E.164 Analysis",
                        if (intel.validLength) KaeruTokens.Emerald else KaeruTokens.Amber,
                        if (intel.validLength) "VALID E.164" else "CHECK",
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(intel.countryName, KaeruTokens.Cyan)
                        AssistChip(
                            onClick = {
                                copyReconText(ctx, "E.164 Phone", intel.e164)
                                model.message.value = "Copied ${intel.e164}."
                            },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp)) },
                            label = { Text("Copy E.164") },
                        )
                        AssistChip(
                            onClick = {
                                model.setVar("PHONE", intel.e164)
                                model.message.value = "Saved \$PHONE=${intel.e164}."
                            },
                            label = { Text("Set \$PHONE") },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    KvRow("E.164", intel.e164.ifEmpty { "—" }, onCopy = if (intel.e164.isNotBlank()) { { copyReconText(ctx, "E.164", intel.e164) } } else null)
                    KvRow("International", intel.internationalFormat.ifEmpty { "—" })
                    KvRow("RFC 3966 URI", intel.rfc3966.ifEmpty { "—" })
                    KvRow("Country / CC", "${intel.countryName} (${intel.countryCode?.let { "+$it" } ?: "none"})")
                    KvRow("Region hint", intel.regionHint)
                    KvRow("Category", intel.category)
                    KvRow("Validation", intel.lengthNote, if (intel.validLength) KaeruTokens.Emerald else KaeruTokens.Amber)
                }
            }
        }
    }
}

@Composable
private fun SocketsTab() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf<Result<List<Recon.Sock>>?>(null) }
    var filter by remember { mutableStateOf(Recon.SocketFilter.ALL) }
    var query by remember { mutableStateOf("") }

    fun refresh() { busy = true; scope.launch { list = Recon.sockets(); busy = false } }
    LaunchedEffect(Unit) { refresh() }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sockets_on_this_phone), style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
        OutlinedButton({ refresh() }, enabled = !busy) { Text(stringResource(R.string.refresh)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    list?.exceptionOrNull()?.let { Text(it.message ?: "failed", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
    val socks = list?.getOrNull() ?: return

    val listenCount = remember(socks) { socks.count { it.state.equals("LISTEN", ignoreCase = true) } }
    val estCount = remember(socks) { socks.count { it.state.equals("ESTABLISHED", ignoreCase = true) } }
    val udpCount = remember(socks) { socks.count { it.proto.startsWith("udp", ignoreCase = true) } }
    val filtered = remember(socks, filter, query) { Recon.filterSockets(socks, filter, query) }

    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MetricTile("Total", "${socks.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
        MetricTile("LISTEN", "$listenCount", KaeruTokens.Amber, modifier = Modifier.weight(1f))
        MetricTile("ESTAB", "$estCount", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
        MetricTile("UDP", "$udpCount", KaeruTokens.Violet, modifier = Modifier.weight(1f))
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (f in Recon.SocketFilter.values()) {
            FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
        }
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { query = "" }) {
                    Icon(Icons.Default.Close, "Clear search", Modifier.size(18.dp))
                }
            }
        } else null,
        placeholder = { Text("Search port, IP, state or process/UID…") },
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )

    Text(
        "Showing ${filtered.size} of ${socks.size} sockets",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered) { s ->
                val stateColor = when {
                    s.state.equals("LISTEN", true) -> KaeruTokens.Amber
                    s.state.equals("ESTABLISHED", true) -> KaeruTokens.Emerald
                    s.proto.startsWith("udp", true) -> KaeruTokens.Violet
                    else -> KaeruTokens.SlateMuted
                }
                KaeruCard(accent = stateColor) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(s.proto.uppercase(), if (s.proto.startsWith("udp", true)) KaeruTokens.Violet else KaeruTokens.Cyan)
                        StatusPill(s.state.ifEmpty { "UDP" }, stateColor)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF070B0F))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("${s.local}  →  ${s.remote}", fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                    }
                    if (s.program.isNotBlank() && s.program != "-") {
                        Spacer(Modifier.height(4.dp))
                        Text(s.program, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortsTab(model: AppModel) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var profile by remember { mutableStateOf(Recon.PortProfile.COMMON_28) }
    var spec by remember { mutableStateOf("") }
    var timeoutMs by remember { mutableIntStateOf(700) }
    var grabBanner by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Recon.Port>?>(null) }
    var showClosed by remember { mutableStateOf(false) }

    val target = model.reconTarget.value.trim()
    val ports = if (profile == Recon.PortProfile.CUSTOM) Recon.parsePorts(spec) else profile.ports
    val savedTarget = model.vars["TARGET"].orEmpty().trim()
    val portPresets = remember(savedTarget) {
        buildList {
            if (savedTarget.isNotBlank()) add(savedTarget)
            add("127.0.0.1")
            add("example.com")
        }.distinct()
    }

    TargetField(model, "Target IP or host")

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Presets:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (preset in portPresets) {
            AssistChip(
                onClick = { model.reconTarget.value = preset },
                label = { Text(preset, fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
            )
        }
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (p in Recon.PortProfile.values()) {
            FilterChip(selected = profile == p, onClick = { profile = p }, label = { Text(p.label) })
        }
    }

    if (profile == Recon.PortProfile.CUSTOM) {
        OutlinedTextField(
            spec,
            { spec = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            label = { Text(stringResource(R.string.ports_empty_1_s_common_or_22_80_8000_810, Recon.COMMON_PORTS.size)) },
            isError = ports == null,
        )
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Timeout:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (ms in listOf(400, 700, 1500)) {
            FilterChip(selected = timeoutMs == ms, onClick = { timeoutMs = ms }, label = { Text("${ms}ms") })
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.heightIn(min = TOUCH)
                .toggleable(value = grabBanner, role = SemanticsRole.Switch, onValueChange = { grabBanner = it }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Banners", style = MaterialTheme.typography.labelSmall)
            Switch(checked = grabBanner, onCheckedChange = null)
        }
    }

    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = !busy && target.isNotEmpty() && ports != null && ports.isNotEmpty(),
            modifier = Modifier.weight(1f),
            onClick = {
                busy = true
                scope.launch {
                    results = Recon.scan(target, ports!!, timeoutMs = timeoutMs, grabBanner = grabBanner)
                    busy = false
                }
            },
        ) { Text(if (busy) "Scanning ${ports?.size ?: 0} ports…" else "Scan ${ports?.size ?: 0} ports") }
        OutlinedButton({ showClosed = !showClosed }) { Text(if (showClosed) "Open only" else "Show all") }
    }
    if (busy || results != null) {
        Spacer(Modifier.height(8.dp))
        ScanPipeline(
            steps = listOf(
                ScanStep("Resolve", if (busy || results != null) StepState.DONE else StepState.PENDING),
                ScanStep("TCP Scan", if (busy) StepState.RUNNING else if (results != null) StepState.DONE else StepState.PENDING),
                ScanStep(
                    "Banners",
                    when {
                        !grabBanner -> StepState.PENDING
                        busy -> StepState.RUNNING
                        results != null -> StepState.DONE
                        else -> StepState.PENDING
                    },
                ),
            ),
        )
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
    val r = results ?: return
    val openCount = r.count { it.open }
    val closedCount = r.size - openCount
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MetricTile("Open", "$openCount", if (openCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
        MetricTile("Closed", "$closedCount", KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
        MetricTile("Total", "${r.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
        MetricTile("Timeout", "${timeoutMs}ms", KaeruTokens.Amber, modifier = Modifier.weight(1f))
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AssistChip(
            onClick = {
                val report = Recon.formatPortReport(target, r)
                copyReconText(ctx, "Port scan report", report)
                model.message.value = "Copied port scan report ($openCount open)."
            },
            leadingIcon = { Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp)) },
            label = { Text("Copy Report") },
        )
        AssistChip(
            onClick = {
                val report = Recon.formatPortReport(target, r)
                model.sendTargetToRedBoard(target, "TCP Port Scan ($openCount open)", report)
            },
            label = { Text("Send to Red Board") },
        )
    }
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(r.filter { showClosed || it.open }) { p ->
                val accent = if (p.open) KaeruTokens.Emerald else KaeruTokens.SlateMuted
                KaeruCard(accent = if (p.open) KaeruTokens.Emerald else null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Lan, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("${p.port}/tcp", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            if (p.service.isNotBlank()) Text(p.service, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill(if (p.open) "OPEN" else "CLOSED", accent)
                    }
                    if (p.banner.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF070B0F))
                                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(p.banner, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Cyan)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditTab(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Recon.AuditItem>?>(null) }
    fun refresh() { scope.launch { items = null; items = Recon.audit(ctx, model) } }
    LaunchedEffect(Unit) { refresh() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        SectionHeader(stringResource(R.string.device_audit), count = items?.size, accent = KaeruTokens.Emerald, modifier = Modifier.weight(1f))
        OutlinedButton({ model.refreshAll(); refresh() }) { Text(stringResource(R.string.refresh)) }
    }
    val list = items
    if (list == null) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)); return }
    val warnCount = list.count { it.warn }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MetricTile("Checks", "${list.size}", KaeruTokens.Cyan, Icons.Default.VerifiedUser, Modifier.weight(1f))
        MetricTile("Clean", "${list.size - warnCount}", KaeruTokens.Emerald, Icons.Default.CheckCircle, Modifier.weight(1f))
        MetricTile("Warnings", "$warnCount", if (warnCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald, Icons.Default.Warning, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list) { a ->
                val accent = if (a.warn) KaeruTokens.Amber else KaeruTokens.Emerald
                KaeruCard(accent = if (a.warn) KaeruTokens.Amber else null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            if (a.warn) Icons.Default.Warning else Icons.Default.Shield,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            KvRow(a.label, a.value, if (a.warn) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurface)
                        }
                        StatusPill(if (a.warn) "WARN" else "OK", accent)
                    }
                }
            }
        }
    }
}
