// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The Linux tab: environments and their graphical desktop. Packages are in Screens.kt, backups in Backup.kt.
package org.froggerpro.ryuheart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

private data class Install(val button: String, val detail: String)

/** What a first install downloads. Every image is checked against a published hash. */
private fun installInfo(c: Chroot, useProot: Boolean): Install {
    val (size, source, disk) = when (c) {
        Chroot.ALPINE -> Triple("4 MB", "Official Alpine 3.21.3 with core tools", "8 GB")
        Chroot.KALI -> Triple("120 MB", "Official Kali NetHunter Minimal", "16 GB")
        Chroot.BLACKARCH -> Triple("790 MB", "Arch Linux ARM with the BlackArch repository", "16 GB")
        Chroot.PARROT -> Triple("190 MB", "Official Parrot core image from Docker Hub", "32 GB")
    }
    val check = if (c == Chroot.BLACKARCH) "MD5" else "SHA-256"
    val storage = if (useProot) "Runs without root and uses app storage as it grows."
    else "The image can grow to $disk and takes space only as you fill it. You can expand it later."
    return Install("Install ${c.label} ($size)", "$source, checked with $check. $storage")
}

@Composable
fun EnvironmentsScreen(model: AppModel) = PageColumn {
    var expand by remember { mutableStateOf<Pair<Chroot, Long>?>(null) }
    var stopAll by remember { mutableStateOf(false) }
    val useProot = model.useProot

    Row(Modifier.fillMaxWidth()) {
        FilledTonalButton(onClick = { model.refreshAll() }) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Refresh")
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(enabled = !model.stoppingSessions.value, onClick = { stopAll = true }) {
            Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(6.dp))
            Text("Stop all")
        }
    }
    if (model.rootOk.value == true && model.toolsDir.value == null) Notice(
        "Linux tools not found", "RyuHeart has root, but its Linux scripts are missing from this ROM.", Tone.WARN,
    )
    if (model.rootOk.value == false) {
        NonRootShizukuCard(model)
        LanAccessNotice("Tools that run without root need it to reach other devices on your network.")
    }
    if (!useProot) SharedVaultPanel(model)
    for (c in Chroot.values()) EnvironmentPanel(model, c) { expand = c to it }
    Hint(
        if (useProot) "Without root, each environment is a folder in this app's storage. Uninstalling RyuHeart deletes it."
        else "Kali's image always stays mounted for NetHunter. Unbind only detaches /proc, /dev and similar folders.",
    )

    expand?.let { (c, gb) -> ExpandDialog(model, c, gb) { expand = null } }
    if (stopAll) ConfirmDialog(
        "Stop everything?", "This closes all terminal sessions and Linux desktops. Running commands are interrupted.",
        "Stop", onDismiss = { stopAll = false },
    ) { model.stopAllSessions() }
}

@Composable
private fun SharedVaultPanel(model: AppModel) {
    val vault = model.sharedVault.value ?: return
    val busy = model.sharedVaultBusy.value
    var promptMode by remember { mutableStateOf<Boolean?>(null) } // true = init, false = unlock
    var lockConfirm by remember { mutableStateOf(false) }

    val (pillLabel, pillColor, tone) = when {
        vault.error != null -> Triple("Error", MaterialTheme.colorScheme.error, Tone.BAD)
        vault.unlocked -> Triple("Unlocked", KaeruTokens.Emerald, Tone.GOOD)
        vault.locked -> Triple("Locked", KaeruTokens.Amber, Tone.WARN)
        vault.uninitialized -> Triple("Setup needed", KaeruTokens.Cyan, null)
        else -> Triple("Not partitioned", MaterialTheme.colorScheme.onSurfaceVariant, null)
    }
    Panel(
        title = "Shared Vault (Slot A ↔ B)",
        subtitle = if (vault.unlocked && vault.chroots.isNotEmpty()) {
            "Shared images: ${vault.chroots.sorted().joinToString(", ")}"
        } else {
            "LUKS2 encrypted p3 partition (ryu_shared)"
        },
        icon = if (vault.unlocked) Icons.Default.LockOpen else Icons.Default.Lock,
        tone = tone,
        action = { StatusPill(pillLabel, pillColor) },
    ) {
        if (busy != null) {
            Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when {
            vault.error != null -> {
                Text(vault.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextButton(enabled = busy == null, onClick = { model.refreshSharedVault() }) { Text("Check again") }
            }
            vault.unlocked -> {
                val total = (vault.usedBytes + vault.freeBytes).coerceAtLeast(1L)
                val pct = (vault.usedBytes.toFloat() / total).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(pct)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (pct > 0.85f) KaeruTokens.Amber else KaeruTokens.Emerald),
                    )
                }
                Hint("${bytes(vault.usedBytes)} used · ${bytes(vault.freeBytes)} free · loot & wordlists bound at /mnt/shared")
                ButtonFlow {
                    OutlinedButton(enabled = busy == null, onClick = { lockConfirm = true }) {
                        Icon(Icons.Default.Lock, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Lock")
                    }
                    TextButton(enabled = busy == null, onClick = { model.refreshSharedVault() }) { Text("Refresh") }
                }
            }
            vault.locked -> {
                Hint("Unlock to mount live chroot images, loot, and wordlists shared with Ryu Linux (Slot B).")
                ButtonFlow {
                    Button(enabled = busy == null, onClick = { promptMode = false }) {
                        Icon(Icons.Default.LockOpen, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Unlock Vault")
                    }
                }
            }
            vault.uninitialized -> {
                Hint("p3 (ryu_shared, ~25 GB) is ready. Initialize it with a LUKS2 passphrase shared between Android and Linux.")
                ButtonFlow {
                    Button(enabled = busy == null, onClick = { promptMode = true }) {
                        Icon(Icons.Default.Lock, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Initialize 25 GB Vault")
                    }
                }
            }
            else -> {
                Hint(vault.reason ?: "Reflash Slot B with the 3-partition ryu_linux layout to enable shared encrypted storage.")
            }
        }
    }

    promptMode?.let { isInit ->
        SharedVaultPassphraseDialog(
            isInit = isInit,
            onDismiss = { promptMode = null },
            onSubmit = { pass ->
                promptMode = null
                if (isInit) model.initSharedVault(pass) else model.unlockSharedVault(pass)
            },
        )
    }
    if (lockConfirm) ConfirmDialog(
        "Lock Shared Vault?",
        "This unmounts any chroot running from the Shared Vault and locks p3 (ryu_shared).",
        "Lock",
        onDismiss = { lockConfirm = false },
    ) { model.lockSharedVault(force = false) }
}

@Composable
private fun SharedVaultPassphraseDialog(
    isInit: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val valid = if (isInit) pass.length >= 12 && pass == confirm else pass.isNotEmpty()
    val error = when {
        !isInit -> null
        pass.isNotEmpty() && pass.length < 12 -> "Use at least 12 characters."
        confirm.isNotEmpty() && pass != confirm -> "Passphrases do not match."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isInit) "Initialize Shared Vault" else "Unlock Shared Vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(
                    if (isInit) "Encrypts p3 (ryu_shared, ~25 GB) with LUKS2. Use the same passphrase on Android and Linux."
                    else "Enter the LUKS2 passphrase for ryu_shared.",
                )
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isInit) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("Confirm passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = { onSubmit(pass) }) {
                Text(if (isInit) "Initialize" else "Unlock")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun EnvironmentPanel(model: AppModel, c: Chroot, onExpand: (Long) -> Unit) {
    val useProot = model.useProot
    val s = model.status[c]
    val busy = model.busy[c] ?: if (model.isCheckingStatus(c)) "Checking" else null
    var manage by rememberSaveable(c.id) { mutableStateOf(false) }
    val live = s?.exists == true && s.mounted
    val isShared = s?.imagePath?.startsWith("/data/local/ryu-shared/") == true

    Panel(
        title = c.label,
        subtitle = listOfNotNull(
            if (isShared) "Shared (A ↔ B)" else null,
            if (s?.exists == true && s.packages >= 0) "${s.packages} packages" else null,
        ).joinToString(" · ").ifEmpty { null },
        icon = if (live) Icons.Default.Terminal else Icons.Default.Storage,
        tone = if (s?.error != null) Tone.BAD else if (live) Tone.GOOD else null,
        action = {
            StatusPill(
                environmentState(s, useProot),
                when {
                    s?.error != null -> MaterialTheme.colorScheme.error
                    live -> KaeruTokens.Emerald
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
    ) {
        if (busy != null) {
            Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when {
            s == null -> return@Panel
            s.error != null -> {
                Text(s.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { model.refresh(c) }) { Text("Check again") }
                return@Panel
            }
            !s.exists -> {
                val info = installInfo(c, useProot)
                Hint(info.detail)
                Button(enabled = busy == null, onClick = { model.bootstrapChroot(c) }) { Text(info.button) }
                return@Panel
            }
        }
        val status = checkNotNull(s)
        if (!useProot && status.mounted) {
            val total = (status.fsUsedBytes + status.fsFreeBytes).coerceAtLeast(1L)
            val pct = (status.fsUsedBytes.toFloat() / total).coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(pct)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (pct > 0.85f) KaeruTokens.Amber else KaeruTokens.Emerald),
                )
            }
            Hint("${bytes(status.fsUsedBytes)} used · ${bytes(status.fsFreeBytes)} free (${(pct * 100).toInt()}%)")
        } else {
            Hint("${bytes(status.diskBytes)} on this phone")
        }
        ButtonFlow {
            Button(enabled = busy == null, onClick = { model.shell(c) }) {
                Icon(Icons.Default.Terminal, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.shell))
            }
            FilledTonalButton(enabled = busy == null, onClick = { model.startGuiX11(c) }) {
                Icon(Icons.Default.DesktopWindows, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Desktop")
            }
            TextButton(onClick = { manage = !manage }) {
                Text(if (manage) "Less" else "More")
                Icon(if (manage) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
        }
        AnimatedVisibility(visible = manage) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ManageEnvironment(model, c, status, busy, onExpand)
            }
        }
    }
}

@Composable
private fun ManageEnvironment(model: AppModel, c: Chroot, s: ChrootStatus, busy: String?, onExpand: (Long) -> Unit) {
    val idle = busy == null
    var remove by remember { mutableStateOf(false) }
    var migrateConfirm by remember { mutableStateOf(false) }
    val isShared = s.imagePath.startsWith("/data/local/ryu-shared/")
    val canMigrate = !model.useProot && s.exists && !isShared && model.sharedVault.value?.unlocked == true
    ThinDivider()
    if (!model.useProot) {
        FactRow("Image", "${bytes(s.imageBytes)} maximum, ${bytes(s.diskBytes)} used")
        FactRow("Location", if (isShared) "Shared Vault (Slot A ↔ B)" else "Local (/data/local/chroots)")
        FactRow("Mounted at", if (s.mounted) s.mountPoint else "Not mounted")
    }
    ButtonFlow {
        if (!model.useProot) {
            if (s.mounted) OutlinedButton(enabled = idle, onClick = { model.unmount(c, force = false) }) {
                Text(if (c == Chroot.KALI) "Unbind" else "Unmount")
            } else OutlinedButton(enabled = idle, onClick = { model.mount(c) }) { Text(stringResource(R.string.mount)) }
        }
        OutlinedButton(enabled = idle, onClick = { model.terminal(c, "${c.label} update", Pkg.update(c)) }) { Text(stringResource(R.string.update)) }
        OutlinedButton(enabled = idle, onClick = { model.terminal(c, "${c.label} basics", Basics.installCmd(c)) }) { Text(stringResource(R.string.install_basics)) }
        OutlinedButton(enabled = idle, onClick = { model.terminal(c, "Trim ${c.label}", Pkg.trimStorage(c)) }) { Text("Trim storage") }
        if (c == Chroot.BLACKARCH) {
            OutlinedButton(enabled = idle, onClick = { model.terminal(c, "Rate Mirrors", Pkg.rateMirrors()) }) { Text(stringResource(R.string.rate_mirrors)) }
            OutlinedButton(enabled = idle, onClick = { model.terminal(c, "Fix Keys", Pkg.fixPacmanKeys()) }) { Text(stringResource(R.string.fix_keys)) }
        }
        val gb = s.imageBytes / (1024L * 1024L * 1024L)
        if (!model.useProot && gb < 90L) OutlinedButton(enabled = idle, onClick = { onExpand(gb) }) { Text("Expand image") }
        if (canMigrate) OutlinedButton(enabled = idle, onClick = { migrateConfirm = true }) {
            Icon(Icons.Default.SwapHoriz, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Move to Shared Vault")
        }
        if (model.useProot) OutlinedButton(enabled = idle, onClick = { remove = true }) {
            Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error)
        }
    }
    EverythingButton(model, c)
    if (c == Chroot.PARROT) {
        if (model.useProot) Hint(stringResource(R.string.parrot_tor_needs_root)) else ParrotPrivacyCard(model)
    }
    if (migrateConfirm) ConfirmDialog(
        "Move ${c.label} to Shared Vault?",
        "Copies ${c.label}.img into the encrypted p3 partition (ryu_shared), verifies it with e2fsck, and removes the local copy so both Android and Linux share one live image.",
        "Move",
        onDismiss = { migrateConfirm = false },
    ) { model.migrateToSharedVault(c) }
    if (remove) ConfirmDialog(
        "Remove ${c.label}?", "This deletes ${c.label}, its tools and any files you kept inside it.",
        "Remove", danger = true, onDismiss = { remove = false },
    ) { model.deleteProotChroot(c) }
}

@Composable
private fun ExpandDialog(model: AppModel, c: Chroot, currentGb: Long, onClose: () -> Unit) {
    val options = listOf(32, 64, 96).filter { it > currentGb }
    var size by remember { mutableStateOf(options.firstOrNull { it == 64 } ?: options.firstOrNull()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.expand_1_s_image, c.label)) },
        text = {
            androidx.compose.foundation.layout.Column {
                Hint(stringResource(R.string.current_sparse_image_1_sg_expanding_safe, currentGb, c.label))
                for (gb in options) ChoiceRow(
                    "$gb GB", if (gb == 96) "Room for every BlackArch tool" else "", selected = gb == size,
                ) { size = gb }
            }
        },
        confirmButton = {
            Button(enabled = size != null, onClick = { onClose(); size?.let { model.expandChroot(c, it) } }) { Text("Expand") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Starts a Linux desktop or a single graphical app, and sets how they are shown. */
@Composable
fun DesktopScreen(model: AppModel) = PageColumn {
    var c by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val busy = model.busy[c]
    val installed = model.status[c]?.exists == true
    val idle = busy == null && installed
    ChrootChips(c) { c = it }
    Panel(
        title = "${c.label} desktop",
        subtitle = when (model.displayBackend) {
            GuiBackend.X11 -> stringResource(R.string.gui_x11_hint)
            GuiBackend.EMBEDDED -> "Opens in RyuHeart's own viewer. No other app is needed."
            GuiBackend.VNC -> stringResource(R.string.gui_vnc_hint, Gui.port(c).toString())
        },
        icon = Icons.Default.DesktopWindows,
    ) {
        if (busy != null) {
            Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (!installed) {
            Hint("${c.label} is not installed yet.")
            OutlinedButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("Go to Environments") }
        } else {
            ButtonFlow {
                Button(enabled = idle, onClick = { model.startGuiX11(c) }) { Text("Start") }
                OutlinedButton(enabled = idle, onClick = { model.showDisplay(c) }) { Text(stringResource(R.string.show)) }
                OutlinedButton(enabled = idle, onClick = { model.stopGui(c) }) { Text(stringResource(R.string.stop)) }
            }
            ThinDivider()
            ButtonFlow {
                AssistChip(enabled = idle, onClick = { model.guiSetupCanSkip.value = false; model.guiSetup.value = c }, label = { Text("Install or repair") })
                AssistChip(enabled = idle, onClick = { model.reapplyIsoDesktop(c) }, label = { Text("Reset look") })
                AssistChip(enabled = idle, onClick = { model.readGuiLog(c) }, label = { Text("Show logs") })
                if (model.displayBackend.usesVncServer) {
                    AssistChip(enabled = idle, onClick = { model.readVncPassword(c) }, label = { Text("VNC password") })
                }
            }
        }
    }
    if (installed) Panel("Graphical apps", "Each opens on ${c.label}'s display.") {
        ButtonFlow {
            for (app in Gui.APPS) {
                val cmd = app.command(c) ?: continue
                AssistChip(enabled = idle, onClick = { model.launchGui(c, app.label, cmd) }, label = { Text(app.label) })
            }
        }
    }
    GuiDisplaySettingsCard(model)
}
