// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Native Wireless, IR, NFC/HCE, HID, LAN/IPP/QR & Plugin Toolkit (KaeruDolphy).
package org.froggerpro.dolphy

import android.Manifest
import android.bluetooth.BluetoothGatt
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
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contactless
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Terminal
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
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.LanAccess
import org.froggerpro.common.LanAccessCard
import org.froggerpro.common.SavedTargetChip
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SignalBars
import org.froggerpro.common.StatusPill
import org.froggerpro.common.SuiteKind
import org.froggerpro.common.SuiteRoutes
import org.froggerpro.common.SuiteSendChip
import org.froggerpro.common.TabRequest
import org.froggerpro.common.copyText
import java.nio.charset.StandardCharsets
import java.util.Locale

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
    private val pendingNfcText = mutableStateOf<String?>(null)
    private val tabRequest = TabRequest()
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
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(DolphyTab.NFC.name, "NFC"),
                KaeruShortcuts.Entry(DolphyTab.IR.name, "IR remote"),
                KaeruShortcuts.Entry(DolphyTab.FLIPPER.name, "Flipper"),
                KaeruShortcuts.Entry(DolphyTab.NET.name, "Network tools"),
            ),
        )

        setContent {
            KaeruTheme {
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
                        pendingNfcText = pendingNfcText.value,
                        onConsumeNfcText = { pendingNfcText.value = null },
                        tabRequest = tabRequest,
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
        tabRequest.read(intent)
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
            Intent.ACTION_SEND -> if (intent.type == "text/plain") {
                val text = runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()
                    ?.trim()?.take(SuiteRoutes.MAX_TEXT).orEmpty()
                val host = SuiteRoutes.hostOf(text)
                if (host != null) pendingTargetHost.value = host
                else if (text.isNotEmpty()) pendingNfcText.value = text
            }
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
    pendingNfcText: String? = null,
    onConsumeNfcText: () -> Unit = {},
    tabRequest: TabRequest,
    flagSecure: Boolean = true,
    onToggleFlagSecure: (Boolean) -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(DolphyTab.HOME) }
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
        val initialSignals = withContext(Dispatchers.IO) {
            FlipperVault.seedDefaultsIfEmpty(ctx)
            FlipperVault.loadAllSavedIrSignals(ctx)
        }
        customIrSignals.addAll(initialSignals)
        vaultRevision++
    }

    // Avoid racing the initial vault read with imports or edits.
    if (vaultRevision == 0) {
        androidx.compose.material3.CircularProgressIndicator()
        return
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
        globalBanner = "Target host received: $h"
        tab = DolphyTab.NET
    }

    LaunchedEffect(pendingNfcText) {
        val text = pendingNfcText ?: return@LaunchedEffect
        onConsumeNfcText()
        pendingNfcHceText = text
        globalBanner = "Shared text is ready under NFC tag emulation. Nothing is broadcast until you turn it on."
        tab = DolphyTab.NFC
    }

    tabRequest.Handle { name -> DolphyTab.entries.firstOrNull { it.name == name }?.let { tab = it } }

    // Back returns to Home before it leaves the app.
    BackHandler(enabled = tab != DolphyTab.HOME) { tab = DolphyTab.HOME }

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
            val saved = withContext(Dispatchers.IO) {
                runCatching { FlipperVault.save(ctx, VaultCategory.IR, name, raw, replaceExisting = false) }
            }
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
            containerColor = Color(0xFF121A24),
            title = { Text("Review Plugin: ${p.name}", fontWeight = FontWeight.Bold) },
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
                    subtitle = if (tab == DolphyTab.HOME) "Hardware overview" else tab.label,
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
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        IconButton(onClick = { globalBanner = "" }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, "Dismiss", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        bottomBar = {
            val navColors = NavigationBarItemDefaults.colors(
                selectedIconColor = KaeruTokens.Emerald,
                selectedTextColor = KaeruTokens.Emerald,
                indicatorColor = Color(0xFF143524),
                unselectedIconColor = KaeruTokens.SlateMuted,
                unselectedTextColor = KaeruTokens.SlateMuted,
            )
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(KaeruTokens.BorderSubtle),
                )
                NavigationBar(
                    containerColor = Color(0xFF0E141C),
                    tonalElevation = 0.dp,
                ) {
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
                            icon = { Icon(icons[item]!!, contentDescription = null) },
                            label = {
                                Text(
                                    item.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (tab == item) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = navColors,
                        )
                    }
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
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var subMode by remember { mutableStateOf("SCAN") } // SCAN | BEACON | CHAT
    var scanning by remember { mutableStateOf(false) }
    var scanCb by remember { mutableStateOf<ScanCallback?>(null) }
    var advCb by remember { mutableStateOf<AdvertiseCallback?>(null) }
    var beaconActive by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready. Grant Bluetooth permissions to scan or advertise.") }

    val devices = remember { mutableStateListOf<BleDeviceInfo>() }
    var deviceQuery by remember { mutableStateOf("") }
    var selectedGattAddr by remember { mutableStateOf<String?>(null) }
    var activeGatt by remember { mutableStateOf<BluetoothGatt?>(null) }
    var gattConnected by remember { mutableStateOf(false) }
    var gattServices by remember { mutableStateOf<List<GattServiceEntry>>(emptyList()) }
    val gattEvents = remember { mutableStateListOf<GattSessionEvent>() }
    var notifyingUuids by remember { mutableStateOf<Set<String>>(emptySet()) }
    var writeTarget by remember { mutableStateOf<Pair<GattServiceEntry, GattCharEntry>?>(null) }

    var beaconPreset by remember { mutableStateOf(BleBeaconPreset.CUSTOM_MFG) }
    var txPower by remember { mutableStateOf(BleTxPower.MEDIUM) }
    var advMode by remember { mutableStateOf(BleAdvMode.BALANCED) }
    var mfgIdHex by remember { mutableStateOf("FFFF") }
    var payloadHex by remember { mutableStateOf("4B 41 45 52 55 01") }
    var ibeaconUuid by remember { mutableStateOf("E2C56DB5-DFFB-48D2-B060-D0F5A71096E0") }
    var ibeaconMajor by remember { mutableStateOf("1") }
    var ibeaconMinor by remember { mutableStateOf("1") }
    var beaconTxDbm by remember { mutableStateOf("-59") }
    var eddyUrl by remember { mutableStateOf("https://kaeruos.org") }
    var eddyNamespace by remember { mutableStateOf("00112233445566778899") }
    var eddyInstance by remember { mutableStateOf("AABBCCDDEEFF") }
    var altBeaconId by remember { mutableStateOf("2F234454CF6D4A0FADF2F4911BA9FFA600010002") }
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
            BleEngine.disconnectGatt(activeGatt)
            activeGatt = null
        }
    }

    writeTarget?.let { (svc, ch) ->
        GattWriteCharacteristicDialog(
            service = svc,
            characteristic = ch,
            onDismiss = { writeTarget = null },
            onWrite = { bytes, noResp ->
                val ok = BleEngine.writeCharacteristic(activeGatt, svc.uuid, ch.uuid, bytes, noResp)
                if (ok) {
                    gattEvents.add(
                        0,
                        GattSessionEvent(
                            id = nextBleChatMsgId.incrementAndGet(),
                            direction = "WRITE",
                            uuid = ch.uuid,
                            label = ch.name,
                            hex = BleEngine.toHex(bytes),
                            ascii = BleEngine.toAscii(bytes),
                        ),
                    )
                    if (gattEvents.size > 40) gattEvents.removeAt(gattEvents.lastIndex)
                    status = "Sent ${bytes.size} byte(s) to ${ch.name}."
                } else {
                    status = "Write failed on ${ch.name} (check connection)."
                }
                writeTarget = null
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = subMode == "SCAN", onClick = { subMode = "SCAN" }, label = { Text("GATT Explorer") })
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
                        SectionHeader("BLE & Interactive GATT Explorer", count = devices.size, accent = KaeruTokens.Cyan) {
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
                            OutlinedButton(onClick = {
                                BleEngine.disconnectGatt(activeGatt)
                                activeGatt = null
                                gattConnected = false
                                devices.clear()
                                gattServices = emptyList()
                                gattEvents.clear()
                                notifyingUuids = emptySet()
                                selectedGattAddr = null
                                deviceQuery = ""
                            }) {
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
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("GATT Session · $selectedGattAddr", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Emerald)
                                    Text("${gattServices.size} service(s) · ${gattEvents.size} event(s)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusPill(if (gattConnected) "LINKED" else "CLOSED", if (gattConnected) KaeruTokens.Emerald else KaeruTokens.Amber)
                                Spacer(Modifier.width(6.dp))
                                OutlinedButton(onClick = {
                                    BleEngine.disconnectGatt(activeGatt)
                                    activeGatt = null
                                    gattConnected = false
                                    selectedGattAddr = null
                                    gattServices = emptyList()
                                    notifyingUuids = emptySet()
                                    status = "Disconnected GATT session."
                                }) { Text("Disconnect", fontSize = 11.sp) }
                            }
                            Spacer(Modifier.height(6.dp))
                            if (gattServices.isEmpty()) {
                                Text("Connecting / discovering GATT services...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                gattServices.forEach { svc ->
                                    Text(
                                        "${svc.name} (${BleEngine.shortUuidLabel(svc.uuid)})",
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = KaeruTokens.Emerald,
                                    )
                                    svc.characteristics.forEach { ch ->
                                        val isNotif = ch.uuid in notifyingUuids
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                                        ) {
                                            Text(
                                                "• ${ch.name} (${BleEngine.shortUuidLabel(ch.uuid)}) [${ch.properties}]",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                if (ch.canRead) {
                                                    AssistChip(
                                                        enabled = gattConnected,
                                                        onClick = {
                                                            val ok = BleEngine.readCharacteristic(activeGatt, svc.uuid, ch.uuid)
                                                            status = if (ok) "Reading ${ch.name}..." else "Read request rejected."
                                                        },
                                                        label = { Text("Read", fontSize = 11.sp) },
                                                    )
                                                }
                                                if (ch.canWrite || ch.canWriteNoResponse) {
                                                    AssistChip(
                                                        enabled = gattConnected,
                                                        onClick = { writeTarget = svc to ch },
                                                        label = { Text("Write", fontSize = 11.sp) },
                                                    )
                                                }
                                                if (ch.canNotify) {
                                                    FilterChip(
                                                        selected = isNotif,
                                                        enabled = gattConnected,
                                                        onClick = {
                                                            val next = !isNotif
                                                            val ok = BleEngine.toggleNotify(activeGatt, svc.uuid, ch.uuid, next)
                                                            if (ok) {
                                                                notifyingUuids = if (next) notifyingUuids + ch.uuid else notifyingUuids - ch.uuid
                                                                status = "${if (next) "Subscribed" else "Unsubscribed"} ${ch.name}."
                                                            } else {
                                                                status = "Notify toggle failed on ${ch.name}."
                                                            }
                                                        },
                                                        label = { Text(if (isNotif) "Notify ON" else "Notify", fontSize = 11.sp) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                            if (gattEvents.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Live GATT Value Log", fontWeight = FontWeight.SemiBold, fontSize = 11.sp, color = KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { gattEvents.clear() }) { Text("Clear Log", fontSize = 11.sp) }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF070B0F))
                                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                        .padding(10.dp),
                                ) {
                                    SelectionContainer {
                                        val logText = gattEvents.take(15).joinToString("\n") { ev ->
                                            "[${ev.direction}] ${ev.label}: ${ev.hex.ifEmpty { "(empty)" }} |${ev.ascii}|"
                                        }
                                        Text(logText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, color = Color(0xFFD1FADF))
                                    }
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
                            subtitle = if (devices.isEmpty()) "Tap Start Scan to discover nearby BLE peripherals and open an interactive GATT session." else "Clear the filter to see all ${devices.size} discovered device(s).",
                        )
                    }
                }
                items(shownDevices, key = { it.address }) { d ->
                    val btAccent = if (d.connectable) KaeruTokens.Cyan else KaeruTokens.SlateMuted
                    KaeruCard(accent = if (d.connectable) KaeruTokens.Cyan else null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(btAccent.copy(alpha = 0.14f))
                                    .border(1.dp, btAccent.copy(alpha = 0.30f), RoundedCornerShape(11.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Bluetooth, null, tint = btAccent, modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(d.address, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                SignalBars(d.rssi)
                                Text("${d.rssi} dBm", fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, color = KaeruTokens.Emerald)
                            }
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
                            val named = d.serviceUuids.joinToString { u ->
                                BleEngine.lookupGattUuidName(u)?.let { "$it (${BleEngine.shortUuidLabel(u)})" } ?: BleEngine.shortUuidLabel(u)
                            }
                            KvRow("Service UUIDs", named)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (d.connectable) {
                                Button(onClick = {
                                    BleEngine.disconnectGatt(activeGatt)
                                    activeGatt = null
                                    selectedGattAddr = d.address
                                    gattServices = emptyList()
                                    gattEvents.clear()
                                    notifyingUuids = emptySet()
                                    gattConnected = false
                                    status = "Connecting interactive GATT on ${d.address}..."
                                    activeGatt = BleEngine.connectInteractiveGatt(
                                        context = ctx,
                                        address = d.address,
                                        onServices = { svcs ->
                                            mainHandler.post { gattServices = svcs }
                                        },
                                        onEvent = { ev ->
                                            mainHandler.post {
                                                gattEvents.add(0, ev)
                                                if (gattEvents.size > 40) gattEvents.removeAt(gattEvents.lastIndex)
                                            }
                                        },
                                        onStateChange = { connected, msg ->
                                            mainHandler.post {
                                                gattConnected = connected
                                                status = msg
                                            }
                                        },
                                    )
                                }) { Text("Connect GATT", fontSize = 11.sp) }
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
                    val previewBytes = remember(
                        beaconPreset, mfgIdHex, payloadHex, ibeaconUuid, ibeaconMajor, ibeaconMinor,
                        beaconTxDbm, eddyUrl, eddyNamespace, eddyInstance, altBeaconId,
                    ) {
                        val txVal = beaconTxDbm.trim().toIntOrNull() ?: -59
                        when (beaconPreset) {
                            BleBeaconPreset.CUSTOM_MFG -> BleEngine.parseHex(payloadHex)
                            BleBeaconPreset.IBEACON -> BleEngine.encodeIBeaconPayload(
                                ibeaconUuid,
                                ibeaconMajor.trim().toIntOrNull() ?: 1,
                                ibeaconMinor.trim().toIntOrNull() ?: 1,
                                txVal,
                            )
                            BleBeaconPreset.EDDYSTONE_URL -> BleEngine.encodeEddystoneUrlPayload(eddyUrl, txVal)
                            BleBeaconPreset.EDDYSTONE_UID -> BleEngine.encodeEddystoneUidPayload(eddyNamespace, eddyInstance, txVal)
                            BleBeaconPreset.ALTBEACON -> BleEngine.encodeAltBeaconPayload(altBeaconId, txVal)
                        }
                    }

                    KaeruCard(accent = if (beaconActive) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                        SectionHeader("Lab Beacon Synthesizer", accent = if (beaconActive) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                            StatusPill(if (beaconActive) "TX LIVE" else "IDLE", if (beaconActive) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Beacon Frame Preset", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                BleBeaconPreset.entries.forEach { preset ->
                                    FilterChip(
                                        selected = beaconPreset == preset,
                                        onClick = { beaconPreset = preset },
                                        label = { Text(preset.label, fontSize = 11.sp) },
                                    )
                                }
                            }
                            when (beaconPreset) {
                                BleBeaconPreset.CUSTOM_MFG -> {
                                    OutlinedTextField(value = mfgIdHex, onValueChange = { mfgIdHex = it }, label = { Text("Manufacturer ID (hex, e.g. FFFF)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = payloadHex, onValueChange = { payloadHex = it }, label = { Text("Payload bytes (hex)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                BleBeaconPreset.IBEACON -> {
                                    OutlinedTextField(value = ibeaconUuid, onValueChange = { ibeaconUuid = it }, label = { Text("Proximity UUID (128-bit)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(value = ibeaconMajor, onValueChange = { ibeaconMajor = it }, label = { Text("Major") }, singleLine = true, modifier = Modifier.weight(1f))
                                        OutlinedTextField(value = ibeaconMinor, onValueChange = { ibeaconMinor = it }, label = { Text("Minor") }, singleLine = true, modifier = Modifier.weight(1f))
                                        OutlinedTextField(value = beaconTxDbm, onValueChange = { beaconTxDbm = it }, label = { Text("TX dBm") }, singleLine = true, modifier = Modifier.weight(1f))
                                    }
                                }
                                BleBeaconPreset.EDDYSTONE_URL -> {
                                    OutlinedTextField(value = eddyUrl, onValueChange = { eddyUrl = it }, label = { Text("URL (http(s)://..., max 17 enc bytes)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = beaconTxDbm, onValueChange = { beaconTxDbm = it }, label = { Text("Calibrated TX @ 0m (dBm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                BleBeaconPreset.EDDYSTONE_UID -> {
                                    OutlinedTextField(value = eddyNamespace, onValueChange = { eddyNamespace = it }, label = { Text("Namespace (10 bytes / 20 hex chars)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = eddyInstance, onValueChange = { eddyInstance = it }, label = { Text("Instance (6 bytes / 12 hex chars)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = beaconTxDbm, onValueChange = { beaconTxDbm = it }, label = { Text("Calibrated TX @ 0m (dBm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                BleBeaconPreset.ALTBEACON -> {
                                    OutlinedTextField(value = mfgIdHex, onValueChange = { mfgIdHex = it }, label = { Text("Manufacturer ID (hex, e.g. FFFF)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = altBeaconId, onValueChange = { altBeaconId = it }, label = { Text("Beacon ID (20 bytes / 40 hex chars)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = beaconTxDbm, onValueChange = { beaconTxDbm = it }, label = { Text("Reference RSSI (dBm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            Text("TX Power Level", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Amber)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                BleTxPower.entries.forEach { p ->
                                    FilterChip(selected = txPower == p, onClick = { txPower = p }, label = { Text(p.label, fontSize = 11.sp) })
                                }
                            }
                            Text("Advertise Mode", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Emerald)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                BleAdvMode.entries.forEach { m ->
                                    FilterChip(selected = advMode == m, onClick = { advMode = m }, label = { Text(m.label, fontSize = 11.sp) })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Include device name (may exceed 31B ADV limit)", modifier = Modifier.weight(1f), fontSize = 12.sp)
                                Switch(checked = includeName, onCheckedChange = { includeName = it })
                            }
                            if (previewBytes != null) {
                                KvRow("Frame Preview (${previewBytes.size} B)", BleEngine.toHex(previewBytes), valueColor = KaeruTokens.Emerald)
                            } else {
                                Text("Invalid preset parameters — check hex length or URL length.", fontSize = 11.sp, color = KaeruTokens.Crimson)
                            }
                            Button(
                                onClick = {
                                    if (beaconActive) {
                                        BleEngine.stopAdvertise(ctx, advCb)
                                        advCb = null
                                        beaconActive = false
                                        status = "Beacon stopped."
                                    } else {
                                        val bytes = previewBytes
                                        if (bytes == null) {
                                            status = "Invalid beacon frame parameters."
                                        } else {
                                            advCb = when (beaconPreset) {
                                                BleBeaconPreset.CUSTOM_MFG, BleBeaconPreset.ALTBEACON -> {
                                                    val mfg = mfgIdHex.trim().toIntOrNull(16) ?: 0xFFFF
                                                    BleEngine.startCustomBeacon(ctx, mfg, bytes, includeName, txPower.androidLevel, advMode.androidMode) { ok, msg ->
                                                        mainHandler.post { beaconActive = ok; status = msg }
                                                    }
                                                }
                                                BleBeaconPreset.IBEACON -> {
                                                    BleEngine.startCustomBeacon(ctx, 0x004C, bytes, includeName, txPower.androidLevel, advMode.androidMode) { ok, msg ->
                                                        mainHandler.post { beaconActive = ok; status = msg }
                                                    }
                                                }
                                                BleBeaconPreset.EDDYSTONE_URL, BleBeaconPreset.EDDYSTONE_UID -> {
                                                    BleEngine.startServiceDataBeacon(
                                                        ctx,
                                                        BleEngine.EDDYSTONE_SERVICE_UUID,
                                                        bytes,
                                                        includeName,
                                                        txPower.androidLevel,
                                                        advMode.androidMode,
                                                        beaconPreset.label,
                                                    ) { ok, msg ->
                                                        mainHandler.post { beaconActive = ok; status = msg }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (beaconActive) "Stop Beacon" else "Start ${beaconPreset.label} Beacon") }
                        }
                    }
                }
            }

            "CHAT" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("Offline Nearby BLE Chat", accent = KaeruTokens.Cyan) {
                            StatusPill(if (scanning) "LISTENING" else "LOCAL RF", if (scanning) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(8.dp))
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
                                            mainHandler.post {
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
                                                        mainHandler.post {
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
                    KaeruCard(accent = if (m.outgoing) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            StatusPill(if (m.outgoing) "YOU · ${m.sender}" else "PEER · ${m.sender}", if (m.outgoing) KaeruTokens.Emerald else KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(m.text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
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
    var subMode by remember { mutableStateOf("REMOTE") } // REMOTE | BUILDER | LIBRARY
    var filter by remember { mutableStateOf("All") }
    var selectedProfile by remember { mutableStateOf("Samsung TV") }
    var sweepAction by remember { mutableStateOf("Power") } // Power | Mute
    var excludedBrands by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sweepJob by remember { mutableStateOf<Job?>(null) }
    var sweepProgress by remember { mutableStateOf("") }
    var analyzedKey by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(if (hasIr) "Built-in IR blaster ready." else "No built-in IR blaster; Flipper IR bridge or .ir analyzer mode.") }

    DisposableEffect(Unit) {
        onDispose { sweepJob?.cancel() }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
                }.getOrNull()
            }
            if (raw != null) {
                val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".ir") ?: "Imported"
                val parsed = withContext(Dispatchers.IO) {
                    FlipperVault.save(ctx, VaultCategory.IR, name, raw)
                    IrEngine.parseFlipperIr(raw, name)
                }
                onVaultChanged()
                customSignals.addAll(parsed)
                if (parsed.isNotEmpty()) selectedProfile = parsed.first().brand
                status = "Imported & saved ${parsed.size} IR signal(s) from $name."
            } else {
                status = "Failed to read .ir file."
            }
        }
    }

    val allSignals = builtIn + customSignals
    val categories = listOf("All") + allSignals.map { it.category }.distinct()
    val shown = if (filter == "All") allSignals else allSignals.filter { it.category == filter }
    val sweepCandidates = remember(allSignals, sweepAction) {
        val kw = sweepAction.lowercase()
        allSignals
            .filter { it.name.lowercase().contains(kw) || (kw == "mute" && it.name.lowercase().contains("blank")) }
            .distinctBy { it.brand }
    }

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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Text("Import Flipper .ir")
                    }
                    FilterChip(selected = subMode == "REMOTE", onClick = { subMode = "REMOTE" }, label = { Text("Remote & Sweep") })
                    FilterChip(selected = subMode == "BUILDER", onClick = { subMode = "BUILDER" }, label = { Text("Frame Builder") })
                    FilterChip(selected = subMode == "LIBRARY", onClick = { subMode = "LIBRARY" }, label = { Text("Signal Analyzer") })
                }
            }
        }

        when (subMode) {
            "REMOTE" -> {
                item {
                    IrRemoteKeypad(
                        signals = allSignals,
                        selectedProfile = selectedProfile,
                        onSelectProfile = { selectedProfile = it },
                        onSend = { sig ->
                            scope.launch { status = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }.second }
                        },
                    )
                }
                item {
                    val activeTargets = sweepCandidates.filter { it.brand !in excludedBrands }
                    val sweeping = sweepJob?.isActive == true
                    KaeruCard(accent = KaeruTokens.Crimson) {
                        SectionHeader("Power Sweep / Universal Mute-Off", count = activeTargets.size, accent = KaeruTokens.Crimson) {
                            StatusPill(if (sweeping) "SWEEPING" else "READY", if (sweeping) KaeruTokens.Crimson else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Sequentially transmits $sweepAction across selected brand profiles (built-in IR or Flipper bridge).",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("Power", "Mute").forEach { act ->
                                FilterChip(
                                    selected = sweepAction == act,
                                    enabled = !sweeping,
                                    onClick = { sweepAction = act },
                                    label = { Text(act, fontSize = 11.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            sweepCandidates.forEach { sig ->
                                val enabledBrand = sig.brand !in excludedBrands
                                FilterChip(
                                    selected = enabledBrand,
                                    enabled = !sweeping,
                                    onClick = {
                                        excludedBrands = if (enabledBrand) excludedBrands + sig.brand else excludedBrands - sig.brand
                                    },
                                    label = { Text(sig.brand, fontSize = 11.sp) },
                                )
                            }
                        }
                        if (sweepProgress.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(sweepProgress, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !sweeping && activeTargets.isNotEmpty(),
                                onClick = {
                                    val targets = activeTargets.toList()
                                    sweepJob = scope.launch {
                                        try {
                                            var sent = 0
                                            for ((idx, sig) in targets.withIndex()) {
                                                sweepProgress = "Sweeping ${idx + 1}/${targets.size}: ${sig.brand} ${sig.name} (${sig.protocol})..."
                                                val (ok, msg) = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }
                                                status = msg
                                                if (!ok) {
                                                    sweepProgress = "Sweep stopped: $msg"
                                                    return@launch
                                                }
                                                sent++
                                                delay(350)
                                            }
                                            sweepProgress = "Sweep finished ($sent/${targets.size} brands)."
                                        } finally {
                                            sweepJob = null
                                        }
                                    }
                                },
                            ) { Text("Start $sweepAction Sweep (${activeTargets.size})") }
                            if (sweeping) {
                                OutlinedButton(onClick = {
                                    sweepJob?.cancel()
                                    sweepJob = null
                                    sweepProgress = "Sweep cancelled by user."
                                    status = "IR sweep stopped."
                                }) { Text("Stop / Cancel") }
                            }
                        }
                    }
                }
            }

            "BUILDER" -> {
                item {
                    IrFrameBuilderPanel(
                        onTransmit = { sig ->
                            scope.launch { status = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }.second }
                        },
                        onSaveToVault = { sig, spec, addr, cmd ->
                            scope.launch {
                                val irBody = IrEngine.exportToFlipperIr(sig, spec, addr, cmd)
                                val fileName = "${sig.brand}_${sig.name}_${spec.id}"
                                val saved = withContext(Dispatchers.IO) {
                                    FlipperVault.save(ctx, VaultCategory.IR, fileName, irBody)
                                }
                                customSignals.add(sig)
                                selectedProfile = sig.brand
                                onVaultChanged()
                                status = "Saved ${saved.name} (${sig.protocol}) to IR Vault."
                            }
                        },
                    )
                }
            }

            "LIBRARY" -> {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        categories.forEach { c ->
                            FilterChip(selected = filter == c, onClick = { filter = c }, label = { Text(c) })
                        }
                    }
                }
                items(shown) { sig ->
                    val sigKey = "${sig.brand}|${sig.name}|${sig.protocol}|${sig.patternUs.size}"
                    val expanded = analyzedKey == sigKey
                    val analysis = remember(sigKey) { IrEngine.analyzeTimings(sig) }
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
                                    StatusPill(String.format(Locale.US, "%.1f ms", analysis.totalDurationMs), KaeruTokens.Emerald)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { analyzedKey = if (expanded) null else sigKey }) {
                                    Text(if (expanded) "Hide" else "Analyze", fontSize = 11.sp)
                                }
                                Button(onClick = {
                                    scope.launch { status = withContext(Dispatchers.IO) { IrEngine.transmit(ctx, sig) }.second }
                                }) {
                                    Text("Send", fontSize = 11.sp)
                                }
                            }
                        }
                        if (expanded) {
                            Spacer(Modifier.height(8.dp))
                            KvRow("Carrier Frequency", "${analysis.frequencyHz} Hz")
                            KvRow("Pulses", "${analysis.edgeCount} total (${analysis.markCount} marks / ${analysis.spaceCount} spaces)")
                            KvRow("Pulse Range", "${analysis.minPulseUs} us .. ${analysis.maxPulseUs} us")
                            KvRow("Active Mark Ratio", "${analysis.markRatioPct}% · Total ${String.format(Locale.US, "%.2f ms", analysis.totalDurationMs)}")
                            KvRow("Inferred Protocol", analysis.protocolHint, valueColor = KaeruTokens.Amber)
                        }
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
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("READ") } // READ | RAW | APDU | WRITE | HCE
    var keyPreset by remember { mutableStateOf(MifareKeyPreset.ALL_COMMON) }
    var latestRawDump by remember { mutableStateOf<NfcRawMemoryDump?>(null) }

    var selectedApduPreset by remember { mutableStateOf(NfcEngine.APDU_PRESETS.first()) }
    var apduHexInput by remember { mutableStateOf(NfcEngine.APDU_PRESETS.first().apduHex) }
    val apduHistory = remember { mutableStateListOf<ApduResponse>() }

    var writeKind by remember { mutableStateOf("URI") } // URI | TEXT | MIME | WIFI | VCARD
    var writeValue by remember { mutableStateOf("https://kaeruos.local") }
    var writeWifiSsid by remember { mutableStateOf("KaeruLab") }
    var writeWifiAuth by remember { mutableStateOf(WifiAuthType.WPA2) }
    var writeWifiPass by remember { mutableStateOf("") }
    var writeVcardName by remember { mutableStateOf("Kaeru Operator") }
    var writeVcardPhone by remember { mutableStateOf("+1-555-0100") }
    var writeVcardEmail by remember { mutableStateOf("op@kaeruos.local") }
    var writeVcardOrg by remember { mutableStateOf("KaeruOS") }
    var eraseArmed by remember { mutableStateOf(false) }

    var hceActive by remember { mutableStateOf(KaeruHceService.isEnabled()) }
    var hceKind by remember { mutableStateOf("URI") } // URI | TEXT | WIFI | VCARD
    var hceValue by remember { mutableStateOf("https://kaeruos.local") }
    var hceWifiSsid by remember { mutableStateOf("KaeruLab") }
    var hceWifiAuth by remember { mutableStateOf(WifiAuthType.WPA2) }
    var hceWifiPass by remember { mutableStateOf("") }
    var hceVcardName by remember { mutableStateOf("Kaeru Operator") }
    var hceVcardPhone by remember { mutableStateOf("+1-555-0100") }
    var hceVcardEmail by remember { mutableStateOf("op@kaeruos.local") }
    var hceVcardOrg by remember { mutableStateOf("KaeruOS") }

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
            mode == "RAW" -> {
                status = "Dumping raw memory (${keyPreset.label})..."
                val dump = withContext(Dispatchers.IO) { NfcEngine.dumpRawMemory(tag, keyPreset) }
                latestRawDump = dump
                status = dump.summary
                if (dump.pages.isNotEmpty() || dump.sectors.isNotEmpty()) {
                    KaeruSuite.sendGlyphCue(ctx, "frog")
                }
            }
            mode == "APDU" -> {
                status = "Transceiving ISO-DEP APDU..."
                val resp = withContext(Dispatchers.IO) { NfcEngine.transceiveIsoDep(tag, apduHexInput) }
                apduHistory.add(0, resp)
                if (apduHistory.size > 20) apduHistory.removeAt(apduHistory.lastIndex)
                status = if (resp.error.isNotEmpty()) resp.error else "APDU SW=${resp.swHex}: ${resp.swMeaning}"
            }
            mode == "WRITE" && eraseArmed -> {
                status = withContext(Dispatchers.IO) { NfcEngine.eraseTag(tag) }.second
                eraseArmed = false
            }
            mode == "WRITE" -> {
                val msg = when (writeKind) {
                    "WIFI" -> NfcEngine.buildWifiNdefMessage(writeWifiSsid, writeWifiAuth, writeWifiPass)
                    "VCARD" -> NfcEngine.buildVcardNdefMessage(writeVcardName, writeVcardPhone, writeVcardEmail, writeVcardOrg)
                    else -> NfcEngine.buildNdefMessage(writeKind, writeValue)
                }
                status = withContext(Dispatchers.IO) { NfcEngine.writeTag(tag, msg) }.second
            }
            else -> {
                val rep = withContext(Dispatchers.IO) { NfcEngine.inspectTag(tag) }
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = mode == "READ", onClick = { mode = "READ" }, label = { Text("Read") })
                FilterChip(selected = mode == "RAW", onClick = { mode = "RAW" }, label = { Text("Raw Mem") })
                FilterChip(selected = mode == "APDU", onClick = { mode = "APDU" }, label = { Text("APDU Console") })
                FilterChip(selected = mode == "WRITE", onClick = { mode = "WRITE" }, label = { Text("Write / Erase") })
                FilterChip(selected = mode == "HCE", onClick = { mode = "HCE" }, label = { Text("HCE") })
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
                            subtitle = "Hold any NFC-A/B/F/V, NDEF, ISO-DEP, or MIFARE tag against the back of the phone to inspect UID, ATQA, SAK, and records.",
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
                                scope.launch {
                                    val file = withContext(Dispatchers.IO) {
                                        FlipperVault.save(
                                            ctx,
                                            VaultCategory.NFC,
                                            "nfc_${r.uidHex.replace(":", "")}",
                                            FlipperVault.exportNfcReportToFlipper(r),
                                        )
                                    }
                                    onVaultChanged()
                                    status = "Saved ${file.name} to Flipper NFC Vault."
                                }
                            }) { Text("Save .nfc to Vault", fontSize = 11.sp) }
                        }
                    }
                }
            }

            "RAW" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader("Raw Memory & MIFARE Key Probe", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap an Ultralight/NTAG tag to dump pages 0..63 (CC, lock bytes, hex+ASCII), or a MIFARE Classic tag to probe sector keys using the selected dictionary.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("MIFARE Classic Key Dictionary", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MifareKeyPreset.entries.forEach { kp ->
                                FilterChip(
                                    selected = keyPreset == kp,
                                    onClick = { keyPreset = kp },
                                    label = { Text(kp.label, fontSize = 11.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("${keyPreset.description} (${keyPreset.keysHex.size} key(s))", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                latestRawDump?.let { dump ->
                    item { NfcRawDumpCard(dump) }
                } ?: item {
                    EmptyStateCard(
                        icon = Icons.Filled.Nfc,
                        title = "Tap a Tag for Raw Memory Dump",
                        subtitle = "Hold a MIFARE Ultralight / NTAG21x or MIFARE Classic tag to the back of the phone while on this tab.",
                    )
                }
            }

            "APDU" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("ISO-DEP (ISO 14443-4) APDU Console", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Select a standard read-only discovery AID or enter a custom hex APDU, then hold an ISO-DEP smartcard/FIDO/Type-4 tag to transceive.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            NfcEngine.APDU_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = selectedApduPreset.id == preset.id,
                                    onClick = {
                                        selectedApduPreset = preset
                                        if (preset.id != "CUSTOM") apduHexInput = preset.apduHex
                                    },
                                    label = { Text(preset.label, fontSize = 11.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(selectedApduPreset.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = apduHexInput,
                            onValueChange = { apduHexInput = it },
                            label = { Text("Command APDU (Hex)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (apduHistory.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = { apduHistory.clear() }) { Text("Clear APDU Log", fontSize = 11.sp) }
                        }
                    }
                }
                if (apduHistory.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Filled.Nfc,
                            title = "Awaiting ISO-DEP Card Tap",
                            subtitle = "Hold a Type-4 NDEF tag, FIDO2 key, PIV, OpenPGP, or EMV card to send the selected APDU.",
                        )
                    }
                }
                items(apduHistory) { resp ->
                    KaeruCard(accent = if (resp.ok) KaeruTokens.Emerald else KaeruTokens.Amber) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("SW ${resp.swHex}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            StatusPill(if (resp.ok) "OK" else "STATUS", if (resp.ok) KaeruTokens.Emerald else KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(4.dp))
                        KvRow("Meaning", resp.swMeaning, valueColor = if (resp.ok) KaeruTokens.Emerald else KaeruTokens.Amber)
                        KvRow("TX APDU", resp.commandHex, onCopy = { copyText(ctx, "APDU TX", resp.commandHex) })
                        if (resp.dataHex.isNotBlank()) {
                            KvRow("RX Data (Hex)", resp.dataHex, valueColor = KaeruTokens.Cyan, onCopy = { copyText(ctx, "APDU RX", resp.dataHex) })
                            KvRow("RX Data (ASCII)", resp.dataAscii)
                        }
                        if (resp.error.isNotBlank()) {
                            Text(resp.error, fontSize = 11.sp, color = KaeruTokens.Crimson)
                        }
                    }
                }
            }

            "WRITE" -> {
                item {
                    KaeruCard(accent = if (eraseArmed) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                        SectionHeader("Write or Erase NDEF Tag", accent = if (eraseArmed) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                            StatusPill(if (eraseArmed) "ERASE ARMED" else writeKind, if (eraseArmed) KaeruTokens.Crimson else KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("URI", "TEXT", "MIME", "WIFI", "VCARD").forEach { k ->
                                    FilterChip(selected = writeKind == k, onClick = { writeKind = k }, label = { Text(k, fontSize = 11.sp) })
                                }
                            }
                            NfcStructuredNdefFields(
                                kind = writeKind,
                                plainValue = writeValue,
                                onPlainValueChange = { writeValue = it },
                                wifiSsid = writeWifiSsid,
                                onWifiSsidChange = { writeWifiSsid = it },
                                wifiAuth = writeWifiAuth,
                                onWifiAuthChange = { writeWifiAuth = it },
                                wifiPass = writeWifiPass,
                                onWifiPassChange = { writeWifiPass = it },
                                vcardName = writeVcardName,
                                onVcardNameChange = { writeVcardName = it },
                                vcardPhone = writeVcardPhone,
                                onVcardPhoneChange = { writeVcardPhone = it },
                                vcardEmail = writeVcardEmail,
                                onVcardEmailChange = { writeVcardEmail = it },
                                vcardOrg = writeVcardOrg,
                                onVcardOrgChange = { writeVcardOrg = it },
                                plainLabel = "Payload to write on next tap",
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
                    KaeruCard(accent = if (hceActive) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background((if (hceActive) KaeruTokens.Emerald else KaeruTokens.Cyan).copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Contactless, null, tint = if (hceActive) KaeruTokens.Emerald else KaeruTokens.Cyan, modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Host Card Emulation", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Type 4 NDEF Tag · AID D2760000850101", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                            }
                            StatusPill(if (hceActive) "ACTIVE" else "IDLE", if (hceActive) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Emulates an NFC Forum Type 4 NDEF tag (AID D2760000850101) so other devices can tap to read your URL, text, Wi-Fi config, or vCard.", fontSize = 12.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("URI", "TEXT", "WIFI", "VCARD").forEach { k ->
                                    FilterChip(selected = hceKind == k, onClick = { hceKind = k }, label = { Text(k, fontSize = 11.sp) })
                                }
                            }
                            NfcStructuredNdefFields(
                                kind = hceKind,
                                plainValue = hceValue,
                                onPlainValueChange = { hceValue = it },
                                wifiSsid = hceWifiSsid,
                                onWifiSsidChange = { hceWifiSsid = it },
                                wifiAuth = hceWifiAuth,
                                onWifiAuthChange = { hceWifiAuth = it },
                                wifiPass = hceWifiPass,
                                onWifiPassChange = { hceWifiPass = it },
                                vcardName = hceVcardName,
                                onVcardNameChange = { hceVcardName = it },
                                vcardPhone = hceVcardPhone,
                                onVcardPhoneChange = { hceVcardPhone = it },
                                vcardEmail = hceVcardEmail,
                                onVcardEmailChange = { hceVcardEmail = it },
                                vcardOrg = hceVcardOrg,
                                onVcardOrgChange = { hceVcardOrg = it },
                                plainLabel = "Emulated NDEF payload",
                            )
                            Button(
                                onClick = {
                                    val next = !hceActive
                                    val msg = when (hceKind) {
                                        "WIFI" -> NfcEngine.buildWifiNdefMessage(hceWifiSsid, hceWifiAuth, hceWifiPass)
                                        "VCARD" -> NfcEngine.buildVcardNdefMessage(hceVcardName, hceVcardPhone, hceVcardEmail, hceVcardOrg)
                                        else -> NfcEngine.buildNdefMessage(hceKind, hceValue)
                                    }
                                    KaeruHceService.setEmulation(next, msg)
                                    (ctx as? ComponentActivity)?.let { act ->
                                        val adapter = NfcAdapter.getDefaultAdapter(act)
                                        if (next) {
                                            runCatching { adapter?.disableReaderMode(act) }
                                        }
                                    }
                                    hceActive = next
                                    status = if (next) "HCE active: emulating $hceKind record." else "HCE stopped."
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
    var keyLayout by remember { mutableStateOf(HidKeyboardLayout.US_QWERTY) }
    var speedProfile by remember { mutableStateOf(HidSpeedProfile.NORMAL) }
    var status by remember { mutableStateOf("Ready. Register BT HID or enable USB gadget (`kaeru-mode usb-gadget hid`).") }
    var liveText by remember { mutableStateOf("") }
    var scriptName by remember { mutableStateOf("custom_badusb") }
    var scriptText by remember { mutableStateOf(HidEngine.SAMPLE_MACROS.first().second) }
    var running by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { Thread { HidEngine.closeUsbGadget() }.start() } }

    var savedScripts by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    LaunchedEffect(vaultRevision) {
        savedScripts = withContext(Dispatchers.IO) { FlipperVault.list(ctx, VaultCategory.BADUSB) }
    }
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
            KaeruCard(accent = if (useUsb) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                SectionHeader("Transport, Layout & Cadence", accent = if (useUsb) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                    StatusPill(if (useUsb) "USB HID" else "BT HID", if (useUsb) KaeruTokens.Crimson else KaeruTokens.Cyan)
                }
                Spacer(Modifier.height(8.dp))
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
                    Text("Keyboard Layout Map", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HidKeyboardLayout.entries.forEach { layout ->
                            FilterChip(
                                selected = keyLayout == layout,
                                onClick = { keyLayout = layout },
                                label = { Text(layout.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    Text("Typing Cadence / Speed Profile", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Amber)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HidSpeedProfile.entries.forEach { sp ->
                            FilterChip(
                                selected = speedProfile == sp,
                                onClick = { speedProfile = sp },
                                label = { Text(sp.label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        }
        item {
            KaeruCard(accent = KaeruTokens.Emerald) {
                SectionHeader("Live Keyboard, Media & Mouse", accent = KaeruTokens.Emerald) {
                    StatusPill(keyLayout.label, KaeruTokens.Cyan)
                }
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = liveText,
                        onValueChange = { liveText = it },
                        label = { Text("Text to type on paired host (${keyLayout.label})") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(onClick = {
                            val t = liveText
                            liveText = ""
                            scope.launch { HidEngine.typeText(t, useUsb, keyLayout, speedProfile) }
                        }) { Text("Type") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x28, useUsb, speedProfile.holdMs, speedProfile.interKeyMs) } }) { Text("Enter") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x29, useUsb, speedProfile.holdMs, speedProfile.interKeyMs) } }) { Text("Esc") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x2B, useUsb, speedProfile.holdMs, speedProfile.interKeyMs) } }) { Text("Tab") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0x08, 0x00, useUsb, speedProfile.holdMs, speedProfile.interKeyMs) } }) { Text("Super") }
                        OutlinedButton(onClick = { scope.launch { HidEngine.tapKey(0, 0x46, useUsb, speedProfile.holdMs, speedProfile.interKeyMs) } }) { Text("PrtSc") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HidMediaKey.entries.forEach { mk ->
                            AssistChip(
                                onClick = { scope.launch { HidEngine.tapMediaKey(mk, useUsb) } },
                                label = { Text(mk.label, fontSize = 11.sp) },
                            )
                        }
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
            KaeruCard(accent = if (running) KaeruTokens.Crimson else KaeruTokens.Violet) {
                SectionHeader("BadUSB / DuckyScript Runner", count = savedScripts.size, accent = if (running) KaeruTokens.Crimson else KaeruTokens.Violet) {
                    StatusPill(if (running) "RUNNING" else "READY", if (running) KaeruTokens.Crimson else KaeruTokens.Emerald)
                }
                Spacer(Modifier.height(8.dp))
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
                                    scope.launch {
                                        scriptText = withContext(Dispatchers.IO) { FlipperVault.read(ctx, VaultCategory.BADUSB, item.name) }
                                        status = "Loaded ${item.name} from BadUSB Vault."
                                    }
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
                        label = { Text("Macro script (REM, DELAY, PAUSE, HOLD/RELEASE, MEDIA_*, STRINGLN)") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !running,
                            onClick = {
                                running = true
                                scope.launch {
                                    try {
                                        HidEngine.runMacroScript(scriptText, useUsb, keyLayout, speedProfile) { status = it }
                                        KaeruSuite.sendGlyphCue(ctx, "frog")
                                    } finally {
                                        running = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (running) "Running..." else "Run Macro (${keyLayout.label})") }
                        OutlinedButton(onClick = {
                            val name = scriptName
                            val body = scriptText
                            scope.launch {
                                val file = withContext(Dispatchers.IO) {
                                    FlipperVault.save(ctx, VaultCategory.BADUSB, name, body)
                                }
                                onVaultChanged()
                                status = "Saved ${file.name} to BadUSB Vault."
                            }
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

    var portProfile by remember { mutableStateOf(LanPortProfile.QUICK_7) }
    var ssdpTarget by remember { mutableStateOf(SsdpTarget.MEDIA_RENDERER) }
    val hosts = remember { mutableStateListOf<LanHost>() }
    val printers = remember { mutableStateListOf<IppPrinter>() }
    val renderers = remember { mutableStateListOf<DlnaRenderer>() }
    var nsdListener by remember { mutableStateOf<NsdManager.DiscoveryListener?>(null) }
    var manualPrinterHost by remember { mutableStateOf("") }
    var printText by remember { mutableStateOf("KaeruDolphy IPP Test Page\nRyū KaeruOS") }

    var qrMode by remember { mutableStateOf(QrPayloadMode.PLAIN) }
    var qrEcLevel by remember { mutableStateOf(QrEcLevel.M) }
    var qrInput by remember { mutableStateOf("https://kaeruos.local") }
    var qrWifiSsid by remember { mutableStateOf("KaeruLab") }
    var qrWifiAuth by remember { mutableStateOf(WifiAuthType.WPA2) }
    var qrWifiPass by remember { mutableStateOf("") }
    var qrWifiHidden by remember { mutableStateOf(false) }
    var qrVcardName by remember { mutableStateOf("Kaeru Operator") }
    var qrVcardPhone by remember { mutableStateOf("+1-555-0100") }
    var qrVcardEmail by remember { mutableStateOf("op@kaeruos.local") }
    var qrVcardOrg by remember { mutableStateOf("KaeruOS") }
    var qrGeoLat by remember { mutableStateOf("35.6762") }
    var qrGeoLon by remember { mutableStateOf("139.6503") }
    var qrGeoLabel by remember { mutableStateOf("Tokyo") }
    var qrTotpIssuer by remember { mutableStateOf("KaeruOS") }
    var qrTotpAccount by remember { mutableStateOf("operator@local") }
    var qrTotpSecret by remember { mutableStateOf("JBSWY3DPEHPK3PXP") }

    var pageTitle by remember { mutableStateOf("KaeruDolphy Local Page") }
    var pageBody by remember { mutableStateOf("Served directly over local LAN from Ryū KaeruOS.") }
    var serverUp by remember { mutableStateOf(NetToolsEngine.isHttpServerRunning()) }
    var serverStarting by remember { mutableStateOf(false) }

    LaunchedEffect(incomingHost) {
        val h = incomingHost?.trim().orEmpty()
        if (h.isNotEmpty()) {
            manualPrinterHost = h
            qrMode = QrPayloadMode.PLAIN
            qrInput = when {
                h.startsWith("http://") || h.startsWith("https://") -> h
                SuiteRoutes.classify(h) == SuiteKind.IPV6 -> "http://[$h]"
                else -> "http://$h"
            }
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
                FilterChip(selected = sub == "PRINT", onClick = { sub = "PRINT" }, label = { Text("IPP & SSDP") })
                FilterChip(selected = sub == "QR", onClick = { sub = "QR" }, label = { Text("QR Studio & Web") })
            }
            Spacer(Modifier.height(4.dp))
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        }
        if (!LanAccess.granted(ctx)) item {
            LanAccessCard("Without it, LAN scans, printers, media devices and the local web page cannot connect.")
        }

        when (sub) {
            "LAN" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Amber) {
                        SectionHeader("LAN Host & RTSP Camera Discovery", count = hosts.size, accent = KaeruTokens.Amber) {
                            StatusPill(portProfile.label, KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Port Scan Profile", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LanPortProfile.entries.forEach { prof ->
                                    FilterChip(
                                        selected = portProfile == prof,
                                        onClick = { portProfile = prof },
                                        label = { Text(prof.label, fontSize = 11.sp) },
                                    )
                                }
                            }
                            Text(
                                "Ports: ${portProfile.ports.joinToString()}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = {
                                hosts.clear()
                                val selectedPorts = portProfile.ports
                                scope.launch {
                                    val found = NetToolsEngine.scanLan(ports = selectedPorts) { status = it }
                                    hosts.addAll(found)
                                }
                            }) { Text("Scan /24 (${portProfile.label})") }
                        }
                    }
                }
                items(hosts, key = { it.ip }) { h ->
                    KaeruCard(accent = if (h.rtspBanner.isNotBlank()) KaeruTokens.Amber else KaeruTokens.Cyan) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Lan, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.ip, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("MAC ${h.mac.ifBlank { "unknown" }}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                            }
                            StatusPill("${h.openPorts.size} PORTS", KaeruTokens.Emerald)
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            h.openPorts.forEach { port -> StatusPill("$port", KaeruTokens.Cyan) }
                        }
                        if (h.rtspBanner.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            KvRow("Camera / RTSP", h.rtspBanner, valueColor = KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(6.dp))
                        SuiteSendChip(text = { h.ip }, subject = "LAN host")
                    }
                }
            }

            "PRINT" -> {
                item {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("IPP Printers & SSDP Discovery", accent = KaeruTokens.Cyan) {
                            StatusPill("${printers.size} IPP · ${renderers.size} SSDP", KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SSDP Discovery Target (ST)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SsdpTarget.entries.forEach { st ->
                                    FilterChip(
                                        selected = ssdpTarget == st,
                                        onClick = { ssdpTarget = st },
                                        label = { Text(st.label, fontSize = 11.sp) },
                                    )
                                }
                            }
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
                                    val target = ssdpTarget
                                    scope.launch {
                                        renderers.clear()
                                        status = "Searching SSDP (${target.label})..."
                                        val list = NetToolsEngine.discoverDlnaRenderers(target.searchTarget)
                                        renderers.addAll(list)
                                        status = "Found ${list.size} SSDP device(s) for ${target.label}."
                                    }
                                }) { Text("Scan SSDP") }
                            }
                            OutlinedTextField(
                                value = manualPrinterHost,
                                onValueChange = { manualPrinterHost = it },
                                label = { Text("Manual printer IP (port 631)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SavedTargetChip(hostOnly = true) { manualPrinterHost = it }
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
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Print, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                Text(p.uri, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                            }
                            Button(onClick = { scope.launch { status = NetToolsEngine.sendIppTextJob(p, printText).second } }) {
                                Text("Print", fontSize = 11.5.sp)
                            }
                        }
                    }
                }
                items(renderers, key = { it.location }) { r ->
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        Text("SSDP · ${r.host}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Cyan)
                        Spacer(Modifier.height(4.dp))
                        KvRow("Server", r.server)
                        if (r.st.isNotBlank()) KvRow("ST", r.st, valueColor = KaeruTokens.Amber)
                        KvRow("Location", r.location)
                    }
                }
            }

            "QR" -> {
                item {
                    KaeruCard(accent = if (serverUp) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                        SectionHeader("Local HTTP Page Server (8080–8110)", accent = if (serverUp) KaeruTokens.Emerald else KaeruTokens.Cyan) {
                            StatusPill(if (serverUp) "LIVE" else "STOPPED", if (serverUp) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        }
                        Spacer(Modifier.height(8.dp))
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
                                            if (serverUp) {
                                                qrMode = QrPayloadMode.PLAIN
                                                qrInput = NetToolsEngine.httpServerUrl()
                                            }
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
                    val effectivePayload = remember(
                        qrMode, qrInput, qrWifiSsid, qrWifiAuth, qrWifiPass, qrWifiHidden,
                        qrVcardName, qrVcardPhone, qrVcardEmail, qrVcardOrg,
                        qrGeoLat, qrGeoLon, qrGeoLabel,
                        qrTotpIssuer, qrTotpAccount, qrTotpSecret,
                    ) {
                        when (qrMode) {
                            QrPayloadMode.PLAIN -> qrInput
                            QrPayloadMode.WIFI -> QrEncoder.buildWifiPayload(qrWifiSsid, qrWifiAuth, qrWifiPass, qrWifiHidden)
                            QrPayloadMode.VCARD -> QrEncoder.buildVcardPayload(qrVcardName, qrVcardPhone, qrVcardEmail, qrVcardOrg)
                            QrPayloadMode.GEO -> QrEncoder.buildGeoPayload(qrGeoLat, qrGeoLon, qrGeoLabel)
                            QrPayloadMode.TOTP -> QrEncoder.buildTotpPayload(qrTotpIssuer, qrTotpAccount, qrTotpSecret)
                        }
                    }
                    val payloadBytes = effectivePayload.toByteArray(StandardCharsets.UTF_8).size
                    val maxBytes = QrEncoder.maxBytesFor(qrEcLevel)
                    val qr = remember(effectivePayload, qrEcLevel) { QrEncoder.encode(effectivePayload, qrEcLevel) }

                    KaeruCard(accent = KaeruTokens.Emerald) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.QrCode2, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("Native QR Studio", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            StatusPill("EC ${qrEcLevel.name}", KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            QrStructuredPayloadEditor(
                                mode = qrMode,
                                onModeChange = { qrMode = it },
                                ecLevel = qrEcLevel,
                                onEcLevelChange = { qrEcLevel = it },
                                plainText = qrInput,
                                onPlainTextChange = { qrInput = it },
                                wifiSsid = qrWifiSsid,
                                onWifiSsidChange = { qrWifiSsid = it },
                                wifiAuth = qrWifiAuth,
                                onWifiAuthChange = { qrWifiAuth = it },
                                wifiPass = qrWifiPass,
                                onWifiPassChange = { qrWifiPass = it },
                                wifiHidden = qrWifiHidden,
                                onWifiHiddenChange = { qrWifiHidden = it },
                                vcardName = qrVcardName,
                                onVcardNameChange = { qrVcardName = it },
                                vcardPhone = qrVcardPhone,
                                onVcardPhoneChange = { qrVcardPhone = it },
                                vcardEmail = qrVcardEmail,
                                onVcardEmailChange = { qrVcardEmail = it },
                                vcardOrg = qrVcardOrg,
                                onVcardOrgChange = { qrVcardOrg = it },
                                geoLat = qrGeoLat,
                                onGeoLatChange = { qrGeoLat = it },
                                geoLon = qrGeoLon,
                                onGeoLonChange = { qrGeoLon = it },
                                geoLabel = qrGeoLabel,
                                onGeoLabelChange = { qrGeoLabel = it },
                                totpIssuer = qrTotpIssuer,
                                onTotpIssuerChange = { qrTotpIssuer = it },
                                totpAccount = qrTotpAccount,
                                onTotpAccountChange = { qrTotpAccount = it },
                                totpSecret = qrTotpSecret,
                                onTotpSecretChange = { qrTotpSecret = it },
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusPill("$payloadBytes / $maxBytes B", if (payloadBytes <= maxBytes) KaeruTokens.Cyan else KaeruTokens.Crimson)
                                StatusPill("EC ${qrEcLevel.name}", KaeruTokens.Amber)
                                if (qr != null) StatusPill("${qr.size}×${qr.size}", KaeruTokens.Emerald)
                            }
                            if (qr != null) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFF070B0F))
                                        .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                                        .padding(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(216.dp)
                                            .clip(RoundedCornerShape(12.dp))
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
                                }
                                OutlinedButton(onClick = {
                                    copyText(ctx, "QR Payload", effectivePayload)
                                    status = "Copied QR payload ($payloadBytes B)."
                                }) { Text("Copy Encoded Payload", fontSize = 11.sp) }
                            } else {
                                Text("Payload ($payloadBytes B) exceeds Version 9 QR capacity at EC ${qrEcLevel.name} (max $maxBytes B). Lower EC level or shorten input.", fontSize = 12.sp, color = KaeruTokens.Crimson)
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
            containerColor = Color(0xFF121A24),
            title = { Text("Run '${rp.name}' as root?", fontWeight = FontWeight.Bold, color = KaeruTokens.Crimson) },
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
    // Plugin packages are read from disk, so keep that off the main thread.
    val plugins by produceState(emptyList<InstalledPlugin>(), reloadTick) {
        value = withContext(Dispatchers.IO) { PluginEngine.loadAll(ctx) }
    }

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
            KaeruCard(accent = if (safeMode) KaeruTokens.Amber else KaeruTokens.Violet) {
                SectionHeader("Plugin Manager", count = plugins.size, accent = if (safeMode) KaeruTokens.Amber else KaeruTokens.Violet) {
                    StatusPill(if (safeMode) "SAFE MODE" else "ACTIVE", if (safeMode) KaeruTokens.Amber else KaeruTokens.Emerald)
                }
                Spacer(Modifier.height(8.dp))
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF070B0F))
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0E141C))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Crimson.copy(alpha = 0.85f)))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Amber.copy(alpha = 0.85f)))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Emerald.copy(alpha = 0.85f)))
                    Spacer(Modifier.width(4.dp))
                    Text("PLUGIN OUTPUT", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.Terminal, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(13.dp))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Box(Modifier.fillMaxWidth().padding(12.dp)) {
                    SelectionContainer {
                        Text(output, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = Color(0xFFD1FADF))
                    }
                }
            }
        }
        items(plugins, key = { it.id }) { p ->
            KaeruCard(accent = if (p.enabled) KaeruTokens.Violet else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background((if (p.enabled) KaeruTokens.Violet else KaeruTokens.SlateMuted).copy(alpha = 0.14f))
                                .border(1.dp, (if (p.enabled) KaeruTokens.Violet else KaeruTokens.SlateMuted).copy(alpha = 0.30f), RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Extension, null, tint = if (p.enabled) KaeruTokens.Violet else KaeruTokens.SlateMuted, modifier = Modifier.size(19.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${p.name} v${p.version}", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text("by ${p.author}", fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                        }
                        Switch(checked = p.enabled, onCheckedChange = { en ->
                            PluginEngine.setPluginEnabled(ctx, p.id, en)
                            reloadTick++
                        })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(p.format, KaeruTokens.Violet)
                        StatusPill(
                            if (p.permissions.isEmpty()) "NO PERMS" else "${p.permissions.size} PERMS",
                            if (p.permissions.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
                        )
                        if (p.builtIn) StatusPill("BUILT-IN", KaeruTokens.Cyan)
                    }
                    Text(p.description, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
