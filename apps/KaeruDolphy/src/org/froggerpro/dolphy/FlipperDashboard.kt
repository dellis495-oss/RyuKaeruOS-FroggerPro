// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Flipper-style Home Dashboard & unified Asset Vault (.nfc, .ir, .sub, BadUSB .txt) for KaeruDolphy.
package org.froggerpro.dolphy

import android.nfc.NfcAdapter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.SectionCard
import org.froggerpro.common.copyText

private data class TileSpec(
    val title: String,
    val subtitle: String,
    val badge: String,
    val onClick: () -> Unit,
)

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
    var filterCat by remember { mutableStateOf<VaultCategory?>(null) }
    var inspectItem by remember { mutableStateOf<VaultItem?>(null) }
    var inspectContent by remember { mutableStateOf("") }
    var dashStatus by remember { mutableStateOf("Ready. Select a hardware module or run an asset from your Vault.") }

    val flipUsb = FlipperEngine.isUsbConnected()
    val hasNfc = remember { NfcAdapter.getDefaultAdapter(ctx) != null }
    val hasHid = HidEngine.hasUsbHidGadget() || HidEngine.isBtConnected()
    val uartDevs = remember { UartEngine.detectAdapters(ctx) }
    val hasIr = remember { IrEngine.hasBuiltInIr(ctx) }

    val counts = remember(vaultRevision) { FlipperVault.counts(ctx) }
    val totalVault = counts.values.sum()
    val vaultItems = remember(vaultRevision, filterCat) {
        if (filterCat == null) FlipperVault.listAll(ctx) else FlipperVault.list(ctx, filterCat!!)
    }

    val tiles = listOf(
        TileSpec("Flipper USB / BLE", if (flipUsb) "Connected (OTG)" else "qFlipper bridge", "QFL") { onOpenFlipperMode("OVERVIEW") },
        TileSpec("NFC & HCE", if (hasNfc) "Reader / Emulate" else "No NFC radio", "NFC") { onOpenTab("NFC") },
        TileSpec("Infrared", if (hasIr || flipUsb) "Tx Ready" else ".ir Parser", "IR") { onOpenTab("IR") },
        TileSpec("BadUSB & HID", if (HidEngine.hasUsbHidGadget()) "/dev/hidg0" else "BT HID / Macro", "HID") { onOpenTab("HID") },
        TileSpec("Sub-GHz", "${counts[VaultCategory.SUBGHZ] ?: 0} .sub files", "RF") { onOpenFlipperMode("SUBGHZ") },
        TileSpec("UART Serial", "${uartDevs.size} adapter(s)", "TTY") { onOpenFlipperMode("UART") },
        TileSpec("Bluetooth LE", "GATT / Beacon", "BLE") { onOpenTab("BLE") },
        TileSpec("LAN & QR", "Discovery / IPP", "NET") { onOpenTab("NET") },
        TileSpec("Plugins", "JSON / DEX / .py", "PLG") { onOpenTab("PLUGINS") },
        TileSpec("Flipper App", "Official No-GMS", "APP") {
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
        val subSummary = if (item.category == VaultCategory.SUBGHZ) {
            FlipperVault.parseFlipperSub(item.name, inspectContent)
        } else null
        val nfcCard = if (item.category == VaultCategory.NFC) {
            FlipperVault.parseFlipperNfc(item.name, inspectContent)
        } else null

        AlertDialog(
            onDismissRequest = { inspectItem = null },
            title = { Text("${item.category.label}: ${item.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (subSummary != null) {
                        Text(
                            "Freq: ${subSummary.frequencyMhzLabel()} · Preset: ${subSummary.preset}\n" +
                                "Protocol: ${subSummary.protocol} (${subSummary.bits} bits)" +
                                if (subSummary.keyHex.isNotBlank()) "\nKey: ${subSummary.keyHex}"
                                else if (subSummary.rawSampleCount > 0) "\nRAW samples: ${subSummary.rawSampleCount}" else "",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    if (nfcCard != null) {
                        Text(
                            "Type: ${nfcCard.deviceType}\nUID: ${nfcCard.uid} · ATQA: ${nfcCard.atqa} · SAK: ${nfcCard.sak}" +
                                if (nfcCard.ndefText.isNotBlank()) "\nNDEF: ${nfcCard.ndefText}" else "",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    SelectionContainer {
                        Text(inspectContent.take(5000), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { copyText(ctx, item.name, inspectContent) }) { Text("Copy") }
                    TextButton(onClick = {
                        FlipperVault.delete(ctx, item.category, item.name)
                        onVaultChanged()
                        inspectItem = null
                        dashStatus = "Deleted ${item.name} from Vault."
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { inspectItem = null }) { Text("Close") }
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SectionCard(title = "KaeruDolphy Hardware Deck") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill("Flipper USB", if (flipUsb) "ONLINE" else "STANDBY", flipUsb)
                    StatusPill("NFC", if (hasNfc) "READY" else "NONE", hasNfc)
                    StatusPill("HID", if (hasHid) "ARMED" else "IDLE", hasHid)
                    StatusPill("UART", "${uartDevs.size} USB", uartDevs.isNotEmpty())
                    StatusPill("Vault", "$totalVault FILES", totalVault > 0)
                }
                Spacer(Modifier.height(6.dp))
                Text(dashStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
            }
        }

        items(tiles.chunked(2)) { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { t ->
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = t.onClick),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(t.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    t.badge,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(t.subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        item {
            SectionCard(title = "Flipper Asset Vault ($totalVault saved)") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = filterCat == null,
                        onClick = { filterCat = null },
                        label = { Text("All ($totalVault)", fontSize = 11.sp) },
                    )
                    VaultCategory.entries.forEach { c ->
                        val cnt = counts[c] ?: 0
                        FilterChip(
                            selected = filterCat == c,
                            onClick = { filterCat = c },
                            label = { Text("${c.label} ($cnt)", fontSize = 11.sp) },
                        )
                    }
                }
            }
        }

        if (vaultItems.isEmpty()) {
            item {
                SectionCard(title = "Vault Empty") {
                    Text(
                        "Save NFC scans, BadUSB macros, imported .ir remotes, or copy .sub/.nfc/.ir files from your Flipper's /ext SD card to build your persistent library.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(vaultItems, key = { "${it.category.name}:${it.name}" }) { item ->
                SectionCard(title = "[${item.category.label}] ${item.name}") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${item.sizeBytes} bytes", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                inspectContent = FlipperVault.read(ctx, item.category, item.name)
                                inspectItem = item
                            }) { Text("Inspect / Run", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, state: String, active: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Text(
            "$label: $state",
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
