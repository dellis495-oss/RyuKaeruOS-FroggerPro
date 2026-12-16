// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun ChrootPicker(selected: Chroot, onSelect: (Chroot) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (c in Chroot.values()) {
            FilterChip(selected = c == selected, onClick = { onSelect(c) }, label = { Text(c.label) })
        }
    }
}

// ---------------------------------------------------------------- Chroots

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChrootsScreen(model: AppModel) {
    val useProot = model.useProot
    var hw by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var hwTick by remember { mutableStateOf(0) }
    var expandTarget by remember { mutableStateOf<Pair<Chroot, Long>?>(null) }
    LaunchedEffect(hwTick, model.rootOk.value) {
        if (model.rootOk.value == true) {
            val r = Root.run(
                "echo \"##wifi\"; ls /sys/class/net 2>/dev/null | grep -E '^(wlan|wlx|ra|ath)' | tr '\\n' ' '; echo; " +
                    "echo \"##serial\"; ls /dev/ttyUSB* /dev/ttyACM* 2>/dev/null | tr '\\n' ' '; echo; " +
                    "echo \"##gadget\"; ls /config/usb_gadget/g1/configs/b.1 2>/dev/null | grep -v '^strings$' | tr '\\n' ' '; echo; " +
                    "echo \"##hid\"; ls /dev/hidg* 2>/dev/null | tr '\\n' ' '; echo",
                10,
            )
            val m = linkedMapOf<String, String>()
            var k = ""
            for (line in r.out.lines()) {
                if (line.startsWith("##")) k = line.drop(2)
                else if (k.isNotEmpty() && line.isNotBlank()) m[k] = line.trim()
            }
            hw = listOf(
                "Wi-Fi ifaces" to (m["wifi"].orEmpty().ifBlank { "none" }),
                "USB Serial" to (m["serial"].orEmpty().ifBlank { "none attached" }),
                "USB Gadget" to (m["gadget"].orEmpty().ifBlank { "none active" }),
                "HID devices" to (m["hid"].orEmpty().ifBlank { "inactive" }),
            )
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.chroot_images), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                model.toolsDir.value?.let {
                    Text(stringResource(R.string.scripts_1_s, it), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(enabled = !model.stoppingSessions.value, onClick = { model.stopAllSessions() }) {
                Text(stringResource(R.string.kill_all_sessions))
            }
            TextButton(onClick = { model.refreshAll(); hwTick++ }) { Text(stringResource(R.string.refresh_all)) }
        }
        Spacer(Modifier.height(10.dp))
        val installedCount = Chroot.values().count { model.status[it]?.exists == true }
        val mountedCount = Chroot.values().count { model.status[it]?.mounted == true }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Mounted", "$mountedCount/${Chroot.values().size}", if (mountedCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
            MetricTile("Installed", "$installedCount", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
            MetricTile("Runtime", if (useProot) "PROOT" else "ROOT", if (useProot) KaeruTokens.Amber else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        GuiDisplaySettingsCard(model)
        NetHunterArsenalCard(model)
        SectionHeader("Linux Environments", count = Chroot.values().size, accent = KaeruTokens.Emerald)
        Spacer(Modifier.height(8.dp))
        if (model.rootOk.value == false) {
            NonRootShizukuCard(model)
        }
        val allMissing = !useProot && Chroot.values().all { model.status[it]?.exists == false }
        if (allMissing) {
            Card(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.first_time_chroot_setup), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.no_chroot_images_installed_yet_tap_boots),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        for (c in Chroot.values()) {
            val s = model.status[c]
            val busy = model.busy[c] ?: if (model.isCheckingStatus(c)) "Checking" else null
            val mounted = s?.mounted == true
            Card(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (mounted) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(c.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        val badgeBg = when {
                            s == null -> MaterialTheme.colorScheme.surfaceContainerHigh
                            !s.exists -> MaterialTheme.colorScheme.errorContainer
                            mounted -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                        val badgeFg = when {
                            s == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            !s.exists -> MaterialTheme.colorScheme.onErrorContainer
                            mounted -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val badgeText = when {
                            s == null -> "CHECKING"
                            !s.exists -> "MISSING"
                            useProot -> "PROOT READY"
                            mounted -> "MOUNTED"
                            else -> "STOPPED"
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            when (s?.desktopState) {
                                "iso" -> Text(
                                    "ISO READY",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = KaeruTokens.Emerald,
                                    modifier = Modifier
                                        .background(KaeruTokens.Emerald.copy(alpha = 0.16f), androidx.compose.foundation.shape.RoundedCornerShape(50))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                "base" -> Text(
                                    "BASE XFCE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = KaeruTokens.Amber,
                                    modifier = Modifier
                                        .background(KaeruTokens.Amber.copy(alpha = 0.16f), androidx.compose.foundation.shape.RoundedCornerShape(50))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeFg,
                                modifier = Modifier
                                    .background(badgeBg, androidx.compose.foundation.shape.RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (busy != null) {
                        Text(busy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    when {
                        s == null -> Text("Checking image status\u2026", style = MaterialTheme.typography.bodySmall)
                        s.error != null -> Text(s.error, color = MaterialTheme.colorScheme.error)
                        !s.exists -> {
                            Text(stringResource(R.string.no_image_at_1_s, s.imagePath), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val desc = if (!useProot) {
                                when (c) {
                                    Chroot.ALPINE -> "Starts minimal (8G sparse) · official Alpine 3.21.3 (~4 MB, SHA-256 verified) + core tools."
                                    Chroot.KALI -> "Starts minimal (16G sparse) · official Kali NetHunter Minimal (~120 MB, SHA-256 verified). Expand to 64G anytime."
                                    Chroot.BLACKARCH -> "Starts minimal (16G sparse) · Arch Linux ARM (~790 MB, MD5 verified) + BlackArch repo. Expand to 64G/96G anytime."
                                    Chroot.PARROT -> "Starts at 32G sparse · official Parrot core arm64 image from Docker Hub (~190 MB, pinned digest, SHA-256 verified)."
                                }
                            } else {
                                when (c) {
                                    Chroot.ALPINE -> "Rootless PRoot · official Alpine 3.21.3 (~4 MB, SHA-256 verified) + core tools · auto-sized to free storage."
                                    Chroot.KALI -> "Rootless PRoot · official Kali NetHunter Minimal (~120 MB, SHA-256 verified) · runs with zero root."
                                    Chroot.BLACKARCH -> "Rootless PRoot · Arch Linux ARM (~790 MB, MD5 verified) + BlackArch repo · runs with zero root."
                                    Chroot.PARROT -> "Rootless PRoot · official Parrot core arm64 image (~190 MB, pinned digest, SHA-256 verified) · runs with zero root."
                                }
                            }
                            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        else -> {
                            if (!useProot) {
                                Line("Image", "${bytes(s.imageBytes)} sparse (${bytes(s.diskBytes)} on disk)")
                                Line("Mount", if (s.mounted) "${s.mountPoint} (${s.binds} binds)" else "not mounted")
                                if (s.mounted) {
                                    val total = (s.fsUsedBytes + s.fsFreeBytes).coerceAtLeast(1L)
                                    val frac = (s.fsUsedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    Line("Space", "${bytes(s.fsUsedBytes)} used / ${bytes(s.fsFreeBytes)} free")
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    )
                                    if (s.packages >= 0) Line("Packages", s.packages.toString())
                                }
                            } else {
                                Line("Mode", "Rootless PRoot (userspace, no root needed)")
                                Line("Disk", "${bytes(s.diskBytes)} used (${bytes(s.fsFreeBytes)} free)")
                                if (s.packages >= 0) Line("Packages", s.packages.toString())
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    var manageOpen by rememberSaveable(c.id) { mutableStateOf(false) }
                    if (s != null && !s.exists) {
                        val btnLabel = when (c) {
                            Chroot.ALPINE -> "Bootstrap Alpine (4 MB)"
                            Chroot.KALI -> "Bootstrap Kali Minimal (120 MB)"
                            Chroot.BLACKARCH -> "Bootstrap BlackArch (790 MB)"
                            Chroot.PARROT -> "Bootstrap Parrot (190 MB)"
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = busy == null,
                                onClick = { model.bootstrapChroot(c) },
                            ) { Text(btnLabel) }
                            TextButton(onClick = { model.refresh(c) }) { Text(stringResource(R.string.refresh)) }
                        }
                    } else {
                        // Primary action bar: Shell + Start in GUI (authentic ISO desktop) + quick Show / Reset + Manage drawer.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Button(enabled = busy == null, onClick = { model.shell(c) }) {
                                Icon(Icons.Default.Terminal, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.shell))
                            }
                            Button(
                                enabled = busy == null,
                                onClick = { model.startGuiX11(c) },
                            ) {
                                Icon(Icons.Default.DesktopWindows, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (useProot) "GUI (VNC)" else stringResource(R.string.start_in_gui))
                            }
                            OutlinedButton(
                                enabled = busy == null,
                                onClick = { model.showDisplay(c) },
                            ) { Text(stringResource(R.string.show)) }
                            OutlinedButton(
                                enabled = busy == null,
                                onClick = { model.stopGui(c) },
                            ) { Text(stringResource(R.string.reset_gui)) }
                            TextButton(onClick = { manageOpen = !manageOpen }) {
                                Text(if (manageOpen) "Hide tools" else "Manage")
                                Icon(
                                    if (manageOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                )
                            }
                        }
                        if (manageOpen) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(6.dp))
                            Text("Desktop & ISO Look", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                AssistChip(
                                    enabled = busy == null,
                                    onClick = { model.guiSetupCanSkip.value = false; model.guiSetup.value = c },
                                    label = { Text("Install / Repair ISO Desktop") },
                                )
                                AssistChip(
                                    enabled = busy == null,
                                    onClick = { model.reapplyIsoDesktop(c) },
                                    label = { Text("Re-apply ISO Look") },
                                )
                                AssistChip(
                                    enabled = busy == null,
                                    onClick = { model.readGuiLog(c) },
                                    label = { Text("View GUI Logs") },
                                )
                                if (model.displayBackend == GuiBackend.VNC) {
                                    AssistChip(
                                        enabled = busy == null,
                                        onClick = { model.readVncPassword(c) },
                                        label = { Text("VNC Password") },
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("Image & Packages", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Emerald)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!useProot) {
                                    if (mounted) {
                                        OutlinedButton(onClick = { model.unmount(c, force = false) }) {
                                            Text(if (c == Chroot.KALI) "Unbind" else "Unmount")
                                        }
                                    } else {
                                        OutlinedButton(onClick = { model.mount(c) }) { Text(stringResource(R.string.mount)) }
                                    }
                                }
                                OutlinedButton(enabled = busy == null, onClick = { model.terminal(c, "${c.label} update", Pkg.update(c)) }) { Text(stringResource(R.string.update)) }
                                OutlinedButton(enabled = busy == null, onClick = { model.terminal(c, "Trim ${c.label}", Pkg.trimStorage(c)) }) { Text("Trim storage") }
                                OutlinedButton(enabled = busy == null, onClick = { model.terminal(c, "${c.label} basics", Basics.installCmd(c)) }) { Text(stringResource(R.string.install_basics)) }
                                if (c == Chroot.BLACKARCH) {
                                    OutlinedButton(enabled = busy == null, onClick = { model.terminal(c, "Rate Mirrors", Pkg.rateMirrors()) }) { Text(stringResource(R.string.rate_mirrors)) }
                                    OutlinedButton(enabled = busy == null, onClick = { model.terminal(c, "Fix Keys", Pkg.fixPacmanKeys()) }) { Text(stringResource(R.string.fix_keys)) }
                                }
                                if (!useProot && s != null && s.exists) {
                                    val curGb = s.imageBytes / (1024L * 1024L * 1024L)
                                    if (curGb < 90L) {
                                        OutlinedButton(enabled = busy == null, onClick = { expandTarget = c to curGb }) {
                                            Text(if (curGb < 60L) "Expand → 64G" else "Expand…")
                                        }
                                    }
                                }
                                if (useProot) {
                                    var confirmRemove by remember(c) { mutableStateOf(false) }
                                    OutlinedButton(enabled = busy == null, onClick = { confirmRemove = true }) { Text(stringResource(R.string.remove)) }
                                    if (confirmRemove) {
                                        AlertDialog(
                                            onDismissRequest = { confirmRemove = false },
                                            title = { Text("Remove ${c.label}?") },
                                            text = { Text("Deletes the rootless ${c.label} rootfs directory and all tools installed inside it.") },
                                            confirmButton = {
                                                Button(
                                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                                    onClick = { confirmRemove = false; model.deleteProotChroot(c) },
                                                ) { Text(stringResource(R.string.remove)) }
                                            },
                                            dismissButton = {
                                                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.cancel)) }
                                            },
                                        )
                                    }
                                }
                                TextButton(onClick = { model.refresh(c) }) { Text(stringResource(R.string.refresh)) }
                            }
                        }
                    }
                    if (s != null && s.exists) {
                        Spacer(Modifier.height(6.dp))
                        EverythingButton(model, c)
                    }
                    if (c == Chroot.PARROT && s != null && s.exists && !useProot) {
                        Spacer(Modifier.height(6.dp))
                        ParrotPrivacyCard(model)
                    }
                    if (c == Chroot.PARROT && s != null && s.exists && useProot) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.parrot_tor_needs_root),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        UsbOtgHostCard(model)
        UsbBackupCard(model)
        if (hw.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.usb_wireless_hardware), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    for ((k, v) in hw) Line(k, v)
                }
            }
        }
        Text(
            if (!useProot)
                "Kali's image stays mounted at the NetHunter path; Unbind only removes /proc, /dev and the other binds."
            else
                "Rootless PRoot stores Linux rootfs folders in app storage and grows automatically with your device's free space.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    expandTarget?.let { (c, curGb) ->
        val options = listOf(32, 64, 96).filter { it > curGb }
        AlertDialog(
            onDismissRequest = { expandTarget = null },
            title = { Text(stringResource(R.string.expand_1_s_image, c.label)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.current_sparse_image_1_sg_expanding_safe, curGb, c.label),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (gb in options) {
                            val label = when (gb) {
                                64 -> "64G (Recommended)"
                                96 -> "96G (Full BlackArch)"
                                else -> "${gb}G"
                            }
                            if (gb == 64) {
                                Button(onClick = { expandTarget = null; model.expandChroot(c, gb) }) { Text(label) }
                            } else {
                                OutlinedButton(onClick = { expandTarget = null; model.expandChroot(c, gb) }) { Text(label) }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { expandTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Line(k: String, v: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(k, Modifier.width(80.dp), fontWeight = FontWeight.SemiBold)
        Text(v, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

// ---------------------------------------------------------------- Tools

@OptIn(ExperimentalMaterial3Api::class)
/**
 * Picker state that starts on BlackArch but, until the user picks one, follows the first mounted
 * chroot once statuses load, so Tools/Pkgs don't open on an empty, stopped chroot.
 */
@Composable
private fun rememberActiveChroot(model: AppModel): androidx.compose.runtime.MutableState<Chroot> {
    val chroot = rememberSaveable { mutableStateOf(Chroot.BLACKARCH) }
    var userPicked by rememberSaveable { mutableStateOf(false) }
    val mounted = Chroot.values().filter { model.status[it]?.mounted == true }
    androidx.compose.runtime.LaunchedEffect(mounted) {
        if (!userPicked && mounted.isNotEmpty() && chroot.value !in mounted) chroot.value = mounted.first()
    }
    return remember {
        object : androidx.compose.runtime.MutableState<Chroot> by chroot {
            override var value: Chroot
                get() = chroot.value
                set(v) { userPicked = true; chroot.value = v }
        }
    }
}

@Composable
fun ToolsScreen(model: AppModel) {
    var chroot by rememberActiveChroot(model)
    var query by model.toolQuery // KAERU bridge: hoisted so ACTION_TOOL can preset it
    var runTool by remember { mutableStateOf<Tool?>(null) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val list = model.tools[chroot].orEmpty()

    Column(Modifier.fillMaxSize()) {
        ChrootPicker(chroot) { chroot = it }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text(stringResource(R.string.search_1_s_tools, list.size)) },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { model.indexTools(chroot) }) {
                Text(stringResource(if (list.isEmpty()) R.string.tools_index else R.string.tools_reindex))
            }
        }
        model.busy[chroot]?.let {
            Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        }
        model.toolsError[chroot]?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (list.isEmpty() && model.busy[chroot] == null) {
            // A stopped chroot can't be indexed: offer Mount first instead of a dead-end Index.
            val mounted = model.status[chroot]?.mounted == true
            val needsBootstrap = model.useProot && !mounted
            org.froggerpro.common.EmptyStateCard(
                icon = if (mounted) Icons.Default.Search else Icons.Default.Storage,
                title = if (needsBootstrap) "${chroot.label} is not installed"
                        else stringResource(if (mounted) R.string.tools_empty_title else R.string.tools_not_mounted_title, chroot.label),
                subtitle = if (mounted) stringResource(R.string.no_tool_index_yet_tap_index_to_read_the, chroot.label)
                           else if (needsBootstrap) "Bootstrap the environment from Chroots to index its tools."
                           else stringResource(R.string.tools_not_mounted_body, chroot.label),
                actionLabel = stringResource(if (mounted) R.string.tools_index else if (needsBootstrap) R.string.nav_chroots else R.string.mount),
                onAction = {
                    when {
                        mounted -> model.indexTools(chroot)
                        needsBootstrap -> model.tab.value = Tab.CHROOTS
                        else -> model.mount(chroot)
                    }
                },
                modifier = Modifier.padding(16.dp),
            )
        }

        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) list else list.filter {
            it.pkg.lowercase().contains(q) || it.description.lowercase().contains(q) || it.commands.any { c -> c.lowercase().contains(q) }
        }
        val grouped = filtered.flatMap { t -> t.categories.map { it to t } }
            .groupBy({ it.first }, { it.second }).toSortedMap()
        // While searching, tools whose package or command is exactly the query come first.
        val exact = if (q.isEmpty()) emptyList()
            else filtered.filter { it.pkg.lowercase() == q || it.commands.any { c -> c.lowercase() == q } }
        val byCat = if (exact.isEmpty()) grouped
            else LinkedHashMap<String, List<Tool>>().apply { put("best match", exact); putAll(grouped) }

        LazyColumn(Modifier.fillMaxSize()) {
            for ((cat, tools) in byCat) {
                val open = expanded[cat] ?: q.isNotEmpty()
                item(key = "cat-$cat") {
                    Row(
                        Modifier.fillMaxWidth().clickable { expanded[cat] = !open }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(cat, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${tools.size}", style = MaterialTheme.typography.bodySmall)
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    HorizontalDivider()
                }
                if (open) {
                    items(tools, key = { "$cat/${it.pkg}" }) { t ->
                        Column(
                            Modifier.fillMaxWidth().clickable { runTool = t }.padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                        ) {
                            Text(t.pkg, fontWeight = FontWeight.SemiBold)
                            if (t.description.isNotEmpty()) {
                                Text(t.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (t.commands.isNotEmpty()) {
                                Text(t.commands.take(6).joinToString("  "), style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    runTool?.let { t ->
        RunDialog(
            chroot, t, model.vars,
            onDismiss = { runTool = null },
            onFavorite = { cmd, gui -> model.addFavorite(chroot, t.pkg, cmd, gui) },
            onGui = { cmd -> runTool = null; model.launchGui(chroot, t.pkg, cmd) },
        ) { cmd ->
            runTool = null
            model.run(chroot, t.pkg, cmd)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RunDialog(
    chroot: Chroot,
    t: Tool,
    vars: Map<String, String>,
    onDismiss: () -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onGui: (String) -> Unit,
    onRun: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val names = t.commands.ifEmpty { listOf(t.pkg) }
    var pages by remember(t) { mutableStateOf<List<TldrPage>?>(null) }
    var sel by remember(t) { mutableStateOf(names.first()) }
    var cmd by remember(t) { mutableStateOf(if (t.commands.isNotEmpty()) "${names.first()} --help" else "") }
    val help = remember(t) { mutableStateMapOf<String, String>() }
    var helpFor by remember(t) { mutableStateOf<String?>(null) }

    LaunchedEffect(t) {
        val p = Tldr.forTool(ctx, t)
        pages = p
        // Start on a command that has examples, if the main one has none.
        if (p.none { it.name == sel }) p.firstOrNull { it.name in names }?.let { sel = it.name }
    }
    val page = pages?.firstOrNull { it.name == sel }
    // No examples for this command: show its own usage text instead.
    LaunchedEffect(sel, pages) {
        if (pages != null && page == null && sel in t.commands && sel !in help) helpFor = sel
    }
    LaunchedEffect(helpFor) {
        val h = helpFor ?: return@LaunchedEffect
        if (h !in help) help[h] = ToolHelp.get(chroot, h, ctx)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t.pkg) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                if (t.description.isNotEmpty()) Text(t.description, style = MaterialTheme.typography.bodyMedium)
                if (t.commands.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.no_command_found_in_usr_bin_for_this_pac), style = MaterialTheme.typography.bodySmall)
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.commands), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in t.commands.take(24)) {
                            val hasPage = pages?.any { it.name == c } == true
                            FilterChip(
                                selected = c == sel,
                                onClick = { sel = c; cmd = "$c --help" },
                                label = { Text(if (hasPage) "$c \u2022" else c) },
                            )
                        }
                    }
                    // tldr subcommand pages (nxc-smb -> "nxc smb").
                    val subs = pages.orEmpty().filter { it.name !in t.commands }
                    if (subs.isNotEmpty()) {
                        Text(stringResource(R.string.more_examples), style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (p in subs) {
                                val inv = Tldr.invocation(p.name, t.commands)
                                FilterChip(selected = p.name == sel, onClick = { sel = p.name; cmd = "$inv --help" }, label = { Text(inv) })
                            }
                        }
                    }
                }

                if (pages == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                } else if (page != null) {
                    Spacer(Modifier.height(8.dp))
                    for (line in page.summary) {
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.examples_tap_to_use), style = MaterialTheme.typography.labelMedium)
                    for (ex in page.examples) ExampleRow(ex) { cmd = Tldr.toShell(ex.command) }
                    Text(Tldr.CREDIT, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }

                if (sel in t.commands && pages != null) {
                    val h = help[sel]
                    Spacer(Modifier.height(8.dp))
                    if (h == null) {
                        if (helpFor == sel) {
                            Text("Reading $sel --help\u2026", style = MaterialTheme.typography.labelMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        } else {
                            TextButton(onClick = { helpFor = sel }) { Text(stringResource(R.string.show_1_s_help, sel)) }
                        }
                    } else {
                        Text(stringResource(R.string.s_1_s_help, sel), style = MaterialTheme.typography.labelMedium)
                        Text(
                            h, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, softWrap = false,
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cmd, onValueChange = { cmd = it }, label = { Text(stringResource(R.string.run_in_1_s_as_root, chroot.label)) },
                    supportingText = { if ('<' in cmd && '>' in cmd) Text(stringResource(R.string.replace_the_placeholders_before_running)) },
                    trailingIcon = {
                        IconButton(enabled = cmd.isNotBlank(), onClick = { onFavorite(cmd, false) }) {
                            Icon(Icons.Default.StarBorder, "Add to Quick favorites")
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onRun(cmd) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (Vars.canFill(cmd, vars)) {
                        TextButton(onClick = { cmd = Vars.fill(cmd, vars) }) { Text(stringResource(R.string.fill_from_variables)) }
                    }
                    TextButton(enabled = cmd.isNotBlank(), onClick = { onGui(cmd) }) { Text(stringResource(R.string.run_on_display)) }
                }
            }
        },
        confirmButton = { Button(onClick = { onRun(cmd) }) { Text(stringResource(R.string.run)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ExampleRow(ex: TldrExample, onPick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shown = remember(ex) {
        buildAnnotatedString {
            var i = 0
            for (m in Tldr.PLACEHOLDER.findAll(ex.command)) {
                append(ex.command.substring(i, m.range.first))
                withStyle(SpanStyle(color = accent, fontStyle = FontStyle.Italic)) { append(Tldr.display(m.value)) }
                i = m.range.last + 1
            }
            append(ex.command.substring(i))
        }
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onPick).padding(vertical = 6.dp)) {
        if (ex.description.isNotEmpty()) Text(ex.description, style = MaterialTheme.typography.bodySmall)
        Text(
            shown, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp),
        )
    }
}

// ---------------------------------------------------------------- Packages

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PackagesScreen(model: AppModel) {
    var chroot by rememberActiveChroot(model)
    var names by rememberSaveable { mutableStateOf("") }
    var pickCategory by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ChrootPicker(chroot) { chroot = it }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.everything_runs_as_root_inside_1_s_in_a, chroot.label),
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))

            Text(stringResource(R.string.update), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.terminal(chroot, "${chroot.label} update", Pkg.update(chroot)) }) {
                    Text(
                        when {
                            chroot.usesPacman -> "pacman -Syu"
                            chroot.usesApk -> "apk update && apk upgrade"
                            else -> "apt update && full-upgrade"
                        }
                    )
                }
                if (chroot.usesPacman) {
                    OutlinedButton(onClick = { model.terminal(chroot, "Rate Mirrors", Pkg.rateMirrors()) }) {
                        Text(stringResource(R.string.rate_mirrors))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            Text(stringResource(R.string.install_or_remove_by_name), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = names, onValueChange = { names = it }, singleLine = true,
                placeholder = { Text(stringResource(R.string.package_names_space_separated)) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = names.isNotBlank(), onClick = {
                    val trimmed = names.trim()
                    if (Pkg.quotePackages(trimmed) == null) {
                        model.message.value = "Invalid package name(s). Use space-separated package names (letters, digits, . + _ : @ = -)."
                    } else {
                        model.terminal(chroot, "install", Pkg.install(chroot, trimmed))
                    }
                }) { Text(stringResource(R.string.install)) }
                OutlinedButton(enabled = names.isNotBlank(), onClick = {
                    val trimmed = names.trim()
                    if (Pkg.quotePackages(trimmed) == null) {
                        model.message.value = "Invalid package name(s). Use space-separated package names (letters, digits, . + _ : @ = -)."
                    } else {
                        model.terminal(chroot, "remove", Pkg.remove(chroot, trimmed))
                    }
                }) { Text(stringResource(R.string.remove)) }
            }
            Spacer(Modifier.height(16.dp))

            Text(stringResource(R.string.install_a_whole_category), style = MaterialTheme.typography.titleMedium)
            Text(
                when (chroot) {
                    Chroot.BLACKARCH -> "BlackArch groups: installs every tool that resolves on aarch64 (ba-resolve + ba-install), skipping the rest."
                    Chroot.ALPINE -> "Curated Alpine Linux bundles (core, net, recon, privacy, dev, audit), installed via apk."
                    Chroot.PARROT -> "Parrot metapackages (parrot-tools-*, parrot-meta-crypto/privacy), installed with apt."
                    Chroot.KALI -> "Kali metapackages (kali-tools-*), installed with apt."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { pickCategory = true; model.loadCategories(chroot) }) { Text(stringResource(R.string.choose_category)) }
            Spacer(Modifier.height(16.dp))

            Text(stringResource(R.string.problems), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { model.terminal(chroot, "repair", Pkg.repair(chroot)) }) {
                    Text(
                        when {
                            chroot.usesPacman -> "Remove pacman lock"
                            chroot.usesApk -> "Repair apk (apk fix)"
                            else -> "Fix dpkg (dpkg --configure -a)"
                        }
                    )
                }
                if (chroot.usesPacman) {
                    OutlinedButton(onClick = { model.terminal(chroot, "Fix Keys", Pkg.fixPacmanKeys()) }) {
                        Text(stringResource(R.string.fix_keys_pacman_key))
                    }
                }
            }
            OutlinedButton(onClick = { model.terminal(chroot, "failed", Pkg.showFailed(chroot)) }) {
                Text(
                    when {
                        chroot.usesPacman -> "Show unresolvable / failed tools"
                        chroot.usesApk -> "Audit Alpine packages"
                        else -> "Show held / broken packages"
                    }
                )
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { model.indexTools(chroot) }) { Text(stringResource(R.string.re_index_tools_after_installing)) }
        }
    }

    if (pickCategory) {
        val cats = model.categories[chroot]
        AlertDialog(
            onDismissRequest = { pickCategory = false },
            title = { Text(stringResource(R.string.s_1_s_categories, chroot.label)) },
            text = {
                if (cats == null || model.busy[chroot] != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (cats.isEmpty()) {
                    Text(stringResource(R.string.none_found_run_an_update_first))
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(cats) { cat ->
                            Text(cat, Modifier.fillMaxWidth().clickable {
                                pickCategory = false
                                model.terminal(chroot, cat, Pkg.installCategory(chroot, cat))
                            }.padding(vertical = 10.dp), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickCategory = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}
