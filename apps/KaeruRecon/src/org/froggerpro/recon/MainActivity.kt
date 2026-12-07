// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Wireless, RF, BLE Tracker Radar, Cellular/GNSS & LAN Recon UI.
package org.froggerpro.recon

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.PolarRadarPlot
import org.froggerpro.common.RadarBlip
import org.froggerpro.common.SignalBars
import org.froggerpro.common.SparklineChart
import org.froggerpro.common.SpectrumChart
import org.froggerpro.common.SpectrumPeak
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import kotlin.math.abs
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


private enum class ReconTab { WIFI, BLE, CELL_GNSS, LAN }
private const val MAX_BLE_DEVICES = 256
private const val BLE_UI_THROTTLE_MS = 500L

class MainActivity : ComponentActivity() {
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        setContent {
            MaterialTheme(colorScheme = KaeruColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ReconApp(
                        lifecycle = this@MainActivity.lifecycle,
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

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

private fun hasPerm(ctx: Context, perm: String): Boolean =
    ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

@Composable
private fun ReconApp(lifecycle: Lifecycle, flagSecure: Boolean, onToggleFlagSecure: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(ReconTab.WIFI) }
    var permVersion by remember { mutableStateOf(0) }

    val neededPerms = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }.toTypedArray()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permVersion++ }

    Scaffold(
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_recon),
                subtitle = stringResource(R.string.wi_fi_ble_tracker_radar_cell_gnss_lan),
                icon = Icons.Filled.Radar,
                accent = KaeruTokens.Emerald,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
                actions = {
                    OutlinedButton(onClick = { permLauncher.launch(neededPerms) }) {
                        Text(stringResource(R.string.perms), fontSize = 11.sp)
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                NavigationBarItem(
                    selected = tab == ReconTab.WIFI,
                    onClick = { tab = ReconTab.WIFI },
                    icon = { Icon(Icons.Filled.Wifi, null) },
                    label = { Text(stringResource(R.string.wi_fi)) },
                )
                NavigationBarItem(
                    selected = tab == ReconTab.BLE,
                    onClick = { tab = ReconTab.BLE },
                    icon = { Icon(Icons.Filled.BluetoothSearching, null) },
                    label = { Text(stringResource(R.string.ble_tags)) },
                )
                NavigationBarItem(
                    selected = tab == ReconTab.CELL_GNSS,
                    onClick = { tab = ReconTab.CELL_GNSS },
                    icon = { Icon(Icons.Filled.CellTower, null) },
                    label = { Text(stringResource(R.string.cell_gnss)) },
                )
                NavigationBarItem(
                    selected = tab == ReconTab.LAN,
                    onClick = { tab = ReconTab.LAN },
                    icon = { Icon(Icons.Filled.Lan, null) },
                    label = { Text(stringResource(R.string.lan)) },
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
                ReconTab.WIFI -> WifiTab(ctx, permVersion) { permLauncher.launch(neededPerms) }
                ReconTab.BLE -> BleRadarTab(ctx, lifecycle, permVersion) { permLauncher.launch(neededPerms) }
                ReconTab.CELL_GNSS -> CellGnssTab(ctx, lifecycle, permVersion) { permLauncher.launch(neededPerms) }
                ReconTab.LAN -> LanTab()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiTab(ctx: Context, permVersion: Int, onRequestPerms: () -> Unit) {
    var aps by remember { mutableStateOf<List<ReconEngine.WifiAp>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var bandFilter by remember { mutableStateOf("2.4 GHz") }
    var selectedBssid by remember { mutableStateOf<String?>(null) }
    val rssiHistory = remember { LinkedHashMap<String, MutableList<Float>>() }

    fun refresh(trigger: Boolean) {
        val r = ReconEngine.scanWifi(ctx, trigger)
        val list = r.getOrDefault(emptyList())
        aps = list
        list.forEach { ap ->
            val hist = rssiHistory.getOrPut(ap.bssid) { mutableListOf() }
            hist.add(ap.rssi.toFloat())
            if (hist.size > 24) hist.removeAt(0)
        }
        err = r.exceptionOrNull()?.message
    }

    LaunchedEffect(permVersion) {
        if (hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) refresh(false)
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = {
            if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) onRequestPerms() else refresh(true)
        }) { Text(stringResource(R.string.scan_wi_fi)) }
        OutlinedButton(onClick = {
            if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) onRequestPerms() else refresh(false)
        }) { Text(stringResource(R.string.read_cache)) }
        if (aps.isNotEmpty()) {
            OutlinedButton(onClick = {
                val csv = buildString {
                    appendLine("SSID,BSSID,Vendor,Band,Channel,WidthMHz,RSSI,Security,Risk")
                    aps.forEach { a ->
                        appendLine("\"${a.ssid.replace("\"", "\"\"")}\",${a.bssid},\"${a.vendor}\",${a.band},${a.channel},${a.widthMhz},${a.rssi},${a.security},\"${a.riskFlag ?: ""}\"")
                    }
                }
                copyText(ctx, "Wi-Fi CSV", csv)
                Toast.makeText(ctx, "Copied ${aps.size} APs as CSV", Toast.LENGTH_SHORT).show()
            }) { Text("CSV", fontSize = 11.sp) }
        }
    }
    if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) {
        Text(stringResource(R.string.grant_location_permission_to_read_wi_fi), fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
    }
    err?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(6.dp))

    val openCount = aps.count { it.security == "OPEN" || it.security == "WEP" }
    val wpsCount = aps.count { it.riskFlag?.contains("WPS") == true }
    if (aps.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("APs", "${aps.size}", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            MetricTile("Open/WEP", "$openCount", if (openCount > 0) KaeruTokens.Crimson else KaeruTokens.Cyan, modifier = Modifier.weight(1f))
            MetricTile("WPS", "$wpsCount", if (wpsCount > 0) KaeruTokens.Amber else KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("2.4 GHz", "5 GHz", "6 GHz", "All").forEach { b ->
                FilterChip(
                    selected = bandFilter == b,
                    onClick = { bandFilter = b },
                    label = { Text(b, fontSize = 10.sp) },
                )
            }
        }
    }

    val visibleAps = remember(aps, bandFilter) {
        if (bandFilter == "All") aps else aps.filter { it.band == bandFilter }
    }
    val spectrumBand = if (bandFilter == "All") "2.4 GHz" else bandFilter
    val spectrumAps = remember(aps, spectrumBand) { aps.filter { it.band == spectrumBand } }
    val palette = listOf(KaeruTokens.Emerald, KaeruTokens.Cyan, KaeruTokens.Violet, KaeruTokens.Amber, KaeruTokens.Crimson)

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            if (spectrumAps.isNotEmpty()) {
                item(key = "spectrum_$spectrumBand") {
                    val (minCh, maxCh) = when (spectrumBand) {
                        "2.4 GHz" -> 0f to 15f
                        "5 GHz" -> 32f to 170f
                        else -> 1f to 233f
                    }
                    val peaks = spectrumAps.mapIndexed { idx, ap ->
                        val halfW = when {
                            spectrumBand == "2.4 GHz" -> (ap.widthMhz / 10f).coerceIn(1.5f, 4f)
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
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("$spectrumBand Channel Spectrum", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            StatusPill("${spectrumAps.size} APs", KaeruTokens.Emerald)
                        }
                        Spacer(Modifier.height(4.dp))
                        SpectrumChart(peaks = peaks, minChannel = minCh, maxChannel = maxCh)
                    }
                }
            }
            items(visibleAps, key = { "${it.bssid}|${it.freqMhz}|${it.ssid}" }) { ap ->
                val expanded = selectedBssid == ap.bssid
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.dp,
                        if (ap.riskFlag != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth().clickable { selectedBssid = if (expanded) null else ap.bssid },
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                ap.ssid,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (ap.hidden) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            SignalBars(rssiDbm = ap.rssi)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${ap.rssi} dBm",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = if (ap.rssi > -60) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "${ap.bssid}  (${ap.vendor})",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill("${ap.band} · Ch ${ap.channel}", KaeruTokens.Cyan)
                            StatusPill("${ap.widthMhz} MHz", KaeruTokens.SlateMuted)
                            StatusPill(ap.security, if (ap.security == "OPEN" || ap.security == "WEP") KaeruTokens.Crimson else KaeruTokens.Emerald)
                        }
                        ap.riskFlag?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.alert_1_s, it), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary)
                        }
                        if (expanded) {
                            val hist = rssiHistory[ap.bssid].orEmpty()
                            Spacer(Modifier.height(6.dp))
                            Text("RSSI Signal History (${hist.size} samples — re-scan to track)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            SparklineChart(values = hist, color = if (ap.riskFlag != null) KaeruTokens.Crimson else KaeruTokens.Emerald)
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun BleRadarTab(ctx: Context, lifecycle: Lifecycle, permVersion: Int, onRequestPerms: () -> Unit) {
    var userWantedScan by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("Idle — tap Start Radar to scan BLE & AirTag/FindMy/Tile/Flipper beacons") }
    val rawDevices = remember { LinkedHashMap<String, ReconEngine.BleDevice>() }
    val dirtyFlag = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var sortedDevices by remember { mutableStateOf<List<ReconEngine.BleDevice>>(emptyList()) }

    fun publishSnapshot() {
        val snap = synchronized(rawDevices) {
            dirtyFlag.set(false)
            rawDevices.values.sortedWith(
                compareByDescending<ReconEngine.BleDevice> { it.trackerAlert != null }.thenByDescending { it.rssi }
            )
        }
        sortedDevices = snap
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
                        if (victim != null) rawDevices.remove(victim.address)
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
        hasPerm(ctx, Manifest.permission.BLUETOOTH_SCAN)
    } else {
        hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun startHardwareScan() {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = bm?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            statusMsg = "Bluetooth is off or BLE scanner unavailable"
            scanning = false
            userWantedScan = false
            return
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        runCatching {
            scanner.startScan(null, settings, callback)
            scanning = true
            userWantedScan = true
            statusMsg = "Scanning BLE spectrum..."
        }.onFailure {
            scanning = false
            userWantedScan = false
            statusMsg = "Start scan error: ${it.message}"
        }
    }

    fun stopHardwareScan() {
        runCatching {
            val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bluetoothLeScanner?.stopScan(callback)
        }
        scanning = false
        if (dirtyFlag.get()) publishSnapshot()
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
    var onlyTrackers by remember { mutableStateOf(false) }
    var focusedAddr by remember { mutableStateOf<String?>(null) }
    val bleRssiHistory = remember { LinkedHashMap<String, MutableList<Float>>() }
    LaunchedEffect(sortedDevices) {
        sortedDevices.forEach { d ->
            val hist = bleRssiHistory.getOrPut(d.address) { mutableListOf() }
            if (hist.lastOrNull() != d.rssi.toFloat() || hist.isEmpty()) {
                hist.add(d.rssi.toFloat())
                if (hist.size > 30) hist.removeAt(0)
            }
        }
    }
    val infiniteTransition = rememberInfiniteTransition(label = "bleSweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                dirtyFlag.set(false)
            }
            bleRssiHistory.clear()
            sortedDevices = emptyList()
        }) { Text(stringResource(R.string.clear)) }
        FilterChip(
            selected = onlyTrackers,
            onClick = { onlyTrackers = !onlyTrackers },
            label = { Text("Trackers", fontSize = 11.sp) },
        )
    }
    Text(statusMsg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
    Spacer(Modifier.height(6.dp))

    val displayedBle = remember(sortedDevices, onlyTrackers) {
        if (onlyTrackers) sortedDevices.filter { it.trackerAlert != null } else sortedDevices
    }
    val radarBlips = remember(displayedBle) {
        displayedBle.take(40).map { d ->
            val angle = (abs(d.address.hashCode()) % 360).toFloat()
            val distFrac = ((-d.rssi - 35f) / 65f).coerceIn(0.10f, 0.94f)
            RadarBlip(
                id = d.address,
                angleDeg = angle,
                radiusFraction = distFrac,
                color = when {
                    d.trackerAlert != null -> KaeruTokens.Crimson
                    d.rssi > -58 -> KaeruTokens.Emerald
                    else -> KaeruTokens.Cyan
                },
                emphasized = d.trackerAlert != null,
            )
        }
    }

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            item(key = "ble_radar_canvas") {
                val alerts = sortedDevices.count { it.trackerAlert != null }
                KaeruCard(accent = if (alerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PolarRadarPlot(
                            blips = radarBlips,
                            sweepAngleDeg = if (scanning) sweepAngle else null,
                            sweepColor = if (alerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            modifier = Modifier.size(136.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricTile("BLE Seen", "${sortedDevices.size}", KaeruTokens.Cyan, modifier = Modifier.fillMaxWidth())
                            MetricTile("Tracker Alerts", "$alerts", if (alerts > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.fillMaxWidth())
                            Text("Center = closest (<1m). Tap any device below for live proximity meter.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            items(displayedBle, key = { it.address }) { d ->
                val isFocused = focusedAddr == d.address
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.dp,
                        if (d.trackerAlert != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth().clickable { focusedAddr = if (isFocused) null else d.address },
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            SignalBars(rssiDbm = d.rssi)
                            Spacer(Modifier.width(6.dp))
                            Text("${d.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("${d.address}  ·  ${d.vendor}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.services.isNotEmpty()) {
                            Text("Services: ${d.services.joinToString(", ")}", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary)
                        }
                        d.trackerAlert?.let {
                            Spacer(Modifier.height(3.dp))
                            StatusPill("TRACKER: $it", KaeruTokens.Crimson)
                        }
                        if (isFocused) {
                            val hist = bleRssiHistory[d.address].orEmpty()
                            val proximity = when {
                                d.rssi >= -52 -> "VERY CLOSE (< 1m)"
                                d.rssi >= -68 -> "NEAR (1–4m)"
                                d.rssi >= -82 -> "MEDIUM (4–12m)"
                                else -> "FAR (> 12m)"
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Live Proximity Meter", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                StatusPill(proximity, if (d.rssi >= -60) KaeruTokens.Crimson else KaeruTokens.Emerald)
                            }
                            Spacer(Modifier.height(4.dp))
                            SparklineChart(values = hist, color = if (d.trackerAlert != null) KaeruTokens.Crimson else KaeruTokens.Cyan)
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun CellGnssTab(ctx: Context, lifecycle: Lifecycle, permVersion: Int, onRequestPerms: () -> Unit) {
    var cells by remember { mutableStateOf<List<ReconEngine.CellTower>>(emptyList()) }
    var cellErr by remember { mutableStateOf<String?>(null) }
    var gnssSummary by remember { mutableStateOf("Tap Refresh or enable Location for live GNSS satellite counts") }
    var gnssBlips by remember { mutableStateOf<List<RadarBlip>>(emptyList()) }

    val canRead = hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION) &&
        hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)

    fun refreshCells() {
        val r = ReconEngine.inspectCells(ctx)
        cells = r.getOrDefault(emptyList())
        cellErr = r.exceptionOrNull()?.message
    }

    LaunchedEffect(permVersion) {
        if (canRead) refreshCells()
    }

    DisposableEffect(lifecycle, permVersion) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        var registered = false
        val cb = if (hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION) && lm != null) {
            object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    val total = status.satelliteCount
                    var used = 0
                    val byConst = linkedMapOf<String, Int>()
                    var cn0Sum = 0f
                    val blips = ArrayList<RadarBlip>(total)
                    for (i in 0 until total) {
                        val inFix = status.usedInFix(i)
                        if (inFix) used++
                        cn0Sum += status.getCn0DbHz(i)
                        val constType = status.getConstellationType(i)
                        val c = when (constType) {
                            GnssStatus.CONSTELLATION_GPS -> "GPS"
                            GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
                            GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
                            GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
                            GnssStatus.CONSTELLATION_QZSS -> "QZSS"
                            GnssStatus.CONSTELLATION_IRNSS -> "NavIC"
                            else -> "Other"
                        }
                        byConst[c] = (byConst[c] ?: 0) + 1
                        val color = when (constType) {
                            GnssStatus.CONSTELLATION_GPS -> KaeruTokens.Emerald
                            GnssStatus.CONSTELLATION_GLONASS -> KaeruTokens.Cyan
                            GnssStatus.CONSTELLATION_GALILEO -> KaeruTokens.Violet
                            GnssStatus.CONSTELLATION_BEIDOU -> KaeruTokens.Amber
                            else -> KaeruTokens.SlateMuted
                        }
                        val elev = status.getElevationDegrees(i).coerceIn(0f, 90f)
                        blips.add(
                            RadarBlip(
                                id = "${constType}_${status.getSvid(i)}",
                                angleDeg = status.getAzimuthDegrees(i),
                                radiusFraction = ((90f - elev) / 90f).coerceIn(0.06f, 0.96f),
                                color = color,
                                emphasized = inFix,
                            )
                        )
                    }
                    gnssBlips = blips
                    val avgCn0 = if (total > 0) "%.1f".format(cn0Sum / total) else "0"
                    gnssSummary = "Visible: $total · Used in fix: $used · Avg C/N0: $avgCn0 dB-Hz\n" +
                        byConst.entries.joinToString("  ·  ") { "${it.key}: ${it.value}" }
                }
            }
        } else null

        fun registerGnss() {
            if (cb != null && lm != null && !registered) {
                if (runCatching { lm.registerGnssStatusCallback(ctx.mainExecutor, cb) }.getOrDefault(false)) {
                    registered = true
                }
            }
        }

        fun unregisterGnss() {
            if (cb != null && lm != null && registered) {
                runCatching { lm.unregisterGnssStatusCallback(cb) }
                registered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> registerGnss()
                Lifecycle.Event.ON_STOP -> unregisterGnss()
                else -> Unit
            }
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            registerGnss()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            unregisterGnss()
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { if (!canRead) onRequestPerms() else refreshCells() }) { Text(stringResource(R.string.refresh_cells)) }
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.s_1_s_towers, cells.size), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    }
    cellErr?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            item {
                KaeruCard(accent = KaeruTokens.Emerald) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PolarRadarPlot(
                            blips = gnssBlips,
                            sweepAngleDeg = null,
                            rings = 3,
                            sweepColor = KaeruTokens.Cyan,
                            modifier = Modifier.size(136.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.gnss_constellations), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(4.dp))
                            Text(gnssSummary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            Spacer(Modifier.height(4.dp))
                            Text("GPS=Green · GLO=Cyan · GAL=Violet · BDS=Amber", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            items(cells) { c ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.dp,
                        if (c.warning != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row {
                            Text(
                                "${c.tech} ${if (c.registered) "[SERVING]" else "[NEIGHBOR]"}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (c.registered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.weight(1f),
                            )
                            Text("${c.dbm} dBm", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                        Text(stringResource(R.string.plmn_1_s_cellid_2_s_tac_lac_3_s_pci_4_s, c.plmn, c.cellId, c.tacLac, c.pciPsc, c.arfcn),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        c.warning?.let {
                            Text(it, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ifaces by remember { mutableStateOf<List<ReconEngine.NetIface>>(emptyList()) }
    var prefix by remember { mutableStateOf<String?>(null) }
    var arp by remember { mutableStateOf<List<ReconEngine.ArpEntry>>(emptyList()) }
    var hosts by remember { mutableStateOf<List<String>>(emptyList()) }
    var targetIp by remember { mutableStateOf("") }
    var banners by remember { mutableStateOf<List<ReconEngine.BannerHit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (ifs, pfx) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ReconEngine.listInterfaces() }
        ifaces = ifs
        prefix = pfx
        arp = ReconEngine.readArpTable()
        if (targetIp.isBlank() && pfx != null) targetIp = "$pfx.1"
    }

    OutlinedTextField(
        value = targetIp,
        onValueChange = { targetIp = it },
        label = { Text(stringResource(R.string.target_ip_host_for_tcp_port_banner_grab)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !busy && targetIp.isNotBlank(),
            onClick = {
                scope.launch {
                    busy = true
                    banners = ReconEngine.scanAndGrabBanners(targetIp)
                    busy = false
                }
            },
        ) { Text(stringResource(R.string.port_banner)) }
        OutlinedButton(
            enabled = !busy && prefix != null,
            onClick = {
                scope.launch {
                    busy = true
                    hosts = ReconEngine.discoverLanHosts(prefix!!)
                    arp = ReconEngine.readArpTable(useRoot = true)
                    busy = false
                }
            },
        ) { Text("Discover ${prefix ?: "LAN"}.0/24") }
        OutlinedButton(onClick = {
            scope.launch {
                val (ifs, pfx) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ReconEngine.listInterfaces() }
                ifaces = ifs; prefix = pfx
                arp = ReconEngine.readArpTable()
            }
        }) { Text(stringResource(R.string.refresh)) }
        if (targetIp.isNotBlank()) {
            AssistChip(
                onClick = {
                    if (!KaeruIntents.openInOsint(ctx, targetIp.trim())) {
                        Toast.makeText(ctx, "KaeruOSINT not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Pivot → OSINT", fontSize = 11.sp) },
            )
            AssistChip(
                onClick = {
                    if (!KaeruIntents.openInDolphy(ctx, targetIp.trim())) {
                        Toast.makeText(ctx, "KaeruDolphy not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Pivot → Dolphy", fontSize = 11.sp) },
            )
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (banners.isNotEmpty()) {
                item {
                    LanCard("Open Ports & Banners ($targetIp)") {
                        banners.forEach { b ->
                            Text(
                                "${b.port}/tcp (${b.service}) ${if (b.banner.isNotBlank()) "— ${b.banner}" else ""}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            if (hosts.isNotEmpty()) {
                item {
                    LanCard("Discovered LAN Hosts (${hosts.size}) — tap to target") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            hosts.forEach { h ->
                                AssistChip(onClick = { targetIp = h }, label = { Text(h, fontFamily = FontFamily.Monospace, fontSize = 11.sp) })
                            }
                        }
                    }
                }
            }
            if (arp.isNotEmpty()) {
                item {
                    LanCard("ARP Neighbors (${arp.size}) — tap to target") {
                        arp.forEach { a ->
                            Text(
                                "${a.ip.padEnd(15)} ${a.mac} (${a.vendor}) [${a.iface}]",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth().clickable { targetIp = a.ip }.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            item {
                LanCard("Local Network Interfaces (${ifaces.size})") {
                    ifaces.forEach { ni ->
                        Text(
                            "${ni.name}${if (ni.isVpn) " [VPN/TUN]" else ""}: ${ni.ips.joinToString(", ")}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = if (ni.isVpn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LanCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}
