// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Modular top-level Compose panels for KaeruDolphy's deep hardware/protocol tools
// (GATT write dialog, NFC structured NDEF & memory views, IR frame builder, QR payload studio).
package org.froggerpro.dolphy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import java.nio.charset.StandardCharsets
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GattWriteCharacteristicDialog(
    service: GattServiceEntry,
    characteristic: GattCharEntry,
    onDismiss: () -> Unit,
    onWrite: (bytes: ByteArray, writeNoResponse: Boolean) -> Unit,
) {
    var mode by remember { mutableStateOf("HEX") } // HEX | UTF8
    var input by remember { mutableStateOf("01") }
    var useNoResp by remember { mutableStateOf(!characteristic.canWrite && characteristic.canWriteNoResponse) }
    var errorMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF121A24),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Write ${characteristic.name}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "${BleEngine.shortUuidLabel(service.uuid)} → ${BleEngine.shortUuidLabel(characteristic.uuid)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = KaeruTokens.Cyan,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = mode == "HEX", onClick = { mode = "HEX"; errorMsg = "" }, label = { Text("Hex") })
                    FilterChip(selected = mode == "UTF8", onClick = { mode = "UTF8"; errorMsg = "" }, label = { Text("UTF-8") })
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; errorMsg = "" },
                    label = { Text(if (mode == "HEX") "Hex bytes (e.g. 01 A0 FF)" else "UTF-8 text") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (characteristic.canWrite && characteristic.canWriteNoResponse) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Write Without Response", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(checked = useNoResp, onCheckedChange = { useNoResp = it })
                    }
                }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, fontSize = 11.sp, color = KaeruTokens.Crimson)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val bytes = if (mode == "HEX") {
                    BleEngine.parseHex(input)
                } else {
                    input.toByteArray(StandardCharsets.UTF_8)
                }
                if (bytes == null || bytes.isEmpty()) {
                    errorMsg = if (mode == "HEX") "Enter valid even-length hex bytes." else "Enter non-empty text."
                } else {
                    onWrite(bytes, useNoResp)
                }
            }) { Text("Write") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NfcStructuredNdefFields(
    kind: String,
    plainValue: String,
    onPlainValueChange: (String) -> Unit,
    wifiSsid: String,
    onWifiSsidChange: (String) -> Unit,
    wifiAuth: WifiAuthType,
    onWifiAuthChange: (WifiAuthType) -> Unit,
    wifiPass: String,
    onWifiPassChange: (String) -> Unit,
    vcardName: String,
    onVcardNameChange: (String) -> Unit,
    vcardPhone: String,
    onVcardPhoneChange: (String) -> Unit,
    vcardEmail: String,
    onVcardEmailChange: (String) -> Unit,
    vcardOrg: String,
    onVcardOrgChange: (String) -> Unit,
    plainLabel: String,
) {
    when (kind) {
        "WIFI" -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Wi-Fi Simple Configuration (application/vnd.wfa.wsc)", fontSize = 11.sp, color = KaeruTokens.Cyan)
                OutlinedTextField(
                    value = wifiSsid,
                    onValueChange = onWifiSsidChange,
                    label = { Text("Wi-Fi SSID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WifiAuthType.entries.forEach { auth ->
                        FilterChip(
                            selected = wifiAuth == auth,
                            onClick = { onWifiAuthChange(auth) },
                            label = { Text(auth.label, fontSize = 11.sp) },
                        )
                    }
                }
                if (wifiAuth != WifiAuthType.OPEN) {
                    OutlinedTextField(
                        value = wifiPass,
                        onValueChange = onWifiPassChange,
                        label = { Text("Passphrase") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        "VCARD" -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("vCard 3.0 Contact (text/vcard)", fontSize = 11.sp, color = KaeruTokens.Cyan)
                OutlinedTextField(
                    value = vcardName,
                    onValueChange = onVcardNameChange,
                    label = { Text("Full Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = vcardPhone,
                    onValueChange = onVcardPhoneChange,
                    label = { Text("Phone Number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = vcardEmail,
                    onValueChange = onVcardEmailChange,
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = vcardOrg,
                    onValueChange = onVcardOrgChange,
                    label = { Text("Organization (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        else -> {
            OutlinedTextField(
                value = plainValue,
                onValueChange = onPlainValueChange,
                label = { Text(plainLabel) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun NfcRawDumpCard(dump: NfcRawMemoryDump) {
    KaeruCard(accent = KaeruTokens.Emerald) {
        SectionHeader("Raw Memory · ${dump.tech}", accent = KaeruTokens.Emerald)
        Spacer(Modifier.height(4.dp))
        KvRow("UID", dump.uidHex, valueColor = KaeruTokens.Emerald)
        Text(dump.summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        if (dump.capabilityContainer.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            KvRow("Capability Container", dump.capabilityContainer, valueColor = KaeruTokens.Cyan)
        }
        if (dump.lockBytes.isNotBlank()) {
            KvRow("Lock Bytes", dump.lockBytes, valueColor = KaeruTokens.Amber)
        }
        if (dump.pages.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF070B0F))
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                SelectionContainer {
                    val text = dump.pages.joinToString("\n") { p ->
                        val note = if (p.note.isNotEmpty()) "  ${p.note}" else ""
                        "P%02d: %s |%s|%s".format(p.page, p.hex, p.ascii, note)
                    }
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, color = Color(0xFFD1FADF))
                }
            }
        }
        if (dump.sectors.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF070B0F))
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                SelectionContainer {
                    val text = dump.sectors.joinToString("\n") { s ->
                        val ka = s.keyAFound ?: "locked"
                        val kb = s.keyBFound ?: "locked"
                        val blk = if (s.firstBlockHex.isNotEmpty()) "\n     B0: ${s.firstBlockHex}" else ""
                        "S%02d (%db): A=%s B=%s%s".format(s.sector, s.blockCount, ka, kb, blk)
                    }
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, color = Color(0xFFD1FADF))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IrFrameBuilderPanel(
    onTransmit: (IrSignal) -> Unit,
    onSaveToVault: (IrSignal, IrProtocolSpec, Int, Int) -> Unit,
) {
    var proto by remember { mutableStateOf(IrProtocolSpec.NEC) }
    var brand by remember { mutableStateOf("Custom") }
    var sigName by remember { mutableStateOf("Power") }
    var addrHex by remember { mutableStateOf(proto.addrHint) }
    var cmdHex by remember { mutableStateOf(proto.cmdHint) }

    val parsedAddr = addrHex.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
    val parsedCmd = cmdHex.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
    val previewSignal = remember(proto, brand, sigName, parsedAddr, parsedCmd) {
        if (parsedAddr != null && parsedCmd != null) {
            IrEngine.buildSignal(sigName, brand, proto, parsedAddr, parsedCmd)
        } else null
    }
    val analysis = remember(previewSignal) {
        previewSignal?.let { IrEngine.analyzeTimings(it) }
    }

    KaeruCard(accent = KaeruTokens.Amber) {
        SectionHeader("Manual IR Protocol & Frame Builder", accent = KaeruTokens.Amber)
        Spacer(Modifier.height(6.dp))
        Text("Select Protocol", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Amber)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            IrProtocolSpec.entries.forEach { spec ->
                FilterChip(
                    selected = proto == spec,
                    onClick = {
                        proto = spec
                        addrHex = spec.addrHint
                        cmdHex = spec.cmdHint
                    },
                    label = { Text(spec.id, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = brand,
                onValueChange = { brand = it },
                label = { Text("Brand / Profile") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = sigName,
                onValueChange = { sigName = it },
                label = { Text("Button Name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = addrHex,
                onValueChange = { addrHex = it },
                label = { Text("Address (hex)") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = cmdHex,
                onValueChange = { cmdHex = it },
                label = { Text("Command (hex)") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        if (analysis != null && previewSignal != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill("${analysis.frequencyHz / 1000} kHz", KaeruTokens.Cyan)
                StatusPill("${analysis.edgeCount} pulses (${analysis.markCount}M/${analysis.spaceCount}S)", KaeruTokens.Amber)
                StatusPill(String.format(Locale.US, "%.1f ms", analysis.totalDurationMs), KaeruTokens.Emerald)
                StatusPill("Mark ${analysis.markRatioPct}%", KaeruTokens.SlateMuted)
            }
            Spacer(Modifier.height(4.dp))
            Text(analysis.protocolHint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onTransmit(previewSignal) }) { Text("Transmit Frame") }
                OutlinedButton(onClick = {
                    onSaveToVault(previewSignal, proto, parsedAddr!!, parsedCmd!!)
                }) { Text("Save .ir to Vault") }
            }
        } else {
            Text("Enter valid hexadecimal Address and Command values.", fontSize = 12.sp, color = KaeruTokens.Crimson)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QrStructuredPayloadEditor(
    mode: QrPayloadMode,
    onModeChange: (QrPayloadMode) -> Unit,
    ecLevel: QrEcLevel,
    onEcLevelChange: (QrEcLevel) -> Unit,
    plainText: String,
    onPlainTextChange: (String) -> Unit,
    wifiSsid: String,
    onWifiSsidChange: (String) -> Unit,
    wifiAuth: WifiAuthType,
    onWifiAuthChange: (WifiAuthType) -> Unit,
    wifiPass: String,
    onWifiPassChange: (String) -> Unit,
    wifiHidden: Boolean,
    onWifiHiddenChange: (Boolean) -> Unit,
    vcardName: String,
    onVcardNameChange: (String) -> Unit,
    vcardPhone: String,
    onVcardPhoneChange: (String) -> Unit,
    vcardEmail: String,
    onVcardEmailChange: (String) -> Unit,
    vcardOrg: String,
    onVcardOrgChange: (String) -> Unit,
    geoLat: String,
    onGeoLatChange: (String) -> Unit,
    geoLon: String,
    onGeoLonChange: (String) -> Unit,
    geoLabel: String,
    onGeoLabelChange: (String) -> Unit,
    totpIssuer: String,
    onTotpIssuerChange: (String) -> Unit,
    totpAccount: String,
    onTotpAccountChange: (String) -> Unit,
    totpSecret: String,
    onTotpSecretChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text("Payload Builder", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            QrPayloadMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { onModeChange(m) },
                    label = { Text(m.label, fontSize = 11.sp) },
                )
            }
        }
        Text("Error Correction Level", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Amber)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            QrEcLevel.entries.forEach { ec ->
                FilterChip(
                    selected = ecLevel == ec,
                    onClick = { onEcLevelChange(ec) },
                    label = { Text(ec.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                )
            }
        }
        when (mode) {
            QrPayloadMode.PLAIN -> {
                OutlinedTextField(
                    value = plainText,
                    onValueChange = onPlainTextChange,
                    label = { Text("URL or plain text") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            QrPayloadMode.WIFI -> {
                OutlinedTextField(value = wifiSsid, onValueChange = onWifiSsidChange, label = { Text("SSID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WifiAuthType.entries.forEach { auth ->
                        FilterChip(selected = wifiAuth == auth, onClick = { onWifiAuthChange(auth) }, label = { Text(auth.label, fontSize = 11.sp) })
                    }
                }
                if (wifiAuth != WifiAuthType.OPEN) {
                    OutlinedTextField(value = wifiPass, onValueChange = onWifiPassChange, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hidden SSID", fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Switch(checked = wifiHidden, onCheckedChange = onWifiHiddenChange)
                }
            }
            QrPayloadMode.VCARD -> {
                OutlinedTextField(value = vcardName, onValueChange = onVcardNameChange, label = { Text("Full Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = vcardPhone, onValueChange = onVcardPhoneChange, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = vcardEmail, onValueChange = onVcardEmailChange, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = vcardOrg, onValueChange = onVcardOrgChange, label = { Text("Organization") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            QrPayloadMode.GEO -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = geoLat, onValueChange = onGeoLatChange, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = geoLon, onValueChange = onGeoLonChange, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = geoLabel, onValueChange = onGeoLabelChange, label = { Text("Place label (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            QrPayloadMode.TOTP -> {
                OutlinedTextField(value = totpIssuer, onValueChange = onTotpIssuerChange, label = { Text("Issuer (e.g. KaeruOS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = totpAccount, onValueChange = onTotpAccountChange, label = { Text("Account (e.g. admin@local)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = totpSecret, onValueChange = onTotpSecretChange, label = { Text("Base32 Secret (A-Z, 2-7)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
