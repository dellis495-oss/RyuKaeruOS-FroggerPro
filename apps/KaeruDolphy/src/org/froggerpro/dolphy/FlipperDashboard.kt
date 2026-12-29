// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Flipper-style Home Dashboard & unified Asset Vault (.nfc, .ir, .sub, BadUSB .txt) for KaeruDolphy.
package org.froggerpro.dolphy

import org.froggerpro.common.HeroArt
import android.nfc.NfcAdapter
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.FeatureTile
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText

private data class DeckModule(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val onClick: () -> Unit,
)

private fun categoryAccent(cat: VaultCategory): Color = when (cat) {
    VaultCategory.NFC -> KaeruTokens.Cyan
    VaultCategory.IR -> KaeruTokens.Amber
    VaultCategory.SUBGHZ -> KaeruTokens.Violet
    VaultCategory.BADUSB -> KaeruTokens.Crimson
}

private fun categoryIcon(cat: VaultCategory): ImageVector = when (cat) {
    VaultCategory.NFC -> Icons.Filled.Nfc
    VaultCategory.IR -> Icons.Filled.SettingsRemote
    VaultCategory.SUBGHZ -> Icons.Filled.Radio
    VaultCategory.BADUSB -> Icons.Filled.Keyboard
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlipperDashboardScreen(
    vaultRevision: Int,
    onOpenFlipperMode: (String) -> Unit,
    onOpenTab: (String) -> Unit,
    onRunBadUsb: (String, String) -> Unit,
    onLoadIr: (List<IrSignal>, String) -> Unit,
    onLoadNfcHce: (String) -> Unit,
    onVaultChanged: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayPrefs = remember { ctx.getSharedPreferences("dashboard_view", 0) }
    var privateView by remember { mutableStateOf(displayPrefs.getBoolean("hide_vault", false)) }
    var filterCat by remember { mutableStateOf<VaultCategory?>(null) }
    var vaultQuery by remember { mutableStateOf("") }
    var inspectItem by remember { mutableStateOf<VaultItem?>(null) }
    var inspectContent by remember { mutableStateOf("") }
    var dashStatus by remember { mutableStateOf("") }

    val flipUsb = FlipperEngine.isUsbConnected()
    val hasNfc = remember { NfcAdapter.getDefaultAdapter(ctx) != null }
    val hasHid = HidEngine.hasUsbHidGadget() || HidEngine.isBtConnected()
    val uartDevs = remember { UartEngine.detectAdapters(ctx) }
    val hasIr = remember { IrEngine.hasBuiltInIr(ctx) }
    val hceActive = KaeruHceService.isEnabled()

    var counts by remember { mutableStateOf<Map<VaultCategory, Int>>(emptyMap()) }
    var rawVaultItems by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    LaunchedEffect(vaultRevision, filterCat, privateView) {
        if (privateView) {
            counts = emptyMap()
            rawVaultItems = emptyList()
            return@LaunchedEffect
        }
        val category = filterCat
        val loaded = withContext(Dispatchers.IO) {
            val c = FlipperVault.counts(ctx)
            val list = if (category == null) FlipperVault.listAll(ctx) else FlipperVault.list(ctx, category)
            c to list
        }
        counts = loaded.first
        rawVaultItems = loaded.second
    }
    val totalVault = counts.values.sum()
    val vaultItems = remember(rawVaultItems, vaultQuery) {
        val q = vaultQuery.trim().lowercase()
        if (q.isEmpty()) rawVaultItems else rawVaultItems.filter { it.name.lowercase().contains(q) || it.category.label.lowercase().contains(q) }
    }

    val modules = listOf(
        DeckModule(
            "Flipper Bridge",
            if (flipUsb) "USB-C OTG connected" else "qFlipper CLI · SD · BLE",
            Icons.Filled.Usb,
            KaeruTokens.Emerald,
        ) { onOpenFlipperMode("OVERVIEW") },
        DeckModule(
            "NFC & HCE",
            if (hceActive) "HCE tag active" else if (hasNfc) "Read · Write · Emulate" else "No NFC radio",
            Icons.Filled.Nfc,
            KaeruTokens.Cyan,
        ) { onOpenTab("NFC") },
        DeckModule(
            "Infrared Deck",
            if (hasIr || flipUsb) "Tx ready · .ir vault" else "Universal remote · .ir",
            Icons.Filled.SettingsRemote,
            KaeruTokens.Amber,
        ) { onOpenTab("IR") },
        DeckModule(
            "BadUSB & HID",
            if (HidEngine.hasUsbHidGadget()) "/dev/hidg0 armed" else "BT HID · Trackpad · Ducky",
            Icons.Filled.Keyboard,
            KaeruTokens.Crimson,
        ) { onOpenTab("HID") },
        DeckModule(
            "Sub-GHz RF",
            "${counts[VaultCategory.SUBGHZ] ?: 0} saved .sub files",
            Icons.Filled.Radio,
            KaeruTokens.Violet,
        ) { onOpenFlipperMode("SUBGHZ") },
        DeckModule(
            "UART Serial",
            if (uartDevs.isEmpty()) "CP210x · CH340 · FTDI" else "${uartDevs.size} USB adapter(s)",
            Icons.Filled.Memory,
            KaeruTokens.Cyan,
        ) { onOpenFlipperMode("UART") },
        DeckModule(
            "Bluetooth LE",
            "GATT · Lab Beacon · Chat",
            Icons.Filled.Bluetooth,
            KaeruTokens.Emerald,
        ) { onOpenTab("BLE") },
        DeckModule(
            "LAN · IPP · QR",
            "Subnet · RTSP · Local Web",
            Icons.Filled.Lan,
            KaeruTokens.Amber,
        ) { onOpenTab("NET") },
        DeckModule(
            "Plugin Engine",
            "JSON · DEX · Safe Mode",
            Icons.Filled.Extension,
            KaeruTokens.Violet,
        ) { onOpenTab("PLUGINS") },
        DeckModule(
            "Flipper App",
            "Official No-GMS Companion",
            Icons.Filled.PhoneAndroid,
            KaeruTokens.SlateMuted,
        ) {
            val launch = ctx.packageManager.getLaunchIntentForPackage("com.flipperdevices.app")
            if (launch != null) {
                ctx.startActivity(launch)
            } else {
                dashStatus = "Official Flipper Zero app (com.flipperdevices.app) not installed yet."
            }
        },
    )

    if (inspectItem != null) {
        val item = inspectItem!!
        val accent = categoryAccent(item.category)
        val subSummary = if (item.category == VaultCategory.SUBGHZ) {
            FlipperVault.parseFlipperSub(item.name, inspectContent)
        } else null
        val nfcCard = if (item.category == VaultCategory.NFC) {
            FlipperVault.parseFlipperNfc(item.name, inspectContent)
        } else null

        AlertDialog(
            onDismissRequest = { inspectItem = null },
            containerColor = Color(0xFF16161C),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(item.category.label, accent)
                    Text(item.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (subSummary != null) {
                        KaeruCard(accent = KaeruTokens.Violet) {
                            KvRow("Frequency & Preset", "${subSummary.frequencyMhzLabel()} · ${subSummary.preset}")
                            KvRow("Protocol", "${subSummary.protocol} (${subSummary.bits} bits)")
                            if (subSummary.keyHex.isNotBlank()) {
                                KvRow("Key", subSummary.keyHex, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "Sub-GHz Key", subSummary.keyHex) })
                            } else if (subSummary.rawSampleCount > 0) {
                                KvRow("RAW Samples", "${subSummary.rawSampleCount}")
                            }
                        }
                    }
                    if (nfcCard != null) {
                        KaeruCard(accent = KaeruTokens.Cyan) {
                            KvRow("Card Type", nfcCard.deviceType)
                            KvRow("UID", nfcCard.uid, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "NFC UID", nfcCard.uid) })
                            KvRow("ATQA / SAK", "${nfcCard.atqa} · ${nfcCard.sak}")
                            if (nfcCard.ndefText.isNotBlank()) KvRow("NDEF", nfcCard.ndefText)
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF050507))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                    ) {
                        SelectionContainer {
                            Text(inspectContent.take(5000), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFF0F3F1))
                        }
                    }
                }
            },
            confirmButton = {
                when (item.category) {
                    VaultCategory.IR -> Button(onClick = {
                        val parsed = IrEngine.parseFlipperIr(inspectContent, item.name.removeSuffix(".ir"))
                        inspectItem = null
                        onLoadIr(parsed, item.name)
                    }) { Text("Load to IR") }
                    VaultCategory.BADUSB -> Button(onClick = {
                        val name = item.name
                        val body = inspectContent
                        inspectItem = null
                        onRunBadUsb(name, body)
                    }) { Text("Load in HID") }
                    VaultCategory.NFC -> Button(onClick = {
                        val card = nfcCard
                        val payload = card?.ndefText?.ifBlank { card.uid } ?: item.name
                        inspectItem = null
                        onLoadNfcHce(payload)
                    }) { Text("Emulate HCE") }
                    VaultCategory.SUBGHZ -> Button(onClick = {
                        inspectItem = null
                        onOpenFlipperMode("SUBGHZ")
                    }) { Text("Open Sub-GHz") }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { copyText(ctx, item.name, inspectContent) }) { Text("Copy") }
                    TextButton(onClick = {
                        val target = item
                        scope.launch {
                            withContext(Dispatchers.IO) { FlipperVault.delete(ctx, target.category, target.name) }
                            onVaultChanged()
                            inspectItem = null
                            dashStatus = "Deleted ${target.name} from Vault."
                        }
                    }) { Text("Delete", color = KaeruTokens.Crimson) }
                    TextButton(onClick = { inspectItem = null }) { Text("Close") }
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "hero") {
            HeroPanel(
                eyebrow = "",
                title = if (flipUsb) "Flipper connected" else "Nothing connected",
                body = dashStatus.ifBlank { if (flipUsb) "Ready over USB" else "Plug in a Flipper or serial adapter, or use this phone's own radios." },
                art = HeroArt.BLADE,
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill("BLE READY", KaeruTokens.Cyan)
                    StatusPill(if (hceActive) "HCE ACTIVE" else if (hasNfc) "NFC READY" else "NO NFC", if (hceActive) KaeruTokens.Crimson else if (hasNfc) KaeruTokens.Cyan else KaeruTokens.SlateMuted)
                    StatusPill(if (hasIr || flipUsb) "IR READY" else "IR SIM", if (hasIr || flipUsb) KaeruTokens.Amber else KaeruTokens.SlateMuted)
                    StatusPill(if (hasHid) "HID ARMED" else "USB IDLE", if (hasHid) KaeruTokens.Crimson else KaeruTokens.SlateMuted)
                    StatusPill(if (flipUsb) "FLIPPER OTG" else "FLIPPER OFF", if (flipUsb) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                    if (uartDevs.isNotEmpty()) StatusPill("UART ${uartDevs.size}", KaeruTokens.Amber)
                }
            }
        }

        item(key = "vault_visibility") {
            TextButton(onClick = {
                privateView = !privateView
                displayPrefs.edit().putBoolean("hide_vault", privateView).apply()
                if (privateView) {
                    vaultQuery = ""
                    filterCat = null
                    inspectItem = null
                    inspectContent = ""
                    dashStatus = ""
                }
            }) { Text(if (privateView) "Vault hidden · Show on dashboard" else "Hide vault names and counts") }
        }
        if (!privateView) item(key = "kpis") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile("Vault", "$totalVault", KaeruTokens.Emerald, Icons.Filled.FolderSpecial, modifier = Modifier.weight(1f))
                MetricTile("NFC", "${counts[VaultCategory.NFC] ?: 0}", KaeruTokens.Cyan, Icons.Filled.Nfc, modifier = Modifier.weight(1f)) {
                    filterCat = if (filterCat == VaultCategory.NFC) null else VaultCategory.NFC
                }
                MetricTile("IR", "${counts[VaultCategory.IR] ?: 0}", KaeruTokens.Amber, Icons.Filled.SettingsRemote, modifier = Modifier.weight(1f)) {
                    filterCat = if (filterCat == VaultCategory.IR) null else VaultCategory.IR
                }
                MetricTile("Ducky", "${counts[VaultCategory.BADUSB] ?: 0}", KaeruTokens.Crimson, Icons.Filled.Keyboard, modifier = Modifier.weight(1f)) {
                    filterCat = if (filterCat == VaultCategory.BADUSB) null else VaultCategory.BADUSB
                }
            }
        }

        item(key = "modules_header") {
            SectionHeader("Hardware Modules", count = modules.size, accent = KaeruTokens.Emerald)
        }

        items(modules.chunked(2)) { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { m ->
                    FeatureTile(
                        icon = m.icon,
                        title = m.title,
                        subtitle = m.subtitle,
                        accent = m.accent,
                        modifier = Modifier.weight(1f),
                        onClick = m.onClick,
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (privateView) return@LazyColumn
        item(key = "vault_header") {
            Spacer(Modifier.height(2.dp))
            SectionHeader("Flipper Asset Vault", count = totalVault, accent = KaeruTokens.Cyan)
        }

        item(key = "vault_controls") {
            KaeruCard(accent = KaeruTokens.Cyan) {
                OutlinedTextField(
                    value = vaultQuery,
                    onValueChange = { vaultQuery = it },
                    placeholder = { Text("Search .nfc, .ir, .sub, BadUSB assets...", fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (vaultQuery.isNotEmpty()) {
                            IconButton(onClick = { vaultQuery = "" }) {
                                Icon(Icons.Filled.Close, "Clear search", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = filterCat == null,
                        onClick = { filterCat = null },
                        label = { Text("All ($totalVault)", fontSize = 13.sp) },
                    )
                    VaultCategory.entries.forEach { c ->
                        val cnt = counts[c] ?: 0
                        FilterChip(
                            selected = filterCat == c,
                            onClick = { filterCat = if (filterCat == c) null else c },
                            label = { Text("${c.label} ($cnt)", fontSize = 13.sp) },
                        )
                    }
                }
            }
        }

        if (vaultItems.isEmpty()) {
            item(key = "vault_empty") {
                EmptyStateCard(
                    icon = Icons.Filled.DeveloperBoard,
                    title = if (vaultQuery.isNotBlank() || filterCat != null) "No matching vault assets" else "Asset Vault is empty",
                    subtitle = if (vaultQuery.isNotBlank() || filterCat != null) {
                        "Clear your filter to view all $totalVault saved asset(s)."
                    } else {
                        "Save NFC scans, BadUSB scripts, imported .ir remotes, or pull .sub/.nfc/.ir files from Flipper's /ext SD card."
                    },
                    actionLabel = if (vaultQuery.isNotBlank() || filterCat != null) "Reset Filter" else "Open Flipper SD",
                    onAction = {
                        if (vaultQuery.isNotBlank() || filterCat != null) {
                            vaultQuery = ""
                            filterCat = null
                        } else {
                            onOpenFlipperMode("FILES")
                        }
                    },
                )
            }
        } else {
            items(vaultItems, key = { "${it.category.name}:${it.name}" }) { item ->
                val accent = categoryAccent(item.category)
                KaeruCard(
                    accent = accent.copy(alpha = 0.65f),
                    onClick = {
                        scope.launch {
                            inspectContent = withContext(Dispatchers.IO) { FlipperVault.read(ctx, item.category, item.name) }
                            inspectItem = item
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(categoryIcon(item.category), null, tint = accent, modifier = Modifier.size(19.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(item.category.label, accent)
                                Text("${item.sizeBytes} B", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                inspectContent = withContext(Dispatchers.IO) { FlipperVault.read(ctx, item.category, item.name) }
                                inspectItem = item
                            }
                        }) {
                            Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
