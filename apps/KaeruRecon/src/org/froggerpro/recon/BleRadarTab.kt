// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// BLE Tracker Radar, Scan Profiles, Following-Tracker Thresholds, Trusted Allowlist,
// and Deep Advertisement Frame / Beacon / AD-Structure TLV Decoder UI.
package org.froggerpro.recon

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.PolarRadarPlot
import org.froggerpro.common.RadarBlip
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SignalBars
import org.froggerpro.common.SparklineChart
import org.froggerpro.common.StatusPill
import java.util.Locale
import kotlin.math.abs

private const val MAX_BLE_DEVICES = 256
private const val BLE_UI_THROTTLE_MS = 500L

private enum class BleFilterMode(val label: String) {
    ALL("All"),
    TRACKERS("Trackers"),
    BEACONS("Decoded Beacons"),
    TRUSTED("Trusted"),
}

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("MissingPermission")
@Composable
internal fun BleRadarTab(
    ctx: Context,
    lifecycle: Lifecycle,
    permVersion: Int,
    glyphAlerts: Boolean = true,
    onRequestPerms: () -> Unit,
) {
    var userWantedScan by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("Idle — tap Start Radar to scan BLE, beacons & AirTag/FindMy/Tile/Flipper trackers") }
    var scanProfile by remember { mutableStateOf(ReconAnalyzers.BleScanProfile.LOW_LATENCY) }
    var followDurSec by remember { mutableStateOf(90L) }
    var followMinHits by remember { mutableStateOf(3) }
    var showConfig by remember { mutableStateOf(false) }
    var trustedAddrs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filterMode by remember { mutableStateOf(BleFilterMode.ALL) }
    var bleQuery by remember { mutableStateOf("") }
    var focusedAddr by remember { mutableStateOf<String?>(null) }

    val rawDevices = remember { LinkedHashMap<String, ReconEngine.BleDevice>() }
    val firstSeenMap = remember { LinkedHashMap<String, Long>() }
    val hitCountMap = remember { LinkedHashMap<String, Int>() }
    val windowSightingsMap = remember { LinkedHashMap<String, SiteBaseline.BleWindowSighting>() }
    val dirtyFlag = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var sortedDevices by remember { mutableStateOf<List<ReconEngine.BleDevice>>(emptyList()) }
    var persistenceSnapshot by remember { mutableStateOf<Map<String, Pair<Long, Int>>>(emptyMap()) }
    var windowSightingsSnapshot by remember { mutableStateOf<List<SiteBaseline.BleWindowSighting>>(emptyList()) }

    fun publishSnapshot() {
        val (snap, pSnap, wSnap) = synchronized(rawDevices) {
            dirtyFlag.set(false)
            val list = rawDevices.values.sortedWith(
                compareByDescending<ReconEngine.BleDevice> { it.trackerAlert != null && it.address !in trustedAddrs }
                    .thenByDescending { it.decodedFrame?.beacons?.isNotEmpty() == true }
                    .thenByDescending { it.rssi }
            )
            val p = HashMap<String, Pair<Long, Int>>(firstSeenMap.size)
            for ((addr, first) in firstSeenMap) {
                p[addr] = first to (hitCountMap[addr] ?: 1)
            }
            Triple(list, p, windowSightingsMap.values.toList())
        }
        sortedDevices = snap
        persistenceSnapshot = pSnap
        windowSightingsSnapshot = wSnap
    }

    val callback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val d = ReconEngine.parseBleResult(result)
                synchronized(rawDevices) {
                    if (d.address !in rawDevices && rawDevices.size >= MAX_BLE_DEVICES) {
                        val victim = rawDevices.values
                            .filter { it.trackerAlert == null }
                            .minWithOrNull(compareBy<ReconEngine.BleDevice> { it.lastSeenMs }.thenBy { it.rssi })
                            ?: rawDevices.values.minByOrNull { it.lastSeenMs }
                        if (victim != null) {
                            rawDevices.remove(victim.address)
                            firstSeenMap.remove(victim.address)
                            hitCountMap.remove(victim.address)
                        }
                    }
                    firstSeenMap.putIfAbsent(d.address, d.lastSeenMs)
                    hitCountMap[d.address] = (hitCountMap[d.address] ?: 0) + 1
                    val bucket = d.lastSeenMs / SiteBaseline.DEFAULT_TRACKER_WINDOW_MS
                    val windowId = "t$bucket"
                    val fp = SiteBaseline.bleFingerprint(d.name, d.services, d.trackerAlert)
                    val sKey = "${d.address}|$windowId"
                    val prev = windowSightingsMap[sKey]
                    if (prev == null || d.rssi > prev.rssi) {
                        windowSightingsMap[sKey] = SiteBaseline.BleWindowSighting(
                            address = d.address,
                            name = d.name,
                            fingerprint = fp,
                            rssi = d.rssi,
                            windowId = windowId,
                            timestampMs = d.lastSeenMs,
                        )
                        while (windowSightingsMap.size > 1024) {
                            windowSightingsMap.remove(windowSightingsMap.keys.first())
                        }
                    }
                    rawDevices[d.address] = d
                    dirtyFlag.set(true)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    statusMsg = "BLE scan failed (code $errorCode)"
                    scanning = false
                    userWantedScan = false
                }
            }
        }
    }

    fun canScanNow(): Boolean = if (Build.VERSION.SDK_INT >= 31) {
        hasPerm(ctx, Manifest.permission.BLUETOOTH_SCAN) && hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    } else {
        hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun buildScanSettings(profile: ReconAnalyzers.BleScanProfile): ScanSettings {
        val b = ScanSettings.Builder()
        when (profile) {
            ReconAnalyzers.BleScanProfile.BALANCED -> b.setScanMode(ScanSettings.SCAN_MODE_BALANCED).setLegacy(true)
            ReconAnalyzers.BleScanProfile.LOW_LATENCY -> b.setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setLegacy(true)
            ReconAnalyzers.BleScanProfile.LOW_POWER -> b.setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).setLegacy(true)
            ReconAnalyzers.BleScanProfile.EXTENDED_PHY -> b
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        }
        return b.build()
    }

    fun stopHardwareScan() {
        runCatching {
            val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bluetoothLeScanner?.stopScan(callback)
        }
        scanning = false
        if (dirtyFlag.get()) publishSnapshot()
    }

    fun startHardwareScan(profile: ReconAnalyzers.BleScanProfile = scanProfile) {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = bm?.adapter?.bluetoothLeScanner
        if (scanner == null || bm.adapter?.isEnabled != true) {
            statusMsg = "Bluetooth is off or BLE scanner unavailable"
            scanning = false
            userWantedScan = false
            return
        }
        runCatching {
            scanner.startScan(null, buildScanSettings(profile), callback)
            scanning = true
            userWantedScan = true
            statusMsg = if (ReconEngine.wifiBlocker(ctx) == ReconEngine.WifiBlocker.LOCATION_OFF) {
                "Scanning (${profile.label})… Location is off, so Android may deliver no BLE results until it is on."
            } else {
                "Scanning BLE spectrum · ${profile.label} (${profile.detail})"
            }
        }.onFailure {
            scanning = false
            userWantedScan = false
            statusMsg = "Start scan error: ${it.message}"
        }
    }

    LaunchedEffect(scanning) {
        while (scanning) {
            if (dirtyFlag.get()) publishSnapshot()
            delay(BLE_UI_THROTTLE_MS)
        }
        if (dirtyFlag.get()) publishSnapshot()
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (scanning) {
                        stopHardwareScan()
                        statusMsg = "Paused in background"
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (userWantedScan && !scanning && canScanNow()) {
                        startHardwareScan()
                    }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stopHardwareScan()
        }
    }

    val canScan = remember(permVersion) { canScanNow() }
    val bleRssiHistory = remember { LinkedHashMap<String, MutableList<Float>>() }
    LaunchedEffect(sortedDevices) {
        sortedDevices.forEach { d ->
            val hist = bleRssiHistory.getOrPut(d.address) { mutableListOf() }
            if (hist.lastOrNull() != d.rssi.toFloat() || hist.isEmpty()) {
                hist.add(d.rssi.toFloat())
                if (hist.size > 30) hist.removeAt(0)
            }
        }
        val active = sortedDevices.mapTo(HashSet()) { it.address }
        val it = bleRssiHistory.keys.iterator()
        while (bleRssiHistory.size > 256 && it.hasNext()) {
            val k = it.next()
            if (k !in active) it.remove()
        }
        while (bleRssiHistory.size > 512 && bleRssiHistory.isNotEmpty()) {
            bleRssiHistory.remove(bleRssiHistory.keys.first())
        }
    }

    val followingTrackers = remember(sortedDevices, persistenceSnapshot, trustedAddrs, followDurSec, followMinHits) {
        sortedDevices.filter { d ->
            val (first, hits) = persistenceSnapshot[d.address] ?: return@filter false
            ReconAnalyzers.isFollowingTracker(
                isTracker = d.trackerAlert != null,
                isTrusted = d.address in trustedAddrs,
                firstSeenMs = first,
                lastSeenMs = d.lastSeenMs,
                hits = hits,
                minDurationSec = followDurSec,
                minHits = followMinHits,
            )
        }
    }
    var followingPulsed by remember { mutableStateOf(false) }
    LaunchedEffect(followingTrackers.isNotEmpty(), glyphAlerts) {
        if (glyphAlerts && followingTrackers.isNotEmpty() && !followingPulsed) {
            followingPulsed = true
            KaeruSuite.sendGlyphCue(ctx, "rf")
        }
    }

    // Action row
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = {
            if (!canScan) {
                onRequestPerms()
            } else if (scanning || userWantedScan) {
                userWantedScan = false
                stopHardwareScan()
                statusMsg = "Stopped (${sortedDevices.size} devices seen)"
            } else {
                userWantedScan = true
                startHardwareScan()
            }
        }) { Text(if (scanning) "Stop Radar" else "Start Radar") }
        OutlinedButton(onClick = {
            synchronized(rawDevices) {
                rawDevices.clear()
                firstSeenMap.clear()
                hitCountMap.clear()
                windowSightingsMap.clear()
                dirtyFlag.set(false)
            }
            bleRssiHistory.clear()
            sortedDevices = emptyList()
            persistenceSnapshot = emptyMap()
            windowSightingsSnapshot = emptyList()
        }) { Text(stringResource(R.string.clear)) }
        FilterChip(
            selected = showConfig,
            onClick = { showConfig = !showConfig },
            leadingIcon = { Icon(Icons.Filled.Tune, null, modifier = Modifier.size(14.dp)) },
            label = { Text("${scanProfile.label} · ${followDurSec}s/${followMinHits}x", fontSize = 13.sp) },
        )
        if (sortedDevices.isNotEmpty()) {
            OutlinedButton(onClick = {
                val csv = buildString {
                    appendLine("Name,Address,Vendor,RSSI,PHY,TxPower,Trusted,TrackerAlert,Following,DurationSec,Sightings,DecodedBeacons,Services")
                    sortedDevices.forEach { d ->
                        val (first, hits) = persistenceSnapshot[d.address] ?: (d.lastSeenMs to 1)
                        val durSec = ((d.lastSeenMs - first) / 1000L).coerceAtLeast(0L)
                        val trusted = d.address in trustedAddrs
                        val following = ReconAnalyzers.isFollowingTracker(
                            d.trackerAlert != null, trusted, first, d.lastSeenMs, hits, followDurSec, followMinHits,
                        )
                        val beacons = d.decodedFrame?.beacons?.joinToString(";") { "${it.protocol}:${it.subtype}" }.orEmpty()
                        appendLine(
                            "\"${d.name.replace("\"", "\"\"")}\",${d.address},\"${d.vendor}\",${d.rssi}," +
                                "\"${d.primaryPhy ?: ""}\",${d.txPowerDbm ?: ""},$trusted,\"${d.trackerAlert ?: ""}\"," +
                                "$following,$durSec,$hits,\"$beacons\",\"${d.services.joinToString(";")}\""
                        )
                    }
                }
                copyText(ctx, "BLE CSV", csv)
            }) { Text("CSV", fontSize = 13.sp) }
        }
    }

    if (showConfig) {
        Spacer(Modifier.height(4.dp))
        BleConfigCard(
            scanProfile = scanProfile,
            followDurSec = followDurSec,
            followMinHits = followMinHits,
            trustedCount = trustedAddrs.size,
            onSelectProfile = { next ->
                scanProfile = next
                if (scanning) {
                    stopHardwareScan()
                    startHardwareScan(next)
                }
            },
            onSelectDuration = { followDurSec = it },
            onSelectMinHits = { followMinHits = it },
            onClearTrusted = { trustedAddrs = emptySet() },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BleFilterMode.entries.forEach { mode ->
            val badge = when (mode) {
                BleFilterMode.TRUSTED -> if (trustedAddrs.isNotEmpty()) " (${trustedAddrs.size})" else ""
                else -> ""
            }
            FilterChip(
                selected = filterMode == mode,
                onClick = { filterMode = mode },
                label = { Text("${mode.label}$badge", fontSize = 13.sp) },
            )
        }
    }

    if (sortedDevices.isNotEmpty()) {
        OutlinedTextField(
            value = bleQuery,
            onValueChange = { bleQuery = it },
            placeholder = { Text("Filter BLE name, MAC, vendor, beacon, or tracker...", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (bleQuery.isNotEmpty()) {
                    IconButton(onClick = { bleQuery = "" }) {
                        Icon(Icons.Filled.Close, "Clear", modifier = Modifier.size(16.dp))
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Text(statusMsg, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
    Spacer(Modifier.height(4.dp))

    val displayedBle = remember(sortedDevices, filterMode, bleQuery, trustedAddrs) {
        val q = bleQuery.trim().lowercase(Locale.US)
        sortedDevices.filter { d ->
            val modeOk = when (filterMode) {
                BleFilterMode.ALL -> true
                BleFilterMode.TRACKERS -> d.trackerAlert != null
                BleFilterMode.BEACONS -> d.decodedFrame?.beacons?.isNotEmpty() == true
                BleFilterMode.TRUSTED -> d.address in trustedAddrs
            }
            val beaconStr = d.decodedFrame?.beacons?.joinToString(" ") { "${it.protocol} ${it.subtype}" }.orEmpty()
            val queryOk = q.isEmpty() ||
                d.name.lowercase(Locale.US).contains(q) ||
                d.address.lowercase(Locale.US).contains(q) ||
                d.vendor.lowercase(Locale.US).contains(q) ||
                beaconStr.lowercase(Locale.US).contains(q) ||
                (d.trackerAlert?.lowercase(Locale.US)?.contains(q) == true)
            modeOk && queryOk
        }
    }

    val radarBlips = remember(displayedBle, trustedAddrs) {
        displayedBle.take(40).map { d ->
            val angle = (abs(d.address.hashCode()) % 360).toFloat()
            val distFrac = ((-d.rssi - 35f) / 65f).coerceIn(0.10f, 0.94f)
            val trusted = d.address in trustedAddrs
            RadarBlip(
                id = d.address,
                angleDeg = angle,
                radiusFraction = distFrac,
                color = when {
                    trusted -> KaeruTokens.Emerald
                    d.trackerAlert != null -> KaeruTokens.Crimson
                    d.decodedFrame?.beacons?.isNotEmpty() == true -> KaeruTokens.Violet
                    d.rssi > -58 -> KaeruTokens.Emerald
                    else -> KaeruTokens.Cyan
                },
                emphasized = d.trackerAlert != null && !trusted,
            )
        }
    }

    val activeAlerts = sortedDevices.count { it.trackerAlert != null && it.address !in trustedAddrs }
    val beaconCount = sortedDevices.count { it.decodedFrame?.beacons?.isNotEmpty() == true }
    val trustedCount = sortedDevices.count { it.address in trustedAddrs }
    val otherBleCount = (sortedDevices.size - activeAlerts - beaconCount - trustedCount).coerceAtLeast(0)

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            item(key = "ble_radar_canvas") {
                KaeruCard(accent = if (activeAlerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BleRadar(
                            blips = radarBlips,
                            scanning = scanning,
                            sweepColor = if (activeAlerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            modifier = Modifier.size(148.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MetricTile("BLE Seen", "${sortedDevices.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                                MetricTile("Beacons", "$beaconCount", KaeruTokens.Violet, modifier = Modifier.weight(1f))
                            }
                            MetricTile(
                                "Active Trackers",
                                "$activeAlerts",
                                if (activeAlerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "Tap any device for proximity, beacon decoder, AD-TLV hex & Trust allowlist.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (sortedDevices.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        SegmentedBar(
                            segments = listOf(
                                BarSegment("Trackers", activeAlerts.toFloat(), KaeruTokens.Crimson, "$activeAlerts"),
                                BarSegment("Beacons", beaconCount.toFloat(), KaeruTokens.Violet, "$beaconCount"),
                                BarSegment("Trusted", trustedCount.toFloat(), KaeruTokens.Emerald, "$trustedCount"),
                                BarSegment("Other", otherBleCount.toFloat(), KaeruTokens.Cyan, "$otherBleCount"),
                            ),
                        )
                    }
                }
            }
            item(key = "ble_baseline") {
                val counts = remember(persistenceSnapshot) {
                    persistenceSnapshot.mapValues { it.value.second }
                }
                SiteBaselineCard(
                    ctx = ctx,
                    bleDevices = sortedDevices,
                    bleSeenCounts = counts,
                    bleSightings = windowSightingsSnapshot,
                )
            }
            if (followingTrackers.isNotEmpty()) {
                item(key = "following_alert") {
                    BleFollowingAlertCard(
                        followingTrackers = followingTrackers,
                        persistenceSnapshot = persistenceSnapshot,
                        minDurSec = followDurSec,
                        minHits = followMinHits,
                    )
                }
            }
            if (sortedDevices.isEmpty() && !scanning) {
                item(key = "ble_empty_idle") {
                    EmptyStateCard(
                        icon = Icons.Filled.BluetoothSearching,
                        title = "BLE Tracker Radar Ready",
                        subtitle = "Start the radar to plot nearby Bluetooth devices by signal distance, decode iBeacon / Eddystone / FindMy frames, and catch trackers following you.",
                        actionLabel = "Start Radar",
                        onAction = {
                            if (!canScan) onRequestPerms() else {
                                userWantedScan = true
                                startHardwareScan()
                            }
                        },
                    )
                }
            } else if (displayedBle.isEmpty() && sortedDevices.isNotEmpty()) {
                item(key = "ble_filter_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.Search,
                        title = "No BLE devices match filters",
                        subtitle = "Reset your filter chip or search text to see all ${sortedDevices.size} detected devices.",
                        actionLabel = "Reset filters",
                        onAction = {
                            filterMode = BleFilterMode.ALL
                            bleQuery = ""
                        },
                    )
                }
            }
            items(displayedBle, key = { it.address }) { d ->
                val (firstSeen, hits) = persistenceSnapshot[d.address] ?: (d.lastSeenMs to 1)
                val durSec = ((d.lastSeenMs - firstSeen) / 1000L).coerceAtLeast(0L)
                val trusted = d.address in trustedAddrs
                val isFollowing = ReconAnalyzers.isFollowingTracker(
                    d.trackerAlert != null, trusted, firstSeen, d.lastSeenMs, hits, followDurSec, followMinHits,
                )
                BleDeviceCard(
                    ctx = ctx,
                    device = d,
                    hits = hits,
                    durSec = durSec,
                    trusted = trusted,
                    isFollowing = isFollowing,
                    expanded = focusedAddr == d.address,
                    rssiHistory = bleRssiHistory[d.address].orEmpty(),
                    onToggleExpand = { focusedAddr = if (focusedAddr == d.address) null else d.address },
                    onToggleTrust = {
                        trustedAddrs = if (trusted) trustedAddrs - d.address else trustedAddrs + d.address
                    },
                )
            }
        }
    }
}

/** The radar plot. The sweep animates only while a scan runs, so an idle tab draws no frames. */
@Composable
private fun BleRadar(blips: List<RadarBlip>, scanning: Boolean, sweepColor: Color, modifier: Modifier) {
    if (!scanning) {
        PolarRadarPlot(blips = blips, sweepAngleDeg = null, sweepColor = sweepColor, modifier = modifier)
        return
    }
    val angle by rememberInfiniteTransition(label = "bleSweep").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    PolarRadarPlot(blips = blips, sweepAngleDeg = angle, sweepColor = sweepColor, modifier = modifier)
}

@Composable
private fun BleConfigCard(
    scanProfile: ReconAnalyzers.BleScanProfile,
    followDurSec: Long,
    followMinHits: Int,
    trustedCount: Int,
    onSelectProfile: (ReconAnalyzers.BleScanProfile) -> Unit,
    onSelectDuration: (Long) -> Unit,
    onSelectMinHits: (Int) -> Unit,
    onClearTrusted: () -> Unit,
) {
    KaeruCard(accent = KaeruTokens.Cyan) {
        Text("BLE Scan Profile", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Cyan)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReconAnalyzers.BleScanProfile.entries.forEach { p ->
                FilterChip(
                    selected = scanProfile == p,
                    onClick = { onSelectProfile(p) },
                    label = { Text(p.label, fontSize = 13.sp) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("Following-Tracker Alert Threshold", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Amber)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Duration:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf(30L, 60L, 90L, 180L).forEach { sec ->
                FilterChip(
                    selected = followDurSec == sec,
                    onClick = { onSelectDuration(sec) },
                    label = { Text("${sec}s", fontSize = 13.sp) },
                )
            }
            Spacer(Modifier.width(4.dp))
            Text("Hits:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf(2, 3, 5).forEach { h ->
                FilterChip(
                    selected = followMinHits == h,
                    onClick = { onSelectMinHits(h) },
                    label = { Text("≥$h", fontSize = 13.sp) },
                )
            }
        }
        if (trustedCount > 0) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Trusted allowlist: $trustedCount device(s) muted from tracker alerts (in-memory)",
                    fontSize = 13.sp,
                    color = KaeruTokens.Emerald,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onClearTrusted) { Text("Clear", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun BleFollowingAlertCard(
    followingTrackers: List<ReconEngine.BleDevice>,
    persistenceSnapshot: Map<String, Pair<Long, Int>>,
    minDurSec: Long,
    minHits: Int,
) {
    KaeruCard(accent = KaeruTokens.Crimson) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(20.dp))
            Text(
                "POSSIBLE TRACKER FOLLOWING YOU (${followingTrackers.size} · ≥${minDurSec}s & ≥$minHits hits)",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                color = KaeruTokens.Crimson,
            )
        }
        Spacer(Modifier.height(4.dp))
        followingTrackers.forEach { t ->
            val (first, hits) = persistenceSnapshot[t.address] ?: (t.lastSeenMs to 1)
            val durSec = ((t.lastSeenMs - first) / 1000L).coerceAtLeast(0L)
            val durFmt = if (durSec >= 60) "${durSec / 60}m ${durSec % 60}s" else "${durSec}s"
            Text(
                "• ${t.trackerAlert} (${t.address}) · seen $durFmt ($hits pings) · ${t.rssi} dBm",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleDeviceCard(
    ctx: Context,
    device: ReconEngine.BleDevice,
    hits: Int,
    durSec: Long,
    trusted: Boolean,
    isFollowing: Boolean,
    expanded: Boolean,
    rssiHistory: List<Float>,
    onToggleExpand: () -> Unit,
    onToggleTrust: () -> Unit,
) {
    val accentColor = when {
        trusted -> KaeruTokens.Emerald
        device.trackerAlert != null -> KaeruTokens.Crimson
        device.decodedFrame?.beacons?.isNotEmpty() == true -> KaeruTokens.Violet
        else -> KaeruTokens.Cyan
    }
    val borderColor = when {
        trusted -> KaeruTokens.Emerald.copy(alpha = 0.55f)
        device.trackerAlert != null -> KaeruTokens.Crimson.copy(alpha = 0.6f)
        device.decodedFrame?.beacons?.isNotEmpty() == true -> KaeruTokens.Violet.copy(alpha = 0.5f)
        else -> KaeruTokens.BorderSubtle
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().clickable(
            onClickLabel = if (expanded) "Hide details" else "Show details",
            role = Role.Button,
            onClick = onToggleExpand,
        ).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        when {
                            trusted -> Icons.Filled.VerifiedUser
                            device.trackerAlert != null -> Icons.Filled.Warning
                            else -> Icons.Filled.BluetoothSearching
                        },
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(device.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("${device.address} · ${device.vendor}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    SignalBars(rssiDbm = device.rssi)
                    Text("${device.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Emerald)
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (device.services.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Services: ${device.services.joinToString(", ")}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
            }
            val beacons = device.decodedFrame?.beacons.orEmpty()
            if (trusted || device.trackerAlert != null || beacons.isNotEmpty() || device.primaryPhy != null) {
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (trusted) {
                        StatusPill("TRUSTED", KaeruTokens.Emerald)
                    }
                    device.trackerAlert?.let { alert ->
                        StatusPill(
                            if (trusted) "MUTED: $alert" else "TRACKER: $alert",
                            if (trusted) KaeruTokens.SlateMuted else KaeruTokens.Crimson,
                        )
                    }
                    if (isFollowing) {
                        val durFmt = if (durSec >= 60) "${durSec / 60}m ${durSec % 60}s" else "${durSec}s"
                        StatusPill("FOLLOWING · $durFmt", KaeruTokens.Amber)
                    }
                    beacons.forEach { b ->
                        StatusPill("${b.protocol}: ${b.subtype}", KaeruTokens.Violet)
                    }
                    device.primaryPhy?.let { phy -> StatusPill(phy, KaeruTokens.SlateMuted) }
                    device.txPowerDbm?.let { tx -> StatusPill("TX $tx dBm", KaeruTokens.SlateMuted) }
                }
            }
            if (expanded) {
                val proximity = when {
                    device.rssi >= -52 -> "VERY CLOSE (< 1m)"
                    device.rssi >= -68 -> "NEAR (1–4m)"
                    device.rssi >= -82 -> "MEDIUM (4–12m)"
                    else -> "FAR (> 12m)"
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Live Proximity ($hits pings · ${if (device.isConnectable == true) "Connectable" else "Non-connectable"})",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StatusPill(proximity, if (device.rssi >= -60) KaeruTokens.Crimson else KaeruTokens.Emerald)
                }
                Spacer(Modifier.height(4.dp))
                SparklineChart(
                    values = rssiHistory,
                    color = if (device.trackerAlert != null && !trusted) KaeruTokens.Crimson else KaeruTokens.Cyan,
                )

                // Decoded Beacon / Protocol Details
                if (beacons.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Decoded Advertisement Frames", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Violet)
                    beacons.forEach { b ->
                        Text(
                            "${b.protocol} · ${b.subtype}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        b.details.forEach { (k, v) ->
                            KvRow(key = k, value = v, valueColor = KaeruTokens.Cyan)
                        }
                    }
                }

                // Raw AD-Structure TLV Breakdown
                val tlvs = device.decodedFrame?.adStructures.orEmpty()
                if (tlvs.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("AD-Structure TLV Breakdown (${tlvs.size} fields)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Cyan)
                    tlvs.forEach { ad ->
                        val typeHex = "0x${ad.type.toString(16).uppercase(Locale.US).padStart(2, '0')}"
                        val summaryPart = if (!ad.summary.isNullOrBlank()) " — ${ad.summary}" else ""
                        Text(
                            "[$typeHex] ${ad.typeName} (${ad.length}B)$summaryPart",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Text(
                            ad.hex,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AssistChip(
                        onClick = onToggleTrust,
                        leadingIcon = {
                            Icon(
                                if (trusted) Icons.Filled.VerifiedUser else Icons.Filled.Shield,
                                null,
                                tint = if (trusted) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        label = { Text(if (trusted) "Trusted (Tap to Untrust)" else "Mark Trusted", fontSize = 13.sp) },
                    )
                    AssistChip(
                        onClick = { copyText(ctx, "BLE MAC", device.address) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Copy MAC", fontSize = 13.sp) },
                    )
                    val rawHex = device.decodedFrame?.rawHex.orEmpty()
                    if (rawHex.isNotEmpty()) {
                        AssistChip(
                            onClick = { copyText(ctx, "BLE ADV TLV Hex", rawHex) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                            label = { Text("Copy TLV Hex", fontSize = 13.sp) },
                        )
                    }
                }
            }
        }
    }
}
