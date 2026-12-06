// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Wireless, RF, BLE Tracker Radar, Cellular/GNSS & LAN Recon UI.
package org.froggerpro.recon

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruWindow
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
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.kaeru_recon), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(stringResource(R.string.wi_fi_ble_tracker_radar_cell_gnss_lan),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { permLauncher.launch(neededPerms) }) {
                        Text(stringResource(R.string.perms), fontSize = 11.sp)
                    }
                    IconButton(onClick = { onToggleFlagSecure(!flagSecure) }) {
                        Icon(
                            Icons.Filled.VisibilityOff,
                            contentDescription = "FLAG_SECURE",
                            tint = if (flagSecure) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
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

@Composable
private fun WifiTab(ctx: Context, permVersion: Int, onRequestPerms: () -> Unit) {
    var aps by remember { mutableStateOf<List<ReconEngine.WifiAp>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }

    fun refresh(trigger: Boolean) {
        val r = ReconEngine.scanWifi(ctx, trigger)
        aps = r.getOrDefault(emptyList())
        err = r.exceptionOrNull()?.message
    }

    LaunchedEffect(permVersion) {
        if (hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) refresh(false)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = {
            if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) onRequestPerms() else refresh(true)
        }) { Text(stringResource(R.string.scan_wi_fi)) }
        OutlinedButton(onClick = {
            if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) onRequestPerms() else refresh(false)
        }) { Text(stringResource(R.string.read_cache)) }
        Spacer(Modifier.weight(1f))
        Text("${aps.size} APs", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    }
    if (!hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) {
        Text(stringResource(R.string.grant_location_permission_to_read_wi_fi), fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
    }
    err?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(8.dp))
    val openCount = aps.count { it.security == "OPEN" || it.security == "WEP" }
    val wpsCount = aps.count { it.riskFlag?.contains("WPS") == true }
    if (aps.isNotEmpty()) {
        Text(
            "2.4G: ${aps.count { it.band == "2.4 GHz" }}  ·  5G: ${aps.count { it.band == "5 GHz" }}  ·  6G: ${aps.count { it.band == "6 GHz" }}  ·  Open/WEP: $openCount  ·  WPS: $wpsCount",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
    }
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            items(aps, key = { "${it.bssid}|${it.freqMhz}|${it.ssid}" }) { ap ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.dp,
                        if (ap.riskFlag != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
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
                        Text(
                            "${ap.band} · Ch ${ap.channel} (${ap.widthMhz} MHz) · ${ap.security}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        ap.riskFlag?.let {
                            Text(stringResource(R.string.alert_1_s, it), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary)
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
            sortedDevices = emptyList()
        }) { Text(stringResource(R.string.clear)) }
        Spacer(Modifier.weight(1f))
        val alerts = remember(sortedDevices) { sortedDevices.count { it.trackerAlert != null } }
        Text(stringResource(R.string.s_1_s_ble_2_s_flags, sortedDevices.size, alerts),
            fontSize = 12.sp,
            color = if (alerts > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
        )
    }
    Text(statusMsg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
    Spacer(Modifier.height(6.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            items(sortedDevices, key = { it.address }) { d ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(
                        1.dp,
                        if (d.trackerAlert != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row {
                            Text(d.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text("${d.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("${d.address}  ·  ${d.vendor}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.services.isNotEmpty()) {
                            Text("Services: ${d.services.joinToString(", ")}", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary)
                        }
                        d.trackerAlert?.let {
                            Text(stringResource(R.string.tracker_rf_alert_1_s, it), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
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
                    for (i in 0 until total) {
                        if (status.usedInFix(i)) used++
                        cn0Sum += status.getCn0DbHz(i)
                        val c = when (status.getConstellationType(i)) {
                            GnssStatus.CONSTELLATION_GPS -> "GPS"
                            GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
                            GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
                            GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
                            GnssStatus.CONSTELLATION_QZSS -> "QZSS"
                            GnssStatus.CONSTELLATION_IRNSS -> "NavIC"
                            else -> "Other"
                        }
                        byConst[c] = (byConst[c] ?: 0) + 1
                    }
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stringResource(R.string.gnss_constellations), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                        Text(gnssSummary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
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
                    LanCard("Discovered LAN Hosts (${hosts.size})") {
                        Text(hosts.joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
            }
            if (arp.isNotEmpty()) {
                item {
                    LanCard("ARP Neighbors (${arp.size})") {
                        arp.forEach { a ->
                            Text(
                                "${a.ip.padEnd(15)} ${a.mac} (${a.vendor}) [${a.iface}]",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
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
