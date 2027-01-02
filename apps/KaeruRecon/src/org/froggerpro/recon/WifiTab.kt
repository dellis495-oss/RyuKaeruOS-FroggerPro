// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wi-Fi Spectrum, Evil-Twin Analyzer, Multi-Band Channel Advisor, and AP Survey UI.
package org.froggerpro.recon

import org.froggerpro.common.HeroArt
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SignalBars
import org.froggerpro.common.SparklineChart
import org.froggerpro.common.SpectrumChart
import org.froggerpro.common.SpectrumPeak
import org.froggerpro.common.StatusPill

private const val WIFI_SCAN_TIMEOUT_MS = 15_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WifiTab(
    ctx: Context,
    permVersion: Int,
    glyphAlerts: Boolean = true,
    onRequestPerms: () -> Unit,
) {
    var aps by remember { mutableStateOf<List<ReconEngine.WifiAp>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var cadence by remember { mutableStateOf(ReconAnalyzers.WifiCadence.MANUAL) }
    var sortMode by remember { mutableStateOf(ReconAnalyzers.WifiSortMode.RSSI) }
    var filterPreset by remember { mutableStateOf(ReconAnalyzers.WifiFilterPreset.ALL) }
    var scanSeq by remember { mutableStateOf(0) }
    var blocker by remember { mutableStateOf(ReconEngine.WifiBlocker.NONE) }
    var bandFilter by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }
    var selectedBssid by remember { mutableStateOf<String?>(null) }
    val rssiHistory = remember { LinkedHashMap<String, MutableList<Float>>() }
    val hasWifiScan = hasWifiScanPerm(ctx)

    val surveyPrefs = remember { ctx.getSharedPreferences("wifi_survey", Context.MODE_PRIVATE) }
    var spots by remember { mutableStateOf(SignalSurvey.decode(surveyPrefs.getString("spots", null))) }
    var measuring by remember { mutableStateOf<String?>(null) }
    var surveyNote by remember { mutableStateOf<String?>(null) }
    fun keepSpots(next: List<SignalSurvey.Spot>) {
        spots = next
        surveyPrefs.edit().putString("spots", SignalSurvey.encode(next)).apply()
    }

    fun load(fresh: Boolean) {
        val r = ReconEngine.readWifiCache(ctx)
        val list = r.getOrDefault(emptyList())
        aps = list
        if (fresh) {
            list.forEach { ap ->
                val hist = rssiHistory.getOrPut(ap.bssid) { mutableListOf() }
                hist.add(ap.rssi.toFloat())
                if (hist.size > 24) hist.removeAt(0)
            }
        }
        err = r.exceptionOrNull()?.message
    }

    fun scan() {
        if (!hasWifiScanPerm(ctx)) {
            onRequestPerms()
            return
        }
        blocker = ReconEngine.wifiBlocker(ctx)
        if (blocker != ReconEngine.WifiBlocker.NONE) {
            load(false)
            return
        }
        if (ReconEngine.requestWifiScan(ctx)) {
            scanning = true
            scanSeq++
            status = "Scanning… results land when the radio finishes a sweep"
        } else {
            load(false)
            status = "Android throttled this scan (4 per 2 min). Showing cached survey; disable Wi-Fi scan throttling in Developer options for fast live cadences."
        }
    }

    DisposableEffect(permVersion) {
        if (!hasWifiScan) return@DisposableEffect onDispose { }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, true)
                val wasScanning = scanning
                scanning = false
                load(updated)
                measuring?.let { name ->
                    measuring = null
                    if (updated && err == null) {
                        val seen = aps.map { SignalSurvey.Reading(it.ssid, it.bssid, it.band, it.rssi) }
                        keepSpots(SignalSurvey.save(spots, SignalSurvey.Spot(name, System.currentTimeMillis(), seen)))
                        surveyNote = "Saved $name with ${seen.size} access points."
                    } else {
                        surveyNote = "The radio gave no new measurement, so nothing was saved. Try again."
                    }
                }
                status = when {
                    updated -> "Fresh survey · ${aps.size} APs · ${java.text.DateFormat.getTimeInstance().format(java.util.Date())}"
                    wasScanning -> "The radio could not complete the scan; showing the cached survey."
                    else -> status
                }
            }
        }
        ContextCompat.registerReceiver(
            ctx, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        blocker = ReconEngine.wifiBlocker(ctx)
        load(false)
        if (aps.isEmpty() && blocker == ReconEngine.WifiBlocker.NONE) scan()
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(scanSeq) {
        if (scanSeq == 0) return@LaunchedEffect
        delay(WIFI_SCAN_TIMEOUT_MS)
        if (scanning) {
            scanning = false
            if (measuring != null) surveyNote = "The radio gave no new measurement, so nothing was saved. Try again."
            measuring = null
            load(false)
            status = "No scan result after ${WIFI_SCAN_TIMEOUT_MS / 1000}s; showing the cached survey."
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(cadence) {
        if (cadence == ReconAnalyzers.WifiCadence.MANUAL) return@LaunchedEffect
        while (true) {
            // Leaving the app must not keep spending the four scans Android allows every two minutes.
            if (!scanning && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) scan()
            delay(cadence.intervalMs)
        }
    }

    val evilTwinAlerts = remember(aps) { ReconAnalyzers.analyzeWifiEvilTwins(aps) }
    val evilTwinBssids = remember(evilTwinAlerts) { evilTwinAlerts.flatMap { it.bssids }.toSet() }
    val channelAdvice = remember(aps) { ReconAnalyzers.adviseWifiChannels(aps) }
    var evilTwinPulsed by remember { mutableStateOf(false) }
    LaunchedEffect(evilTwinAlerts.isNotEmpty(), glyphAlerts) {
        if (glyphAlerts && evilTwinAlerts.isNotEmpty() && !evilTwinPulsed) {
            evilTwinPulsed = true
            KaeruSuite.sendGlyphCue(ctx, "warn")
        }
    }

    val openCount = aps.count { it.security == "OPEN" || it.security == "WEP" }
    val dfsCount = channelAdvice.dfsApCount
    val count24 = aps.count { it.band == "2.4 GHz" }
    val count5 = aps.count { it.band == "5 GHz" }
    val count6 = channelAdvice.sixGhzApCount
    val visibleAps = remember(aps, bandFilter, filterPreset, query, sortMode, evilTwinBssids) {
        ReconAnalyzers.filterAndSortWifi(aps, bandFilter, filterPreset, query, sortMode, evilTwinBssids)
    }
    val spectrumBand = if (bandFilter == "All") {
        when {
            aps.any { it.band == "2.4 GHz" } -> "2.4 GHz"
            aps.any { it.band == "5 GHz" } -> "5 GHz"
            else -> "6 GHz"
        }
    } else bandFilter
    val spectrumAps = remember(aps, spectrumBand) { aps.filter { it.band == spectrumBand } }

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            item(key = "wifi_hero") {
                val best = channelAdvice.best5NonDfs ?: channelAdvice.best24
                HeroPanel(
                    eyebrow = "",
                    title = if (aps.isEmpty() || best == null) "What is on the air?" else "Best channel here: ${best.bestChannel}",
                    body = if (aps.isEmpty()) "Scan for Wi-Fi networks nearby. Fake copies, weak security and crowded channels are pointed out."
                    else "${aps.size} access points, " + (if (openCount == 0) "none open" else "$openCount open or badly protected"),
                    art = HeroArt.DRAGON,
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(onClick = { scan() }, enabled = !scanning) {
                            Text(if (scanning) "Scanning…" else if (aps.isEmpty()) stringResource(R.string.scan_wi_fi) else "Scan again")
                        }
                        if (aps.isEmpty()) {
                            OutlinedButton(onClick = {
                                if (!hasWifiScanPerm(ctx)) onRequestPerms() else {
                                    load(false)
                                    status = "Last known results · ${aps.size} access points"
                                }
                            }) { Text(stringResource(R.string.read_cache)) }
                        } else {
                            OutlinedButton(onClick = {
                                val csv = buildString {
                                    appendLine("SSID,BSSID,Vendor,Band,Channel,WidthMHz,Standard,DFS,RSSI,Security,Capabilities,Risk,EvilTwinFlag")
                                    aps.forEach { a ->
                                        val et = a.bssid in evilTwinBssids
                                        appendLine(
                                            "\"${a.ssid.replace("\"", "\"\"")}\",${a.bssid},\"${a.vendor}\",${a.band},${a.channel}," +
                                                "${a.widthMhz},\"${a.standard}\",${a.isDfs},${a.rssi},${a.security}," +
                                                "\"${a.capabilities.joinToString(";")}\",\"${a.riskFlag ?: ""}\",$et"
                                        )
                                    }
                                }
                                copyText(ctx, "Wi-Fi CSV", csv)
                            }) { Text("Copy as CSV") }
                        }
                    }
                }
            }
            item(key = "wifi_controls") {
                Column {
                    // Cadence & Sort controls
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Cadence:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ReconAnalyzers.WifiCadence.entries.forEach { c ->
                            FilterChip(
                                selected = cadence == c,
                                onClick = {
                                    if (c != ReconAnalyzers.WifiCadence.MANUAL && !hasWifiScan) onRequestPerms()
                                    else cadence = c
                                },
                                label = { Text(c.label, fontSize = 13.sp) },
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("Sort:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ReconAnalyzers.WifiSortMode.entries.forEach { s ->
                            FilterChip(
                                selected = sortMode == s,
                                onClick = { sortMode = s },
                                label = { Text(s.label, fontSize = 13.sp) },
                            )
                        }
                    }

                    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    if (!hasWifiScan) {
                        Text(stringResource(R.string.grant_location_permission_to_read_wi_fi), fontSize = 14.sp, color = MaterialTheme.colorScheme.tertiary)
                    }
                    when (blocker) {
                        ReconEngine.WifiBlocker.LOCATION_OFF -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Location is off — Android hides all Wi-Fi scan results until it is on.",
                                fontSize = 14.sp, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = {
                                runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            }) { Text("Location", fontSize = 13.sp) }
                        }
                        ReconEngine.WifiBlocker.WIFI_AND_SCANNING_OFF -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Wi-Fi is off and Wi-Fi scanning is disabled — the radio cannot survey.",
                                fontSize = 14.sp, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = {
                                runCatching { ctx.startActivity(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            }) { Text("Wi-Fi", fontSize = 13.sp) }
                        }
                        ReconEngine.WifiBlocker.NONE -> Unit
                    }
                    status?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    err?.let { Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(4.dp))

                    if (aps.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            MetricTile("APs", "${aps.size}", KaeruTokens.Emerald, Icons.Filled.Router, modifier = Modifier.weight(1f))
                            MetricTile("Open/WEP", "$openCount", if (openCount > 0) KaeruTokens.Crimson else KaeruTokens.Cyan, Icons.Filled.LockOpen, modifier = Modifier.weight(1f))
                            MetricTile("Evil-Twin", "${evilTwinAlerts.size}", if (evilTwinAlerts.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Filled.Warning, modifier = Modifier.weight(1f))
                            MetricTile("DFS / 6G", "$dfsCount/$count6", KaeruTokens.Violet, Icons.Filled.Wifi, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                        KaeruCard {
                            Text("Band Distribution", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            SegmentedBar(
                                segments = listOf(
                                    BarSegment("2.4 GHz", count24.toFloat(), KaeruTokens.Emerald, "$count24"),
                                    BarSegment("5 GHz", count5.toFloat(), KaeruTokens.Cyan, "$count5"),
                                    BarSegment("6 GHz", count6.toFloat(), KaeruTokens.Violet, "$count6"),
                                ),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Filter SSID, BSSID, vendor, standard, security...", fontSize = 14.sp) },
                            leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Filled.Close, "Clear", modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("All", "2.4 GHz", "5 GHz", "6 GHz").forEach { b ->
                                FilterChip(
                                    selected = bandFilter == b,
                                    onClick = { bandFilter = b },
                                    label = { Text(b, fontSize = 13.sp) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ReconAnalyzers.WifiFilterPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = filterPreset == preset,
                                    onClick = { filterPreset = preset },
                                    label = { Text(preset.label, fontSize = 13.sp) },
                                )
                            }
                        }
                    }
                }
            }
            item(key = "wifi_baseline") {
                SiteBaselineCard(ctx = ctx, wifiAps = aps)
            }
            item(key = "wifi_survey") {
                SignalSurveyCard(
                    spots = spots,
                    measuring = measuring,
                    note = surveyNote,
                    onMeasure = { name ->
                        surveyNote = null
                        if (!scanning) scan()
                        // An old scan would be from another room, so only a scan that really started counts.
                        if (scanning) measuring = name
                        else surveyNote = "Android allows four scans in two minutes. Wait a moment, stay here and try again."
                    },
                    onRemove = { spot -> keepSpots(spots - spot) },
                    onClear = { keepSpots(emptyList()) },
                )
            }
            if (evilTwinAlerts.isNotEmpty()) {
                item(key = "wifi_evil_twins") {
                    WifiEvilTwinCard(alerts = evilTwinAlerts)
                }
            }
            if (aps.isNotEmpty()) {
                item(key = "wifi_channel_advisor") {
                    WifiChannelAdvisorCard(advice = channelAdvice)
                }
            }
            if (spectrumAps.isNotEmpty()) {
                item(key = "spectrum_$spectrumBand") {
                    WifiSpectrumCard(spectrumBand = spectrumBand, spectrumAps = spectrumAps, advice = channelAdvice)
                }
            }
            if (aps.isNotEmpty() && visibleAps.isEmpty()) {
                item(key = "wifi_filter_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.Search,
                        title = "No APs match current filters",
                        subtitle = "Clear your search query or switch band/preset filters to inspect all ${aps.size} access points.",
                        actionLabel = "Reset filters",
                        onAction = {
                            query = ""
                            bandFilter = "All"
                            filterPreset = ReconAnalyzers.WifiFilterPreset.ALL
                        },
                    )
                }
            }
            items(visibleAps, key = { "${it.bssid}|${it.freqMhz}|${it.ssid}" }) { ap ->
                WifiApCard(
                    ctx = ctx,
                    ap = ap,
                    isEvilTwin = ap.bssid in evilTwinBssids,
                    expanded = selectedBssid == ap.bssid,
                    rssiHistory = rssiHistory[ap.bssid].orEmpty(),
                    onToggleExpand = { selectedBssid = if (selectedBssid == ap.bssid) null else ap.bssid },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiEvilTwinCard(alerts: List<ReconAnalyzers.EvilTwinAlert>) {
    val hasHigh = alerts.any { it.severity == ReconAnalyzers.Severity.HIGH }
    val accent = if (hasHigh) KaeruTokens.Crimson else KaeruTokens.Amber
    KaeruCard(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, null, tint = accent, modifier = Modifier.size(18.dp))
            Text(
                "EVIL-TWIN / SSID CONFLICT ANALYZER (${alerts.size})",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                color = accent,
            )
        }
        Spacer(Modifier.height(6.dp))
        alerts.forEach { alert ->
            val col = when (alert.severity) {
                ReconAnalyzers.Severity.HIGH -> KaeruTokens.Crimson
                ReconAnalyzers.Severity.MEDIUM -> KaeruTokens.Amber
                ReconAnalyzers.Severity.LOW -> KaeruTokens.Cyan
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                StatusPill(alert.severity.name, col)
                StatusPill(alert.kind.label, col)
            }
            Text(
                alert.summary,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                "BSSIDs: ${alert.bssids.joinToString(", ")}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiChannelAdvisorCard(advice: ReconAnalyzers.WifiChannelAdvice) {
    if (advice.best24 == null && advice.best5NonDfs == null && advice.best6Psc == null) return
    KaeruCard(accent = KaeruTokens.Emerald) {
        Text("Multi-Band Channel Congestion Advisor", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = KaeruTokens.Emerald)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            advice.best24?.let {
                StatusPill("2.4G Best: Ch ${it.bestChannel} (${it.apCount} APs)", KaeruTokens.Emerald)
            }
            advice.best5NonDfs?.let {
                StatusPill("5G non-DFS: Ch ${it.bestChannel} (${it.apCount} overlap)", KaeruTokens.Cyan)
            }
            advice.best5Dfs?.let {
                StatusPill("5G DFS: Ch ${it.bestChannel} (${it.apCount} overlap)", KaeruTokens.Amber)
            }
            advice.best6Psc?.let {
                StatusPill("6G PSC: Ch ${it.bestChannel} (${it.apCount} overlap)", KaeruTokens.Violet)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            "5 GHz split: ${advice.nonDfs5ApCount} non-DFS (36–48/149–165) · ${advice.dfsApCount} DFS (52–144) · 6 GHz: ${advice.sixGhzApCount} APs",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WifiSpectrumCard(
    spectrumBand: String,
    spectrumAps: List<ReconEngine.WifiAp>,
    advice: ReconAnalyzers.WifiChannelAdvice,
) {
    val palette = listOf(KaeruTokens.Emerald, KaeruTokens.Cyan, KaeruTokens.Violet, KaeruTokens.Amber, KaeruTokens.Crimson)
    val (minCh, maxCh) = when (spectrumBand) {
        "2.4 GHz" -> 0f to 15f
        "5 GHz" -> 32f to 170f
        else -> 1f to 233f
    }
    val peaks = spectrumAps.mapIndexed { idx, ap ->
        val halfW = when (spectrumBand) {
            "2.4 GHz" -> (ap.widthMhz / 10f).coerceIn(1.5f, 4f)
            else -> (ap.widthMhz / 10f).coerceIn(2f, 16f)
        }
        SpectrumPeak(
            label = ap.ssid,
            channel = ap.channel.toFloat(),
            halfWidthChannels = halfW,
            rssiDbm = ap.rssi,
            color = if (ap.riskFlag != null) KaeruTokens.Crimson else palette[idx % palette.size],
        )
    }
    val bestLabel = when (spectrumBand) {
        "2.4 GHz" -> advice.best24?.let { "BEST CH ${it.bestChannel}" }
        "5 GHz" -> advice.best5NonDfs?.let { "BEST CH ${it.bestChannel}" }
        else -> advice.best6Psc?.let { "BEST PSC ${it.bestChannel}" }
    }
    KaeruCard(accent = KaeruTokens.Cyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("$spectrumBand Channel Spectrum", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = KaeruTokens.Cyan)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (bestLabel != null) {
                    StatusPill(bestLabel, KaeruTokens.Emerald)
                }
                StatusPill("${spectrumAps.size} APs", KaeruTokens.Cyan)
            }
        }
        Spacer(Modifier.height(4.dp))
        SpectrumChart(peaks = peaks, minChannel = minCh, maxChannel = maxCh)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiApCard(
    ctx: Context,
    ap: ReconEngine.WifiAp,
    isEvilTwin: Boolean,
    expanded: Boolean,
    rssiHistory: List<Float>,
    onToggleExpand: () -> Unit,
) {
    val accentColor = when {
        isEvilTwin -> KaeruTokens.Crimson
        ap.riskFlag != null -> KaeruTokens.Amber
        ap.security == "OPEN" || ap.security == "WEP" -> KaeruTokens.Crimson
        else -> KaeruTokens.Emerald
    }
    KaeruCard(
        flat = true,
        accent = if (accentColor == KaeruTokens.Emerald) null else accentColor,
        modifier = Modifier.clickable(
            onClickLabel = if (expanded) "Hide details" else "Show details",
            role = Role.Button,
            onClick = onToggleExpand,
        ).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isEvilTwin) Icons.Filled.Warning else Icons.Filled.Wifi,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        ap.ssid,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = if (ap.hidden) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "${ap.bssid} · ${ap.vendor}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    SignalBars(rssiDbm = ap.rssi)
                    Text(
                        "${ap.rssi} dBm",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (ap.rssi > -60) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatusPill("${ap.band} · Ch ${ap.channel}", KaeruTokens.Cyan)
                if (ap.widthMhz > 0) StatusPill("${ap.widthMhz} MHz", KaeruTokens.SlateMuted)
                if (ap.standard.isNotBlank()) StatusPill(ap.standard, KaeruTokens.Violet)
                StatusPill(
                    ap.security,
                    if (ap.security == "OPEN" || ap.security == "WEP" || ap.security == "WPA") KaeruTokens.Crimson else KaeruTokens.Emerald,
                )
                if (isEvilTwin) StatusPill("EVIL TWIN?", KaeruTokens.Crimson)
                ap.capabilities.forEach { cap ->
                    val col = when {
                        cap == "DFS" -> KaeruTokens.Amber
                        cap == "WPS" -> KaeruTokens.Amber
                        cap.startsWith("Passpoint") || cap.startsWith("802.11mc") -> KaeruTokens.Cyan
                        else -> KaeruTokens.SlateMuted
                    }
                    StatusPill(cap, col)
                }
            }
            ap.riskFlag?.let {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Warning, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.alert_1_s, it), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Crimson)
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C1C23))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                ) {
                    KvRow("Frequency", "${ap.freqMhz} MHz (Ch ${ap.channel}, ${ap.widthMhz} MHz wide)", KaeruTokens.Cyan)
                    if (ap.rawCapabilities.isNotBlank()) {
                        KvRow("Raw Capabilities", ap.rawCapabilities)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("RSSI Signal History (${rssiHistory.size} samples — re-scan to track)", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    SparklineChart(values = rssiHistory, color = if (ap.riskFlag != null || isEvilTwin) KaeruTokens.Crimson else KaeruTokens.Emerald)
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(
                        onClick = { copyText(ctx, "BSSID", ap.bssid) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Copy BSSID", fontSize = 13.sp) },
                    )
                    if (!ap.hidden && ap.ssid.isNotBlank()) {
                        AssistChip(
                            onClick = { copyText(ctx, "SSID", ap.ssid) },
                            label = { Text("Copy SSID", fontSize = 13.sp) },
                        )
                    }
                }
            }
        }
    }
}
