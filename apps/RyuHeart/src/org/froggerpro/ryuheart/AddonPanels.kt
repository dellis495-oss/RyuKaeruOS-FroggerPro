// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wave-2/Wave-3 RyuHeart Unified Control Hub: YubiKey status & enrollment, Cross-Slot Handoff
// & Ephemeral HMAC Clipboard Bridge, Boot Linux Intent, kaeru-doctor boot integrity audit,
// kaeru-panic status & dry-run self-test, and ConfigFS USB Gadget Switcher.
package org.froggerpro.ryuheart

import android.content.ClipboardManager
import android.hardware.usb.UsbManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

private val FIND_YUBIKEY = Root.findTool("YK", "kaeru-yubikey")
private val FIND_DOCTOR = Root.findTool("DOC", "kaeru-doctor")
private val FIND_GADGET = Root.findTool("UG", "kaeru-usb-gadget")
private val FIND_SHARED = Root.findTool("RS", "ryu-shared.sh", "/data/local/kaeru ${ChrootTools.SHARED_LOCAL_DIR}")
private val FIND_USB_LINUX = Root.findTool("UL", "kaeru-usb-linux")
private val FIND_USB_BACKUP = Root.findTool("UB", "kaeru-usb-backup")
/** Longest wait for a copy or hash of a whole Linux image from a slow USB stick. */
private const val USB_IMAGE_TIMEOUT_SEC = 3600L

/**
 * State of the "Change Linux from USB" card. It outlives the card: the install writes the Linux
 * system, so closing the group or leaving the page must neither stop it nor allow a second one.
 */
private object UsbLinuxInstall {
    var kits by mutableStateOf<List<AddonRules.UsbLinuxKit>>(emptyList())
    var kitDir by mutableStateOf("")
    var statusMsg by mutableStateOf("")
    var busy by mutableStateOf(false)
    var installing by mutableStateOf(false)
    var checkedDir by mutableStateOf("")
    var installDone by mutableStateOf(false)

    /** Runs [cmd] in the app's own scope, one at a time. */
    fun launch(cmd: String, timeoutSec: Long, install: Boolean = false, onResult: (Root.Result) -> Unit) {
        if (busy) return
        busy = true
        installing = install
        BridgeScope.launch(Dispatchers.Main) {
            try {
                onResult(Root.run("$FIND_USB_LINUX$cmd", timeoutSec))
            } finally {
                busy = false
                installing = false
            }
        }
    }
}

private val FIND_PANIC =
    "KP=''; _d='/system_ext/bin /system/bin'; " +
        "[ \"$(getprop ro.kaeru.release_hardened)\" = 1 ] || _d=\"\$_d /data/local/kaeru\"; " +
        "for _p in \$_d; do " +
        "for _n in kaeru-panic kaeru-panic.sh; do " +
        "[ -f \"\$_p/\$_n\" ] && { KP=\"\$_p/\$_n\"; break 2; }; " +
        "done; done; " +
        "[ -n \"\$KP\" ] || { echo 'kaeru-panic not installed'; exit 127; }; "

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KaeruAddonsSection(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRoot = model.rootOk.value == true


    // Hoisted state so header badges & DeviceReadinessCard stay live across collapsed groups.
    var ykStatus by remember { mutableStateOf<AddonRules.YubiKeyStatus?>(null) }
    var ykMessage by remember { mutableStateOf("") }
    var ykPass by remember { mutableStateOf("") }
    var ykBusy by remember { mutableStateOf(false) }
    var ykShowEnroll by remember { mutableStateOf(false) }
    var ykTarget by remember { mutableStateOf("ryu-shared") }
    var ykSerial by remember { mutableStateOf("") }
    var ykSlot by remember { mutableStateOf("2") }
    var ykMode by remember { mutableStateOf("hmac-sha1-composite") }
    var ykChallenge by remember { mutableStateOf("") }
    var handoffKind by remember { mutableStateOf("clipboard") }
    var handoffText by remember { mutableStateOf("") }
    var handoffMsg by remember { mutableStateOf("") }
    var clipSlot by remember { mutableStateOf("default") }
    var clipTtl by remember { mutableStateOf(AddonRules.CLIP_DEFAULT_TTL_SEC) }
    var clipOnce by remember { mutableStateOf(true) }
    var clipInput by remember { mutableStateOf("") }
    var clipMsg by remember { mutableStateOf("") }
    var clipBusy by remember { mutableStateOf(false) }
    var bootPosture by remember { mutableStateOf("normal") }
    var bootApp by remember { mutableStateOf("ryuheart") }
    var bootMsg by remember { mutableStateOf("") }
    var doctorSummary by remember { mutableStateOf<AddonRules.DoctorSummary?>(null) }
    var doctorBusy by remember { mutableStateOf(false) }
    var doctorMsg by remember { mutableStateOf("") }
    var confirmBaseline by remember { mutableStateOf(false) }
    var panicStatus by remember { mutableStateOf<AddonRules.PanicStatus?>(null) }
    var panicBusy by remember { mutableStateOf(false) }
    var gadgetState by remember { mutableStateOf<AddonRules.UsbGadgetStatus?>(null) }
    var gadgetMsg by remember { mutableStateOf("") }
    var isoPath by remember { mutableStateOf("") }
    var gadgetBusy by remember { mutableStateOf(false) }
    var backupVerifyForScore by remember { mutableStateOf<AddonRules.BackupVerifyResult?>(null) }
    var privacyBaselineJson by remember { mutableStateOf("") }

    val readiness = AddonRules.computeDeviceReadiness(
        doctor = doctorSummary,
        deadman = panicStatus,
        backupVerify = backupVerifyForScore,
        privacyBaselineJson = privacyBaselineJson.takeIf { it.isNotBlank() },
    )
    val (readinessLbl, readinessCol) = when (readiness.overallLevel) {
        "OK" -> "READY" to KaeruTokens.Emerald
        "FAIL" -> "ACTION REQ" to KaeruTokens.Crimson
        "WARN" -> "PARTIAL/WARN" to KaeruTokens.Amber
        else -> "${readiness.checkedCount}/${readiness.totalCount} CHECKED" to KaeruTokens.SlateMuted
    }
    val (usbLbl, usbCol) = if (gadgetState != null) {
        val label = gadgetState!!.activeProfileLabel
        val col = when (label) {
            "lockdown" -> KaeruTokens.Emerald
            "unavailable" -> KaeruTokens.SlateMuted
            "adb" -> KaeruTokens.Amber
            else -> KaeruTokens.Cyan
        }
        label to col
    } else {
        "USB / SLOT B" to KaeruTokens.Cyan
    }
    val (secLbl, secCol) = when {
        panicStatus?.level == "FAIL" -> panicStatus!!.stateLabel to KaeruTokens.Crimson
        ykStatus?.enrolled == true -> "KEY ENROLLED" to KaeruTokens.Emerald
        panicStatus?.level == "OK" -> panicStatus!!.stateLabel to KaeruTokens.Emerald
        else -> "STANDBY" to KaeruTokens.SlateMuted
    }
    val (contLbl, contCol) = when (backupVerifyForScore?.statusLevel) {
        "FAIL" -> "BACKUP FAIL" to KaeruTokens.Crimson
        "OK" -> "${backupVerifyForScore!!.okCount} VERIFIED" to KaeruTokens.Emerald
        else -> "HANDOFF" to KaeruTokens.Cyan
    }

    // --- Group 1: Readiness & Audit (expanded by default) ---
    AddonAccordionGroup(
        title = "Readiness & Audit",
        subtitle = "Scorecard & kaeru-doctor boot integrity audit",
        icon = Icons.Default.HealthAndSafety,
        badgeLabel = readinessLbl,
        badgeColor = readinessCol,
        defaultExpanded = true,
    ) {
        DeviceReadinessCard(
            doctor = doctorSummary,
            deadman = panicStatus,
            backupVerify = backupVerifyForScore,
            privacyBaselineJson = privacyBaselineJson,
            onPrivacyJsonChange = { privacyBaselineJson = it },
        )
    Panel(
        "kaeru-doctor Boot Audit",
        "OTA guard, SELinux, Slot B LUKS2, ryu_shared, AVB & Evil-Maid tripwire",
        icon = Icons.Default.HealthAndSafety,
        action = {
            val sum = doctorSummary
            if (sum != null) {
                val (label, color) = when (sum.statusLevel) {
                    "TAMPER" -> "TAMPER!" to KaeruTokens.Crimson
                    "FAIL" -> "${sum.failCount} FAIL" to KaeruTokens.Crimson
                    "WARN" -> "${sum.warnCount} WARN" to KaeruTokens.Amber
                    "UNKNOWN" -> "NO RESULT" to KaeruTokens.SlateMuted
                    else -> "OK" to KaeruTokens.Emerald
                }
                StatusPill(label, color)
            }
        },
    ) {
        val sum = doctorSummary
        if (sum != null && sum.tamperDetected) {
            Notice("Boot digest mismatch", "Possible Evil-Maid tampering detected. Inspect boot/vbmeta/Slot B header immediately.", Tone.BAD)
        }
        if (sum != null && sum.checks.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sum.checks.forEach { (k, v) ->
                    val col = when (v.lowercase()) {
                        "enforcing", "ok", "luks2", "unlocked", "locked", "green" -> KaeruTokens.Emerald
                        "tamper", "red", "missing", "permissive" -> KaeruTokens.Crimson
                        else -> KaeruTokens.Amber
                    }
                    StatusPill("$k: $v", col)
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (sum != null) {
            Text(
                sum.lines.take(14).joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        if (doctorMsg.isNotBlank()) Text(doctorMsg, fontSize = 11.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !doctorBusy && isRoot,
                onClick = {
                    scope.launch {
                        doctorBusy = true
                        doctorMsg = ""
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_DOCTOR}sh \"\$DOC\" check", 45) }
                        doctorSummary = AddonRules.parseDoctorOutput((r.out + "\n" + r.err).trim(), r.code)
                        doctorBusy = false
                    }
                },
            ) { Text(if (doctorBusy) "Auditing…" else "Run kaeru-doctor") }
            OutlinedButton(
                enabled = !doctorBusy && isRoot,
                onClick = { confirmBaseline = true },
            ) { Text("Save Baseline") }
        }
    }

    if (confirmBaseline) {
        AlertDialog(
            onDismissRequest = { confirmBaseline = false },
            title = { Text("Save boot digest baseline?") },
            text = {
                Text("Records current boot, vbmeta, and Slot B LUKS2 header SHA-256 digests as the trusted Evil-Maid tripwire baseline. Only run this on a verified, trusted system.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmBaseline = false
                    scope.launch {
                        doctorBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_DOCTOR}sh \"\$DOC\" baseline", 45) }
                        doctorMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Baseline saved." else "Baseline failed (${r.code})" }
                        doctorBusy = false
                    }
                }) { Text("Save Baseline") }
            },
            dismissButton = { TextButton(onClick = { confirmBaseline = false }) { Text("Cancel") } },
        )
    }

    }

    // --- Group 2: USB & Linux Switcher (expanded by default) ---
    AddonAccordionGroup(
        title = "USB & Linux Switcher",
        subtitle = "Field Kit Slot B installer, USB vault backups & gadget modes",
        icon = Icons.Default.Usb,
        badgeLabel = usbLbl,
        badgeColor = usbCol,
        defaultExpanded = true,
    ) {
        UsbLinuxInstallCard(model = model, isRoot = isRoot)
        UsbVaultBackupCard(isRoot = isRoot)
    Panel(
        "USB Gadget Switcher",
        "ConfigFS profiles: lockdown, ncm, hid, mass-storage-ro, adb",
        icon = Icons.Default.Usb,
        action = {
            val gs = gadgetState
            if (gs != null) {
                val col = when (gs.activeProfileLabel) {
                    "lockdown" -> KaeruTokens.Emerald
                    "unavailable" -> KaeruTokens.SlateMuted
                    "adb" -> KaeruTokens.Amber
                    else -> KaeruTokens.Cyan
                }
                StatusPill(gs.activeProfileLabel, col)
            }
        },
    ) {
        if (gadgetMsg.isNotBlank()) {
            Text(gadgetMsg, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = isoPath,
            onValueChange = { isoPath = it },
            label = { Text("Read-only ISO path (for mass-storage-ro)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                enabled = !gadgetBusy && isRoot,
                onClick = {
                    scope.launch {
                        gadgetBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" status", 15) }
                        if (r.ok) {
                            val gs = AddonRules.parseUsbGadgetStatus(r.out)
                            gadgetState = gs
                            gadgetMsg = "udc=${gs.udc.ifBlank { "none" }} funcs=${gs.funcs.ifBlank { "none" }}"
                        } else {
                            gadgetMsg = (r.err + "\n" + r.out).trim().ifBlank { "Exit ${r.code}" }
                        }
                        gadgetBusy = false
                    }
                },
            ) { Text("Status") }
            AddonRules.USB_GADGET_PROFILES.forEach { profile ->
                val isActive = gadgetState?.activeProfileLabel == profile
                if (isActive) {
                    Button(
                        enabled = !gadgetBusy && isRoot,
                        onClick = {
                            val err = AddonRules.validateUsbGadgetArgs(profile, isoPath)
                            if (err != null) {
                                gadgetMsg = err
                                return@Button
                            }
                            scope.launch {
                                gadgetBusy = true
                                val args = if (profile == "mass-storage-ro") "set $profile ${Root.q(isoPath.trim())}" else "set $profile"
                                val r = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" $args", 20) }
                                gadgetMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Switched to $profile" else "Exit ${r.code}" }
                                if (r.ok) {
                                    val sr = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" status", 15) }
                                    if (sr.ok) gadgetState = AddonRules.parseUsbGadgetStatus(sr.out)
                                }
                                gadgetBusy = false
                            }
                        },
                    ) { Text(profile) }
                } else {
                    OutlinedButton(
                        enabled = !gadgetBusy && isRoot,
                        onClick = {
                            val err = AddonRules.validateUsbGadgetArgs(profile, isoPath)
                            if (err != null) {
                                gadgetMsg = err
                                return@OutlinedButton
                            }
                            scope.launch {
                                gadgetBusy = true
                                val args = if (profile == "mass-storage-ro") "set $profile ${Root.q(isoPath.trim())}" else "set $profile"
                                val r = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" $args", 20) }
                                gadgetMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Switched to $profile" else "Exit ${r.code}" }
                                if (r.ok) {
                                    val sr = withContext(Dispatchers.IO) { Root.run("${FIND_GADGET}sh \"\$UG\" status", 15) }
                                    if (sr.ok) gadgetState = AddonRules.parseUsbGadgetStatus(sr.out)
                                }
                                gadgetBusy = false
                            }
                        },
                    ) { Text(profile) }
                }
            }
        }
    }

    }

    // --- Group 3: Security & Keys (collapsed by default) ---
    AddonAccordionGroup(
        title = "Security & Keys",
        subtitle = "YubiKey enrollment, duress/panic & dead-man status",
        icon = Icons.Default.Key,
        badgeLabel = secLbl,
        badgeColor = secCol,
        defaultExpanded = false,
    ) {
    Panel(
        "YubiKey Access",
        "USB-C/NFC VID 0x1050 hardware key, enrollment & ryu_shared unlock",
        icon = Icons.Default.Key,
        action = {
            val attached = runCatching {
                ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.any { it.vendorId == YubiKeyApdu.YUBICO_VID } == true
            }.getOrDefault(false)
            val enrolled = ykStatus?.enrolled == true
            val pillLabel = when {
                attached && enrolled -> "Enrolled"
                attached -> "Attached"
                enrolled -> "Standby (Enrolled)"
                else -> "Standby"
            }
            val pillColor = when {
                attached -> KaeruTokens.Emerald
                enrolled -> KaeruTokens.Amber
                else -> KaeruTokens.SlateMuted
            }
            StatusPill(pillLabel, pillColor)
        },
    ) {
        val st = ykStatus
        if (st != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(if (st.present) "USB: Present (${st.count})" else "USB: Absent", if (st.present) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                StatusPill(if (st.enrolled) "Slot ${st.slot.ifBlank { "?" }} (${st.serial})" else "Not Enrolled", if (st.enrolled) KaeruTokens.Emerald else KaeruTokens.Amber)
                StatusPill(if (st.allowUsb) "Lockdown Allow" else "Lockdown Block", if (st.allowUsb) KaeruTokens.Cyan else KaeruTokens.SlateMuted)
                StatusPill(if (st.lockOnRemove) "Lock-on-Remove" else "Stay Unlocked", if (st.lockOnRemove) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
            }
            Spacer(Modifier.height(4.dp))
        }
        if (ykMessage.isNotBlank()) {
            Text(ykMessage, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = ykPass,
            onValueChange = { ykPass = it },
            label = { Text("Base passphrase (sent via stdin only)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                enabled = !ykBusy && isRoot,
                onClick = {
                    scope.launch {
                        ykBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" status", 20) }
                        if (r.ok && r.out.isNotBlank()) {
                            ykStatus = AddonRules.parseYubiKeyStatus(r.out)
                            ykMessage = ""
                        } else {
                            ykMessage = (r.err + "\n" + r.out).trim().ifBlank { "Exit ${r.code}" }
                        }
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
                            Root.run("${FIND_YUBIKEY}sh \"\$YK\" unlock-shared", 30, stdin = pass + "\n")
                        }
                        ykMessage = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "ryu_shared unlocked" else "Unlock failed (${r.code})" }
                        ykBusy = false
                    }
                },
            ) { Text("Unlock Shared") }
            OutlinedButton(
                enabled = !ykBusy && isRoot,
                onClick = { ykShowEnroll = !ykShowEnroll },
            ) { Text(if (ykShowEnroll) "Hide Enroll" else "Enroll Key") }
        }
        if (st != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val nextAllow = if (st.allowUsb) "off" else "on"
                FilterChip(
                    selected = st.allowUsb,
                    enabled = !ykBusy && isRoot,
                    onClick = {
                        scope.launch {
                            ykBusy = true
                            val r = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" allow-usb $nextAllow", 15) }
                            ykMessage = (r.out + "\n" + r.err).trim().ifBlank { "allow-usb $nextAllow (${r.code})" }
                            val sr = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" status", 15) }
                            if (sr.ok) ykStatus = AddonRules.parseYubiKeyStatus(sr.out)
                            ykBusy = false
                        }
                    },
                    label = { Text("Allow VID 1050 in lockdown") },
                )
                val nextLock = if (st.lockOnRemove) "off" else "on"
                FilterChip(
                    selected = st.lockOnRemove,
                    enabled = !ykBusy && isRoot,
                    onClick = {
                        scope.launch {
                            ykBusy = true
                            val r = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" lock-on-remove $nextLock", 15) }
                            ykMessage = (r.out + "\n" + r.err).trim().ifBlank { "lock-on-remove $nextLock (${r.code})" }
                            val sr = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" status", 15) }
                            if (sr.ok) ykStatus = AddonRules.parseYubiKeyStatus(sr.out)
                            ykBusy = false
                        }
                    },
                    label = { Text("Lock on removal") },
                )
            }
        }
        if (ykShowEnroll) {
            Spacer(Modifier.height(6.dp))
            HorizontalDivider()
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = ykTarget,
                onValueChange = { ykTarget = it },
                label = { Text("Target (ryu-shared or vault:<name>)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = ykSerial,
                onValueChange = { ykSerial = it.filter(Char::isDigit).take(16) },
                label = { Text("YubiKey serial (numeric)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("1", "2").forEach { s ->
                    FilterChip(selected = ykSlot == s, onClick = { ykSlot = s }, label = { Text("Slot $s") })
                }
                AddonRules.YUBIKEY_MODES.forEach { m ->
                    FilterChip(
                        selected = ykMode == m,
                        onClick = { ykMode = m },
                        label = { Text(if (m.endsWith("composite")) "Composite" else "HMAC-only") },
                    )
                }
            }
            OutlinedTextField(
                value = ykChallenge,
                onValueChange = { ykChallenge = it.trim() },
                label = { Text("Challenge hex (blank = auto-generate 64 hex)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Button(
                enabled = !ykBusy && isRoot,
                onClick = {
                    val err = AddonRules.validateYubiKeyEnrollArgs(ykTarget, ykSerial, ykSlot, ykChallenge, ykMode)
                    if (err != null) {
                        ykMessage = err
                        return@Button
                    }
                    val tgt = ykTarget.trim()
                    val ser = ykSerial.trim()
                    val sl = ykSlot.trim()
                    val md = ykMode.trim()
                    val ch = ykChallenge.trim()
                    ykChallenge = ""
                    scope.launch {
                        ykBusy = true
                        val cmd = buildString {
                            append(FIND_YUBIKEY)
                            append("sh \"\$YK\" enroll ")
                            append(Root.q(tgt)).append(' ')
                            append(Root.q(ser)).append(' ')
                            append(Root.q(sl)).append(' ')
                            append(Root.q(ch)).append(' ')
                            append(Root.q(md))
                        }
                        val r = withContext(Dispatchers.IO) { Root.run(cmd, 25) }
                        ykMessage = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Enrolled." else "Enroll failed (${r.code})" }
                        if (r.ok) {
                            val sr = withContext(Dispatchers.IO) { Root.run("${FIND_YUBIKEY}sh \"\$YK\" status", 15) }
                            if (sr.ok) ykStatus = AddonRules.parseYubiKeyStatus(sr.out)
                        }
                        ykBusy = false
                    }
                },
            ) { Text("Save Enrollment") }
        }
        if (!isRoot) Hint("Needs root to run kaeru-yubikey.")
    }

    Panel(
        "Duress / Panic Self-Test",
        "Inspect kaeru-panic readiness & run a non-destructive dry-run self-test",
        icon = Icons.Default.Warning,
        action = {
            val ps = panicStatus
            if (ps != null) {
                val color = when (ps.level) {
                    "OK" -> KaeruTokens.Emerald
                    "WARN" -> KaeruTokens.Amber
                    "FAIL" -> KaeruTokens.Crimson
                    else -> KaeruTokens.SlateMuted
                }
                StatusPill(ps.stateLabel, color)
            }
        },
    ) {
        val ps = panicStatus
        if (ps != null && ps.lines.isNotEmpty()) {
            Text(
                ps.lines.take(12).joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !panicBusy && isRoot,
                onClick = {
                    scope.launch {
                        panicBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_PANIC}sh \"\$KP\" --status", 20) }
                        panicStatus = AddonRules.parsePanicStatus((r.out + "\n" + r.err).trim(), r.code)
                        panicBusy = false
                    }
                },
            ) { Text("Status") }
            OutlinedButton(
                enabled = !panicBusy && isRoot,
                onClick = {
                    scope.launch {
                        panicBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_PANIC}sh \"\$KP\" --deadman-status", 20) }
                        panicStatus = AddonRules.parsePanicStatus((r.out + "\n" + r.err).trim(), r.code)
                        panicBusy = false
                    }
                },
            ) { Text("Dead-Man") }
            Button(
                enabled = !panicBusy && isRoot,
                onClick = {
                    scope.launch {
                        panicBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_PANIC}sh \"\$KP\" --dry-run", 30) }
                        panicStatus = AddonRules.parsePanicStatus((r.out + "\n" + r.err).trim(), r.code)
                        panicBusy = false
                    }
                },
            ) { Text(if (panicBusy) "Testing…" else "Dry-Run Self-Test") }
        }
        Hint("Dry-run checks panic paths without wiping caches, closing vaults, or altering live state.")
    }

    }

    // --- Group 4: Cross-Slot Continuity (collapsed by default) ---
    AddonAccordionGroup(
        title = "Cross-Slot Continuity",
        subtitle = "Handoff, ephemeral clipboard & encrypted vault backups",
        icon = Icons.Default.SwapHoriz,
        badgeLabel = contLbl,
        badgeColor = contCol,
        defaultExpanded = false,
    ) {
    Panel(
        "Cross-Slot Continuity",
        "Auto-wiping handoff, HMAC-SHA256 ephemeral clipboard bridge & Boot Linux intent",
        icon = Icons.Default.SwapHoriz,
    ) {
        Text("Handoff Queue (TTL 5m)", fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AddonRules.HANDOFF_KINDS.sorted().forEach { k ->
                FilterChip(selected = handoffKind == k, onClick = { handoffKind = k }, label = { Text(k) })
            }
        }
        OutlinedTextField(
            value = handoffText,
            onValueChange = { handoffText = it },
            label = { Text("Text / URL to send to Linux (cleared after send)") },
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
                    handoffText = ""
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
                                // copyText sets android.content.extra.IS_SENSITIVE = true.
                                copyText(ctx, "Linux handoff", parsed.text)
                                handoffMsg = "Received ${parsed.kind} (${parsed.text.length} chars) & copied as sensitive."
                            } else {
                                handoffMsg = "Handoff expired or malformed."
                            }
                        } else {
                            handoffMsg = "No pending handoff."
                        }
                    }
                },
            ) { Text("Receive & Wipe") }
            TextButton(
                enabled = isRoot,
                onClick = {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" handoff-clear", 15) }
                        handoffMsg = if (r.ok) "Handoff cleared." else (r.err + r.out).trim().ifBlank { "Clear failed (${r.code})" }
                    }
                },
            ) { Text("Clear") }
        }
        if (handoffMsg.isNotBlank()) Text(handoffMsg, fontSize = 11.sp)

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        Text("Ephemeral Clipboard Bridge (HMAC-SHA256, 0600)", fontSize = 12.sp)
        OutlinedTextField(
            value = clipSlot,
            onValueChange = { clipSlot = it.trim() },
            label = { Text("Slot name (default)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AddonRules.CLIP_TTL_OPTIONS.forEach { sec ->
                FilterChip(selected = clipTtl == sec, onClick = { clipTtl = sec }, label = { Text("${sec}s") })
            }
            FilterChip(selected = clipOnce, onClick = { clipOnce = !clipOnce }, label = { Text("Burn on read") })
        }
        OutlinedTextField(
            value = clipInput,
            onValueChange = { clipInput = it },
            label = { Text("Secret snippet (blank = copy current clipboard)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !clipBusy && isRoot,
                onClick = {
                    val slotErr = AddonRules.validateClipSlot(clipSlot)
                    if (slotErr != null) {
                        clipMsg = slotErr
                        return@Button
                    }
                    val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    val payload = clipInput.ifBlank { clip }
                    clipInput = ""
                    if (payload.isBlank()) {
                        clipMsg = "Snippet/clipboard is empty."
                        return@Button
                    }
                    val byteLen = payload.toByteArray(Charsets.UTF_8).size
                    if (byteLen > AddonRules.MAX_CLIP_BYTES) {
                        clipMsg = "Snippet exceeds ${AddonRules.MAX_CLIP_BYTES} bytes."
                        return@Button
                    }
                    val slot = clipSlot.trim()
                    val ttl = clipTtl
                    val onceFlag = if (clipOnce) " --once" else ""
                    scope.launch {
                        clipBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run(
                                "${FIND_SHARED}sh \"\$RS\" clip-put --slot ${Root.q(slot)} --ttl $ttl --origin android$onceFlag",
                                15,
                                stdin = payload,
                            )
                        }
                        clipMsg = if (r.ok) {
                            "Stored slot '$slot' ($byteLen B, TTL ${ttl}s${if (clipOnce) ", one-shot" else ""})."
                        } else {
                            (r.err + "\n" + r.out).trim().ifBlank { "Clip store failed (${r.code})" }
                        }
                        clipBusy = false
                    }
                },
            ) { Text("Send Clip") }
            OutlinedButton(
                enabled = !clipBusy && isRoot,
                onClick = {
                    val slotErr = AddonRules.validateClipSlot(clipSlot)
                    if (slotErr != null) {
                        clipMsg = slotErr
                        return@OutlinedButton
                    }
                    val slot = clipSlot.trim()
                    val onceFlag = if (clipOnce) " --once" else ""
                    scope.launch {
                        clipBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_SHARED}sh \"\$RS\" clip-get --slot ${Root.q(slot)}$onceFlag", 15)
                        }
                        if (r.ok && r.out.isNotBlank()) {
                            val parsed = AddonRules.parseClipJson(r.out.trim(), System.currentTimeMillis() / 1000L)
                            if (parsed != null) {
                                // Explicitly marked sensitive via KaeruCommon copyText (EXTRA_IS_SENSITIVE = true).
                                copyText(ctx, "Encrypted clip", parsed.text)
                                val wiped = parsed.once || clipOnce
                                clipMsg = "Copied from ${parsed.origin} (${parsed.text.length} chars, sensitive=true${if (wiped) ", wiped" else ""})."
                            } else {
                                clipMsg = "Clip expired, invalid, or malformed."
                            }
                        } else {
                            clipMsg = (r.err).trim().ifBlank { "No snippet in slot '$slot'." }
                        }
                        clipBusy = false
                    }
                },
            ) { Text("Fetch Clip") }
            TextButton(
                enabled = !clipBusy && isRoot,
                onClick = {
                    val slotErr = AddonRules.validateClipSlot(clipSlot)
                    if (slotErr != null) {
                        clipMsg = slotErr
                        return@TextButton
                    }
                    val slot = clipSlot.trim()
                    scope.launch {
                        clipBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_SHARED}sh \"\$RS\" clip-clear --slot ${Root.q(slot)}", 15)
                        }
                        clipMsg = if (r.ok) "Slot '$slot' cleared." else (r.err + r.out).trim().ifBlank { "Clear failed (${r.code})" }
                        clipBusy = false
                    }
                },
            ) { Text("Clear") }
        }
        if (clipMsg.isNotBlank()) Text(clipMsg, fontSize = 11.sp)

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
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

        VaultBackupsCard(isRoot = isRoot, onVerifyResult = { backupVerifyForScore = it })
    }
}

@Composable
private fun AddonAccordionGroup(
    title: String,
    subtitle: String,
    icon: ImageVector,
    badgeLabel: String,
    badgeColor: Color,
    defaultExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(defaultExpanded) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.cardSheenBrush())
            .border(1.dp, KaeruTokens.specularBorderBrush(badgeColor.copy(alpha = if (expanded) 0.35f else 0.18f)), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Text(subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            StatusPill(badgeLabel, badgeColor)
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbVaultBackupCard(isRoot: Boolean) {
    val scope = rememberCoroutineScope()
    var bundles by remember { mutableStateOf<List<AddonRules.UsbVaultBackup>>(emptyList()) }
    var selectedDir by remember { mutableStateOf("") }
    var usbRoot by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf<Boolean?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }

    Panel(
        "USB Vault Backup & Restore",
        "Export & restore verified encrypted snapshots verbatim (no HMAC key copied, never decrypts)",
        icon = Icons.Default.Usb,
        action = {
            val (lbl, col) = when (verified) {
                true -> "VERIFIED" to KaeruTokens.Emerald
                false -> "FAILED" to KaeruTokens.Crimson
                null -> if (bundles.isNotEmpty()) "${bundles.size} FOUND" to KaeruTokens.Amber else "STANDBY" to KaeruTokens.SlateMuted
            }
            StatusPill(lbl, col)
        },
    ) {
        if (bundles.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                bundles.forEach { b ->
                    FilterChip(
                        selected = selectedDir == b.dir,
                        onClick = { selectedDir = b.dir; verified = null },
                        label = { Text("${b.label} (${b.snapshotCount})") },
                    )
                }
            }
        }
        OutlinedTextField(
            value = usbRoot,
            onValueChange = { usbRoot = it },
            label = { Text("USB root for export (e.g. /mnt/media_rw/USB1)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text("Optional export label (blank = UTC timestamp)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = selectedDir,
            onValueChange = { selectedDir = it; verified = null },
            label = { Text("Selected bundle dir (for Verify / Restore)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                enabled = !busy && isRoot,
                onClick = {
                    scope.launch {
                        busy = true
                        val arg = usbRoot.trim().takeIf { it.isNotEmpty() }?.let { " --usb-root ${Root.q(it)}" }.orEmpty()
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_USB_BACKUP}sh \"\$UB\" --list$arg", 20) }
                        bundles = AddonRules.parseUsbBackupList(r.out)
                        if (bundles.isNotEmpty() && selectedDir.isBlank()) selectedDir = bundles.first().dir
                        statusMsg = if (bundles.isNotEmpty()) {
                            "Found ${bundles.size} USB backup bundle(s)."
                        } else {
                            (r.err + "\n" + r.out).trim().ifBlank { "No USB vault backup bundles found." }
                        }
                        busy = false
                    }
                },
            ) { Text("Scan USB Backups") }
            OutlinedButton(
                enabled = !busy && isRoot && selectedDir.isNotBlank(),
                onClick = {
                    val dir = selectedDir.trim()
                    if (!dir.startsWith("/") || ".." in dir) {
                        statusMsg = "Bundle path must be absolute without '..'"
                        return@OutlinedButton
                    }
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_USB_BACKUP}sh \"\$UB\" --verify ${Root.q(dir)}", 900) }
                        // Only for the bundle that was checked: the field may have changed meanwhile.
                        if (selectedDir.trim() == dir) verified = r.ok && "VERIFY_OK" in r.out
                        statusMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Bundle verified." else "Verify failed (${r.code})" }
                        busy = false
                    }
                },
            ) { Text("Verify") }
            Button(
                enabled = !busy && isRoot && usbRoot.isNotBlank(),
                onClick = {
                    val u = usbRoot.trim()
                    if (!u.startsWith("/") || ".." in u) {
                        statusMsg = "USB root must be absolute without '..'"
                        return@Button
                    }
                    val lblErr = AddonRules.validateBackupLabel(label)
                    if (lblErr != null) { statusMsg = lblErr; return@Button }
                    val lblArg = label.trim().takeIf { it.isNotEmpty() }?.let { " --label ${Root.q(it)}" }.orEmpty()
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_USB_BACKUP}sh \"\$UB\" --export --src /data/local/ryu-shared/backups --usb ${Root.q(u)}$lblArg", 900)
                        }
                        statusMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Exported." else "Export failed (${r.code})" }
                        busy = false
                    }
                },
            ) { Text("Export Snapshots to USB") }
            OutlinedButton(
                enabled = !busy && isRoot && selectedDir.isNotBlank(),
                onClick = {
                    val dir = selectedDir.trim()
                    if (!dir.startsWith("/") || ".." in dir) {
                        statusMsg = "Bundle path must be absolute without '..'"
                        return@OutlinedButton
                    }
                    confirmRestore = true
                },
            ) { Text("Restore from USB") }
        }
        if (statusMsg.isNotBlank()) {
            Text(statusMsg, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        if (!isRoot) Hint("Needs root to run kaeru-usb-backup.")
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore snapshots from USB?") },
            text = {
                Text(
                    "Verifies and restores encrypted snapshots verbatim from:\n\n" +
                        selectedDir.trim() +
                        "\n\ninto /data/local/ryu-shared/backups without overwriting existing files."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmRestore = false
                    val dir = selectedDir.trim()
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_USB_BACKUP}sh \"\$UB\" --restore ${Root.q(dir)} --dst /data/local/ryu-shared/backups", 900)
                        }
                        statusMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Restored." else "Restore failed (${r.code})" }
                        busy = false
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceReadinessCard(
    doctor: AddonRules.DoctorSummary?,
    deadman: AddonRules.PanicStatus?,
    backupVerify: AddonRules.BackupVerifyResult?,
    privacyBaselineJson: String,
    onPrivacyJsonChange: (String) -> Unit,
) {
    val score = AddonRules.computeDeviceReadiness(
        doctor = doctor,
        deadman = deadman,
        backupVerify = backupVerify,
        privacyBaselineJson = privacyBaselineJson.takeIf { it.isNotBlank() },
    )
    Panel(
        "Device Readiness Scorecard",
        "Results of the checks run on this page, plus a pasted privacy report (${score.checkedCount}/${score.totalCount} checked)",
        icon = Icons.Default.HealthAndSafety,
        action = {
            val (label, col) = when (score.overallLevel) {
                "OK" -> "READY" to KaeruTokens.Emerald
                "FAIL" -> "ACTION REQ" to KaeruTokens.Crimson
                "WARN" -> "PARTIAL/WARN" to KaeruTokens.Amber
                else -> "UNCHECKED" to KaeruTokens.SlateMuted
            }
            StatusPill(label, col)
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            score.items.forEach { item ->
                val col = when (item.level) {
                    "OK" -> KaeruTokens.Emerald
                    "WARN" -> KaeruTokens.Amber
                    "FAIL" -> KaeruTokens.Crimson
                    else -> KaeruTokens.SlateMuted
                }
                StatusPill("${item.name}: ${item.detail}", col)
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = privacyBaselineJson,
            onValueChange = onPrivacyJsonChange,
            label = { Text("Optional KaeruPrivacyAudit report (Copy Drift JSON)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbLinuxInstallCard(model: AppModel, isRoot: Boolean) {
    val st = UsbLinuxInstall
    val kits = st.kits
    val selectedKitDir = st.kitDir
    val busy = st.busy
    val dryRunOk = st.checkedDir.isNotEmpty() && st.checkedDir == selectedKitDir.trim()
    var confirmInstall by remember { mutableStateOf(false) }

    Panel(
        "Change Linux from USB",
        "Scan, verify & install a ryu-field-kit-v1 Linux bundle to Slot B (Android stays untouched)",
        icon = Icons.Default.Usb,
        action = {
            val (lbl, col) = when {
                st.installing -> "INSTALLING" to KaeruTokens.Amber
                st.installDone -> "INSTALLED" to KaeruTokens.Emerald
                dryRunOk -> "PREFLIGHT OK" to KaeruTokens.Cyan
                kits.isNotEmpty() -> "${kits.size} FOUND" to KaeruTokens.Amber
                else -> "STANDBY" to KaeruTokens.SlateMuted
            }
            StatusPill(lbl, col)
        },
    ) {
        if (kits.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                kits.forEach { k ->
                    FilterChip(
                        selected = selectedKitDir == k.dir,
                        enabled = !busy,
                        onClick = { st.kitDir = k.dir; st.checkedDir = ""; st.installDone = false },
                        label = { Text("${k.distro} (${k.kitId})") },
                    )
                }
            }
        }
        OutlinedTextField(
            value = selectedKitDir,
            enabled = !busy,
            onValueChange = { st.kitDir = it; st.checkedDir = ""; st.installDone = false },
            label = { Text("Field-kit path (/mnt/media_rw/.../KaeruOS/field-kit)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                enabled = !busy && isRoot,
                onClick = {
                    st.launch("sh \"\$UL\" --list", 20) { r ->
                        st.kits = AddonRules.parseUsbLinuxKits(r.out)
                        if (st.kits.isNotEmpty() && st.kitDir.isBlank()) st.kitDir = st.kits.first().dir
                        st.statusMsg = if (st.kits.isNotEmpty()) {
                            "Found ${st.kits.size} Linux field kit(s)."
                        } else {
                            (r.err + "\n" + r.out).trim().ifBlank { "No Linux field kits found on USB." }
                        }
                    }
                },
            ) { Text("Scan USB Kits") }
            OutlinedButton(
                enabled = !busy && isRoot && selectedKitDir.isNotBlank(),
                onClick = {
                    val err = AddonRules.validateUsbKitPath(selectedKitDir)
                    if (err != null) { st.statusMsg = err; return@OutlinedButton }
                    val dir = selectedKitDir.trim()
                    st.launch("sh \"\$UL\" --verify ${Root.q(dir)}", USB_IMAGE_TIMEOUT_SEC) { r ->
                        st.statusMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Kit verified." else "Verify failed (${r.code})" }
                    }
                },
            ) { Text("Verify Kit") }
            OutlinedButton(
                enabled = !busy && isRoot && selectedKitDir.isNotBlank(),
                onClick = {
                    val err = AddonRules.validateUsbKitPath(selectedKitDir)
                    if (err != null) { st.statusMsg = err; return@OutlinedButton }
                    val dir = selectedKitDir.trim()
                    st.launch("sh \"\$UL\" --install ${Root.q(dir)} --dry-run", USB_IMAGE_TIMEOUT_SEC) { r ->
                        st.checkedDir = if (r.ok && "DRY_RUN=OK" in r.out) dir else ""
                        st.statusMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Dry-run OK." else "Preflight failed (${r.code})" }
                    }
                },
            ) { Text("Dry-Run Preflight") }
            Button(
                enabled = !busy && isRoot && dryRunOk && selectedKitDir.isNotBlank(),
                onClick = { confirmInstall = true },
            ) { Text("Install Linux to Slot B") }
            if (st.installDone) {
                Button(onClick = { model.go(Page.HOME) }) { Text("Go to Home to start Linux") }
            }
        }
        if (st.statusMsg.isNotBlank()) {
            Text(st.statusMsg, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        if (!isRoot) Hint("Needs root to run kaeru-usb-linux.")
    }

    if (confirmInstall) {
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text("Install Linux to Slot B?") },
            text = {
                Text(
                    "Replaces ryu_linux and the inactive Linux boot slot using the verified USB Field Kit:\n\n" +
                        selectedKitDir.trim() +
                        "\n\nYour active Android slot stays untouched. Keep the device powered and USB connected until verification completes."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmInstall = false
                    val dir = selectedKitDir.trim()
                    st.statusMsg = "Installing. Keep RyuHeart open and the USB drive connected."
                    st.launch("sh \"\$UL\" --install ${Root.q(dir)}", 3 * USB_IMAGE_TIMEOUT_SEC, install = true) { r ->
                        st.installDone = r.ok && "INSTALL_OK" in r.out
                        val out = (r.out + "\n" + r.err).trim()
                        st.statusMsg = when {
                            st.installDone -> out
                            r.code == 124 -> "$out\nThe Linux system may be incomplete. Install again before starting it."
                            else -> out.ifBlank { "Install failed (${r.code})" }
                        }
                    }
                }) { Text("Install Now") }
            },
            dismissButton = { TextButton(onClick = { confirmInstall = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultBackupsCard(
    isRoot: Boolean,
    onVerifyResult: (AddonRules.BackupVerifyResult) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var backupApp by remember { mutableStateOf("kaeru-pass") }
    var srcPath by remember { mutableStateOf("") }
    var keepText by remember { mutableStateOf("5") }
    var snapshots by remember { mutableStateOf<List<AddonRules.BackupSnapshot>>(emptyList()) }
    var verifyResult by remember { mutableStateOf<AddonRules.BackupVerifyResult?>(null) }
    var backupMsg by remember { mutableStateOf("") }
    var backupBusy by remember { mutableStateOf(false) }
    var confirmPrune by remember { mutableStateOf(false) }

    Panel(
        "Vault Backups & Snapshots",
        "HMAC-SHA256 authenticated encrypted snapshots in ryu_shared/backups (0600)",
        icon = Icons.Default.Storage,
        action = {
            val vr = verifyResult
            if (vr != null) {
                val (label, col) = when (vr.statusLevel) {
                    "FAIL" -> "${vr.failCount} FAIL" to KaeruTokens.Crimson
                    "EMPTY" -> "Empty" to KaeruTokens.SlateMuted
                    else -> "${vr.okCount} OK" to KaeruTokens.Emerald
                }
                StatusPill(label, col)
            }
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AddonRules.BACKUP_APPS.forEach { app ->
                FilterChip(
                    selected = backupApp == app,
                    onClick = { backupApp = app; verifyResult = null; snapshots = emptyList() },
                    label = { Text(app.removePrefix("kaeru-")) },
                )
            }
        }
        OutlinedTextField(
            value = srcPath,
            onValueChange = { srcPath = it },
            label = { Text("Encrypted snapshot source file (absolute path)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                enabled = !backupBusy && isRoot,
                onClick = {
                    val appErr = AddonRules.validateBackupApp(backupApp)
                    val pathErr = AddonRules.validateBackupSourcePath(srcPath)
                    if (appErr != null || pathErr != null) {
                        backupMsg = appErr ?: pathErr.orEmpty()
                        return@Button
                    }
                    val app = backupApp
                    val path = srcPath.trim()
                    scope.launch {
                        backupBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_SHARED}sh \"\$RS\" backup-put --app ${Root.q(app)} --origin android --file ${Root.q(path)}", 45)
                        }
                        backupMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Snapshot saved." else "Snapshot failed (${r.code})" }
                        if (r.ok) {
                            val lr = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" backup-list --app ${Root.q(app)}", 20) }
                            if (lr.ok) snapshots = AddonRules.parseBackupList(lr.out)
                        }
                        backupBusy = false
                    }
                },
            ) { Text("Create Snapshot") }
            OutlinedButton(
                enabled = !backupBusy && isRoot,
                onClick = {
                    val app = backupApp
                    scope.launch {
                        backupBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" backup-list --app ${Root.q(app)}", 20) }
                        if (r.ok) {
                            snapshots = AddonRules.parseBackupList(r.out)
                            backupMsg = "Found ${snapshots.size} snapshot(s) for $app."
                        } else {
                            backupMsg = (r.err + "\n" + r.out).trim().ifBlank { "List failed (${r.code})" }
                        }
                        backupBusy = false
                    }
                },
            ) { Text("List") }
            OutlinedButton(
                enabled = !backupBusy && isRoot,
                onClick = {
                    val app = backupApp
                    scope.launch {
                        backupBusy = true
                        val r = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" backup-verify --app ${Root.q(app)}", 45) }
                        val vr = AddonRules.parseBackupVerify((r.out + "\n" + r.err).trim(), r.code)
                        verifyResult = vr
                        onVerifyResult(vr)
                        backupMsg = vr.lines.takeLast(3).joinToString("\n")
                        backupBusy = false
                    }
                },
            ) { Text("Verify All") }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = keepText,
            onValueChange = { keepText = it.filter(Char::isDigit).take(4) },
            label = { Text("Retain newest N snapshots (1-1000)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            enabled = !backupBusy && isRoot && AddonRules.validateBackupKeep(keepText) != null,
            onClick = { confirmPrune = true },
        ) { Text("Prune Old Snapshots") }
        if (snapshots.isNotEmpty()) {
            Text(
                snapshots.take(8).joinToString("\n") { s ->
                    "${s.id} | ${s.origin} | ${s.bytes}B | ${s.sha256.take(12)}… | ${s.createdAt}"
                },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        if (backupMsg.isNotBlank()) Text(backupMsg, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        if (!isRoot) Hint("Needs root to access ryu_shared/backups.")
    }

    if (confirmPrune) {
        val keepN = AddonRules.validateBackupKeep(keepText) ?: 1
        AlertDialog(
            onDismissRequest = { confirmPrune = false },
            title = { Text("Prune $backupApp snapshots?") },
            text = { Text("Keeps the newest $keepN snapshot(s) and shreds/deletes any older ones for $backupApp.") },
            confirmButton = {
                Button(onClick = {
                    confirmPrune = false
                    val app = backupApp
                    scope.launch {
                        backupBusy = true
                        val r = withContext(Dispatchers.IO) {
                            Root.run("${FIND_SHARED}sh \"\$RS\" backup-prune --app ${Root.q(app)} --keep $keepN", 30)
                        }
                        backupMsg = (r.out + "\n" + r.err).trim().ifBlank { if (r.ok) "Pruned." else "Prune failed (${r.code})" }
                        if (r.ok) {
                            val lr = withContext(Dispatchers.IO) { Root.run("${FIND_SHARED}sh \"\$RS\" backup-list --app ${Root.q(app)}", 20) }
                            if (lr.ok) snapshots = AddonRules.parseBackupList(lr.out)
                        }
                        backupBusy = false
                    }
                }) { Text("Prune") }
            },
            dismissButton = { TextButton(onClick = { confirmPrune = false }) { Text("Cancel") } },
        )
    }
}
