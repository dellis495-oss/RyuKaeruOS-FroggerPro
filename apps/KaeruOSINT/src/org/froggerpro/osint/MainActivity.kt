// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS OSINT Workbench UI: Domain/IP (DoH, RDAP, crt.sh, HTTP/TLS), Identity (Email,
// Username, IOC/JWT), URL Unshortener & Codec, and Dorks/Casebook. Optional Tor SOCKS5 routing.
package org.froggerpro.osint

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.FeatureTile
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScanPipeline
import org.froggerpro.common.ScanStep
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.BarSegment
import org.froggerpro.common.StepState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Switch
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers


private enum class OsintTab { DOMAIN, IDENTITY, URL_CODEC, DORKS }

class MainActivity : ComponentActivity() {
    private val sharedInput: MutableState<String?> = mutableStateOf(null)
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = KaeruColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    OsintApp(
                        sharedText = sharedInput.value,
                        onConsumeShared = { sharedInput.value = null },
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        try {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4096)?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }?.let { sharedInput.value = it }
        } catch (_: BadParcelableException) {
            return
        } catch (_: ClassCastException) {
            return
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

private fun copyText(ctx: Context, label: String, text: String, sensitive: Boolean = true) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(ctx, "Copied $label", Toast.LENGTH_SHORT).show()
}

private fun openHttpUrl(ctx: Context, rawUrl: String) {
    val uri = Uri.parse(rawUrl)
    val scheme = uri.scheme?.lowercase(java.util.Locale.US)
    if (scheme != "http" && scheme != "https") {
        Toast.makeText(ctx, "Blocked non-HTTP(S) URL", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(ctx, "No browser installed", Toast.LENGTH_SHORT).show()
    }
}

private fun shareTarget(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(i, "Send target to..."))
}

@Composable
private fun OsintApp(
    sharedText: String?,
    onConsumeShared: () -> Unit,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    var tab by remember { mutableStateOf(OsintTab.DOMAIN) }
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("osint", Context.MODE_PRIVATE) }
    // Remembered across launches. On first run it follows Tor: if a Tor SOCKS listener is up
    // (Orbot, or Kaeru Dark mode, whose kill switch would block direct traffic anyway), Tor is on.
    var useTor by remember { mutableStateOf(prefs.getBoolean("use_tor", false)) }
    var torUp by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        val up = OsintEngine.torReachable()
        torUp = up
        if (!prefs.contains("use_tor") && up) useTor = true
    }
    LaunchedEffect(useTor) {
        if (useTor) torUp = OsintEngine.torReachable()
    }
    var target by remember { mutableStateOf("") }

    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            target = sharedText
            tab = if (sharedText.startsWith("http://") || sharedText.startsWith("https://")) {
                OsintTab.URL_CODEC
            } else if (sharedText.contains('@')) {
                OsintTab.IDENTITY
            } else {
                OsintTab.DOMAIN
            }
            onConsumeShared()
        }
    }

    Scaffold(
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_osint),
                subtitle = when {
                    useTor && torUp == false -> "Tor ON — 127.0.0.1:9050 offline (start Orbot)"
                    useTor -> "Tor SOCKS5h (127.0.0.1:9050)"
                    else -> "Direct HTTPS / DoH (Quad9) — IP visible"
                },
                subtitleColor = when {
                    useTor && torUp == false -> KaeruTokens.Crimson
                    useTor -> KaeruTokens.Emerald
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                icon = Icons.Filled.Shield,
                accent = if (useTor && torUp != false) KaeruTokens.Emerald else KaeruTokens.Cyan,
                liveDot = useTor && torUp == true,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
                actions = {
                    FilterChip(
                        selected = useTor,
                        onClick = {
                            useTor = !useTor
                            prefs.edit().putBoolean("use_tor", useTor).apply()
                        },
                        label = { Text(stringResource(R.string.tor), fontSize = 11.sp) },
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                NavigationBarItem(
                    selected = tab == OsintTab.DOMAIN,
                    onClick = { tab = OsintTab.DOMAIN },
                    icon = { Icon(Icons.Filled.Language, null) },
                    label = { Text(stringResource(R.string.infra)) },
                )
                NavigationBarItem(
                    selected = tab == OsintTab.IDENTITY,
                    onClick = { tab = OsintTab.IDENTITY },
                    icon = { Icon(Icons.Filled.PersonSearch, null) },
                    label = { Text(stringResource(R.string.identity)) },
                )
                NavigationBarItem(
                    selected = tab == OsintTab.URL_CODEC,
                    onClick = { tab = OsintTab.URL_CODEC },
                    icon = { Icon(Icons.Filled.Link, null) },
                    label = { Text(stringResource(R.string.url_codec)) },
                )
                NavigationBarItem(
                    selected = tab == OsintTab.DORKS,
                    onClick = { tab = OsintTab.DORKS },
                    icon = { Icon(Icons.Filled.Bookmark, null) },
                    label = { Text(stringResource(R.string.dorks)) },
                )
            }
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            when (tab) {
                OsintTab.DOMAIN -> DomainTab(target, { target = it }, useTor, torUp, { tab = it })
                OsintTab.IDENTITY -> IdentityTab(target, { target = it }, useTor, torUp)
                OsintTab.URL_CODEC -> UrlCodecTab(target, { target = it }, useTor)
                OsintTab.DORKS -> DorksCasebookTab(target, { target = it })
            }
        }
    }
}

/** What a typed target most likely is, so the UI can offer the right module. */
private enum class TargetKind(val labelRes: Int) {
    URL(R.string.kind_url),
    EMAIL(R.string.kind_email),
    JWT(R.string.kind_jwt),
    IPV4(R.string.kind_ipv4),
    IPV6(R.string.kind_ipv6),
    HASH(R.string.kind_hash),
    DOMAIN(R.string.kind_domain),
    HANDLE(R.string.kind_handle),
}

private val RE_EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
private val RE_IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
private val RE_DOMAIN = Regex("^(?=.{3,253}$)([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z][a-zA-Z0-9-]{1,62}\\.?$")
private val RE_HEX = Regex("^[0-9a-fA-F]+$")
private val RE_HANDLE = Regex("^@?[A-Za-z0-9_.-]{2,40}$")

private fun detectTargetKind(raw: String): TargetKind? {
    val t = raw.trim()
    if (t.isEmpty()) return null
    return when {
        t.startsWith("http://", true) || t.startsWith("https://", true) -> TargetKind.URL
        RE_EMAIL.matches(t) -> TargetKind.EMAIL
        t.startsWith("eyJ") && t.count { it == '.' } == 2 -> TargetKind.JWT
        RE_IPV4.matches(t) -> TargetKind.IPV4
        t.contains(':') && t.count { it == ':' } >= 2 && t.all { it.isLetterOrDigit() || it == ':' || it == '.' } -> TargetKind.IPV6
        RE_HEX.matches(t) && t.length in setOf(32, 40, 64, 128) -> TargetKind.HASH
        RE_DOMAIN.matches(t) -> TargetKind.DOMAIN
        RE_HANDLE.matches(t) -> TargetKind.HANDLE
        else -> null
    }
}

private const val STEP_DNS = "dns"
private const val STEP_RDAP = "rdap"
private const val STEP_CRT = "crt"
private const val STEP_HTTP = "http"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DomainTab(
    target: String,
    onTargetChange: (String) -> Unit,
    useTor: Boolean,
    torUp: Boolean?,
    onSwitchTab: (OsintTab) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val histPrefs = remember { ctx.getSharedPreferences("kaeru_osint_hist", Context.MODE_PRIVATE) }
    var history by remember {
        mutableStateOf((histPrefs.getString("targets", "") ?: "").split("\n").filter { it.isNotBlank() })
    }
    var running by remember { mutableIntStateOf(0) }
    val busy = running > 0
    var dns by remember { mutableStateOf<OsintEngine.DnsReport?>(null) }
    var rdap by remember { mutableStateOf<OsintEngine.RdapReport?>(null) }
    var crt by remember { mutableStateOf<OsintEngine.CrtReport?>(null) }
    var http by remember { mutableStateOf<OsintEngine.HttpAudit?>(null) }
    var steps by remember { mutableStateOf<Map<String, StepState>>(emptyMap()) }
    val kind = remember(target) { detectTargetKind(target) }
    val hasResults = dns != null || rdap != null || http != null || crt != null

    fun recordTarget(t: String) {
        val clean = t.trim()
        if (clean.isEmpty()) return
        val next = (listOf(clean) + history.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
        history = next
        histPrefs.edit().putString("targets", next.joinToString("\n")).apply()
    }

    fun clearResults() {
        dns = null; rdap = null; crt = null; http = null; steps = emptyMap()
    }

    /** Runs one source, tracking its chip state; [failed] decides FAILED from the result. */
    suspend fun <T> runStep(key: String, block: suspend () -> T, failed: (T) -> Boolean): T? {
        steps = steps + (key to StepState.RUNNING)
        running++
        return try {
            val r = block()
            steps = steps + (key to if (failed(r)) StepState.FAILED else StepState.DONE)
            r
        } catch (e: Exception) {
            steps = steps + (key to StepState.FAILED)
            null
        } finally {
            running = (running - 1).coerceAtLeast(0)
        }
    }

    fun launchDns(t: String) = scope.launch { dns = runStep(STEP_DNS, { OsintEngine.lookupDns(t, useTor) }) { it.error != null } }
    fun launchRdap(t: String) = scope.launch { rdap = runStep(STEP_RDAP, { OsintEngine.lookupRdap(t, useTor) }) { it.error != null } }
    fun launchCrt(t: String) = scope.launch { crt = runStep(STEP_CRT, { OsintEngine.lookupCrtSh(t, useTor) }) { it.error != null } }
    fun launchHttp(t: String) = scope.launch { http = runStep(STEP_HTTP, { OsintEngine.auditHttpTls(t, useTor) }) { it.error != null } }

    /** All four sources in parallel; previous target's results are cleared first. */
    fun runFullPassive(t: String) {
        val clean = t.trim()
        if (clean.isEmpty()) return
        recordTarget(clean)
        clearResults()
        steps = mapOf(STEP_DNS to StepState.PENDING, STEP_RDAP to StepState.PENDING, STEP_CRT to StepState.PENDING, STEP_HTTP to StepState.PENDING)
        launchDns(clean); launchRdap(clean); launchCrt(clean); launchHttp(clean)
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text(stringResource(R.string.domain_host_or_ip)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (kind != null) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(stringResource(R.string.detected_as, stringResource(kind.labelRes)), KaeruTokens.Cyan)
            val suggestion = when (kind) {
                TargetKind.EMAIL, TargetKind.HANDLE, TargetKind.HASH, TargetKind.JWT -> R.string.suggest_identity to OsintTab.IDENTITY
                TargetKind.URL -> R.string.suggest_url to OsintTab.URL_CODEC
                else -> null
            }
            if (suggestion != null) {
                Text(
                    stringResource(suggestion.first),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(onClick = { onSwitchTab(suggestion.second) }, label = { Text(stringResource(R.string.go), fontSize = 11.sp) })
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !busy && target.isNotBlank(),
            onClick = { runFullPassive(target) },
        ) { Text(stringResource(R.string.full_passive)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchDns(target.trim()) },
        ) { Text(stringResource(R.string.doh_dns)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchRdap(target.trim()) },
        ) { Text(stringResource(R.string.rdap)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchCrt(target.trim()) },
        ) { Text(stringResource(R.string.crt_sh)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchHttp(target.trim()) },
        ) { Text(stringResource(R.string.http_tls)) }
        if (hasResults) {
            AssistChip(
                onClick = {
                    val md = buildMarkdownDossier(target.ifBlank { "target" }, dns, rdap, http, crt)
                    copyText(ctx, "OSINT Markdown Dossier", md)
                },
                label = { Text("Export MD", fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
            )
            AssistChip(
                onClick = {
                    val md = buildMarkdownDossier(target.ifBlank { "target" }, dns, rdap, http, crt)
                    scope.launch(Dispatchers.IO) { Casebook.append(ctx, "[${target.trim()}]\n$md") }
                    Toast.makeText(ctx, "Saved dossier to Casebook", Toast.LENGTH_SHORT).show()
                },
                label = { Text("Save Case", fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Filled.Bookmark, null) },
            )
            AssistChip(
                enabled = !busy,
                onClick = { clearResults() },
                label = { Text(stringResource(R.string.clear_results), fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
            )
        }
        if (target.isNotBlank()) {
            AssistChip(
                onClick = { shareTarget(ctx, target) },
                label = { Text(stringResource(R.string.share)) },
                leadingIcon = { Icon(Icons.Filled.Share, null) },
            )
        }
    }
    if (steps.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        val labels = mapOf(
            STEP_DNS to stringResource(R.string.step_dns),
            STEP_RDAP to stringResource(R.string.step_rdap),
            STEP_CRT to stringResource(R.string.step_crt),
            STEP_HTTP to stringResource(R.string.step_http),
        )
        ScanPipeline(listOf(STEP_DNS, STEP_RDAP, STEP_CRT, STEP_HTTP).mapNotNull { k -> steps[k]?.let { ScanStep(labels.getValue(k), it) } })
    }
    Spacer(Modifier.height(8.dp))
    val graphNodes = remember(dns, crt) { extractEntityNodes(dns, crt) }
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (!hasResults && !busy) {
                item(key = "hero") {
                    HeroPanel(
                        eyebrow = stringResource(R.string.hero_eyebrow),
                        title = stringResource(R.string.hero_title),
                        body = stringResource(R.string.hero_body),
                        accent = if (useTor && torUp != false) KaeruTokens.Emerald else KaeruTokens.Cyan,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when {
                                useTor && torUp == false -> StatusPill(stringResource(R.string.route_tor_down), KaeruTokens.Crimson)
                                useTor -> StatusPill(stringResource(R.string.route_tor), KaeruTokens.Emerald)
                                else -> StatusPill(stringResource(R.string.route_direct), KaeruTokens.Amber)
                            }
                            StatusPill("DoH · Quad9", KaeruTokens.Cyan)
                        }
                    }
                }
                if (history.isNotEmpty()) {
                    item(key = "recent_h") { SectionHeader(stringResource(R.string.recent_targets), count = history.size) }
                    item(key = "recent") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            history.forEach { h ->
                                AssistChip(
                                    onClick = { onTargetChange(h); runFullPassive(h) },
                                    label = { Text(h, fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
                item(key = "modules_h") { SectionHeader(stringResource(R.string.modules)) }
                item(key = "modules") {
                    val tiles = listOf(
                        Triple(Icons.Filled.Dns, R.string.feat_dns, R.string.feat_dns_sub),
                        Triple(Icons.Filled.Badge, R.string.feat_rdap, R.string.feat_rdap_sub),
                        Triple(Icons.Filled.VerifiedUser, R.string.feat_crt, R.string.feat_crt_sub),
                        Triple(Icons.Filled.Lock, R.string.feat_http, R.string.feat_http_sub),
                        Triple(Icons.Filled.PersonSearch, R.string.feat_identity, R.string.feat_identity_sub),
                        Triple(Icons.Filled.Link, R.string.feat_url, R.string.feat_url_sub),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tiles.chunked(2).forEachIndexed { row, pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEachIndexed { col, (icon, title, sub) ->
                                    val idx = row * 2 + col
                                    FeatureTile(
                                        icon = icon,
                                        title = stringResource(title),
                                        subtitle = stringResource(sub),
                                        accent = if (idx >= 4) KaeruTokens.Violet else KaeruTokens.Emerald,
                                        modifier = Modifier.weight(1f),
                                        onClick = when (idx) {
                                            4 -> { { onSwitchTab(OsintTab.IDENTITY) } }
                                            5 -> { { onSwitchTab(OsintTab.URL_CODEC) } }
                                            else -> null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (hasResults) {
                item(key = "summary") {
                    val recCount = dns?.records?.values?.sumOf { it.size } ?: 0
                    val ipCount = (dns?.records?.get("A").orEmpty() + dns?.records?.get("AAAA").orEmpty()).size
                    val hdr = http?.securityAudit.orEmpty()
                    val hdrScore = if (hdr.isEmpty()) null else hdr.count { it.second } * 100 / hdr.size
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader(stringResource(R.string.summary))
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (hdrScore != null) {
                                ScoreRing(score = hdrScore, label = "HEADERS", subtitle = "${hdr.count { it.second }}/${hdr.size}", size = 88.dp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MetricTile(stringResource(R.string.m_records), "$recCount", KaeruTokens.Emerald, Icons.Filled.Dns, Modifier.weight(1f))
                                    MetricTile(stringResource(R.string.m_ips), "$ipCount", KaeruTokens.Cyan, Icons.Filled.Language, Modifier.weight(1f))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MetricTile(stringResource(R.string.m_subdomains), crt?.subdomains?.size?.toString() ?: "–", KaeruTokens.Violet, Icons.Filled.VerifiedUser, Modifier.weight(1f))
                                    val code = http?.statusCode
                                    MetricTile(
                                        stringResource(R.string.m_http),
                                        if (code == null || code <= 0) "–" else "$code",
                                        when {
                                            code == null || code <= 0 -> KaeruTokens.SlateMuted
                                            code < 400 -> KaeruTokens.Emerald
                                            else -> KaeruTokens.Amber
                                        },
                                        Icons.Filled.Lock,
                                        Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (graphNodes.isNotEmpty()) {
                item(key = "entity_graph") {
                    EntityGraphCard(
                        rootTarget = target.ifBlank { dns?.domain ?: "target" },
                        nodes = graphNodes,
                        onPivot = { pivot ->
                            onTargetChange(pivot)
                            runFullPassive(pivot)
                        },
                    )
                }
            }
            dns?.let { d ->
                item {
                    SectionCard("DNS over HTTPS (${d.domain})") {
                        if (d.error != null) Text(d.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        if (d.localIps.isNotEmpty()) KvRow("System Resolver", d.localIps.joinToString(", "))
                        if (d.records.isEmpty() && d.error == null) Text(stringResource(R.string.no_records_returned), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        d.records.forEach { (type, recs) ->
                            KvRow(
                                key = "$type · ${recs.size}",
                                value = recs.joinToString("\n") { "${it.data} (TTL ${it.ttl})" },
                                onCopy = { copyText(ctx, "$type records", recs.joinToString("\n") { it.data }) },
                            )
                        }
                    }
                }
            }
            rdap?.let { r ->
                item {
                    SectionCard("RDAP / WHOIS (${r.target})") {
                        if (r.error != null) Text(r.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        r.fields.forEach { (k, v) -> KvRow(k, v) }
                    }
                }
            }
            http?.let { h ->
                item {
                    SectionCard("HTTP & TLS Audit (${h.statusCode} ${h.statusMsg})") {
                        if (h.error != null) Text(h.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        KvRow("Final URL", h.finalUrl, onCopy = { copyText(ctx, "final URL", h.finalUrl, sensitive = false) })
                        if (h.securityAudit.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.security_headers), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                h.securityAudit.forEach { (name, ok) ->
                                    StatusPill((if (ok) "✓ " else "✗ ") + name, if (ok) KaeruTokens.Emerald else KaeruTokens.Crimson)
                                }
                            }
                        }
                        if (h.tls.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.tls_certificate_chain), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                            h.tls.forEach { (k, v) -> KvRow(k, v) }
                        }
                    }
                }
            }
            crt?.let { c ->
                item {
                    SectionCard("Certificate Transparency (${c.subdomains.size} hosts)") {
                        if (c.error != null) Text(c.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        if (c.subdomains.isNotEmpty()) {
                            AssistChip(
                                onClick = { copyText(ctx, "subdomains", c.subdomains.joinToString("\n")) },
                                label = { Text(stringResource(R.string.copy_1_s_subdomains, c.subdomains.size)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                c.subdomains.take(200).joinToString("\n"),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdentityTab(target: String, onTargetChange: (String) -> Unit, useTor: Boolean, torUp: Boolean?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<OsintEngine.ProfileHit>>(emptyList()) }
    var emailIntel by remember { mutableStateOf<OsintEngine.EmailIntel?>(null) }
    var iocInfo by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var onlyFound by remember { mutableStateOf(false) }
    val kind = remember(target) { detectTargetKind(target) }

    fun work(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try {
                block()
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Lookup failed", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text(stringResource(R.string.username_email_phone_1_mac_hash_or_jwt)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (kind != null) {
        Spacer(Modifier.height(6.dp))
        StatusPill(stringResource(R.string.detected_as, stringResource(kind.labelRes)), KaeruTokens.Violet)
    }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val emailFirst = kind == TargetKind.EMAIL
        val offlineFirst = kind == TargetKind.HASH || kind == TargetKind.JWT || kind == TargetKind.IPV4 || kind == TargetKind.IPV6
        val usernameAction = { work { profiles = OsintEngine.checkUsername(target, useTor) } }
        val emailAction = { work { emailIntel = OsintEngine.inspectEmail(target, useTor) } }
        val iocAction = { iocInfo = OsintEngine.classifyIoc(target) }
        // The button that fits the detected target type is the filled one.
        if (emailFirst) Button(enabled = !busy, onClick = emailAction) { Text(stringResource(R.string.email_intel)) }
        if (offlineFirst) Button(enabled = target.isNotBlank(), onClick = iocAction) { Text(stringResource(R.string.offline_ioc_jwt)) }
        if (!emailFirst && !offlineFirst) {
            Button(enabled = !busy && target.isNotBlank(), onClick = usernameAction) { Text(stringResource(R.string.username_check)) }
        } else {
            OutlinedButton(enabled = !busy && target.isNotBlank(), onClick = usernameAction) { Text(stringResource(R.string.username_check)) }
        }
        if (!emailFirst) OutlinedButton(enabled = !busy && target.contains('@'), onClick = emailAction) { Text(stringResource(R.string.email_intel)) }
        if (!offlineFirst) OutlinedButton(enabled = target.isNotBlank(), onClick = iocAction) { Text(stringResource(R.string.offline_ioc_jwt)) }
    }
    if (busy) {
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = KaeruTokens.Violet)
    }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (iocInfo.isEmpty() && emailIntel == null && profiles.isEmpty() && !busy) {
                item(key = "hero") {
                    HeroPanel(
                        eyebrow = stringResource(R.string.identity),
                        title = stringResource(R.string.identity_hero_title),
                        body = stringResource(R.string.identity_hero_body),
                        accent = KaeruTokens.Violet,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when {
                                useTor && torUp == false -> StatusPill(stringResource(R.string.route_tor_down), KaeruTokens.Crimson)
                                useTor -> StatusPill(stringResource(R.string.route_tor), KaeruTokens.Emerald)
                                else -> StatusPill(stringResource(R.string.route_direct), KaeruTokens.Amber)
                            }
                        }
                    }
                }
            }
            if (iocInfo.isNotEmpty()) {
                item {
                    SectionCard("Offline IOC / Artifact Analysis") {
                        iocInfo.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                    }
                }
            }
            emailIntel?.let { e ->
                item {
                    SectionCard("Email Intelligence (${e.email})") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(if (e.validSyntax) "SYNTAX OK" else "BAD SYNTAX", if (e.validSyntax) KaeruTokens.Emerald else KaeruTokens.Crimson)
                            StatusPill(if (e.disposableHint) "DISPOSABLE" else "NOT DISPOSABLE", if (e.disposableHint) KaeruTokens.Amber else KaeruTokens.Emerald)
                            StatusPill(if (e.gravatarFound) "GRAVATAR" else "NO GRAVATAR", if (e.gravatarFound) KaeruTokens.Violet else KaeruTokens.SlateMuted)
                            StatusPill(if (e.spfRecords.isNotEmpty()) "SPF" else "NO SPF", if (e.spfRecords.isNotEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
                            StatusPill(if (e.dmarcRecords.isNotEmpty()) "DMARC" else "NO DMARC", if (e.dmarcRecords.isNotEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
                        }
                        Spacer(Modifier.height(6.dp))
                        KvRow("SHA-256 (Gravatar)", e.gravatarHash, onCopy = { copyText(ctx, "gravatar hash", e.gravatarHash) })
                        KvRow("MX records", e.mxRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                        KvRow("SPF", e.spfRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                        KvRow("DMARC", e.dmarcRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                    }
                }
            }
            if (profiles.isNotEmpty()) {
                val hits = profiles.count { it.found }
                val unknown = profiles.count { !it.found && it.unknown }
                val absent = profiles.size - hits - unknown
                item(key = "footprint") {
                    KaeruCard(accent = KaeruTokens.Violet) {
                        SectionHeader(stringResource(R.string.footprint), count = hits, accent = KaeruTokens.Violet) {
                            Text(stringResource(R.string.only_found), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Switch(checked = onlyFound, onCheckedChange = { onlyFound = it })
                        }
                        Spacer(Modifier.height(8.dp))
                        SegmentedBar(
                            listOf(
                                BarSegment(stringResource(R.string.found), hits.toFloat(), KaeruTokens.Violet, "$hits"),
                                BarSegment(stringResource(R.string.unknown), unknown.toFloat(), KaeruTokens.Amber, "$unknown"),
                                BarSegment(stringResource(R.string.absent), absent.toFloat(), MaterialTheme.colorScheme.surfaceContainerHighest, "$absent"),
                            )
                        )
                        if (hits > 0) {
                            Spacer(Modifier.height(6.dp))
                            AssistChip(
                                onClick = { copyText(ctx, "profile URLs", profiles.filter { it.found }.joinToString("\n") { it.url }) },
                                label = { Text(stringResource(R.string.copy_found_urls), fontSize = 11.sp) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                        }
                    }
                }
                val shown = profiles
                    .filter { !onlyFound || it.found }
                    .sortedWith(compareBy({ !it.found }, { !it.unknown }, { it.platform.lowercase() }))
                items(shown, key = { "p_" + it.platform }) { p ->
                    val color = when {
                        p.found -> KaeruTokens.Violet
                        p.unknown -> KaeruTokens.Amber
                        else -> KaeruTokens.SlateMuted
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(
                            when {
                                p.found -> "FOUND"
                                p.unknown -> "  ?  "
                                else -> "  -  "
                            },
                            color,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.platform, fontSize = 13.sp, fontWeight = if (p.found) FontWeight.SemiBold else FontWeight.Normal)
                            Text(
                                if (p.found) p.url else p.status,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (p.found) {
                            IconButton(onClick = { openHttpUrl(ctx, p.url) }) {
                                Icon(Icons.Filled.OpenInBrowser, "Open profile", tint = KaeruTokens.Violet)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UrlCodecTab(target: String, onTargetChange: (String) -> Unit, useTor: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var trace by remember { mutableStateOf<OsintEngine.UrlTrace?>(null) }
    var codecOut by remember { mutableStateOf("") }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text(stringResource(R.string.url_to_unshorten_clean_or_text_to_encode)) },
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !busy && target.isNotBlank(),
            onClick = { scope.launch { busy = true; try { trace = OsintEngine.traceUrl(target, useTor) } finally { busy = false } } },
        ) { Text(stringResource(R.string.trace_redirects)) }
        OutlinedButton(
            enabled = target.isNotBlank(),
            onClick = {
                val (clean, removed) = OsintEngine.stripTrackingParams(target)
                codecOut = "Cleaned URL:\n$clean\n\nRemoved params: ${if (removed.isEmpty()) "none" else removed.joinToString(", ")}"
            },
        ) { Text(stringResource(R.string.strip_trackers)) }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecOut = OsintEngine.b64Encode(target) }) { Text(stringResource(R.string.b64_enc)) }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecOut = OsintEngine.b64Decode(target) }) { Text(stringResource(R.string.b64_dec)) }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecOut = OsintEngine.urlEncode(target) }) { Text(stringResource(R.string.url_enc)) }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecOut = OsintEngine.urlDecode(target) }) { Text(stringResource(R.string.url_dec)) }
    }
    if (busy) {
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (trace == null && codecOut.isEmpty() && !busy) {
                item(key = "url_hero") {
                    HeroPanel(
                        eyebrow = "REDIRECT TRACER & OFFLINE CODEC",
                        title = "Unshorten, Clean & Decode",
                        body = "Follow redirect hops safely (without rendering page scripts), strip UTM/tracking parameters, or decode Base64 and percent-encoded payloads offline.",
                        accent = KaeruTokens.Cyan,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(if (useTor) "TOR ROUTE" else "DIRECT ROUTE", if (useTor) KaeruTokens.Emerald else KaeruTokens.Amber)
                            StatusPill("NO JS EXEC", KaeruTokens.Cyan)
                        }
                    }
                }
            }
            trace?.let { t ->
                item {
                    KaeruCard(accent = if (t.error != null) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                        SectionHeader("Redirect Chain", count = t.hops.size, accent = KaeruTokens.Cyan) {
                            if (t.removedParams.isNotEmpty()) {
                                StatusPill("${t.removedParams.size} STRIPPED", KaeruTokens.Amber)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (t.error != null) Text(t.error, color = KaeruTokens.Crimson, fontSize = 12.sp)
                        t.hops.forEachIndexed { i, h ->
                            val codeColor = when {
                                h.code in 200..299 -> KaeruTokens.Emerald
                                h.code in 300..399 -> KaeruTokens.Cyan
                                else -> KaeruTokens.Crimson
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill("HOP ${i + 1}", KaeruTokens.SlateMuted)
                                StatusPill("HTTP ${h.code}", codeColor)
                            }
                            KvRow(
                                key = if (h.location != null) "URL → Redirect" else "Final URL",
                                value = h.url + (h.location?.let { "\n-> $it" } ?: ""),
                                onCopy = { copyText(ctx, "Hop ${i + 1}", h.url) },
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        KvRow("Cleaned Destination", t.cleanedUrl, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "cleaned URL", t.cleanedUrl) })
                        if (t.removedParams.isNotEmpty()) {
                            KvRow("Stripped Trackers", t.removedParams.joinToString(", "), valueColor = KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(
                                onClick = { copyText(ctx, "cleaned URL", t.cleanedUrl) },
                                label = { Text(stringResource(R.string.copy_clean)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            AssistChip(
                                onClick = { openHttpUrl(ctx, t.cleanedUrl) },
                                label = { Text(stringResource(R.string.open)) },
                                leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null) },
                            )
                        }
                    }
                }
            }
            if (codecOut.isNotEmpty()) {
                item {
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader("Codec / Cleaner Output", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        Text(codecOut, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        AssistChip(
                            onClick = { copyText(ctx, "output", codecOut) },
                            label = { Text(stringResource(R.string.copy)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DorksCasebookTab(target: String, onTargetChange: (String) -> Unit) {
    val ctx = LocalContext.current
    var notes by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        notes = withContext(Dispatchers.IO) { Casebook.load(ctx) }
        loaded = true
    }
    val scope = rememberCoroutineScope()
    val latestNotes by rememberUpdatedState(notes)
    val latestLoaded by rememberUpdatedState(loaded)
    // Debounced, off the UI thread: save 600 ms after the last keystroke.
    LaunchedEffect(notes, loaded) {
        if (!loaded) return@LaunchedEffect
        delay(600)
        val text = notes
        withContext(Dispatchers.IO) { runCatching { Casebook.save(ctx, text) } }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (latestLoaded) {
                val text = latestNotes
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    runCatching { Casebook.save(ctx, text) }
                }
            }
        }
    }
    val dorks = remember(target) { OsintEngine.buildDorks(target) }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text(stringResource(R.string.target_domain_or_keyword_for_osint_dorks)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    val lineCount = remember(notes) { if (notes.isBlank()) 0 else notes.lines().size }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item {
            KaeruCard(accent = KaeruTokens.Emerald) {
                SectionHeader("Private Casebook", count = lineCount, accent = KaeruTokens.Emerald) {
                    StatusPill("KEYSTORE AES", KaeruTokens.Emerald)
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    enabled = loaded,
                    label = { Text(stringResource(R.string.investigation_notes_auto_saved_keystore)) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AssistChip(
                        onClick = { copyText(ctx, "casebook notes", notes, sensitive = true) },
                        label = { Text(stringResource(R.string.copy_notes)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    )
                    AssistChip(
                        onClick = {
                            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
                            val hdr = if (target.isNotBlank()) "[$stamp] $target — " else "[$stamp] "
                            notes = if (notes.isBlank()) hdr else "${notes.trimEnd()}\n$hdr"
                        },
                        label = { Text("+ Timestamp", fontSize = 11.sp) },
                    )
                    AssistChip(
                        onClick = {
                            notes = ""
                            scope.launch(Dispatchers.IO) { Casebook.wipe(ctx) }
                            Toast.makeText(ctx, "Casebook wiped", Toast.LENGTH_SHORT).show()
                        },
                        label = { Text(stringResource(R.string.wipe)) },
                        leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    )
                }
            }
        }
        item {
            SectionHeader("OSINT Search Dorks", count = dorks.size, accent = KaeruTokens.Cyan)
        }
        items(dorks) { d ->
            KaeruCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(d.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { copyText(ctx, d.label, d.url) }) {
                        Icon(Icons.Filled.ContentCopy, "Copy URL")
                    }
                    IconButton(onClick = { openHttpUrl(ctx, d.url) }) {
                        Icon(Icons.Filled.OpenInBrowser, "Open in browser", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
