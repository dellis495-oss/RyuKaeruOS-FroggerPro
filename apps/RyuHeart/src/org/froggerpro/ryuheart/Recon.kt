// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Recon tab: OSINT and audit tools that run on Android itself (DNS, HTTP/TLS, EXIF, sockets,
// port scan, device audit), with one-tap hand-off to chroot tools (whois, nmap, PhoneInfoga).
// Ported from the RyuKaeruOS app (com.OSINT.ryukaeruos) into RyuHeart.
package org.froggerpro.ryuheart

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import org.froggerpro.common.FeatureTile
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import androidx.compose.ui.res.stringResource
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import org.froggerpro.ryuheart.Root.q
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection

val RECON_TABS = listOf("Domain / IP", "EXIF", "Phone", "Sockets", "Ports", "Audit", "Wireless / RF")
const val RECON_EXIF = 1

// ------------------------------------------------------------------------------- logic

object Recon {
    data class Dns(val host: String, val canonical: String, val addresses: List<String>,
                   val reverse: Map<String, String>, val error: String? = null)

    data class Http(val url: String, val code: Int = -1, val message: String = "",
                    val headers: List<Pair<String, String>> = emptyList(),
                    val tls: List<Pair<String, String>> = emptyList(), val error: String? = null)

    data class Sock(val proto: String, val local: String, val remote: String, val state: String,
                    val program: String)

    data class Port(val port: Int, val open: Boolean, val service: String)

    val COMMON_PORTS = linkedMapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "HTTP",
        110 to "POP3", 111 to "RPC", 135 to "MSRPC", 139 to "NetBIOS", 143 to "IMAP",
        443 to "HTTPS", 445 to "SMB", 993 to "IMAPS", 995 to "POP3S", 1433 to "MSSQL",
        1883 to "MQTT", 3306 to "MySQL", 3389 to "RDP", 5432 to "PostgreSQL", 5555 to "ADB",
        5900 to "VNC", 6379 to "Redis", 8080 to "HTTP-Alt", 8443 to "HTTPS-Alt",
        9200 to "Elasticsearch", 27017 to "MongoDB",
    )

    /** Host part of a URL, host, host:port or IP. */
    fun host(target: String): String = target.trim()
        .substringAfter("://").substringBefore('/').substringBefore('?')
        .let { if (it.startsWith("[")) it.substringAfter('[').substringBefore(']')
               else if (it.count { c -> c == ':' } == 1) it.substringBefore(':') else it }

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

    /** HEAD request with redirects; for https also the certificate chain (normal validation). */
    suspend fun http(target: String): Http = withContext(Dispatchers.IO) {
        val t = target.trim()
        val url = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        var c: HttpURLConnection? = null
        try {
            c = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"; connectTimeout = 6000; readTimeout = 6000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
            }
            val code = c.responseCode
            val headers = c.headerFields.filterKeys { it != null }
                .flatMap { (k, v) -> v.map { k!! to it } }.sortedBy { it.first.lowercase() }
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
            Http(c.url.toString(), code, c.responseMessage ?: "", headers, tls)
        } catch (e: Exception) {
            Http(url, error = (e.javaClass.simpleName + ": " + (e.message ?: "")).trim())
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
            val a = r[0].toIntOrNull() ?: return null
            val b = (if (r.size > 1) r[1].toIntOrNull() else a) ?: return null
            if (a !in 1..65535 || b !in a..65535) return null
            for (p in a..b) { out += p; if (out.size > cap) return null }
        }
        return out.toList()
    }

    suspend fun scan(target: String, ports: List<Int>): List<Port> = withContext(Dispatchers.IO) {
        val h = host(target)
        val gate = Semaphore(64)
        coroutineScope {
            ports.map { p ->
                async {
                    gate.withPermit {
                        val open = try {
                            Socket().use { it.connect(InetSocketAddress(h, p), 700); true }
                        } catch (_: Exception) { false }
                        Port(p, open, COMMON_PORTS[p] ?: "")
                    }
                }
            }.awaitAll()
        }
    }

    /** toybox netstat as root (`-tunap`, with PID/program) or via Shizuku (`-tuna`, all sockets). */
    suspend fun sockets(): Result<List<Sock>> {
        val isRoot = Root.isRootCached()
        val r = when {
            isRoot -> Root.run("netstat -tunap 2>&1", 30)
            ShizukuBridge.currentBinder() != null -> ShizukuBridge.run("netstat -tuna 2>&1", 30)
            else -> return Result.failure(Exception("Authorize Shizuku on the Chroots tab (or root) to inspect device sockets."))
        }
        if (!r.ok && r.out.isBlank()) return Result.failure(Exception((r.err + r.out).trim().ifEmpty { "netstat failed" }))
        val list = r.out.lines().mapNotNull { line ->
            val p = line.trim().split(Regex("\\s+"))
            if (p.size < 5 || !(p[0].startsWith("tcp") || p[0].startsWith("udp"))) return@mapNotNull null
            val tcp = p[0].startsWith("tcp")
            Sock(p[0], p[3], p[4], if (tcp) p.getOrElse(5) { "" } else "",
                 (if (tcp) p.drop(6) else p.drop(5)).joinToString(" "))
        }
        return Result.success(list.sortedWith(compareBy({ it.state != "LISTEN" }, { it.proto }, { it.local })))
    }

    data class Exif(val name: String, val lat: Double?, val lon: Double?,
                    val tags: List<Pair<String, String>>, val error: String? = null)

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
                Exif(name, if (has) ll[0].toDouble() else null, if (has) ll[1].toDouble() else null,
                     EXIF_TAGS.mapNotNull { t -> e.getAttribute(t)?.takeIf { it.isNotBlank() }?.let { t to it } })
            } ?: Exif(name, null, null, emptyList(), "Could not open the image")
        } catch (e: Exception) {
            Exif(name, null, null, emptyList(), e.message ?: e.toString())
        }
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
            !p["ro.kaeru.name"].isNullOrBlank() -> "${p["ro.kaeru.name"]} ${p["ro.kaeru.version"].orEmpty()} (LineageOS ${p["ro.lineage.version"] ?: "?"})".trim()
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
            add(AuditItem("Verified boot", "$vbState, bootloader $lockStr",
                vbState != "green" && vbState != "?"))
            add(AuditItem("Debuggable build", if (p["ro.debuggable"] == "1") "yes (userdebug)" else "no",
                p["ro.debuggable"] == "1"))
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
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = model.reconTab.value, edgePadding = 8.dp) {
            RECON_TABS.forEachIndexed { i, t ->
                Tab(model.reconTab.value == i, { model.reconTab.value = i }, text = { Text(t, maxLines = 1) })
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            when (model.reconTab.value) {
                0 -> DomainTab(model)
                1 -> ExifTab(model)
                2 -> PhoneTab(model)
                3 -> SocketsTab()
                4 -> PortsTab(model)
                6 -> WirelessSuiteTab()
                else -> AuditTab(model)
            }
        }
    }
}

/** Opens the built-in Wireless/RF suite (formerly the separate KaeruRecon app). */
@Composable
private fun WirelessSuiteTab() {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InfoCard("Wireless, RF, cellular, GNSS and LAN recon") {
            Text(
                "Wi-Fi spectrum and security survey, BLE tracker radar (AirTag, Tile, SmartTag, Flipper), " +
                    "cell tower and 2G downgrade inspector, GNSS constellation monitor and LAN banner recon.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(onClick = {
            ctx.startActivity(Intent().setClassName(ctx, "org.froggerpro.recon.MainActivity"))
        }, modifier = Modifier.fillMaxWidth()) { Text("Open Wireless & RF suite") }
    }
}

@Composable
private fun InfoCard(title: String, highlight: Boolean = false, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = if (highlight) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                 else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Mono(text: String, color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) =
    Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = color)

@Composable
private fun TargetField(model: AppModel, label: String) = OutlinedTextField(
    value = model.reconTarget.value, onValueChange = { model.reconTarget.value = it },
    label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun DomainTab(model: AppModel) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var dns by remember { mutableStateOf<Recon.Dns?>(null) }
    var http by remember { mutableStateOf<Recon.Http?>(null) }
    val target = model.reconTarget.value.trim()
    TargetField(model, "Domain, IP or URL")
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy && target.isNotEmpty(), modifier = Modifier.weight(1f), onClick = {
            busy = true
            dns = null; http = null
            scope.launch {
                try {
                    val d = async { Recon.dns(target) }; val h = async { Recon.http(target) }
                    dns = d.await(); http = h.await()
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
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    Spacer(Modifier.height(8.dp))
    val ctx = LocalContext.current
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (dns == null && http == null && !busy) {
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
            if (dns != null || http != null) {
                item(key = "osint_handoff") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dns?.addresses?.size?.let { n -> StatusPill(stringResource(R.string.recon_n_addresses, n), MaterialTheme.colorScheme.primary) }
                        http?.takeIf { it.error == null }?.let { h -> StatusPill("HTTP ${h.code}", if (h.code in 200..399) KaeruTokens.Emerald else KaeruTokens.Amber) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            if (!KaeruIntents.openInOsint(ctx, target)) model.message.value = ctx.getString(R.string.recon_osint_missing)
                        }) { Text(stringResource(R.string.recon_open_osint)) }
                    }
                }
            }
            dns?.let { d -> item { InfoCard("DNS") {
                Text(stringResource(R.string.host_1_s, d.host))
                d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) } ?: run {
                    if (d.canonical.isNotEmpty() && d.canonical != d.host && d.canonical !in d.addresses)
                        Text(stringResource(R.string.canonical_1_s, d.canonical))
                    d.addresses.forEach { ip -> Mono("• $ip" + (d.reverse[ip]?.let { "  ($it)" } ?: "")) }
                }
            } } }
            http?.let { h -> item { InfoCard("HTTP") {
                Text(h.url)
                h.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    ?: Text("${h.code} ${h.message}", fontWeight = FontWeight.SemiBold)
                h.headers.forEach { (k, v) -> Mono("$k: $v") }
            } } }
            http?.tls?.takeIf { it.isNotEmpty() }?.let { tls -> item { InfoCard("TLS") {
                tls.forEach { (k, v) -> Mono("$k: $v") }
            } } }
        }
    }
}

@Composable
private fun ExifTab(model: AppModel) {
    val ctx = LocalContext.current
    var result by remember { mutableStateOf<Recon.Exif?>(null) }
    val image = model.reconImage.value
    LaunchedEffect(image) { result = image?.let { Recon.exif(ctx, it) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) model.reconImage.value = uri
    }
    Button({ pick.launch("image/*") }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pick_an_image)) }
    Text(stringResource(R.string.or_share_an_image_to_ryuheart_from_any_a), style = MaterialTheme.typography.bodySmall,
         modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(8.dp))
    val r = result ?: return
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (r.lat != null && r.lon != null) item {
                InfoCard("Location found", highlight = true) {
                    Mono("%.6f, %.6f".format(r.lat, r.lon))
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
                InfoCard(r.name) {
                    r.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (r.tags.isEmpty() && r.error == null) Text(stringResource(R.string.no_exif_metadata_stripped_or_not_a_camer))
                    r.tags.forEach { (k, v) -> Mono("$k = $v") }
                }
            }
        }
    }
}

@Composable
private fun PhoneTab(model: AppModel) {
    var number by remember { mutableStateOf("") }
    OutlinedTextField(number, { number = it }, label = { Text(stringResource(R.string.phone_number_international_e_g_155512345)) },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(enabled = number.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp), onClick = {
        val n = q(number.trim())
        model.run(Chroot.KALI, "PhoneInfoga", "command -v phoneinfoga >/dev/null || " +
            "{ echo 'phoneinfoga is not installed in Kali: apt install phoneinfoga'; exit 127; }; " +
            "phoneinfoga scan -n $n")
    }) { Text(stringResource(R.string.scan_with_phoneinfoga_kali_opens_termina)) }
}

@Composable
private fun SocketsTab() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf<Result<List<Recon.Sock>>?>(null) }
    fun refresh() { busy = true; scope.launch { list = Recon.sockets(); busy = false } }
    LaunchedEffect(Unit) { refresh() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.sockets_on_this_phone), style = MaterialTheme.typography.titleMedium)
        OutlinedButton({ refresh() }, enabled = !busy) { Text(stringResource(R.string.refresh)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    Spacer(Modifier.height(8.dp))
    list?.exceptionOrNull()?.let { Text(it.message ?: "failed", color = MaterialTheme.colorScheme.error) }
    val socks = list?.getOrNull() ?: return
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(socks) { s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(s.proto.uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(s.state.ifEmpty { "—" }, fontSize = 12.sp)
                        }
                        Mono("${s.local}  →  ${s.remote}")
                        if (s.program.isNotBlank() && s.program != "-") Mono(s.program, MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun PortsTab(model: AppModel) {
    val scope = rememberCoroutineScope()
    var spec by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Recon.Port>?>(null) }
    var showClosed by remember { mutableStateOf(false) }
    val target = model.reconTarget.value.trim()
    val ports = Recon.parsePorts(spec)
    TargetField(model, "Target IP or host")
    OutlinedTextField(spec, { spec = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        label = { Text(stringResource(R.string.ports_empty_1_s_common_or_22_80_8000_810, Recon.COMMON_PORTS.size)) },
        isError = ports == null)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy && target.isNotEmpty() && ports != null, modifier = Modifier.weight(1f), onClick = {
            busy = true
            scope.launch { results = Recon.scan(target, ports!!); busy = false }
        }) { Text(if (busy) "Scanning ${ports?.size ?: 0} ports…" else "TCP connect scan") }
        OutlinedButton({ showClosed = !showClosed }) { Text(if (showClosed) "Open only" else "Show all") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    val r = results ?: return
    Text("${r.count { it.open }} open of ${r.size}", modifier = Modifier.padding(vertical = 8.dp))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(r.filter { showClosed || it.open }) { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Mono("${p.port}/tcp  ${p.service}")
                Text(if (p.open) "OPEN" else "closed", fontWeight = FontWeight.Bold,
                     color = if (p.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.device_audit), style = MaterialTheme.typography.titleMedium)
        OutlinedButton({ model.refreshAll(); refresh() }) { Text(stringResource(R.string.refresh)) }
    }
    val list = items
    if (list == null) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)); return }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list) { a ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(a.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                    Text(a.value, color = if (a.warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
