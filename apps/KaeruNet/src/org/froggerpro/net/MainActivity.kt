// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.net

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.MetricTile
import org.froggerpro.common.OutputConsoleCard
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SparklineChart
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText as copySensitiveText
import org.froggerpro.net.core.CertInfo
import org.froggerpro.net.core.CertInspector
import org.froggerpro.net.core.EndpointClass
import org.froggerpro.net.core.NetFlow
import org.froggerpro.net.core.NetFlowParser
import org.froggerpro.net.core.NetOpSec
import org.froggerpro.net.core.OpSecProfileKey
import org.froggerpro.net.core.OpSecRisk
import org.froggerpro.net.core.PcapLeakInspector
import org.froggerpro.net.core.PcapLeakReport
import org.froggerpro.net.core.ResolverAuditReport
import org.froggerpro.net.core.WireGuardValidation
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    /** An address another app sent here. */
    private var incoming by mutableStateOf("")

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) incoming = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty().take(64)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent {
            KaeruTheme {
                KaeruNetApp(incoming)
            }
        }
    }
}

private fun classColor(cls: EndpointClass): Color = when (cls) {
    EndpointClass.LOCAL -> KaeruTokens.Cyan
    EndpointClass.LAN -> KaeruTokens.Emerald
    EndpointClass.TOR -> KaeruTokens.EmeraldGlow
    EndpointClass.TRACKER -> KaeruTokens.Crimson
    EndpointClass.WAN -> KaeruTokens.Amber
}

@Composable
private fun KaeruNetApp(incoming: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var flows by remember { mutableStateOf<List<NetFlow>?>(null) }
    var filter by remember { mutableStateOf<EndpointClass?>(null) }
    val history = remember { mutableStateListOf<Float>() }
    var blockIp by remember { mutableStateOf("") }
    var blockPort by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf("hardened") }
    var selectedProfile by remember { mutableStateOf(OpSecProfileKey.STEALTH) }
    var ksBackend by remember { mutableStateOf("iptables") }
    var wgIface by remember { mutableStateOf("") }
    var wgConfigText by remember { mutableStateOf("") }
    var wgValidation by remember { mutableStateOf<WireGuardValidation?>(null) }
    var exportStatus by remember { mutableStateOf("Nothing exported yet.") }

    var problem by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    /** Starts false: the question for access should come from a tap, not from opening the app. */
    var useRoot by rememberSaveable { mutableStateOf(false) }

    fun refresh() {
        if (reading) return
        reading = true
        scope.launch {
            val out = withContext(Dispatchers.IO) { KaeruAccess.exec(NetFlowParser.ROOT_READ_COMMAND) }
            reading = false
            val found = if (out.ok) NetFlowParser.parseRootDump(out.text) else emptyList()
            if (found.isEmpty()) {
                flows = null
                useRoot = false
                problem = if (out.code == KaeruRoot.EXIT_NO_ROOT) out.text else
                    "Access was not given, or the list could not be read (${out.text.trim().take(120).ifEmpty { "code ${out.code}" }})."
                return@launch
            }
            useRoot = true
            problem = ""
            flows = found
            history.add(found.size.toFloat())
            if (history.size > 24) history.removeAt(0)
        }
    }

    LaunchedEffect(Unit) { if (useRoot) refresh() }
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            blockIp = incoming
            blockPort = ""
            tab = 1
        }
    }

    val counts = remember(flows) { NetFlowParser.summarizeCounts(flows.orEmpty()) }
    val navItems = remember {
        listOf(
            KaeruNavItem("Live", Icons.Default.WifiTethering),
            KaeruNavItem("Firewall", Icons.Default.Shield),
            KaeruNavItem("Export", Icons.Default.Download),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        topBar = {
            KaeruTopBar(
                title = "KaeruNet",
                subtitle = flows?.let { "${it.size} sockets · no internet permission" } ?: "Not reading · no internet permission",
                icon = Icons.Default.Security,
                liveDot = flows != null,
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = KaeruTokens.EmeraldGlow)
                    }
                },
            )
        },
        bottomBar = {
            KaeruNavBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().background(KaeruTokens.Obsidian).padding(pad)) {
            when (tab) {
                0 -> if (flows == null) ReadCard(problem, reading) { refresh() } else LiveTab(
                    flows = flows.orEmpty(),
                    counts = counts,
                    history = history,
                    filter = filter,
                    onFilter = { filter = it },
                    onPickFlow = { f ->
                        blockIp = f.remoteIp
                        blockPort = if (f.remotePort > 0) f.remotePort.toString() else ""
                        tab = 1
                    },
                )
                1 -> FirewallTab(
                    blockIp = blockIp,
                    blockPort = blockPort,
                    selectedMode = selectedMode,
                    selectedProfile = selectedProfile,
                    ksBackend = ksBackend,
                    wgIface = wgIface,
                    wgConfigText = wgConfigText,
                    wgValidation = wgValidation,
                    onIpChange = { blockIp = it },
                    onPortChange = { blockPort = it },
                    onModeSelect = { selectedMode = it },
                    onProfileSelect = { selectedProfile = it },
                    onBackendSelect = { ksBackend = it },
                    onWgIfaceChange = { wgIface = it },
                    onWgConfigChange = { wgConfigText = it },
                    onValidateWg = { wgValidation = NetOpSec.validateWireGuardConfig(wgConfigText) },
                    onCopy = { text -> copySensitive(ctx, text) },
                )
                else -> ExportTab(
                    flowCount = flows?.size ?: 0,
                    status = exportStatus,
                    onExport = {
                        scope.launch {
                            exportStatus = withContext(Dispatchers.IO) {
                                exportToShared(ctx, flows.orEmpty())
                            }
                        }
                    },
                    onCopySensitive = { text -> copySensitive(ctx, text) },
                )
            }
        }
    }
}

@Composable
private fun ReadCard(problem: String, reading: Boolean, onRead: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HeroPanel(
            eyebrow = "ACCESS NEEDED",
            title = "See every open connection",
            body = "Android does not let apps see each other's connections. With RyuHeart's App access or root, KaeruNet reads the phone's " +
                "socket list once per refresh. It changes nothing.",
        ) {
            Button(onClick = onRead, enabled = !reading, modifier = Modifier.fillMaxWidth()) {
                Text(if (reading) "Reading…" else "Read connections")
            }
        }
        if (problem.isNotEmpty()) KaeruCard(accent = KaeruTokens.Amber) { Text(problem, color = KaeruTokens.TextPrimary, fontSize = 13.sp) }
    }
}

@Composable
private fun LiveTab(
    flows: List<NetFlow>,
    counts: Map<EndpointClass, Int>,
    history: List<Float>,
    filter: EndpointClass?,
    onFilter: (EndpointClass?) -> Unit,
    onPickFlow: (NetFlow) -> Unit,
) {
    val shown = remember(flows, filter) {
        if (filter == null) flows else flows.filter { it.classification == filter }
    }
    val segments = remember(counts) {
        EndpointClass.entries.map { cls ->
            val v = counts[cls] ?: 0
            BarSegment(cls.label, v.toFloat(), classColor(cls), v.toString())
        }
    }
    val sparkMax = remember(history) { (history.maxOrNull() ?: 10f).coerceAtLeast(10f) * 1.2f }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Total", flows.size.toString(), KaeruTokens.EmeraldGlow, modifier = Modifier.weight(1f))
                MetricTile("Tracker", (counts[EndpointClass.TRACKER] ?: 0).toString(), KaeruTokens.Crimson, modifier = Modifier.weight(1f))
                MetricTile("Tor", (counts[EndpointClass.TOR] ?: 0).toString(), KaeruTokens.Cyan, modifier = Modifier.weight(1f))
            }
        }
        item {
            KaeruCard {
                Text("CONNECTION MAP", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                SegmentedBar(segments)
                Spacer(Modifier.height(10.dp))
                SparklineChart(
                    values = if (history.isEmpty()) listOf(0f) else history,
                    color = KaeruTokens.EmeraldGlow,
                    minVal = 0f,
                    maxVal = sparkMax,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = filter == null, onClick = { onFilter(null) }, label = { Text("ALL") })
                EndpointClass.entries.forEach { cls ->
                    FilterChip(
                        selected = filter == cls,
                        onClick = { onFilter(cls) },
                        label = { Text(cls.label) },
                    )
                }
            }
        }
        items(shown.take(120)) { flow ->
            KaeruCard(
                accent = if (flow.classification == EndpointClass.TRACKER) KaeruTokens.Crimson else null,
                onClick = { onPickFlow(flow) },
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${flow.remoteDisplay}  (${flow.proto.uppercase()})",
                            color = KaeruTokens.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "${flow.process} · ${flow.state} · ${flow.reason}",
                            color = KaeruTokens.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusPill(flow.classification.label, classColor(flow.classification))
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun FirewallTab(
    blockIp: String,
    blockPort: String,
    selectedMode: String,
    selectedProfile: OpSecProfileKey,
    ksBackend: String,
    wgIface: String,
    wgConfigText: String,
    wgValidation: WireGuardValidation?,
    onIpChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onModeSelect: (String) -> Unit,
    onProfileSelect: (OpSecProfileKey) -> Unit,
    onBackendSelect: (String) -> Unit,
    onWgIfaceChange: (String) -> Unit,
    onWgConfigChange: (String) -> Unit,
    onValidateWg: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val mode = NetFlowParser.MODES.first { it.key == selectedMode }
    val port = blockPort.trim()
    val rule = remember(blockIp, port) {
        runCatching {
            require(port.isEmpty() || port.toIntOrNull() != null) { "Port must be a number" }
            NetFlowParser.generateBlockRule(blockIp, port.toIntOrNull())
        }
    }
    val ksRules = remember(selectedProfile, ksBackend, wgIface) {
        runCatching { NetOpSec.generateKillswitchRules(selectedProfile, backend = ksBackend, wgInterface = wgIface) }
    }
    var dnsTarget by remember { mutableStateOf("") }
    var dnsProto by remember { mutableStateOf("auto") }
    var dnssecOn by remember { mutableStateOf(true) }
    var dnsFallback by remember { mutableStateOf(false) }
    var dnsVerifyTls by remember { mutableStateOf(true) }
    var dnsReport by remember { mutableStateOf<ResolverAuditReport?>(null) }
    var dnsError by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KaeruCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("OPSEC PROFILE & KILLSWITCH", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                StatusPill(
                    if (selectedProfile.requiresKillswitch) "NOT CHECKED" else "NOT REQUIRED",
                    if (selectedProfile.requiresKillswitch) KaeruTokens.Amber else KaeruTokens.Cyan,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OpSecProfileKey.entries.forEach { p ->
                    FilterChip(selected = selectedProfile == p, onClick = { onProfileSelect(p) }, label = { Text(p.label) })
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(selectedProfile.summary, color = KaeruTokens.TextSecondary, fontSize = 12.sp)
            Text(
                "This page only writes the rules. Copy them into a root shell to use them; it does not check whether they are active.",
                color = KaeruTokens.TextSecondary,
                fontSize = 11.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("iptables", "nftables").forEach { be ->
                    FilterChip(selected = ksBackend == be, onClick = { onBackendSelect(be) }, label = { Text(be) })
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = wgIface,
                onValueChange = onWgIfaceChange,
                label = { Text("WireGuard interface (optional, e.g. wg0)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            OutputConsoleCard(
                title = "Generated killswitch ($ksBackend)",
                output = ksRules.getOrElse { it.message.orEmpty() }.trim(),
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { onCopy(ksRules.getOrThrow()) },
                enabled = ksRules.isSuccess,
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy killswitch ruleset") }
        }
        KaeruCard {
            Text("OFFLINE DOH / DOT RESOLVER AUDITOR", color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = dnsTarget,
                onValueChange = { dnsTarget = it },
                label = { Text("Resolver URL / host / IP (offline only)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("auto", "doh", "dot", "dnscrypt", "plain").forEach { proto ->
                    FilterChip(selected = dnsProto == proto, onClick = { dnsProto = proto }, label = { Text(proto) })
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = dnssecOn, onClick = { dnssecOn = !dnssecOn }, label = { Text("DNSSEC") })
                FilterChip(selected = dnsFallback, onClick = { dnsFallback = !dnsFallback }, label = { Text("Plaintext fallback") })
                FilterChip(selected = dnsVerifyTls, onClick = { dnsVerifyTls = !dnsVerifyTls }, label = { Text("Verify TLS") })
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    runCatching {
                        NetOpSec.auditDnsResolver(
                            target = dnsTarget,
                            protocol = dnsProto,
                            dnssec = dnssecOn,
                            plaintextFallback = dnsFallback,
                            verifyTls = dnsVerifyTls,
                        )
                    }.onSuccess {
                        dnsReport = it
                        dnsError = null
                    }.onFailure {
                        dnsReport = null
                        dnsError = it.message ?: "Invalid resolver"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Audit resolver offline") }
            dnsError?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp)
            }
            dnsReport?.let { rep ->
                Spacer(Modifier.height(8.dp))
                val pillColor = when (rep.level) {
                    "LOW" -> KaeruTokens.EmeraldGlow
                    "MEDIUM" -> KaeruTokens.Amber
                    else -> KaeruTokens.Crimson
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("${rep.level} RISK", pillColor)
                    StatusPill("${rep.score}/100 · ${rep.transport.uppercase()}", KaeruTokens.Cyan)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        appendLine("Provider: ${rep.provider} · Stated logging: ${rep.logPolicy} · Host: ${rep.host}")
                        appendLine("From a built-in list and your choices above. The resolver was not contacted.")
                        rep.findings.forEach { appendLine("• $it") }
                    }.trim(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = KaeruTokens.TextPrimary,
                )
            }
        }
        KaeruCard {
            Text("WIREGUARD CONFIG VALIDATOR", color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = wgConfigText,
                onValueChange = onWgConfigChange,
                label = { Text("Paste wg0.conf (PrivateKey is never logged)") },
                minLines = 3,
                maxLines = 7,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = onValidateWg, modifier = Modifier.fillMaxWidth()) {
                Text("Validate WireGuard config")
            }
            wgValidation?.let { res ->
                Spacer(Modifier.height(8.dp))
                val riskColor = when (res.risk) {
                    OpSecRisk.SAFE -> KaeruTokens.EmeraldGlow
                    OpSecRisk.CAUTION -> KaeruTokens.Amber
                    OpSecRisk.HIGH -> KaeruTokens.Crimson
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("RISK: ${res.risk.name}", riskColor)
                    StatusPill(if (res.hasKillswitchHook) "KS HOOK OK" else "NO KS HOOK", if (res.hasKillswitchHook) KaeruTokens.EmeraldGlow else KaeruTokens.Crimson)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        appendLine("Valid structure: ${res.valid} · Peers: ${res.peerCount}")
                        appendLine("PrivateKey: ${if (res.hasPrivateKey) "present" else "missing"} (${if (res.privateKeyValid) "valid" else "invalid"}) — redacted")
                        appendLine("Full tunnel: IPv4=${res.fullTunnelV4} IPv6=${res.fullTunnelV6}")
                        res.issues.forEach { appendLine("• $it") }
                    }.trim(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = KaeruTokens.TextPrimary,
                )
            }
        }
        KaeruCard {
            Text("SECURITY MODES", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NetFlowParser.MODES.forEach { m ->
                    FilterChip(selected = selectedMode == m.key, onClick = { onModeSelect(m.key) }, label = { Text(m.key) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(mode.effect, color = KaeruTokens.TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            OutputConsoleCard(title = "Root command on Ryū KaeruOS", output = mode.command)
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { onCopy(mode.command) },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy command") }
        }
        KaeruCard {
            Text("BLOCK RULE GENERATOR", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = blockIp, onValueChange = onIpChange, label = { Text("IP address or network, e.g. 10.0.0.0/8") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = blockPort, onValueChange = onPortChange, label = { Text("Port (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(8.dp))
            Text(if (blockIp.isBlank()) "Enter an address to get the root command that blocks it." else rule.getOrElse { it.message.orEmpty() }, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = KaeruTokens.Cyan)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onCopy(rule.getOrThrow()) },
                enabled = rule.isSuccess,
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy command") }
            Spacer(Modifier.height(6.dp))
            Text("KaeruNet does not run this itself. The block lasts until the next restart.", color = KaeruTokens.TextSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ExportTab(flowCount: Int, status: String, onExport: () -> Unit, onCopySensitive: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var leakReport by remember { mutableStateOf<PcapLeakReport?>(null) }
    var leakError by remember { mutableStateOf<String?>(null) }
    var certPemInput by remember { mutableStateOf("") }
    var certInfo by remember { mutableStateOf<CertInfo?>(null) }
    var certError by remember { mutableStateOf<String?>(null) }

    val certPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            if (out.size() + n > CertInspector.MAX_CERT_BYTES) error("Certificate exceeds 256 KiB limit")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    } ?: error("Could not read certificate")
                    CertInspector.inspect(bytes)
                }
            }
            res.onSuccess { info ->
                certInfo = info
                certError = null
            }.onFailure { err ->
                certInfo = null
                certError = err.message ?: "Failed to parse certificate"
            }
        }
    }

    val pcapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            if (out.size() + n > PcapLeakInspector.MAX_PCAP_BYTES) {
                                error("Capture exceeds 16 MiB limit")
                            }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    } ?: error("Could not read capture file")
                    PcapLeakInspector.inspect(bytes)
                }
            }
            res.onSuccess { rep ->
                leakReport = rep
                leakError = null
            }.onFailure { err ->
                leakReport = null
                leakError = err.message ?: "Failed to parse capture"
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KaeruCard {
            Text("OFFLINE PCAP / PCAPNG LEAK INSPECTOR", color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "Inspect a local .pcap or .pcapng file (max 16 MiB) for plaintext DNS queries, cleartext HTTP/legacy ports, and non-Tor destinations. Zero root, zero network.",
                color = KaeruTokens.TextSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { pcapPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Inspect capture file")
            }
            leakError?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
            leakReport?.let { rep ->
                Spacer(Modifier.height(8.dp))
                val riskColor = when (rep.level) {
                    "HIGH" -> KaeruTokens.Crimson
                    "MEDIUM" -> KaeruTokens.Amber
                    else -> KaeruTokens.EmeraldGlow
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("${rep.level} ${rep.score}/100", riskColor)
                    StatusPill("${rep.format.uppercase()} · ${rep.parsedIpPackets} IP", KaeruTokens.Cyan)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        appendLine("DNS queries (${rep.dnsQueries.size}): ${rep.dnsQueries.take(8).joinToString(", ").ifEmpty { "none" }}")
                        appendLine("Cleartext HTTP: ${rep.httpRequests.size}")
                        appendLine("Cleartext ports: ${rep.cleartextPorts.joinToString(", ").ifEmpty { "none" }}")
                        appendLine("Non-Tor public IPs: ${rep.nonTorDestinations.size}")
                    }.trim(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = KaeruTokens.TextPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { onCopySensitive(rep.toJson()) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Copy JSON report (sensitive)") }
            }
        }
        KaeruCard {
            Text("X.509 CERTIFICATE INSPECTOR (PURE DER)", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "Inspect a PEM or DER certificate offline (max 256 KiB) for CN, SANs, expiry, weak signatures/keys, and SHA-256 SPKI pin hash.",
                color = KaeruTokens.TextSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = certPemInput,
                onValueChange = { certPemInput = it },
                label = { Text("Paste PEM certificate") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        runCatching { CertInspector.inspectPem(certPemInput) }
                            .onSuccess { certInfo = it; certError = null }
                            .onFailure { certInfo = null; certError = it.message ?: "Invalid PEM" }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Inspect PEM") }
                Button(
                    onClick = { certPicker.launch(arrayOf("*/*")) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                    modifier = Modifier.weight(1f),
                ) { Text("Open .pem/.der") }
            }
            certError?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
            certInfo?.let { info ->
                Spacer(Modifier.height(8.dp))
                val pillColor = if (info.warnings.isEmpty()) KaeruTokens.EmeraldGlow else if (info.expired || info.weakSignature || info.weakKey) KaeruTokens.Crimson else KaeruTokens.Amber
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(if (info.warnings.isEmpty()) "NO WARNINGS" else "${info.warnings.size} WARN", pillColor)
                    if (info.selfSigned) StatusPill("SELF-SIGNED", KaeruTokens.Amber)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        appendLine("Subject CN: ${info.subjectCn.ifEmpty { "—" }} · Issuer CN: ${info.issuerCn.ifEmpty { "—" }}")
                        appendLine("Serial: ${info.serialHex}")
                        appendLine("Valid: ${info.notBeforeUtc} -> ${info.notAfterUtc}")
                        appendLine("Sig: ${info.signatureAlgorithm} (weak=${info.weakSignature})")
                        appendLine("Key: ${info.publicKeyAlgorithm}" + (info.rsaBits?.let { " ${it}b" } ?: ""))
                        appendLine("SAN DNS: ${info.sanDns.joinToString(", ").ifEmpty { "none" }}")
                        appendLine("SAN IP: ${info.sanIp.joinToString(", ").ifEmpty { "none" }}")
                        appendLine("Cert SHA-256: ${info.certSha256Hex}")
                        appendLine("SPKI Pin (b64): ${info.spkiPinB64}")
                        info.warnings.forEach { appendLine("• $it") }
                    }.trim(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = KaeruTokens.TextPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onCopySensitive(info.spkiPinB64) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy SPKI Pin") }
                    Button(
                        onClick = { onCopySensitive(info.toJson()) },
                        colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy JSON") }
                }
            }
        }
        HeroPanel(
            eyebrow = "OFFLINE SNAPSHOT",
            title = "Export the socket list",
            body = "Saves $flowCount sockets as JSON, and as a PCAP file that Wireshark can open. The packets in it are rebuilt from the list. It is not captured traffic.",
        ) {
            Button(
                onClick = onExport,
                enabled = flowCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Export JSON + PCAP") }
        }
        KaeruCard {
            Text("STATUS", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(status, color = KaeruTokens.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}

private fun copySensitive(ctx: Context, text: String) {
    copySensitiveText(ctx, "KaeruNet", text)
    Toast.makeText(ctx, "Copied (sensitive)", Toast.LENGTH_SHORT).show()
}

private fun exportToShared(ctx: Context, flows: List<NetFlow>): String {
    return try {
        val base = File(Environment.getExternalStorageDirectory(), "ryu_shared/net")
        val target = if ((base.isDirectory || base.mkdirs()) && base.canWrite()) base
            else File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "net").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val jsonFile = File(target, "kaerunet-$stamp.json")
        val pcapFile = File(target, "kaerunet-$stamp-rebuilt.pcap")
        jsonFile.writeText(NetFlowParser.toJson(flows))
        pcapFile.writeBytes(NetFlowParser.buildPcapSnapshot(flows))
        "JSON: ${jsonFile.absolutePath}\nPCAP: ${pcapFile.absolutePath}"
    } catch (e: Exception) {
        "Export failed: ${e.message}"
    }
}
