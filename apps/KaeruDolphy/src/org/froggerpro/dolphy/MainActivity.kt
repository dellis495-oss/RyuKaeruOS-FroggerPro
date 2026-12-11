// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Native Wireless, IR, NFC/HCE, HID, LAN/IPP/QR & Plugin Toolkit (KaeruDolphy).
package org.froggerpro.dolphy

import android.Manifest
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.ScanCallback
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SignalBars
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import java.nio.charset.StandardCharsets

private val nextBleChatMsgId = java.util.concurrent.atomic.AtomicLong(0L)

private enum class DolphyTab(val label: String) {
    HOME("Home"),
    FLIPPER("Flipper"),
    NFC("NFC"),
    IR("IR"),
    HID("HID"),
    BLE("BLE"),
    NET("Net/QR"),
    PLUGINS("Plugins"),
}

class MainActivity : ComponentActivity() {
    private val latestNfcTag = mutableStateOf<Tag?>(null)
    private val pendingImportUri = mutableStateOf<Uri?>(null)
    private val pendingOpenFlipper = mutableStateOf(false)
    private val pendingTargetHost = mutableStateOf<String?>(null)
    private val secureFlag = mutableStateOf(true)
    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        handleIncomingIntent(intent)

        setContent {
            MaterialTheme(colorScheme = KaeruColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KaeruDolphyApp(
                        latestTag = latestNfcTag.value,
                        onClearTag = { latestNfcTag.value = null },
                        pendingImportUri = pendingImportUri.value,
                        onConsumeImportUri = { pendingImportUri.value = null },
                        pendingOpenFlipper = pendingOpenFlipper.value,
                        onConsumeOpenFlipper = { pendingOpenFlipper.value = false },
                        pendingTargetHost = pendingTargetHost.value,
                        onConsumeTargetHost = { pendingTargetHost.value = null },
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        try {
            intent.getStringExtra("kaeru_target_host")?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 4096 }?.let { pendingTargetHost.value = it }
        } catch (_: BadParcelableException) {
            return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.takeIf {
                it.scheme == android.content.ContentResolver.SCHEME_CONTENT && !it.authority.isNullOrEmpty()
            }?.let { pendingImportUri.value = it }
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> pendingOpenFlipper.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        // Reader mode suppresses Android Host Card Emulation (HCE); skip it while HCE is active.
        if (KaeruHceService.isEnabled()) {
            runCatching { nfcAdapter?.disableReaderMode(this) }
            return
        }
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V
        runCatching {
            nfcAdapter?.enableReaderMode(this, { tag -> runOnUiThread { latestNfcTag.value = tag } }, flags, null)
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching { nfcAdapter?.disableReaderMode(this) }
    }
}

@Composable
private fun KaeruDolphyApp(
    latestTag: Tag?,
    onClearTag: () -> Unit,
    pendingImportUri: Uri?,
    onConsumeImportUri: () -> Unit,
    pendingOpenFlipper: Boolean,
    onConsumeOpenFlipper: () -> Unit,
    pendingTargetHost: String? = null,
    onConsumeTargetHost: () -> Unit = {},
    flagSecure: Boolean = true,
    onToggleFlagSecure: (Boolean) -> Unit = {},
) {
    var tab by remember { mutableStateOf(DolphyTab.HOME) }
    val ctx = LocalContext.current

    // Shared persistent Flipper Vault & cross-tab handoff state
    var vaultRevision by remember { mutableStateOf(0) }
    var flipperSubMode by remember { mutableStateOf("OVERVIEW") }
    var pendingNfcHceText by remember { mutableStateOf<String?>(null) }
    var pendingBadUsbScript by remember { mutableStateOf<Pair<String, String>?>(null) }
    var forwardedHost by remember { mutableStateOf<String?>(null) }

    // Shared imported IR signals & pending plugin import dialog.
    val customIrSignals = remember { mutableStateListOf<IrSignal>() }
    var pendingPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var globalBanner by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        FlipperVault.seedDefaultsIfEmpty(ctx)
        customIrSignals.clear()
        customIrSignals.addAll(FlipperVault.loadAllSavedIrSignals(ctx))
        vaultRevision++
    }

    LaunchedEffect(pendingOpenFlipper) {
        if (pendingOpenFlipper) {
            onConsumeOpenFlipper()
            flipperSubMode = "OVERVIEW"
            tab = DolphyTab.FLIPPER
        }
    }

    LaunchedEffect(pendingTargetHost) {
        val h = pendingTargetHost ?: return@LaunchedEffect
        onConsumeTargetHost()
        forwardedHost = h
        globalBanner = "Target host from KaeruRecon: $h"
        tab = DolphyTab.NET
    }

    // Handle VIEW intents for .ir / .dolphyplugin / .kaeruplugin
    LaunchedEffect(pendingImportUri) {
        val uri = pendingImportUri ?: return@LaunchedEffect
        val raw = withContext(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = ByteArray(1024 * 1024 + 1)
                    var size = 0
                    while (size < bytes.size) {
                        val read = input.read(bytes, size, bytes.size - size)
                        if (read <= 0) break
                        size += read
                    }
                    bytes.takeIf { size < bytes.size }?.let { String(it, 0, size, StandardCharsets.UTF_8) }
                }
            }.getOrNull()
        }
        onConsumeImportUri()
        if (raw.isNullOrBlank()) {
            globalBanner = "Could not read the import. Use a non-empty file of at most 1 MiB."
            return@LaunchedEffect
        }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "imported"
        if (name.endsWith(".ir", ignoreCase = true)) {
            val saved = runCatching { FlipperVault.save(ctx, VaultCategory.IR, name, raw, replaceExisting = false) }
            if (saved.isFailure) {
                globalBanner = "Could not import $name. Check whether the IR vault already contains that name."
                return@LaunchedEffect
            }
            vaultRevision++
            val parsed = IrEngine.parseFlipperIr(raw, name.removeSuffix(".ir"))
            customIrSignals.addAll(parsed)
            globalBanner = "Imported & saved ${parsed.size} IR signal(s) from $name."
            tab = DolphyTab.IR
        } else {
            val plugin = PluginEngine.parsePluginSource(ctx, name.substringBeforeLast('.'), raw, builtIn = false)
            if (plugin != null) {
                pendingPlugin = plugin
                tab = DolphyTab.PLUGINS
            } else {
                globalBanner = "Could not parse plugin file: $name"
            }
        }
    }

    if (pendingPlugin != null) {
        val p = pendingPlugin!!
        AlertDialog(
            onDismissRequest = { pendingPlugin = null },
            title = { Text("Review Plugin: ${p.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ID: ${p.id}  |  v${p.version}  |  ${p.format}", fontSize = 12.sp)
                    Text("Author: ${p.author}", fontSize = 12.sp)
                    Text(p.description, fontSize = 13.sp)
                    Text(
                        "Requested permissions: ${if (p.permissions.isEmpty()) "none" else p.permissions.joinToString(", ")}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (p.format == "kaeru-dex") {
                        Text(
                            "This plugin contains executable code (DEX). It runs inside KaeruDolphy with all of " +
                                "its permissions (network, Bluetooth, location, NFC, IR). The permissions listed " +
                                "above are only what the author declares; they are not enforced.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text("Only install plugins from sources you trust.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(onClick = {
                    globalBanner = PluginEngine.installPlugin(ctx, p).second
                    pendingPlugin = null
                }) { Text("Install") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPlugin = null }) { Text("Cancel") }
            },
        )
    }

    val topAccent = when (tab) {
        DolphyTab.HOME, DolphyTab.FLIPPER -> KaeruTokens.Emerald
        DolphyTab.NFC, DolphyTab.BLE -> KaeruTokens.Cyan
        DolphyTab.IR, DolphyTab.NET -> KaeruTokens.Amber
        DolphyTab.HID -> KaeruTokens.Crimson
        DolphyTab.PLUGINS -> KaeruTokens.Violet
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                KaeruTopBar(
                    title = "KaeruDolphy",
                    subtitle = "Flipper Deck · NFC · IR · BadUSB · BLE · UART",
                    icon = Icons.Filled.DeveloperBoard,
                    accent = topAccent,
                    liveDot = FlipperEngine.isUsbConnected() || KaeruHceService.isEnabled(),
                    flagSecure = flagSecure,
                    onToggleFlagSecure = onToggleFlagSecure,
                    actions = {
                        if (tab == DolphyTab.NET || tab == DolphyTab.PLUGINS) {
                            TextButton(onClick = { tab = DolphyTab.HOME }) {
                                Text("← Deck", fontSize = 11.sp, color = KaeruTokens.Emerald)
                            }
                        }
                    },
                )
                if (globalBanner.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill("INFO", KaeruTokens.Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            globalBanner,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { globalBanner = "" }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Close, "Dismiss", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                val icons = mapOf(
                    DolphyTab.HOME to Icons.Filled.Home,
                    DolphyTab.FLIPPER to Icons.Filled.Usb,
                    DolphyTab.NFC to Icons.Filled.Nfc,
                    DolphyTab.IR to Icons.Filled.SettingsRemote,
                    DolphyTab.HID to Icons.Filled.Keyboard,
                    DolphyTab.BLE to Icons.Filled.Bluetooth,
                )
                listOf(
                    DolphyTab.HOME,
                    DolphyTab.FLIPPER,
                    DolphyTab.NFC,
                    DolphyTab.IR,
                    DolphyTab.HID,
                    DolphyTab.BLE,
                ).forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Icon(icons[item]!!, contentDescription = item.label) },
                        label = { Text(item.label, fontSize = 10.sp, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                DolphyTab.HOME -> FlipperDashboardScreen(
                    vaultRevision = vaultRevision,
                    onOpenFlipperMode = { sub ->
                        flipperSubMode = sub
                        tab = DolphyTab.FLIPPER
                    },
                    onOpenTab = { target ->
                        tab = when (target) {
                            "NFC" -> DolphyTab.NFC
                            "IR" -> DolphyTab.IR
                            "HID" -> DolphyTab.HID
                            "BLE" -> DolphyTab.BLE
                            "NET" -> DolphyTab.NET
                            "PLUGINS" -> DolphyTab.PLUGINS
                            else -> DolphyTab.FLIPPER
                        }
                    },
                    onRunBadUsb = { name, body ->
                        pendingBadUsbScript = name to body
                        tab = DolphyTab.HID
                    },
                    onLoadIr = { parsed, name ->
                        customIrSignals.addAll(parsed)
                        globalBanner = "Loaded ${parsed.size} IR signal(s) from Vault ($name)."
                        tab = DolphyTab.IR
                    },
                    onLoadNfcHce = { payload ->
                        pendingNfcHceText = payload
                        tab = DolphyTab.NFC
                    },
                    onVaultChanged = { vaultRevision++ },
                )
                DolphyTab.FLIPPER -> FlipperTabScreen(
                    initialSubMode = flipperSubMode,
                    onConsumeInitialSubMode = { flipperSubMode = "OVERVIEW" },
                    vaultRevision = vaultRevision,
                    onVaultChanged = { vaultRevision++ },
                    onImportIrSignals = { parsed, name ->
                        customIrSignals.addAll(parsed)
                        globalBanner = "Imported ${parsed.size} IR signal(s) from Flipper ($name)."
                        tab = DolphyTab.IR
                    },
                )
                DolphyTab.BLE -> BleTabScreen()
                DolphyTab.IR -> IrTabScreen(customIrSignals) {
                    vaultRevision++
                }
                DolphyTab.NFC -> NfcTabScreen(
                    latestTag = latestTag,
                    onClearTag = onClearTag,
                    pendingHceText = pendingNfcHceText,
                    onConsumeHceText = { pendingNfcHceText = null },
                    onVaultChanged = { vaultRevision++ },
                )
                DolphyTab.HID -> HidTabScreen(
                    vaultRevision = vaultRevision,
                    pendingScript = pendingBadUsbScript,
                    onConsumePendingScript = { pendingBadUsbScript = null },
                    onVaultChanged = { vaultRevision++ },
                )
                DolphyTab.NET -> NetQrTabScreen(
                    incomingHost = forwardedHost,
                    onConsumeIncomingHost = { forwardedHost = null },
                )
                DolphyTab.PLUGINS -> PluginsTabScreen(onPreviewPlugin = { pendingPlugin = it })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleTabScreen() {
    val ctx = LocalContext.current
    var subMode by remember { mutableStateOf("SCAN") } // SCAN | BEACON | CHAT
    var scanning by remember { mutableStateOf(false) }
    var scanCb by remember { mutableStateOf<ScanCallback?>(null) }
    var advCb by remember { mutableStateOf<AdvertiseCallback?>(null) }
    var beaconActive by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready. Grant Bluetooth permissions to scan or advertise.") }

    val devices = remember { mutableStateListOf<BleDeviceInfo>() }
    var deviceQuery by remember { mutableStateOf("") }
    var selectedGattAddr by remember { mutableStateOf<String?>(null) }
    var gattServices by remember { mutableStateOf<List<GattServiceEntry>>(emptyList()) }

    var mfgIdHex by remember { mutableStateOf("FFFF") }
    var payloadHex by remember { mutableStateOf("4B 41 45 52 55 01") }
    var includeName by remember { mutableStateOf(false) }

    var chatHandle by remember { mutableStateOf("Kaeru") }
    var chatInput by remember { mutableStateOf("") }
    val chatMessages = remember { mutableStateListOf<BleChatMessage>() }

    val btPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        status = "Permissions updated."
    }

    DisposableEffect(Unit) {
        onDispose {
            BleEngine.stopScan(ctx, scanCb)
            BleEngine.stopAdvertise(ctx, advCb)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = subMode == "SCAN", onClick = { subMode = "SCAN" }, label = { Text("GATT Scanner") })
                FilterChip(selected = subMode == "BEACON", onClick = { subMode = "BEACON" }, label = { Text("Lab Beacon") })
                FilterChip(selected = subMode == "CHAT", onClick = { subMode = "CHAT" }, label = { Text("BLE Chat") })
                OutlinedButton(onClick = { permLauncher.launch(btPerms) }) { Text("Permissions") }
            }
            Spacer(Modifier.height(4.dp))
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        }

        when (subMode) {
            "SCAN" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("BLE & GATT Scanner", count = devices.size, accent = KaeruTokens.Cyan) {
                            StatusPill(if (scanning) "LIVE" else "IDLE", if (scanning) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (scanning) {
                                    BleEngine.stopScan(ctx, scanCb)
                                    scanCb = null
                                    scanning = false
                                    status = "Scan stopped (${devices.size} devices)."
                                } else {
                                    devices.clear()
                                    scanCb = BleEngine.startScan(
                                        ctx,
                                        onDevice = { info ->
                                            val idx = devices.indexOfFirst { it.address == info.address }
                                            if (idx >= 0) devices[idx] = info else if (devices.size < 128) devices.add(info)
                                        },
                                        onError = { err ->
                                            status = err
                                            scanning = false
                                        },
                                    )
                                    scanning = scanCb != null
                                    if (scanning) status = "Scanning nearby BLE devices..."
                                }
                            }) { Text(if (scanning) "Stop Scan" else "Start Scan") }
                            OutlinedButton(onClick = { devices.clear(); gattServices = emptyList(); selectedGattAddr = null; deviceQuery = "" }) {
                                Text("Clear")
                            }
                        }
                        if (devices.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = deviceQuery,
                                onValueChange = { deviceQuery = it },
                                placeholder = { Text("Filter by name, MAC, or vendor...", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                if (selectedGattAddr != null) {
                    item {
                        KaeruCard(accent = KaeruTokens.Emerald) {
                            SectionHeader("GATT Services · $selectedGattAddr", count = gattServices.size, accent = KaeruTokens.Emerald)
                            Spacer(Modifier.height(6.dp))
                            if (gattServices.isEmpty()) {
                                Text("Connecting / discovering GATT services...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                gattServices.forEach { svc ->
                                    Text(svc.uuid, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Emerald)
                                    svc.characteristics.forEach { ch ->
                                        Text("  • ${ch.uuid} [${ch.properties}]", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                        }
                    }
                }
                val shownDevices = devices
                    .filter { d ->
                        val q = deviceQuery.trim().lowercase()
                        q.isEmpty() || d.name.lowercase().contains(q) || d.address.lowercase().contains(q) || d.manufacturerName.lowercase().contains(q)
                    }
                    .sortedByDescending { it.rssi }
                if (shownDevices.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Filled.BluetoothSearching,
                            title = if (devices.isEmpty()) "No BLE devices scanned" else "No matching BLE devices",
                            subtitle = if (devices.isEmpty()) "Tap Start Scan to discover nearby BLE peripherals and inspect connectable GATT services." else "Clear the filter to see all ${devices.size} discovered device(s).",
                        )
                    }
                }
                items(shownDevices, key = { it.address }) { d ->
                    KaeruCard(accent = if (d.connectable) KaeruTokens.Cyan else null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(d.address, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            SignalBars(d.rssi)
                            Spacer(Modifier.width(6.dp))
                            Text("${d.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Emerald)
                        }
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(if (d.connectable) "CONNECTABLE" else "BROADCAST", if (d.connectable) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                            if (d.manufacturerName.isNotBlank()) StatusPill(d.manufacturerName, KaeruTokens.Cyan)
                        }
                        if (d.manufacturerHex.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            KvRow("Manufacturer Hex", d.manufacturerHex, onCopy = { copyText(ctx, "BLE Mfg Hex", d.manufacturerHex) })
                        }
                        if (d.serviceUuids.isNotEmpty()) {
                            KvRow("Service UUIDs", d.serviceUuids.joinToString())
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (d.connectable) {
                                Button(onClick = {
                                    selectedGattAddr = d.address
                                    gattServices = emptyList()
                                    status = "Inspecting GATT on ${d.address}..."
                                    BleEngine.inspectGatt(ctx, d.address) { svcs, err ->
                                        gattServices = svcs
                                        status = err ?: "Discovered ${svcs.size} GATT service(s) on ${d.address}."
                                    }
                                }) { Text("Inspect GATT", fontSize = 11.sp) }
                            }
                            OutlinedButton(onClick = {
                                copyText(ctx, "BLE MAC", d.address)
                                Toast.makeText(ctx, "Copied ${d.address}", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("MAC", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            "BEACON" -> {
                item {
                    SectionCard("Custom Developer Lab Beacon") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Broadcast a custom manufacturer BLE frame for testing receivers and scanners.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = mfgIdHex,
                                onValueChange = { mfgIdHex = it },
                                label = { Text("Manufacturer ID (hex, e.g. FFFF)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = payloadHex,
                                onValueChange = { payloadHex = it },
                                label = { Text("Payload bytes (hex)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Include device name", modifier = Modifier.weight(1f), fontSize = 13.sp)
                                Switch(checked = includeName, onCheckedChange = { includeName = it })
                            }
                            Button(
                                onClick = {
                                    if (beaconActive) {
                                        BleEngine.stopAdvertise(ctx, advCb)
                                        advCb = null
                                        beaconActive = false
                                        status = "Beacon stopped."
                                    } else {
                                        val mfg = mfgIdHex.trim().toIntOrNull(16)
                                        val bytes = BleEngine.parseHex(payloadHex)
                                        if (mfg == null || bytes == null) {
                                            status = "Invalid hex Manufacturer ID or payload."
                                        } else {
                                            advCb = BleEngine.startCustomBeacon(ctx, mfg, bytes, includeName) { ok, msg ->
                                                beaconActive = ok
                                                status = msg
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (beaconActive) "Stop Beacon" else "Start Lab Beacon") }
                        }
                    }
                }
            }

            "CHAT" -> {
                item {
                    SectionCard("Offline Nearby BLE Chat") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Broadcasts short UTF-8 frames over local BLE service data (no internet).", fontSize = 12.sp)
                            OutlinedTextField(
                                value = chatHandle,
                                onValueChange = { chatHandle = it.take(6) },
                                label = { Text("Callsign (max 6 chars)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it.take(14) },
                                label = { Text("Message (short BLE frame)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    if (chatInput.isNotBlank()) {
                                        val msgText = chatInput.trim()
                                        chatInput = ""
                                        BleEngine.broadcastChatFrame(ctx, chatHandle, msgText) { ok, info ->
                                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                status = info
                                                if (ok) {
                                                    chatMessages.add(
                                                        BleChatMessage(nextBleChatMsgId.incrementAndGet(), chatHandle, msgText, true, System.currentTimeMillis())
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }) { Text("Broadcast") }
                                OutlinedButton(onClick = {
                                    if (scanning) {
                                        BleEngine.stopScan(ctx, scanCb)
                                        scanCb = null
                                        scanning = false
                                        status = "Chat listener stopped."
                                    } else {
                                        val seen = mutableSetOf<String>()
                                        val adapter = BleEngine.getAdapter(ctx)
                                        val sc = adapter?.bluetoothLeScanner
                                        if (sc == null) {
                                            status = "Bluetooth scanner unavailable."
                                        } else {
                                            val cb = object : ScanCallback() {
                                                override fun onScanResult(type: Int, res: android.bluetooth.le.ScanResult) {
                                                    val decoded = BleEngine.decodeChatFrame(res) ?: return
                                                    val key = "${decoded.first}:${decoded.second}"
                                                    if (seen.add(key)) {
                                                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                            chatMessages.add(
                                                                BleChatMessage(nextBleChatMsgId.incrementAndGet(), decoded.first, decoded.second, false, System.currentTimeMillis())
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            runCatching { sc.startScan(cb); scanCb = cb; scanning = true; status = "Listening for nearby BLE chat..." }
                                                .onFailure { status = "Listen error: ${it.message}" }
                                        }
                                    }
                                }) { Text(if (scanning) "Stop Listening" else "Listen") }
                            }
                        }
                    }
                }
                items(chatMessages.asReversed(), key = { it.id }) { m ->
                    SectionCard(if (m.outgoing) "You (${m.sender})" else "Peer: ${m.sender}") {
                        Text(m.text, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IrTabScreen(
    customSignals: MutableList<IrSignal>,
    onVaultChanged: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasIr = remember { IrEngine.hasBuiltInIr(ctx) }
    val usbDevs = remember { IrEngine.connectedUsbDevices(ctx) }
    val builtIn = remember { IrEngine.builtInPresets() }
    var filter by remember { mutableStateOf("All") }
    var status by remember { mutableStateOf(if (hasIr) "Built-in IR blaster ready." else "No built-in IR blaster; USB IR adapter or .ir inspection mode.") }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
        }.getOrNull()
        if (raw != null) {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".ir") ?: "Imported"
            FlipperVault.save(ctx, VaultCategory.IR, name, raw)
            onVaultChanged()
            val parsed = IrEngine.parseFlipperIr(raw, name)
            customSignals.addAll(parsed)
            status = "Imported & saved ${parsed.size} IR signal(s) from $name."
        } else {
            status = "Failed to read .ir file."
        }
    }

    val allSignals = builtIn + customSignals
    val categories = listOf("All") + allSignals.map { it.category }.distinct()
    val shown = if (filter == "All") allSignals else allSignals.filter { it.category == filter }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            HeroPanel(
                eyebrow = "INFRARED TRANSMITTER & .IR VAULT",
                title = "Infrared Deck",
                body = status,
                accent = KaeruTokens.Amber,
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(if (hasIr) "BUILT-IN IR" else "NO BUILT-IN IR", if (hasIr) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                    StatusPill(if (FlipperEngine.isUsbConnected()) "FLIPPER IR BRIDGE" else "USB DEVS ${usbDevs.size}", if (FlipperEngine.isUsbConnected()) KaeruTokens.Emerald else KaeruTokens.Cyan)
                    StatusPill("${allSignals.size} SIGNALS", KaeruTokens.Amber)
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                    Text("Import Flipper .ir File")
                }
            }
        }
        item {
            IrRemoteKeypad(
                signals = allSignals,
                onSend = { sig ->
                    scope.launch { status = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }.second }
                },
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { c ->
                    FilterChip(selected = filter == c, onClick = { filter = c }, label = { Text(c) })
                }
            }
        }
        items(shown) { sig ->
            KaeruCard(accent = KaeruTokens.Amber.copy(alpha = 0.55f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${sig.brand} — ${sig.name}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(Modifier.height(3.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(sig.protocol, KaeruTokens.Amber)
                            StatusPill("${sig.frequencyHz / 1000} kHz", KaeruTokens.Cyan)
                            StatusPill("${sig.patternUs.size} edges", KaeruTokens.SlateMuted)
                        }
                    }
                    Button(onClick = {
                        // A Flipper fallback does blocking USB I/O for up to a few seconds.
                        scope.launch { status = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }.second }
                    }) {
                        Text("Send", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NfcTabScreen(
    latestTag: Tag?,
    onClearTag: () -> Unit,
    pendingHceText: String? = null,
    onConsumeHceText: () -> Unit = {},
    onVaultChanged: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf("READ") } // READ | WRITE | HCE
    var writeKind by remember { mutableStateOf("URI") }
    var writeValue by remember { mutableStateOf("https://kaeruos.local") }
    var eraseArmed by remember { mutableStateOf(false) }
    var hceActive by remember { mutableStateOf(KaeruHceService.isEnabled()) }
    var hceKind by remember { mutableStateOf("URI") }
    var hceValue by remember { mutableStateOf("https://kaeruos.local") }
    var status by remember { mutableStateOf("Hold an NFC tag to the back of the phone.") }
    val history = remember { mutableStateListOf<NfcTagReport>() }

    LaunchedEffect(pendingHceText) {
        if (!pendingHceText.isNullOrBlank()) {
            hceKind = if (pendingHceText.startsWith("http", ignoreCase = true)) "URI" else "TEXT"
            hceValue = pendingHceText
            mode = "HCE"
            onConsumeHceText()
        }
    }

    LaunchedEffect(latestTag) {
        val tag = latestTag ?: return@LaunchedEffect
        when {
            mode == "WRITE" && eraseArmed -> {
                status = NfcEngine.eraseTag(tag).second
                eraseArmed = false
            }
            mode == "WRITE" -> {
                val msg = NfcEngine.buildNdefMessage(writeKind, writeValue)
                status = NfcEngine.writeTag(tag, msg).second
            }
            else -> {
                val rep = NfcEngine.inspectTag(tag)
                history.add(0, rep)
                if (history.size > 30) history.removeLast()
                status = "Read ${rep.tagTypeHint} (${rep.uidHex})."
            }
        }
        onClearTag()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == "READ", onClick = { mode = "READ" }, label = { Text("Read / History") })
                FilterChip(selected = mode == "WRITE", onClick = { mode = "WRITE" }, label = { Text("Write / Erase") })
                FilterChip(selected = mode == "HCE", onClick = { mode = "HCE" }, label = { Text("HCE Emulator") })
            }
            Spacer(Modifier.height(4.dp))
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        }

        when (mode) {
            "READ" -> {
                if (history.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Filled.Nfc,
                            title = "Ready to Read NFC Tag",
                            subtitle = "Hold any NFC-A/B/F/V, NDEF, or MIFARE tag against the back of the phone to inspect UID, ATQA, SAK, and records.",
                        )
                    }
                }
                items(history) { r ->
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(r.tagTypeHint, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            StatusPill(if (r.writable) "WRITABLE" else "READ-ONLY", if (r.writable) KaeruTokens.Emerald else KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                KvRow("UID", r.uidHex, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "NFC UID", r.uidHex) })
                                KvRow("Techs", r.techs.joinToString())
                                KvRow("RF Parameters", "ATQA ${r.atqa} · SAK ${r.sak} · Max NDEF ${r.maxNdefBytes} B")
                                r.records.forEachIndexed { idx, rec ->
                                    KvRow("Record #${idx + 1} [${rec.tnf}/${rec.type}]", rec.payloadText, valueColor = KaeruTokens.Cyan, onCopy = { copyText(ctx, "NDEF Record", rec.payloadText) })
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { copyText(ctx, "NFC UID", r.uidHex) }) { Text("Copy UID", fontSize = 11.sp) }
                            Button(onClick = {
                                val file = FlipperVault.save(
                                    ctx,
                                    VaultCategory.NFC,
                                    "nfc_${r.uidHex.replace(":", "")}",
                                    FlipperVault.exportNfcReportToFlipper(r),
                                )
                                onVaultChanged()
                                status = "Saved ${file.name} to Flipper NFC Vault."
                            }) { Text("Save .nfc to Vault", fontSize = 11.sp) }
                        }
                    }
                }
            }

            "WRITE" -> {
                item {
                    SectionCard("Write or Erase NDEF Tag") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("URI", "TEXT", "MIME").forEach { k ->
                                    FilterChip(selected = writeKind == k, onClick = { writeKind = k }, label = { Text(k) })
                                }
                            }
                            OutlinedTextField(
                                value = writeValue,
                                onValueChange = { writeValue = it },
                                label = { Text("Payload to write on next tap") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    eraseArmed = !eraseArmed
                                    status = if (eraseArmed) "Tap a writable tag now to ERASE it." else "Erase disarmed."
                                }) { Text(if (eraseArmed) "Cancel Erase" else "Arm Erase on Next Tap") }
                            }
                        }
                    }
                }
            }

            "HCE" -> {
                item {
                    SectionCard("Host Card Emulation (Type 4 NDEF Tag)") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Emulates an NFC Forum Type 4 NDEF tag (AID D2760000850101) so other devices can tap to read your URL or text.", fontSize = 12.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("URI", "TEXT").forEach { k ->
                                    FilterChip(selected = hceKind == k, onClick = { hceKind = k }, label = { Text(k) })
                                }
                            }
                            OutlinedTextField(
                                value = hceValue,
                                onValueChange = { hceValue = it },
                                label = { Text("Emulated NDEF payload") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    val next = !hceActive
                                    KaeruHceService.setEmulation(next, NfcEngine.buildNdefMessage(hceKind, hceValue))
                                    (ctx as? ComponentActivity)?.let { act ->
                                        val adapter = NfcAdapter.getDefaultAdapter(act)
                                        if (next) {
                                            runCatching { adapter?.disableReaderMode(act) }
                                        }
                                    }
                                    hceActive = next
                                    status = if (next) "HCE active: emulating '$hceValue'." else "HCE stopped."
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (hceActive) "Stop HCE Emulation" else "Start HCE Emulation") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HidTabScreen(
    vaultRevision: Int = 0,
    pendingScript: Pair<String, String>? = null,
    onConsumePendingScript: () -> Unit = {},
    onVaultChanged: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var useUsb by remember { mutableStateOf(HidEngine.hasUsbHidGadget()) }
    var status by remember { mutableStateOf("Ready. Register BT HID or enable USB gadget (`kaeru-mode usb-gadget hid`).") }
    var liveText by remember { mutableStateOf("") }
    var scriptName by remember { mutableStateOf("custom_badusb") }
    var scriptText by remember { mutableStateOf(HidEngine.SAMPLE_MACROS.first().second) }
    var running by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { Thread { HidEngine.closeUsbGadget() }.start() } }

    val savedScripts = remember(vaultRevision) { FlipperVault.list(ctx, VaultCategory.BADUSB) }
    val bonded = remember(status) { HidEngine.bondedDevices(ctx) }

    LaunchedEffect(pendingScript) {
        if (pendingScript != null) {
            scriptName = pendingScript.first.removeSuffix(".txt")
            scriptText = pendingScript.second
            onConsumePendingScript()
            status = "Loaded BadUSB script '${pendingScript.first}'."
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SectionCard("Transport (Bluetooth HID / USB Gadget)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use USB Gadget (/dev/hidg0) [present=${HidEngine.hasUsbHidGadget()}]", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = useUsb, onCheckedChange = { useUsb = it })
                    }
                    Text("BT HID host: ${HidEngine.connectedHostName()}", fontSize = 12.sp)
                    Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                    if (!useUsb) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { HidEngine.registerBtHid(ctx) { status = it } }) { Text("Register BT HID") }
                            OutlinedButton(onClick = { HidEngine.disconnectBtHost(); status = "Disconnected." }) { Text("Disconnect") }
                        }
                        if (bonded.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                bonded.take(6).forEach { dev ->
                                    val devLabel = runCatching { dev.name ?: dev.address }.getOrNull() ?: "BT Device"
                                    OutlinedButton(onClick = {
                                        val ok = HidEngine.connectBtHost(dev)
                                        status = if (ok) "Connecting to $devLabel..." else "Register BT HID first."
                                    }) { Text(devLabel, fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            SectionCard("Live Keyboard & Mouse Controls") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = liveText,
                        onValueChange = { liveText = it },
                        label = { Text("Text to type on paired host") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = {
                            val t = liveText
                            liveText = ""
                            scope.launch { HidEngine.typeText(t, useUsb) }
                        }) { Text("Type") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x28, useUsb) } }) { Text("Enter") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x29, useUsb) } }) { Text("Esc") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x2B, useUsb) } }) { Text("Tab") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0x08, 0x00, useUsb) } }) { Text("Super/Win") }
                    }
                    if (!useUsb) {
                        HidTrackpadSurface(
                            onMove = { dx, dy -> HidEngine.sendMouseMove(dx, dy) },
                            onLeftClick = { HidEngine.sendMouseMove(0, 0, buttons = 1); HidEngine.sendMouseMove(0, 0, buttons = 0) },
                            onRightClick = { HidEngine.sendMouseMove(0, 0, buttons = 2); HidEngine.sendMouseMove(0, 0, buttons = 0) },
                        )
                    }
                }
            }
        }
        item {
            SectionCard("Automation Macro Runner (BadUSB / DuckyScript)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HidEngine.SAMPLE_MACROS.forEach { (title, body) ->
                            OutlinedButton(onClick = { scriptText = body }) { Text(title, fontSize = 11.sp) }
                        }
                        savedScripts.forEach { item ->
                            FilterChip(
                                selected = scriptName == item.name.removeSuffix(".txt"),
                                onClick = {
                                    scriptName = item.name.removeSuffix(".txt")
                                    scriptText = FlipperVault.read(ctx, VaultCategory.BADUSB, item.name)
                                    status = "Loaded ${item.name} from BadUSB Vault."
                                },
                                label = { Text(item.name, fontSize = 11.sp) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = scriptName,
                        onValueChange = { scriptName = it },
                        label = { Text("Vault script name (.txt)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DuckyScriptHelperBar(
                        script = scriptText,
                        onInsertSnippet = { snippet ->
                            scriptText = if (scriptText.isBlank()) snippet else "${scriptText.trimEnd()}\n$snippet"
                        },
                    )
                    OutlinedTextField(
                        value = scriptText,
                        onValueChange = { scriptText = it },
                        label = { Text("Macro script (REM, DELAY, STRING, STRINGLN, combos)") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !running,
                            onClick = {
                                running = true
                                scope.launch {
                                    HidEngine.runMacroScript(scriptText, useUsb) { status = it }
                                    running = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (running) "Running..." else "Run Macro") }
                        OutlinedButton(onClick = {
                            val file = FlipperVault.save(ctx, VaultCategory.BADUSB, scriptName, scriptText)
                            onVaultChanged()
                            status = "Saved ${file.name} to BadUSB Vault."
                        }) { Text("Save to Vault") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetQrTabScreen(
    incomingHost: String? = null,
    onConsumeIncomingHost: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sub by remember { mutableStateOf("LAN") } // LAN | PRINT | QR
    var status by remember { mutableStateOf("Local IPv4: ${NetToolsEngine.localIpv4()}") }

    val hosts = remember { mutableStateListOf<LanHost>() }
    val printers = remember { mutableStateListOf<IppPrinter>() }
    val renderers = remember { mutableStateListOf<DlnaRenderer>() }
    var nsdListener by remember { mutableStateOf<NsdManager.DiscoveryListener?>(null) }
    var manualPrinterHost by remember { mutableStateOf("") }
    var printText by remember { mutableStateOf("KaeruDolphy IPP Test Page\nRyū KaeruOS") }

    var qrInput by remember { mutableStateOf("https://kaeruos.local") }
    var pageTitle by remember { mutableStateOf("KaeruDolphy Local Page") }
    var pageBody by remember { mutableStateOf("Served directly over local LAN from Ryū KaeruOS.") }
    var serverUp by remember { mutableStateOf(NetToolsEngine.isHttpServerRunning()) }
    var serverStarting by remember { mutableStateOf(false) }

    LaunchedEffect(incomingHost) {
        val h = incomingHost?.trim().orEmpty()
        if (h.isNotEmpty()) {
            manualPrinterHost = h
            qrInput = if (h.startsWith("http://") || h.startsWith("https://")) h else "http://$h"
            status = "Focused target host: $h (ready for IPP print, QR, or LAN scan)"
            onConsumeIncomingHost()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            NetToolsEngine.stopNsd(ctx, nsdListener)
            NetToolsEngine.stopHttpServer()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = sub == "LAN", onClick = { sub = "LAN" }, label = { Text("LAN & Cameras") })
                FilterChip(selected = sub == "PRINT", onClick = { sub = "PRINT" }, label = { Text("IPP Print & DLNA") })
                FilterChip(selected = sub == "QR", onClick = { sub = "QR" }, label = { Text("QR & Local Web") })
            }
            Spacer(Modifier.height(4.dp))
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        }

        when (sub) {
            "LAN" -> {
                item {
                    SectionCard("LAN Host & RTSP Camera Discovery") {
                        Button(onClick = {
                            hosts.clear()
                            scope.launch {
                                val found = NetToolsEngine.scanLan { status = it }
                                hosts.addAll(found)
                            }
                        }) { Text("Scan /24 Subnet") }
                    }
                }
                items(hosts, key = { it.ip }) { h ->
                    SectionCard(h.ip) {
                        Text("MAC: ${h.mac.ifBlank { "unknown" }}  |  Ports: ${h.openPorts.joinToString()}", fontSize = 12.sp)
                        if (h.rtspBanner.isNotBlank()) {
                            Text("Camera / RTSP: ${h.rtspBanner}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(4.dp))
                        AssistChip(
                            onClick = { KaeruIntents.openInOsint(ctx, h.ip) },
                            label = { Text("Pivot → KaeruOSINT", fontSize = 11.sp) },
                        )
                    }
                }
            }

            "PRINT" -> {
                item {
                    SectionCard("IPP Network Printers") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    printers.clear()
                                    NetToolsEngine.stopNsd(ctx, nsdListener)
                                    nsdListener = NetToolsEngine.discoverIppPrinters(
                                        ctx,
                                        onFound = { p -> if (printers.none { it.uri == p.uri }) printers.add(p) },
                                        onStatus = { status = it },
                                    )
                                }) { Text("Discover IPP") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        renderers.clear()
                                        status = "Searching DLNA MediaRenderers..."
                                        val list = NetToolsEngine.discoverDlnaRenderers()
                                        renderers.addAll(list)
                                        status = "Found ${list.size} DLNA renderer(s)."
                                    }
                                }) { Text("Find DLNA") }
                            }
                            OutlinedTextField(
                                value = manualPrinterHost,
                                onValueChange = { manualPrinterHost = it },
                                label = { Text("Manual printer IP (port 631)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = printText,
                                onValueChange = { printText = it },
                                label = { Text("Plain-text print payload") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (manualPrinterHost.isNotBlank()) {
                                Button(onClick = {
                                    val p = IppPrinter("Manual IPP", manualPrinterHost.trim(), 631)
                                    scope.launch { status = NetToolsEngine.sendIppTextJob(p, printText).second }
                                }) { Text("Send IPP Test Job") }
                            }
                        }
                    }
                }
                items(printers, key = { it.uri }) { p ->
                    SectionCard(p.name) {
                        Text(p.uri, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = { scope.launch { status = NetToolsEngine.sendIppTextJob(p, printText).second } }) {
                            Text("Print Test Page")
                        }
                    }
                }
                items(renderers, key = { it.location }) { r ->
                    SectionCard("DLNA: ${r.host}") {
                        Text(r.server, fontSize = 12.sp)
                        Text(r.location, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                    }
                }
            }

            "QR" -> {
                item {
                    SectionCard("Local HTTP Page Server (8080–8110)") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Anyone on the selected local network can read this page over HTTP.")
                            OutlinedTextField(value = pageTitle, onValueChange = { pageTitle = it }, label = { Text("Page title") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = pageBody, onValueChange = { pageBody = it }, label = { Text("Page body") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !serverStarting, onClick = {
                                    if (serverUp) {
                                        NetToolsEngine.stopHttpServer()
                                        serverUp = false
                                        status = "Local HTTP server stopped."
                                    } else {
                                        serverStarting = true
                                        NetToolsEngine.startHttpServer(NetToolsEngine.defaultHtml(pageTitle, pageBody)) { result ->
                                            serverStarting = false
                                            serverUp = NetToolsEngine.isHttpServerRunning()
                                            if (serverUp) qrInput = NetToolsEngine.httpServerUrl()
                                            status = result
                                        }
                                    }
                                }) { Text(if (serverStarting) "Starting…" else if (serverUp) "Stop Server" else "Start Server") }
                                if (serverUp) {
                                    OutlinedButton(onClick = {
                                        val u = NetToolsEngine.httpServerUrl()
                                        KaeruHceService.setEmulation(true, NfcEngine.buildNdefMessage("URI", u))
                                        status = "Sharing $u via NFC HCE."
                                    }) { Text("Share via NFC") }
                                }
                            }
                        }
                    }
                }
                item {
                    val qr = remember(qrInput) { QrEncoder.encode(qrInput) }
                    SectionCard("Native QR Code Generator") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            OutlinedTextField(
                                value = qrInput,
                                onValueChange = { qrInput = it },
                                label = { Text("URL, Text, or WIFI:T:WPA;S:Name;P:Pass;;") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (qr != null) {
                                Box(
                                    modifier = Modifier
                                        .size(210.dp)
                                        .background(Color.White)
                                        .padding(12.dp),
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val cell = size.width / qr.size
                                        for (y in 0 until qr.size) {
                                            for (x in 0 until qr.size) {
                                                if (qr.get(x, y)) {
                                                    drawRect(
                                                        color = Color.Black,
                                                        topLeft = Offset(x * cell, y * cell),
                                                        size = Size(cell + 0.5f, cell + 0.5f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text("Input too long for Version 6 QR (max ~134 bytes).", fontSize = 12.sp)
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
private fun PluginsTabScreen(onPreviewPlugin: (InstalledPlugin) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reloadTick by remember { mutableStateOf(0) }
    var safeMode by remember { mutableStateOf(PluginEngine.isSafeMode(ctx)) }
    var output by remember { mutableStateOf("Ready. Built-in plugins and .kaeruplugin / .dolphyplugin packages run here.") }
    var rootAsk by remember { mutableStateOf<Pair<InstalledPlugin, PluginAction>?>(null) }
    rootAsk?.let { (rp, ra) ->
        AlertDialog(
            onDismissRequest = { rootAsk = null },
            title = { Text("Run '${rp.name}' as root?") },
            text = {
                Text(
                    "This plugin by ${rp.author} asks for root. Root code can read and change anything " +
                        "on the phone. Approval covers this exact version (SHA-256 " +
                        "${PluginEngine.contentHash(rp).take(16)}…); any change asks again.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    PluginEngine.approveRoot(ctx, rp)
                    rootAsk = null
                    output = "Running ${rp.name} -> ${ra.label}..."
                    scope.launch { output = PluginEngine.executeAction(ctx, rp, ra) }
                }) { Text("Approve and run") }
            },
            dismissButton = { TextButton(onClick = { rootAsk = null }) { Text("Cancel") } },
        )
    }
    val plugins = remember(reloadTick) { PluginEngine.loadAll(ctx) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
        }.getOrNull() ?: return@rememberLauncherForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "plugin"
        val parsed = PluginEngine.parsePluginSource(ctx, name, raw, builtIn = false)
        if (parsed != null) onPreviewPlugin(parsed) else output = "Could not parse plugin."
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SectionCard("Plugin Manager (.kaeruplugin / .dolphyplugin)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Safe Mode (pause user plugins)", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = safeMode, onCheckedChange = {
                            safeMode = it
                            PluginEngine.setSafeMode(ctx, it)
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("Import Plugin") }
                        OutlinedButton(onClick = { reloadTick++ }) { Text("Refresh") }
                    }
                }
            }
        }
        item {
            SectionCard("Plugin Output") {
                SelectionContainer {
                    Text(output, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }
        items(plugins, key = { it.id }) { p ->
            SectionCard("${p.name}  v${p.version}") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "${p.format}  |  ${p.author}  |  perms: ${if (p.permissions.isEmpty()) "none" else p.permissions.joinToString()}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(p.description, fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Enabled", modifier = Modifier.weight(1f), fontSize = 12.sp)
                        Switch(checked = p.enabled, onCheckedChange = { en ->
                            PluginEngine.setPluginEnabled(ctx, p.id, en)
                            reloadTick++
                        })
                    }
                    if (p.enabled) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            p.actions.forEach { act ->
                                Button(onClick = {
                                    if (PluginEngine.needsRootApproval(ctx, p)) {
                                        rootAsk = p to act
                                    } else {
                                        output = "Running ${p.name} -> ${act.label}..."
                                        scope.launch { output = PluginEngine.executeAction(ctx, p, act) }
                                    }
                                }) { Text(act.label, fontSize = 12.sp) }
                            }
                            if (!p.builtIn) {
                                OutlinedButton(onClick = {
                                    PluginEngine.deletePlugin(ctx, p)
                                    reloadTick++
                                    output = "Removed plugin '${p.name}'."
                                }) { Text("Delete", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}
