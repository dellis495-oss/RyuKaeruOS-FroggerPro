// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wave-2 RyuHeart hardware/continuity/audit panels: YubiKey, Cross-Slot Handoff,
// Boot Linux Intent, ryu-doctor self-audit, and USB Gadget Switcher.
package org.froggerpro.ryuheart

import android.content.ClipboardManager
import android.hardware.usb.UsbManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.YubiKeyApdu
import org.froggerpro.common.copyText

private val FIND_YUBIKEY = Root.findTool("YK", "kaeru-yubikey.sh")
private val FIND_DOCTOR = Root.findTool("DOC", "kaeru-doctor.sh")
private val FIND_GADGET = Root.findTool("UG", "kaeru-usb-gadget.sh")
private val FIND_SHARED = Root.findTool("RS", "ryu-shared.sh")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KaeruAddonsSection(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRoot = model.rootOk.value == true

    // --- 1. YubiKey Status & ryu_shared Unlock ---
    var ykStatus by remember { mutableStateOf("") }
    var ykPass by remember { mutableStateOf("") }
    var ykBusy by remember { mutableStateOf(false) }

    Panel(
        "YubiKey Access",
        "USB-C/NFC VID 0x1050 hardware key & ryu_shared unlock",
        icon = Icons.Default.Key,
        action = {
            val attached = runCatching {
                ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.any { it.vendorId == YubiKeyApdu.YUBICO_VID } == true
            }.getOrDefault(false)
            StatusPill(if (attached) "Attached" else "Standby", if (attached) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
        },
    ) {
        if (ykStatus.isNotBlank()) {
            Text(ykStatus, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = ykPass,
            onValueChange = { ykPass = it },
            label = { Text("Passphrase (sent via stdin only)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !ykBusy && isRoot,
                onClick = {
                    scope.launch {
                        ykBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" status", 20) }
                        ykStatus = (r.out + "\n" + r.err).trim().ifBlank { "Exit ${r.code}" }
                        ykBusy = false
                    }
                },
            ) { Text("Status") }
            Button(
                enabled = !ykBusy && isRoot && ykPass.isNotEmpty(),
                onClick = {
                    val pass = ykPass
                    ykPass = ""
                    scope.launch {
                        ykBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_YUBIKEY}sh \"\$YK\" unlock-shared --stdin", 30, stdin = pass + "\n")
                        }
                        ykStatus = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "ryu_shared unlocked" else "Unlock failed (${r.code})" }
                        ykBusy = false
                    }
                },
            ) { Text("Unlock Shared") }
        }
        if (!isRoot) Hint("Needs root to run kaeru-yubikey.sh.")
    }

    // --- 2. Cross-Slot Handoff & Boot Linux Intent ---
    var handoffKind by remember { mutableStateOf("clipboard") }
    var handoffText by remember { mutableStateOf("") }
    var handoffMsg by remember { mutableStateOf("") }
    var bootPosture by remember { mutableStateOf("normal") }
    var bootApp by remember { mutableStateOf("ryuheart") }
    var bootMsg by remember { mutableStateOf("") }

    Panel(
        "Cross-Slot Continuity",
        "Auto-wiping clipboard/URL handoff & signed Boot Linux intent",
        icon = Icons.Default.SwapHoriz,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AddonRules.HANDOFF_KINDS.sorted().forEach { k ->
                FilterChip(selected = handoffKind == k, onClick = { handoffKind = k }, label = { Text(k) })
            }
        }
        OutlinedTextField(
            value = handoffText,
            onValueChange = { handoffText = it },
            label = { Text("Text / URL to send to Linux (TTL 5m)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = isRoot,
                onClick = {
                    val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    val payload = handoffText.ifBlank { clip }
                    if (payload.isBlank()) {
                        handoffMsg = "Clipboard/input is empty."
                        return@OutlinedButton
                    }
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_SHARED}sh \"\$RS\" handoff-put ${Root.q(handoffKind)}", 15, stdin = payload)
                        }
                        handoffMsg = if (r.ok) "Queued for Linux (auto-wipes on read/expiry)." else (r.err + r.out).trim().ifBlank { "Handoff failed (${r.code})" }
                    }
                },
            ) { Text("Send Handoff") }
            OutlinedButton(
                enabled = isRoot,
                onClick = {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" handoff-get", 15) }
                        if (r.ok && r.out.isNotBlank()) {
                            val parsed = AddonRules.parseHandoffJson(r.out.trim(), System.currentTimeMillis() / 1000L)
                            if (parsed != null) {
                                copyText(ctx, "Linux handoff", parsed.text)
                                handoffMsg = "Received ${parsed.kind} (${parsed.text.length} chars) & copied."
                            } else {
                                handoffMsg = "Handoff expired or malformed."
                            }
                        } else {
                            handoffMsg = "No pending handoff."
                        }
                    }
                },
            ) { Text("Receive & Wipe") }
        }
        if (handoffMsg.isNotBlank()) Text(handoffMsg, fontSize = 11.sp)

        Spacer(Modifier.height(8.dp))
        Text("Boot Linux into Posture / App", fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AddonRules.BOOT_POSTURES.sorted().forEach { p ->
                FilterChip(selected = bootPosture == p, onClick = { bootPosture = p }, label = { Text(p) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ryuheart", "terminal", "pass", "osint", "notes", "recon", "sdr").forEach { a ->
                FilterChip(selected = bootApp == a, onClick = { bootApp = a }, label = { Text(a) })
            }
        }
        Button(
            enabled = isRoot,
            onClick = {
                if (bootPosture !in AddonRules.BOOT_POSTURES || bootApp !in AddonRules.BOOT_APPS) {
                    bootMsg = "Invalid posture or app selection."
                    return@Button
                }
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        Root.run(
                            "${FIND_SHARED}sh \"\$RS\" boot-intent-set linux ${Root.q(bootPosture)} ${Root.q(bootApp)}",
                            15,
                        )
                    }
                    bootMsg = if (r.ok) "Boot intent saved: linux ($bootPosture / $bootApp)." else (r.err + r.out).trim().ifBlank { "Failed (${r.code})" }
                }
            },
        ) { Text("Queue Boot Intent") }
        if (bootMsg.isNotBlank()) Text(bootMsg, fontSize = 11.sp)
    }

    // --- 3. ryu-doctor Self-Audit & Evil-Maid Check ---
    var doctorSummary by remember { mutableStateOf<AddonRules.DoctorSummary?>(null) }
    var doctorBusy by remember { mutableStateOf(false) }

    Panel(
        "ryu-doctor Self-Audit",
        "OTA guard, SELinux, Slot B LUKS2, ryu_shared & boot digest tripwire",
        icon = Icons.Default.HealthAndSafety,
        action = {
            val sum = doctorSummary
            if (sum != null) {
                StatusPill(
                    if (sum.tamperDetected) "TAMPER!" else if (sum.failCount > 0) "${sum.failCount} FAIL" else "OK",
                    if (sum.tamperDetected || sum.failCount > 0) KaeruTokens.Crimson else if (sum.warnCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
                )
            }
        },
    ) {
        val sum = doctorSummary
        if (sum != null && sum.tamperDetected) {
            Notice("Boot digest mismatch", "Possible Evil-Maid tampering detected. Inspect boot/vbmeta/Slot B header immediately.", Tone.BAD)
        }
        if (sum != null) {
            Text(
                sum.lines.take(12).joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        Button(
            enabled = !doctorBusy && isRoot,
            onClick = {
                scope.launch {
                    doctorBusy = true
                    val r = withContext(Dispatchers.IO) { Root.run("${FIND_DOCTOR}sh \"\$DOC\"", 45) }
                    doctorSummary = AddonRules.parseDoctorOutput((r.out + "\n" + r.err).trim())
                    doctorBusy = false
                }
            },
        ) { Text(if (doctorBusy) "Auditing…" else "Run ryu-doctor") }
    }

    // --- 4. USB Gadget Switcher ---
    var gadgetStatus by remember { mutableStateOf("") }
    var isoPath by remember { mutableStateOf("") }
    var gadgetBusy by remember { mutableStateOf(false) }

    Panel(
        "USB Gadget Switcher",
        "ConfigFS profiles: lockdown, ncm, hid, mass-storage-ro, adb",
        icon = Icons.Default.Usb,
    ) {
        if (gadgetStatus.isNotBlank()) {
            Text(gadgetStatus, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = isoPath,
            onValueChange = { isoPath = it },
            label = { Text("Read-only ISO path (for mass-storage-ro)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AddonRules.USB_GADGET_PROFILES.forEach { profile ->
                OutlinedButton(
                    enabled = !gadgetBusy && isRoot,
                    onClick = {
                        val err = AddonRules.validateUsbGadgetArgs(profile, isoPath)
                        if (err != null) {
                            gadgetStatus = err
                            return@OutlinedButton
                        }
                        scope.launch {
                            gadgetBusy = true
                            val args = if (profile == "mass-storage-ro") "set $profile ${Root.q(isoPath.trim())}" else "set $profile"
                            val r = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" $args", 20) }
                            gadgetStatus = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Switched to $profile" else "Exit ${r.code}" }
                            gadgetBusy = false
                        }
                    },
                ) { Text(profile) }
            }
        }
    }
}
