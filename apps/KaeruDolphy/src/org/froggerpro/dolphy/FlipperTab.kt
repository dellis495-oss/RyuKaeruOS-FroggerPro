// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native qFlipper-style Flipper Zero companion UI tab for KaeruDolphy.
package org.froggerpro.dolphy

import android.Manifest
import android.bluetooth.le.ScanCallback
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScanPipeline
import org.froggerpro.common.ScanStep
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SignalBars
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StepState
import org.froggerpro.common.copyText

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlipperTabScreen(
    initialSubMode: String = "OVERVIEW",
    onConsumeInitialSubMode: () -> Unit = {},
    vaultRevision: Int = 0,
    onVaultChanged: () -> Unit = {},
    onImportIrSignals: (List<IrSignal>, String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var subMode by remember { mutableStateOf(initialSubMode) } // OVERVIEW | FILES | CLI | SUBGHZ | UART | BLE
    var usbDevices by remember { mutableStateOf(FlipperEngine.findUsbFlippers(ctx)) }
    var usbConnected by remember { mutableStateOf(FlipperEngine.isUsbConnected()) }
    var connecting by remember { mutableStateOf(false) }
    var permDenied by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(
            if (FlipperEngine.isUsbConnected()) FlipperEngine.connectedUsbLabel()
            else "Plug Flipper Zero into USB-C OTG (full qFlipper CLI/Files/IR) or use BLE.",
        )
    }

    var overview by remember { mutableStateOf<FlipperOverview?>(null) }
    var currentPath by remember { mutableStateOf("/ext") }
    var entries by remember { mutableStateOf<List<FlipperEntry>>(emptyList()) }
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewContent by remember { mutableStateOf("") }

    var cliInput by remember { mutableStateOf("") }
    var cliLog by remember { mutableStateOf("Flipper Zero CLI ready. Connect over USB-C OTG to run commands.") }

    var subFreqHz by remember { mutableStateOf(433_920_000L) }
    var subModPreset by remember { mutableStateOf("AM650") } // AM270 | AM650 | FM238 | FM476
    var subRxDurationSec by remember { mutableStateOf(3) } // 3 | 5 | 10
    var subInspecting by remember { mutableStateOf<Pair<SubGhzSummary, String>?>(null) }
    var subRxLog by remember { mutableStateOf("Sub-GHz inspector ready. Tap any .sub file below or run Flipper RX capture.") }
    var subVaultItems by remember { mutableStateOf<List<Pair<VaultItem, Pair<String, SubGhzSummary>>>>(emptyList()) }
    // Back returns to the overview; the next back returns to Home.
    BackHandler(enabled = subMode != "OVERVIEW") { subMode = "OVERVIEW" }

    LaunchedEffect(vaultRevision, subMode) {
        if (subMode == "SUBGHZ") {
            subVaultItems = withContext(Dispatchers.IO) {
                FlipperVault.list(ctx, VaultCategory.SUBGHZ).map { item ->
                    val raw = FlipperVault.read(ctx, VaultCategory.SUBGHZ, item.name)
                    item to (raw to FlipperVault.parseFlipperSub(item.name, raw))
                }
            }
        }
    }

    var uartAdapters by remember { mutableStateOf(UartEngine.detectAdapters(ctx)) }
    var uartBaud by remember { mutableStateOf(UartEngine.activeBaud) }
    var uartFraming by remember { mutableStateOf(UartEngine.activeFraming) }
    var uartEnding by remember { mutableStateOf("CRLF") }
    var uartHexView by remember { mutableStateOf(false) }
    var uartHexTx by remember { mutableStateOf(false) }
    var uartProfile by remember { mutableStateOf(UartCommandProfile.AT_MODEM) }
    var uartBusy by remember { mutableStateOf(false) }
    var uartConnected by remember { mutableStateOf(UartEngine.isConnected()) }
    var uartInput by remember { mutableStateOf("") }
    var uartLog by remember { mutableStateOf("UART console ready (CP210x, CH340/CH341, PL2303, FTDI, Flipper CDC).") }
    var pendingUartDev by remember { mutableStateOf<UsbDevice?>(null) }

    val uartExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snapshot = uartLog
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(snapshot.toByteArray(java.nio.charset.StandardCharsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
            }
            status = if (ok) "Exported UART session log (${snapshot.length} chars)." else "Failed to export UART log."
        }
    }

    var bleScanning by remember { mutableStateOf(false) }
    var bleScanCb by remember { mutableStateOf<ScanCallback?>(null) }
    val bleDevices = remember { mutableStateListOf<FlipperBleDevice>() }
    var bleTelemetry by remember { mutableStateOf(FlipperBleTelemetry()) }

    LaunchedEffect(initialSubMode) {
        if (initialSubMode != "OVERVIEW") {
            subMode = initialSubMode
            onConsumeInitialSubMode()
        }
    }

    val btPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.all { it }) {
            bleDevices.clear()
            bleScanning = true
            bleScanCb = FlipperEngine.startBleFlipperScan(
                ctx,
                onFound = { d ->
                    val idx = bleDevices.indexOfFirst { it.address == d.address }
                    if (idx >= 0) bleDevices[idx] = d else bleDevices.add(d)
                },
                onError = { err ->
                    bleScanning = false
                    status = err
                },
            )
        } else {
            status = "Bluetooth permissions are required to scan for Flipper Zero over BLE."
        }
    }

    fun refreshUsbOverview() {
        scope.launch {
            connecting = true
            try {
                status = "Querying Flipper Zero (device_info / power / storage)..."
                val (ok, ov) = withContext(Dispatchers.IO) { FlipperEngine.fetchOverview() }
                if (ok) {
                    overview = ov
                    status = "Connected: ${ov.name} · ${ov.firmwareVersion} · Battery ${ov.batteryPercent}"
                } else {
                    usbConnected = FlipperEngine.isUsbConnected()
                    status = "Could not query Flipper CLI (ensure Flipper is unlocked and not in qFlipper RPC mode)."
                }
            } finally {
                connecting = false
            }
        }
    }

    fun loadDir(path: String) {
        scope.launch {
            status = "Listing $path..."
            val (ok, list) = withContext(Dispatchers.IO) { FlipperEngine.listStorage(path) }
            if (ok) {
                currentPath = path
                entries = list
                status = "$path (${list.size} item(s))"
            } else {
                status = "Failed to list $path."
            }
        }
    }

    fun connectUsbDevice(dev: UsbDevice) {
        permDenied = false
        if (!FlipperEngine.hasUsbPermission(ctx, dev)) {
            status = "Requesting Android USB permission for ${dev.productName ?: "Flipper Zero"}..."
            FlipperEngine.requestUsbPermission(ctx, dev)
            return
        }
        scope.launch {
            connecting = true
            try {
                val (ok, msg) = withContext(Dispatchers.IO) { FlipperEngine.connectUsb(ctx, dev) }
                usbConnected = ok
                status = msg
                if (ok) refreshUsbOverview()
            } finally {
                connecting = false
            }
        }
    }

    fun connectUartAdapter(dev: UsbDevice, baud: Int, framing: UartFraming = uartFraming) {
        if (uartBusy || uartConnected || pendingUartDev != null) return
        if (!FlipperEngine.hasUsbPermission(ctx, dev)) {
            pendingUartDev = dev
            status = "Requesting USB permission for ${dev.productName ?: "UART adapter"}..."
            FlipperEngine.requestUsbPermission(ctx, dev)
            return
        }
        uartBusy = true
        scope.launch {
            try {
                val (ok, msg) = withContext(Dispatchers.IO) {
                    runCatching { UartEngine.connectUsb(ctx, dev, baud, framing) }
                        .getOrDefault(false to "Could not open adapter.")
                }
                uartConnected = ok
                status = msg
                uartLog = (uartLog + "\n" + msg + "\n").takeLast(12000)
            } finally { uartBusy = false }
        }
    }

    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    FlipperEngine.ACTION_USB_PERMISSION -> {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                        if (granted && dev != null) {
                            permDenied = false
                            if (pendingUartDev?.deviceId == dev.deviceId) {
                                pendingUartDev = null
                                connectUartAdapter(dev, uartBaud)
                            } else {
                                connectUsbDevice(dev)
                            }
                        } else {
                            pendingUartDev = null
                            permDenied = true
                            status = "USB permission denied."
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        usbDevices = FlipperEngine.findUsbFlippers(ctx)
                        uartAdapters = UartEngine.detectAdapters(ctx)
                        if (subMode == "UART") {
                            status = "Choose an adapter and speed to connect."
                        } else if (subMode != "ADB") {
                            usbDevices.firstOrNull()?.let { connectUsbDevice(it) }
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val detached = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                        val remainingFlippers = FlipperEngine.findUsbFlippers(ctx)
                        val remainingUarts = UartEngine.detectAdapters(ctx)
                        usbDevices = remainingFlippers
                        uartAdapters = remainingUarts
                        val flipGone = detached == null || remainingFlippers.none { it.deviceId == detached.deviceId }
                        val uartGone = remainingUarts.none { it.device.deviceId == UartEngine.activeDeviceId }
                        if (remainingUarts.none { it.device.deviceId == pendingUartDev?.deviceId }) pendingUartDev = null
                        if (usbConnected && flipGone && remainingFlippers.isEmpty()) {
                            FlipperEngine.disconnectUsb()
                            usbConnected = false
                            overview = null
                            status = "Flipper USB detached."
                        }
                        if (uartConnected && uartGone) {
                            UartEngine.disconnect()
                            uartConnected = false
                            status = "UART USB detached."
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(FlipperEngine.ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            ctx.registerReceiver(receiver, filter)
        }
        onDispose {
            runCatching { ctx.unregisterReceiver(receiver) }
            FlipperEngine.stopBleFlipperScan(ctx, bleScanCb)
        }
    }

    LaunchedEffect(usbConnected) {
        if (usbConnected && overview == null) refreshUsbOverview()
    }

    LaunchedEffect(uartConnected, subMode, uartHexView) {
        while (uartConnected && subMode == "UART") {
            val chunk = withContext(Dispatchers.IO) {
                if (uartHexView) {
                    val raw = UartEngine.readRawBytes(180)
                    if (raw.isNotEmpty()) UartEngine.formatHexDump(raw, "RX") else ""
                } else {
                    UartEngine.readChunk(180)
                }
            }
            if (chunk.isNotEmpty()) {
                uartLog = (uartLog + chunk).takeLast(12000)
            }
            kotlinx.coroutines.delay(50)
        }
    }

    if (previewTitle != null) {
        AlertDialog(
            onDismissRequest = { previewTitle = null },
            containerColor = Color(0xFF16161C),
            title = { Text(previewTitle!!, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF050507))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(previewContent.take(6000), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFF0F3F1))
                    }
                }
            },
            confirmButton = {
                val title = previewTitle!!
                val vaultCat = FlipperVault.categoryForFilename(title)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vaultCat != null) {
                        Button(onClick = {
                            val body = previewContent
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    FlipperVault.save(ctx, vaultCat, title, body)
                                }
                                onVaultChanged()
                                status = "Saved ${saved.name} to ${vaultCat.label} Vault."
                                previewTitle = null
                            }
                        }) { Text("Save to Vault") }
                    }
                    if (title.endsWith(".ir", ignoreCase = true)) {
                        OutlinedButton(onClick = {
                            val parsed = IrEngine.parseFlipperIr(previewContent, title.removeSuffix(".ir"))
                            onImportIrSignals(parsed, title)
                            previewTitle = null
                        }) { Text("Import IR") }
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { copyText(ctx, "Flipper File", previewContent) }) { Text("Copy") }
                    TextButton(onClick = { previewTitle = null }) { Text("Close") }
                }
            },
        )
    }

    val firstUsb = usbDevices.firstOrNull()
    val hasPerm = firstUsb != null && FlipperEngine.hasUsbPermission(ctx, firstUsb)
    val connectSteps = listOf(
        ScanStep("OTG Detect", when {
            usbConnected || firstUsb != null -> StepState.DONE
            connecting -> StepState.RUNNING
            else -> StepState.PENDING
        }),
        ScanStep("USB Perm", when {
            usbConnected || hasPerm -> StepState.DONE
            permDenied -> StepState.FAILED
            firstUsb != null -> StepState.RUNNING
            else -> StepState.PENDING
        }),
        ScanStep("CLI Link", when {
            usbConnected -> StepState.DONE
            connecting -> StepState.RUNNING
            else -> StepState.PENDING
        }),
        ScanStep("Telemetry", when {
            overview != null -> StepState.DONE
            usbConnected && connecting -> StepState.RUNNING
            else -> StepState.PENDING
        }),
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (subMode == "UART" || subMode == "ADB") item(key = "console_heading") {
            Text(if (subMode == "UART") "Serial console" else "Android diagnostics", style = MaterialTheme.typography.titleLarge)
            Text(status, style = MaterialTheme.typography.bodySmall)
        } else item(key = "flipper_hero") {
            HeroPanel(
                eyebrow = "",
                title = overview?.name ?: if (usbConnected) "Flipper Zero Linked" else "Flipper Zero Companion",
                body = status,
                accent = if (usbConnected) KaeruTokens.Emerald else KaeruTokens.Cyan,
            ) {
                ScanPipeline(connectSteps)
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        usbDevices = FlipperEngine.findUsbFlippers(ctx)
                        val dev = usbDevices.firstOrNull()
                        if (dev == null) {
                            status = "No Flipper Zero detected on USB-C OTG (VID 0x0483:0x5740)."
                        } else {
                            connectUsbDevice(dev)
                        }
                    }) {
                        Text(if (usbConnected) "Reconnect USB" else "Connect USB-C")
                    }
                    if (usbConnected) {
                        OutlinedButton(onClick = {
                            FlipperEngine.disconnectUsb()
                            usbConnected = false
                            overview = null
                            status = "Disconnected Flipper USB."
                        }) { Text("Disconnect") }
                    }
                    OutlinedButton(onClick = { subMode = "BLE" }) { Text("BLE Bridge") }
                    OutlinedButton(onClick = {
                        val launch = ctx.packageManager.getLaunchIntentForPackage("com.flipperdevices.app")
                        if (launch != null) {
                            ctx.startActivity(launch)
                        } else {
                            status = "Flipper Zero app (com.flipperdevices.app) not installed yet."
                        }
                    }) { Text("Flipper App") }
                }
            }
        }

        item(key = "flipper_submodes") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "OVERVIEW" to "Overview",
                    "FILES" to "SD Files",
                    "CLI" to "CLI Console",
                    "SUBGHZ" to "Sub-GHz",
                    "UART" to "UART Serial",
                    "AUDIT" to "Audit",
                    "ADB" to "ADB",
                    "BLE" to "BLE",
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = subMode == id,
                        onClick = {
                            subMode = id
                            if (id == "ADB") status = "Diagnostics and packages · RyuHeart handles the connection"
                            if (id == "UART") status = if (uartConnected) "Adapter connected" else "Choose a speed and an adapter"
                            if (id == "FILES" && usbConnected && entries.isEmpty()) loadDir(currentPath)
                            if (id == "UART") uartAdapters = UartEngine.detectAdapters(ctx)
                        },
                        label = { Text(label, fontSize = 13.sp) },
                    )
                }
            }
        }

        if (subMode == "OVERVIEW") {
            item(key = "overview") {
                val ov = overview
                if (!usbConnected || ov == null) {
                    EmptyStateCard(
                        icon = Icons.Filled.Usb,
                        title = "Plug in Flipper Zero via USB-C OTG",
                        subtitle = "View live firmware, battery & SD telemetry, sync RTC clock, browse /ext, capture Sub-GHz packets, or bridge KaeruDolphy's IR deck through Flipper's IR emitter.",
                        actionLabel = "Scan USB-C OTG",
                        onAction = {
                            usbDevices = FlipperEngine.findUsbFlippers(ctx)
                            val dev = usbDevices.firstOrNull()
                            if (dev == null) status = "No Flipper Zero detected on USB-C OTG (VID 0x0483:0x5740)."
                            else connectUsbDevice(dev)
                        },
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricTile("Battery", ov.batteryPercent, KaeruTokens.Emerald, Icons.Filled.BatteryChargingFull, modifier = Modifier.weight(1f))
                            MetricTile("Temp", ov.batteryTempC, KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                            MetricTile("Voltage", ov.batteryVoltageMv, KaeruTokens.Amber, modifier = Modifier.weight(1f))
                        }
                        KaeruCard(accent = KaeruTokens.Emerald) {
                            SectionHeader("Device Telemetry", accent = KaeruTokens.Emerald)
                            Spacer(Modifier.height(6.dp))
                            KvRow("Model", "${ov.name} (${ov.hardwareModel})")
                            KvRow("Firmware", "${ov.firmwareOrigin} ${ov.firmwareVersion} · ${ov.firmwareBranch} (${ov.firmwareBuildDate})")
                            KvRow("Power State", ov.batteryState)
                            if (ov.sdTotalKb > 0) {
                                val freeMb = ov.sdFreeKb / 1024f
                                val totalMb = ov.sdTotalKb / 1024f
                                val usedMb = (totalMb - freeMb).coerceAtLeast(0f)
                                Spacer(Modifier.height(8.dp))
                                Text("SD Card (/ext)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.height(4.dp))
                                SegmentedBar(
                                    listOf(
                                        BarSegment("Used", usedMb, KaeruTokens.Cyan, "${usedMb.toInt()} MB"),
                                        BarSegment("Free", freeMb, KaeruTokens.Emerald, "${freeMb.toInt()} MB"),
                                    )
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { refreshUsbOverview() }) { Text("Refresh") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        val (ok, out) = withContext(Dispatchers.IO) { FlipperEngine.syncClock() }
                                        status = if (ok) "Clock synced to phone RTC." else out
                                    }
                                }) { Text("Sync Clock") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            FlipperEngine.runCli("vibro 1", 600)
                                            Thread.sleep(220)
                                            FlipperEngine.runCli("vibro 0", 600)
                                        }
                                        status = "Sent vibro ping to Flipper Zero."
                                    }
                                }) { Text("Vibro Ping") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { FlipperEngine.runCli("power reboot", 1200) }
                                        FlipperEngine.disconnectUsb()
                                        usbConnected = false
                                        status = "Flipper Zero rebooting..."
                                    }
                                }) { Text("Reboot") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { FlipperEngine.runCli("power reboot2dfu", 1200) }
                                        FlipperEngine.disconnectUsb()
                                        usbConnected = false
                                        status = "Flipper Zero entering DFU mode..."
                                    }
                                }) { Text("DFU Mode") }
                            }
                        }
                    }
                }
            }
        }

        if (subMode == "FILES") {
            item(key = "files_nav") {
                if (!usbConnected) {
                    EmptyStateCard(
                        icon = Icons.Filled.SdStorage,
                        title = "Flipper SD Card Offline",
                        subtitle = "Connect Flipper Zero via USB-C OTG to browse /ext/subghz, /ext/nfc, /ext/infrared, and /ext/badusb.",
                    )
                } else {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("SD Browser · $currentPath", count = entries.size, accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("/ext", "/ext/infrared", "/ext/subghz", "/ext/nfc", "/ext/rfid", "/ext/badusb", "/ext/ibutton").forEach { p ->
                                FilterChip(
                                    selected = currentPath == p,
                                    onClick = { loadDir(p) },
                                    label = { Text(p.removePrefix("/ext").ifEmpty { "/ext" }, fontSize = 13.sp) },
                                )
                            }
                            if (currentPath != "/ext") {
                                OutlinedButton(onClick = {
                                    val parent = currentPath.substringBeforeLast('/', "/ext").ifEmpty { "/ext" }
                                    loadDir(parent)
                                }) { Text("Up", fontSize = 13.sp) }
                            }
                        }
                    }
                }
            }
            if (usbConnected) {
                items(entries, key = { it.path }) { entry ->
                    KaeruCard(
                        onClick = {
                            if (entry.isDir) {
                                loadDir(entry.path)
                            } else {
                                scope.launch {
                                    status = "Reading ${entry.path}..."
                                    val (ok, body) = withContext(Dispatchers.IO) { FlipperEngine.readStorageFile(entry.path) }
                                    if (ok) {
                                        previewTitle = entry.name
                                        previewContent = body
                                        status = "Loaded ${entry.name} (${body.length} chars)"
                                    } else {
                                        status = "Read failed: $body"
                                    }
                                }
                            }
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val fileAccent = when {
                                entry.isDir -> KaeruTokens.Emerald
                                entry.name.endsWith(".ir", true) -> KaeruTokens.Amber
                                entry.name.endsWith(".sub", true) -> KaeruTokens.Violet
                                entry.name.endsWith(".nfc", true) -> KaeruTokens.Cyan
                                else -> KaeruTokens.SlateMuted
                            }
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(fileAccent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (entry.isDir) Icons.Filled.Folder else Icons.Filled.Description,
                                    null,
                                    tint = fileAccent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (entry.isDir) "Directory" else "${entry.sizeBytes} bytes",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                when {
                                    entry.isDir -> "OPEN"
                                    entry.name.endsWith(".ir", true) -> "IR"
                                    entry.name.endsWith(".sub", true) -> "SUB"
                                    entry.name.endsWith(".nfc", true) -> "NFC"
                                    else -> "READ"
                                },
                                fileAccent,
                            )
                        }
                    }
                }
            }
        }

        if (subMode == "CLI") {
            item(key = "cli_panel") {
                KaeruCard(accent = KaeruTokens.Emerald) {
                    SectionHeader("Flipper CLI Console", accent = KaeruTokens.Emerald) {
                        StatusPill(if (usbConnected) "LINKED" else "OFFLINE", if (usbConnected) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("device_info", "power info", "storage info /ext", "bt info", "free", "ps", "help").forEach { cmd ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    if (!usbConnected) {
                                        status = "Connect Flipper Zero over USB-C first."
                                    } else {
                                        scope.launch {
                                            val (_, out) = withContext(Dispatchers.IO) { FlipperEngine.runCli(cmd, 3000L) }
                                            cliLog = ">: $cmd\n$out\n\n$cliLog".take(8000)
                                        }
                                    }
                                },
                                label = { Text(cmd, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cliInput,
                        onValueChange = { cliInput = it },
                        label = { Text("Flipper CLI command") },
                        leadingIcon = { Icon(Icons.Filled.Terminal, null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val cmd = cliInput.trim()
                            if (cmd.isEmpty()) return@Button
                            if (!usbConnected) {
                                status = "Connect Flipper Zero over USB-C first."
                                return@Button
                            }
                            cliInput = ""
                            scope.launch {
                                val (_, out) = withContext(Dispatchers.IO) { FlipperEngine.runCli(cmd, 4000L) }
                                cliLog = ">: $cmd\n$out\n\n$cliLog".take(8000)
                            }
                        }) { Text("Run") }
                        OutlinedButton(onClick = { cliLog = "" }) { Text("Clear") }
                        OutlinedButton(onClick = { copyText(ctx, "Flipper CLI", cliLog) }) { Text("Copy") }
                    }
                    Spacer(Modifier.height(8.dp))
                    ConsoleFrame(cliLog)
                }
            }
        }

        if (subMode == "BLE") {
            item(key = "ble_panel") {
                KaeruCard(accent = KaeruTokens.Cyan) {
                    SectionHeader("Flipper BLE Companion", accent = KaeruTokens.Cyan) {
                        StatusPill(if (bleTelemetry.connected) "PAIRED" else if (bleScanning) "SCANNING" else "IDLE", if (bleTelemetry.connected) KaeruTokens.Emerald else KaeruTokens.Cyan)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(bleTelemetry.status, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                    if (bleTelemetry.connected) {
                        Spacer(Modifier.height(6.dp))
                        KvRow("Device", "${bleTelemetry.deviceName} (${bleTelemetry.address})")
                        KvRow("Battery / FW / HW", "${bleTelemetry.batteryPercent?.let { "$it%" } ?: "—"} · ${bleTelemetry.firmwareRev} · ${bleTelemetry.hardwareRev}")
                        KvRow("Serial RPC", if (bleTelemetry.serialServiceReady) "Ready" else "Pairing needed")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (bleScanning) {
                                FlipperEngine.stopBleFlipperScan(ctx, bleScanCb)
                                bleScanCb = null
                                bleScanning = false
                            } else {
                                btPermLauncher.launch(btPerms)
                            }
                        }) { Text(if (bleScanning) "Stop BLE Scan" else "Scan BLE Flippers") }
                        if (bleTelemetry.connected) {
                            OutlinedButton(onClick = {
                                FlipperEngine.disconnectBle()
                                bleTelemetry = FlipperBleTelemetry(status = "BLE disconnected.")
                            }) { Text("Disconnect BLE") }
                        }
                    }
                }
            }
            if (bleDevices.isEmpty() && !bleTelemetry.connected) {
                item(key = "ble_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.Bluetooth,
                        title = "No Flipper BLE beacons yet",
                        subtitle = "Enable Bluetooth on your Flipper Zero and tap Scan BLE Flippers to pair and inspect telemetry.",
                    )
                }
            }
            items(bleDevices, key = { it.address }) { dev ->
                KaeruCard(accent = KaeruTokens.Cyan) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                SignalBars(dev.rssi)
                                Text("${dev.address} · ${dev.rssi} dBm", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (dev.hasSerialUuid) StatusPill("SERIAL RPC UUID", KaeruTokens.Emerald)
                        }
                        Button(onClick = {
                            FlipperEngine.stopBleFlipperScan(ctx, bleScanCb)
                            bleScanCb = null
                            bleScanning = false
                            FlipperEngine.connectBle(ctx, dev.address, dev.name) { t -> bleTelemetry = t }
                        }) { Text("Connect") }
                    }
                }
            }
        }

        if (subMode == "SUBGHZ") {
            item(key = "subghz_panel") {
                KaeruCard(accent = KaeruTokens.Violet) {
                    SectionHeader("Sub-GHz CC1101 Bridge", count = subVaultItems.size, accent = KaeruTokens.Violet)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tune ISM band, modulation preset, and capture window via Flipper Zero USB-C CLI, or inspect saved .sub captures offline.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Frequency Band", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Violet)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            300_000_000L to "300.00 MHz",
                            315_000_000L to "315.00 MHz",
                            390_000_000L to "390.00 MHz",
                            433_920_000L to "433.92 MHz",
                            868_350_000L to "868.35 MHz",
                            915_000_000L to "915.00 MHz",
                        ).forEach { (hz, label) ->
                            FilterChip(
                                selected = subFreqHz == hz,
                                onClick = { subFreqHz = hz },
                                label = { Text(label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Modulation Preset & RX Window", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("AM270", "AM650", "FM238", "FM476").forEach { preset ->
                            FilterChip(
                                selected = subModPreset == preset,
                                onClick = { subModPreset = preset },
                                label = { Text(preset, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                        listOf(3, 5, 10).forEach { sec ->
                            FilterChip(
                                selected = subRxDurationSec == sec,
                                onClick = { subRxDurationSec = sec },
                                label = { Text("${sec}s", fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (!usbConnected) {
                                subRxLog = "Connect Flipper Zero over USB-C OTG first to run subghz rx."
                            } else {
                                val sec = subRxDurationSec
                                val mod = subModPreset
                                scope.launch {
                                    subRxLog = "Listening on $subFreqHz Hz ($mod profile) for ${sec}s via Flipper..."
                                    val (ok, out) = withContext(Dispatchers.IO) {
                                        FlipperEngine.runCli("subghz rx $subFreqHz", sec * 1000L + 500L, interrupt = true)
                                    }
                                    subRxLog = if (ok) out.ifBlank { "No Sub-GHz packets captured in ${sec}s window ($subFreqHz Hz · $mod)." } else out
                                }
                            }
                        }) { Text("RX Capture (${subRxDurationSec}s)") }
                        OutlinedButton(onClick = {
                            if (usbConnected) {
                                currentPath = "/ext/subghz"
                                subMode = "FILES"
                                loadDir("/ext/subghz")
                            } else {
                                status = "Connect Flipper Zero over USB-C OTG to browse /ext/subghz."
                            }
                        }) { Text("Browse /ext/subghz") }
                    }
                    Spacer(Modifier.height(8.dp))
                    ConsoleFrame(subRxLog)
                }
            }
            subInspecting?.let { (summary, rawText) ->
                item(key = "subghz_inspector") {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Offline .sub Signal Inspector · ${summary.name}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                            TextButton(onClick = { subInspecting = null }) { Text("Close", fontSize = 13.sp) }
                        }
                        KvRow("Filetype", summary.fileType)
                        KvRow("Frequency", "${summary.frequencyMhzLabel()} (${summary.frequencyHz} Hz)")
                        KvRow("Modulation Preset", summary.preset)
                        KvRow("Protocol", summary.protocol)
                        if (summary.bits > 0) KvRow("Bit Count", "${summary.bits} bits")
                        if (summary.teUs > 0) KvRow("Base Timing (TE)", "${summary.teUs} us")
                        if (summary.keyHex.isNotBlank()) {
                            KvRow("Key", summary.keyHex, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "Sub-GHz Key", summary.keyHex) })
                        }
                        if (summary.rawSampleCount > 0) {
                            KvRow("RAW Pulses", "${summary.rawSampleCount} total (+${summary.rawPositiveCount} high / -${summary.rawNegativeCount} low)")
                            KvRow("Pulse Range", "${summary.rawMinPulseUs} us .. ${summary.rawMaxPulseUs} us")
                            KvRow("Total Duration", String.format(java.util.Locale.US, "%.2f ms", summary.rawTotalDurationMs))
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                previewTitle = summary.name
                                previewContent = rawText
                            }) { Text("Raw File", fontSize = 13.sp) }
                            OutlinedButton(onClick = { copyText(ctx, "Sub-GHz File", rawText) }) { Text("Copy .sub", fontSize = 13.sp) }
                        }
                    }
                }
            }
            if (subVaultItems.isEmpty()) {
                item(key = "subghz_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.Radio,
                        title = "No saved .sub captures",
                        subtitle = "Pull .sub files from Flipper's /ext/subghz SD card to inspect frequencies, presets, and keys here.",
                    )
                }
            }
            items(subVaultItems, key = { it.first.name }) { (item, parsed) ->
                val (raw, summary) = parsed
                KaeruCard(accent = KaeruTokens.Violet) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(summary.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Spacer(Modifier.height(3.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusPill(summary.frequencyMhzLabel(), KaeruTokens.Violet)
                                StatusPill(summary.protocol, KaeruTokens.Cyan)
                                if (summary.bits > 0) StatusPill("${summary.bits} bit", KaeruTokens.SlateMuted)
                                if (summary.rawSampleCount > 0) StatusPill("${summary.rawSampleCount} RAW", KaeruTokens.Amber)
                            }
                        }
                        OutlinedButton(onClick = {
                            subInspecting = summary to raw
                        }) { Text("Analyze", fontSize = 13.sp) }
                    }
                    if (summary.keyHex.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        KvRow("Key", summary.keyHex, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "Sub-GHz Key", summary.keyHex) })
                    } else if (summary.rawSampleCount > 0) {
                        Spacer(Modifier.height(4.dp))
                        KvRow(
                            "RAW Timing",
                            "${summary.rawSampleCount} pulses · ${summary.rawMinPulseUs}..${summary.rawMaxPulseUs} us · ${String.format(java.util.Locale.US, "%.1f ms", summary.rawTotalDurationMs)}",
                        )
                    }
                }
            }
        }

        if (subMode == "AUDIT") {
            item(key = "audit_panel") { DolphyAuditPanel() }
        }

        if (subMode == "ADB") {
            item(key = "adb_panel") {
                KaeruCard(accent = KaeruTokens.Cyan) {
                    OutlinedButton(onClick = {
                        val launch = ryuheartMobile(ctx)
                            .putExtra(org.froggerpro.common.ConsoleChoices.PACKAGE_SCREEN, true)
                        runCatching { ctx.startActivity(launch) }
                            .onFailure { status = "RyuHeart Mobile is unavailable on this build." }
                    }) { Text("Open ZIP sideload or APK installer") }
                    Text("Choose a check, then review the target in RyuHeart. Nothing runs automatically.")
                    org.froggerpro.common.AdbPicker("Battery", 0, "Review in RyuHeart") { name, seconds ->
                        val intent = ryuheartMobile(ctx)
                            .putExtra(org.froggerpro.common.ConsoleChoices.PRESET, name)
                            .putExtra(org.froggerpro.common.ConsoleChoices.PERIOD, seconds)
                        runCatching { ctx.startActivity(intent) }
                            .onFailure { status = "RyuHeart Mobile is unavailable on this build." }
                    }
                }
            }
        }

        if (subMode == "UART") {
            item(key = "uart_panel") {
                KaeruCard(accent = KaeruTokens.Cyan) {
                    SectionHeader("Hardware UART / Serial Console", accent = KaeruTokens.Cyan) {
                        StatusPill(
                            if (uartConnected) "$uartBaud ${uartFraming.label}" else "DISCONNECTED",
                            if (uartConnected) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    KvRow("Adapter", if (uartConnected) UartEngine.connectedLabel() else "None attached")
                    KvRow("Kernel tty", UartEngine.kernelTtyNodes().ifEmpty { listOf("none") }.joinToString())
                    Spacer(Modifier.height(6.dp))
                    val canConnect = !uartBusy && !uartConnected && pendingUartDev == null
                    org.froggerpro.common.BaudPicker(uartBaud, canConnect) { uartBaud = it }
                    Spacer(Modifier.height(6.dp))
                    Text("Line Framing (Data / Parity / Stop)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        UartFraming.entries.forEach { f ->
                            FilterChip(
                                selected = uartFraming == f,
                                enabled = canConnect,
                                onClick = { uartFraming = f },
                                label = { Text(f.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    if (uartConnected) Text("Disconnect to change adapter, speed, or framing.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = canConnect, onClick = {
                            uartAdapters = UartEngine.detectAdapters(ctx)
                            val first = uartAdapters.singleOrNull()
                            if (uartAdapters.size > 1) {
                                status = "Choose an adapter below."
                                return@Button
                            }
                            if (first == null) {
                                status = "No USB-UART adapter detected (CP210x / CH340 / PL2303 / FTDI / Flipper)."
                            } else {
                                connectUartAdapter(first.device, uartBaud, uartFraming)
                            }
                        }) { Text(if (uartAdapters.size > 1) "Refresh adapters" else "Connect adapter") }
                        if (uartConnected) {
                            OutlinedButton(onClick = {
                                UartEngine.disconnect()
                                uartConnected = false
                                status = "UART disconnected."
                            }) { Text("Disconnect") }
                        }
                    }
                    if (uartAdapters.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            uartAdapters.forEach { a ->
                                OutlinedButton(enabled = canConnect, onClick = { connectUartAdapter(a.device, uartBaud, uartFraming) }) {
                                    Icon(Icons.Filled.Memory, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("${a.chip}: ${a.label}", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Text("Hex View (RX)", fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = uartHexView, onCheckedChange = { uartHexView = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Text("Hex TX", fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = uartHexTx, onCheckedChange = { uartHexTx = it })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Protocol Quick-Command Profile", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Emerald)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        UartCommandProfile.entries.forEach { prof ->
                            FilterChip(
                                selected = uartProfile == prof,
                                onClick = { uartProfile = prof },
                                label = { Text(prof.label, fontSize = 13.sp) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        uartProfile.commands.forEach { cmd ->
                            OutlinedButton(
                                enabled = !uartBusy,
                                onClick = {
                                    if (!uartConnected) {
                                        uartHexTx = false
                                        uartInput = cmd
                                        status = "Loaded '$cmd' (connect UART adapter to send)."
                                    } else {
                                        val suffix = uartEnding
                                        uartBusy = true
                                        scope.launch {
                                            try {
                                                val ok = withContext(Dispatchers.IO) {
                                                    runCatching { UartEngine.writeLine(cmd, suffix) }.getOrDefault(false)
                                                }
                                                uartLog = (uartLog + "> $cmd\n").takeLast(12000)
                                                if (!ok) status = "Write incomplete. Check the adapter."
                                            } finally { uartBusy = false }
                                        }
                                    }
                                },
                            ) {
                                Text(cmd, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                    SerialButtonsRow(
                        input = uartInput,
                        inputIsHex = uartHexTx,
                        enabled = !uartBusy,
                        connected = uartConnected,
                    ) { button ->
                        if (!uartConnected) {
                            uartHexTx = button.hex
                            uartInput = button.command
                            status = "Loaded '${button.label}'. Connect an adapter to send it."
                        } else {
                            val suffix = uartEnding
                            uartBusy = true
                            scope.launch {
                                try {
                                    val bytes = if (button.hex) UartEngine.parseHexTx(button.command) else null
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            if (bytes != null) UartEngine.writeBytes(bytes) else UartEngine.writeLine(button.command, suffix)
                                        }.getOrDefault(false)
                                    }
                                    if (ok) {
                                        val line = if (bytes != null) UartEngine.formatHexDump(bytes, "TX") else "> ${button.command}\n"
                                        uartLog = (uartLog + line).takeLast(12000)
                                    } else {
                                        status = "Write incomplete. Check the adapter."
                                    }
                                } finally { uartBusy = false }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (!uartHexTx) {
                        org.froggerpro.common.LinePicker(uartEnding, { uartEnding = it }, uartInput, { uartInput = it })
                    }
                    OutlinedTextField(
                        value = uartInput,
                        onValueChange = { uartInput = it },
                        label = {
                            Text(
                                if (uartHexTx) "Hex bytes to transmit (e.g. AA 55 01 0D 0A)"
                                else "Serial command · $uartEnding",
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(enabled = uartConnected && !uartBusy && uartInput.isNotBlank(), onClick = {
                            val line = uartInput
                            val suffix = uartEnding
                            val sendAsHex = uartHexTx
                            if (sendAsHex) {
                                val parsed = UartEngine.parseHexTx(line)
                                if (parsed == null) {
                                    status = "Invalid hex bytes. Use space-separated hex (e.g. AA 55 0D 0A)."
                                    return@Button
                                }
                                uartBusy = true
                                scope.launch {
                                    try {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { UartEngine.writeBytes(parsed) }.getOrDefault(false)
                                        }
                                        if (ok) {
                                            uartLog = (uartLog + UartEngine.formatHexDump(parsed, "TX")).takeLast(12000)
                                            if (uartInput == line) uartInput = ""
                                        } else {
                                            status = "Hex write incomplete. Check the adapter."
                                        }
                                    } finally { uartBusy = false }
                                }
                            } else {
                                uartBusy = true
                                scope.launch {
                                    try {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { UartEngine.writeLine(line, suffix) }.getOrDefault(false)
                                        }
                                        if (ok) {
                                            uartLog = (uartLog + "> $line\n").takeLast(12000)
                                            if (uartInput == line) uartInput = ""
                                        } else {
                                            status = "Write incomplete. Check the adapter."
                                        }
                                    } finally { uartBusy = false }
                                }
                            }
                        }) { Text(if (uartHexTx) "Send Hex" else "Send") }
                        OutlinedButton(onClick = { uartLog = "" }) { Text("Clear") }
                        OutlinedButton(onClick = { copyText(ctx, "UART Log", uartLog) }) { Text("Copy") }
                        OutlinedButton(onClick = {
                            uartExportLauncher.launch("uart_session_${System.currentTimeMillis()}.txt")
                        }) { Text("Export Log") }
                    }
                    Spacer(Modifier.height(8.dp))
                    ConsoleFrame(uartLog)
                }
            }
        }
    }
}

@Composable
private fun ConsoleFrame(text: String) {
    val lineCount = remember(text) { if (text.isBlank()) 0 else text.lines().size }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF050507))
            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0D0D11))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Crimson.copy(alpha = 0.85f)))
            Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Amber.copy(alpha = 0.85f)))
            Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Emerald.copy(alpha = 0.85f)))
            Spacer(Modifier.width(4.dp))
            Text(
                "TERMINAL",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = KaeruTokens.SlateMuted,
                modifier = Modifier.weight(1f),
            )
            StatusPill("$lineCount L", KaeruTokens.Emerald)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Box(Modifier.fillMaxWidth().padding(10.dp)) {
            SelectionContainer {
                Text(
                    text.ifBlank { "—" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Color(0xFFD1FADF),
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

/** RyuHeart's phone page. The standalone RyuHeart has one launcher entry, so its main screen takes the request. */
private fun ryuheartMobile(ctx: Context): Intent {
    val base = org.froggerpro.common.KaeruSuite.PKG_RYUHEART
    val pkg = org.froggerpro.common.KaeruSuite.resolvePackage(ctx, base) ?: base
    return Intent(Intent.ACTION_MAIN).setClassName(pkg, if (pkg == base) "$base.MobileLauncher" else "$base.MainActivity")
}
