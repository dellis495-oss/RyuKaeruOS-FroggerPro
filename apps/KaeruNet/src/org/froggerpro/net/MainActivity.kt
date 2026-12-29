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
import androidx.activity.compose.setContent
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
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.MetricTile
import org.froggerpro.common.OutputConsoleCard
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SparklineChart
import org.froggerpro.common.StatusPill
import org.froggerpro.net.core.EndpointClass
import org.froggerpro.net.core.NetFlow
import org.froggerpro.net.core.NetFlowParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedIp = intent?.takeIf { it.action == Intent.ACTION_SEND }
            ?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        setContent {
            KaeruTheme {
                KaeruNetApp(initialBlockIp = sharedIp)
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
private fun KaeruNetApp(initialBlockIp: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(if (initialBlockIp.isNotBlank()) 1 else 0) }
    var flows by remember { mutableStateOf<List<NetFlow>>(emptyList()) }
    var filter by remember { mutableStateOf<EndpointClass?>(null) }
    val history = remember { mutableStateListOf<Float>() }
    var blockIp by remember { mutableStateOf(initialBlockIp) }
    var blockPort by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf("hardened") }
    var exportStatus by remember { mutableStateOf("Ready to export JSON + PCAP header snapshot.") }

    fun refresh() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                NetFlowParser.readLiveProcFlows { uid ->
                    val pkgs = ctx.packageManager.getPackagesForUid(uid)
                    pkgs?.firstOrNull() ?: if (uid == 0) "root" else "uid:$uid"
                }
            }
            flows = loaded
            history.add(loaded.size.toFloat())
            if (history.size > 24) history.removeAt(0)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val counts = remember(flows) { NetFlowParser.summarizeCounts(flows) }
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
                subtitle = "${flows.size} sockets · zero internet permission",
                icon = Icons.Default.Security,
                liveDot = true,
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
                0 -> LiveTab(
                    flows = flows,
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
                    onIpChange = { blockIp = it },
                    onPortChange = { blockPort = it },
                    onModeSelect = { selectedMode = it },
                    onCopy = { text -> copyText(ctx, text) },
                )
                else -> ExportTab(
                    flowCount = flows.size,
                    status = exportStatus,
                    onExport = {
                        scope.launch {
                            exportStatus = withContext(Dispatchers.IO) {
                                exportToShared(ctx, flows)
                            }
                        }
                    },
                )
            }
        }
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
    onIpChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onModeSelect: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    val modeCmds = remember(selectedMode) { NetFlowParser.generateModePreview(selectedMode).joinToString("\n") }
    val rulePreview = remember(blockIp, blockPort) {
        if (blockIp.isBlank()) "Enter an endpoint IP to preview an nftables drop rule."
        else try {
            NetFlowParser.generateNftBlockRule(blockIp, blockPort.toIntOrNull())
        } catch (e: IllegalArgumentException) {
            e.message ?: "Invalid IP"
        }
    }

    Column(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KaeruCard {
            Text("KAERU-MODE PREVIEW", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("normal", "hardened", "dark", "rf").forEach { m ->
                    FilterChip(selected = selectedMode == m, onClick = { onModeSelect(m) }, label = { Text(m) })
                }
            }
            Spacer(Modifier.height(8.dp))
            OutputConsoleCard(title = "Posture rules (preview only)", output = modeCmds)
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { onCopy(modeCmds) },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy posture commands") }
        }
        KaeruCard {
            Text("BLOCK RULE GENERATOR", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = blockIp, onValueChange = onIpChange, label = { Text("Target IP") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = blockPort, onValueChange = onPortChange, label = { Text("Port (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(8.dp))
            Text(rulePreview, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = KaeruTokens.Cyan)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onCopy(rulePreview) },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy nft rule") }
        }
    }
}

@Composable
private fun ExportTab(flowCount: Int, status: String, onExport: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeroPanel(
            eyebrow = "OFFLINE SNAPSHOT",
            title = "Export to ryu_shared",
            body = "Save $flowCount parsed sockets as JSON summary and a valid libpcap header snapshot.",
        ) {
            Button(
                onClick = onExport,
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

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("KaeruNet", text))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

private fun exportToShared(ctx: Context, flows: List<NetFlow>): String {
    return try {
        val base = File(Environment.getExternalStorageDirectory(), "ryu_shared/net")
        val target = if (base.exists() || base.mkdirs()) base else File(ctx.filesDir, "net").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val jsonFile = File(target, "kaerunet-$stamp.json")
        val pcapFile = File(target, "kaerunet-$stamp.pcap")
        jsonFile.writeText(NetFlowParser.toJson(flows))
        pcapFile.writeBytes(NetFlowParser.buildPcapSnapshot(flows))
        "JSON: ${jsonFile.absolutePath}\nPCAP: ${pcapFile.absolutePath}"
    } catch (e: Exception) {
        "Export failed: ${e.message}"
    }
}
