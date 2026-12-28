// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The Linux tab: environments and their graphical desktop. Packages are in Screens.kt, backups in Backup.kt.
package org.froggerpro.ryuheart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

private fun chrootAccent(c: Chroot): Color = when (c) {
    Chroot.BLACKARCH -> KaeruTokens.Cyan
    Chroot.KALI -> KaeruTokens.Violet
    Chroot.ALPINE -> KaeruTokens.Emerald
    Chroot.PARROT -> KaeruTokens.Amber
}

private fun chrootIcon(c: Chroot): ImageVector = when (c) {
    Chroot.BLACKARCH -> Icons.Default.Terminal
    Chroot.KALI -> Icons.Default.Security
    Chroot.ALPINE -> Icons.Default.Memory
    Chroot.PARROT -> Icons.Default.Shield
}

@Composable
private fun ObsidianStorageBar(fraction: Float, label: String, accent: Color) {
    val clamped = fraction.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "storageBar",
    )
    val barColor = if (clamped > 0.85f) KaeruTokens.Amber else accent
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            StatusPill("${(clamped * 100).toInt()}%", barColor)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
    }
}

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

    val installedCount = Chroot.values().count { model.status[it]?.exists == true }
    val mountedCount = Chroot.values().count { model.status[it]?.mounted == true }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricTile(
            label = "Installed",
            value = "$installedCount/${Chroot.values().size}",
            accent = KaeruTokens.Cyan,
            icon = Icons.Default.Storage,
            modifier = Modifier.weight(1f),
        )
        MetricTile(
            label = "Active",
            value = "$mountedCount",
            accent = if (mountedCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
            icon = Icons.Default.Terminal,
            modifier = Modifier.weight(1f),
        )
        MetricTile(
            label = "Runtime",
            value = if (useProot) "PRoot" else "Chroot",
            accent = if (useProot) KaeruTokens.Amber else KaeruTokens.Violet,
            icon = Icons.Default.Shield,
            modifier = Modifier.weight(1f),
        )
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    var showInbox by remember { mutableStateOf(false) }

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
                ObsidianStorageBar(
                    fraction = pct,
                    label = "${bytes(vault.usedBytes)} used · ${bytes(vault.freeBytes)} free",
                    accent = KaeruTokens.Emerald,
                )
                Hint("Loot & wordlists bound at /mnt/shared")
                val arrived = model.fromLinux.value
                if (arrived.isNotEmpty()) FilledTonalButton(enabled = busy == null, onClick = { showInbox = true }) {
                    Text("From Linux: ${arrived.size} file${if (arrived.size == 1) "" else "s"}")
                }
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
    if (showInbox && model.fromLinux.value.isNotEmpty()) FromLinuxDialog(model) { showInbox = false }
    if (lockConfirm) ConfirmDialog(
        "Lock Shared Vault?",
        "This unmounts any chroot running from the Shared Vault and locks p3 (ryu_shared).",
        "Lock",
        onDismiss = { lockConfirm = false },
    ) { model.lockSharedVault(force = false) }
}

@Composable
private fun FromLinuxDialog(model: AppModel, onDismiss: () -> Unit) {
    val items = model.fromLinux.value
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Files from Linux") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint("Saving moves a file out of the shared vault into this phone's Downloads, where other apps can open it.")
                for (item in items) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Hint(bytes(item.size))
                    }
                    TextButton(onClick = { model.deleteFromLinux(item) }) { Text("Delete") }
                    TextButton(onClick = { onDismiss(); model.saveFromLinux(listOf(item)) }) { Text("Save") }
                }
            }
        },
        confirmButton = { Button(onClick = { onDismiss(); model.saveFromLinux(items) }) { Text("Save all") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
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
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Emerald.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (isInit) Icons.Default.Lock else Icons.Default.LockOpen, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text(if (isInit) "Initialize Shared Vault" else "Unlock Shared Vault", fontWeight = FontWeight.SemiBold) },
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
    val accent = chrootAccent(c)
    val badgeColor = when {
        s?.error != null -> MaterialTheme.colorScheme.error
        live -> KaeruTokens.Emerald
        s?.exists == true -> accent
        else -> KaeruTokens.SlateMuted
    }
    val borderColor = when {
        s?.error != null -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
        live -> accent.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(accent.copy(alpha = if (live) 0.24f else 0.14f), accent.copy(alpha = 0.06f)),
                            ),
                        )
                        .border(1.dp, accent.copy(alpha = if (live) 0.42f else 0.24f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(chrootIcon(c), null, Modifier.size(21.dp), tint = accent)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        c.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val meta = listOfNotNull(
                        if (isShared) "Shared (A ↔ B)" else if (useProot) "PRoot" else "Chroot",
                        if (s?.exists == true && s.packages >= 0) "${s.packages} pkgs" else null,
                    ).joinToString(" · ")
                    Hint(meta)
                }
                StatusPill(environmentState(s, useProot), badgeColor)
            }

            if (busy != null) {
                Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, accent)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
            }
            when {
                s == null -> Unit
                s.error != null -> {
                    Text(s.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { model.refresh(c) }) { Text("Check again") }
                }
                !s.exists -> {
                    val info = installInfo(c, useProot)
                    Hint(info.detail)
                    Button(enabled = busy == null, onClick = { model.bootstrapChroot(c) }) { Text(info.button) }
                }
                else -> {
                    if (!useProot && s.mounted) {
                        val total = (s.fsUsedBytes + s.fsFreeBytes).coerceAtLeast(1L)
                        val pct = (s.fsUsedBytes.toFloat() / total).coerceIn(0f, 1f)
                        ObsidianStorageBar(
                            fraction = pct,
                            label = "${bytes(s.fsUsedBytes)} used · ${bytes(s.fsFreeBytes)} free",
                            accent = accent,
                        )
                    } else {
                        Hint("${bytes(s.diskBytes)} on this phone")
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
                            ManageEnvironment(model, c, s, busy, onExpand)
                        }
                    }
                }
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
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(chrootAccent(c).copy(alpha = 0.14f))
                    .border(1.dp, chrootAccent(c).copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Storage, null, tint = chrootAccent(c), modifier = Modifier.size(20.dp))
            }
        },
        title = { Text(stringResource(R.string.expand_1_s_image, c.label), fontWeight = FontWeight.SemiBold) },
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
    val accent = chrootAccent(c)

    ChrootChips(c) { c = it }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, accent.copy(alpha = if (installed) 0.40f else 0.22f)),
    ) {
        Column(
            Modifier
                .background(
                    Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.12f), Color.Transparent, Color.Transparent),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .border(1.dp, accent.copy(alpha = 0.38f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.DesktopWindows, null, tint = accent, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${c.label} desktop", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Hint(
                        when (model.displayBackend) {
                            GuiBackend.X11 -> stringResource(R.string.gui_x11_hint)
                            GuiBackend.EMBEDDED -> "Opens in RyuHeart's built-in viewer."
                            GuiBackend.VNC -> stringResource(R.string.gui_vnc_hint, Gui.port(c).toString())
                        },
                    )
                }
                StatusPill(
                    if (installed) model.displayBackend.label else "Missing",
                    if (installed) accent else KaeruTokens.SlateMuted,
                )
            }
            if (busy != null) {
                Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, accent)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
            }
            if (!installed) {
                Hint("${c.label} is not installed yet.")
                OutlinedButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("Go to Environments") }
            } else {
                ButtonFlow {
                    Button(enabled = idle, onClick = { model.startGuiX11(c) }) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Start")
                    }
                    FilledTonalButton(enabled = idle, onClick = { model.showDisplay(c) }) {
                        Icon(Icons.Default.DesktopWindows, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.show))
                    }
                    OutlinedButton(enabled = idle, onClick = { model.stopGui(c) }) {
                        Icon(Icons.Default.StopCircle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.stop))
                    }
                }
                ThinDivider()
                ButtonFlow {
                    AssistChip(
                        enabled = idle,
                        onClick = { model.guiSetupCanSkip.value = false; model.guiSetup.value = c },
                        leadingIcon = { Icon(Icons.Default.Build, null, Modifier.size(16.dp), tint = accent) },
                        label = { Text("Install or repair") },
                    )
                    AssistChip(
                        enabled = idle,
                        onClick = { model.reapplyIsoDesktop(c) },
                        leadingIcon = { Icon(Icons.Default.Palette, null, Modifier.size(16.dp), tint = KaeruTokens.Violet) },
                        label = { Text("Reset look") },
                    )
                    AssistChip(
                        enabled = idle,
                        onClick = { model.readGuiLog(c) },
                        leadingIcon = { Icon(Icons.Default.Terminal, null, Modifier.size(16.dp), tint = KaeruTokens.Cyan) },
                        label = { Text("Show logs") },
                    )
                    if (model.displayBackend.usesVncServer) {
                        AssistChip(
                            enabled = idle,
                            onClick = { model.readVncPassword(c) },
                            leadingIcon = { Icon(Icons.Default.Lock, null, Modifier.size(16.dp), tint = KaeruTokens.Amber) },
                            label = { Text("VNC password") },
                        )
                    }
                }
            }
        }
    }
    if (installed) {
        val apps = remember(c) { Gui.APPS.mapNotNull { app -> app.command(c)?.let { app to it } } }
        SectionHeader("Graphical apps", count = apps.size, accent = accent)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apps.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((app, cmd) in pair) {
                        DesktopAppTile(
                            label = app.label,
                            accent = accent,
                            enabled = idle,
                            modifier = Modifier.weight(1f),
                        ) { model.launchGui(c, app.label, cmd) }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    GuiDisplaySettingsCard(model)
}

@Composable
private fun DesktopAppTile(
    label: String,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(enabled = enabled, role = SemanticsRole.Button, onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = if (enabled) 0.14f else 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Apps,
                    contentDescription = null,
                    tint = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
