// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.common.RoninPicture
import org.froggerpro.common.HeroArt
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.DevicePulse
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

private const val RECENT_SHOWN = 5

/** One line for an environment, the same wherever it is listed. */
internal fun environmentState(s: ChrootStatus?, useProot: Boolean): String = when {
    s == null -> "Checking"
    s.error != null -> "Needs attention"
    !s.exists -> "Not installed"
    useProot -> "Ready, without root"
    s.mounted -> "Running"
    else -> "Stopped"
}

@Composable
fun HomeScreen(model: AppModel) = PageColumn {
    CommandHeroCard(model)
    val toolboxContext = LocalContext.current
    FilledTonalButton(
        onClick = { toolboxContext.startActivity(Intent(toolboxContext, ToolboxActivity::class.java)) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Kaeru Toolbox  ·  Monitor, games & routines") }
    TakeoverPanel(model)
    CrossSlotInboxCard(model)
    ControlHubCard(model)
    QuickLaunchGrid(model)
    EnvironmentsPanel(model)
    OsPostureCard(model)
    FavoritesPanel(model)
    RecentPanel(model)
    ConnectionsPanel(model)
    HealthPanel()
    if (model.rootOk.value == true) RyuLinuxPanel(model)
}

@Composable
private fun CommandHeroCard(model: AppModel) {
    val st = model.osModeStatus.value
    val isRoot = model.rootOk.value == true
    val mode = st.mode
    val accent = if (isRoot) mode.accentColor else KaeruTokens.Emerald
    val installed = Chroot.values().count { model.status[it]?.exists == true }
    val running = Chroot.values().count { model.status[it]?.mounted == true }
    val sessions = Sessions.sessions.size
    val activeRole = model.role.value
    val shape = RoundedCornerShape(14.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.cardSheenBrush())
            .border(1.dp, KaeruTokens.specularBorderBrush(accent.copy(alpha = 0.45f)), shape),
    ) {
        RoninPicture(HeroArt.DRAGON, KaeruTokens.CardSheenBottom, accent = accent)
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isRoot) mode.vectorIcon() else Icons.Default.Terminal,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(23.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (isRoot) "${mode.label} Posture" else "PRoot Workspace",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isRoot) mode.blurb else "Linux environments, Recon, and Role boards active without root.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isRoot) {
                StatusPill(
                    if (st.guard != "off") st.guard.uppercase() else mode.short,
                    accent,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroKpiTile(
                label = "Linux",
                value = if (isRoot) "$running/$installed live" else "$installed ready",
                accent = KaeruTokens.Emerald,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.ENVIRONMENTS) }
            HeroKpiTile(
                label = "Sessions",
                value = if (sessions == 0) "Idle" else "$sessions open",
                accent = KaeruTokens.Cyan,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.TERMINAL) }
            HeroKpiTile(
                label = "Role",
                value = activeRole.label.substringBefore(' '),
                accent = KaeruTokens.Violet,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.WORKSPACE) }
        }
        }
    }
}

@Composable
private fun HeroKpiTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ControlHubCard(model: AppModel) {
    val shape = RoundedCornerShape(14.dp)
    val accent = KaeruTokens.Cyan
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.cardSheenBrush())
            .border(1.dp, KaeruTokens.specularBorderBrush(accent.copy(alpha = 0.35f)), shape)
            .clickable { model.go(Page.PHONE) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MonitorHeart, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Hardware & Continuity Hub", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                Text(
                    "kaeru-doctor, YubiKey, panic dry-run, USB gadget & clipboard bridge",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill("Open", accent)
        }
    }
}

@Composable
private fun QuickLaunchGrid(model: AppModel) {
    val sessions = Sessions.sessions.size
    val activeRole = model.role.value
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(
                icon = Icons.Default.Terminal,
                title = "Terminal",
                subtitle = if (sessions == 0) "Open a shell" else "$sessions active",
                accent = KaeruTokens.Emerald,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.TERMINAL) }
            QuickTile(
                icon = Icons.Default.Build,
                title = "Role Board",
                subtitle = activeRole.label,
                accent = KaeruTokens.Violet,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.WORKSPACE) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(
                icon = Icons.Default.Radar,
                title = "Recon",
                subtitle = "Network & host scan",
                accent = KaeruTokens.Cyan,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.RECON) }
            QuickTile(
                icon = Icons.Default.Storage,
                title = "Environments",
                subtitle = "Chroots & desktops",
                accent = KaeruTokens.Amber,
                modifier = Modifier.weight(1f),
            ) { model.go(Page.ENVIRONMENTS) }
        }
    }
}

@Composable
private fun QuickTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EnvironmentsPanel(model: AppModel) = Panel(
    title = "Linux",
    subtitle = if (model.useProot && model.rootOk.value != null) "Running without root" else null,
    icon = Icons.Default.Storage,
    action = { TextButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("Manage") } },
) {
    for (c in Chroot.values()) {
        val s = model.status[c]
        val mounted = s?.mounted == true
        Row(
            Modifier.fillMaxWidth().heightIn(min = TOUCH).padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (mounted) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Terminal,
                    contentDescription = null,
                    tint = if (mounted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(c.label, style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (mounted) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            ),
                    )
                    Hint(
                        model.busy[c] ?: environmentState(s, model.useProot),
                        color = if (mounted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                s?.exists == true -> FilledTonalButton(enabled = model.busy[c] == null, onClick = { model.shell(c) }) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shell")
                }
                s != null -> TextButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("Install") }
            }
        }
    }
}

@Composable
private fun ConnectionsPanel(model: AppModel) {
    val ctx = LocalContext.current
    var adb by remember { mutableStateOf("Checking") }
    LaunchedEffect(Unit) {
        // Includes the plain TCP listener, which Android's own two settings do not show.
        val st = Blue.readDeviceState(ctx)
        adb = listOfNotNull(
            "USB".takeIf { st.adbUsb },
            "wireless".takeIf { st.adbWifi },
            st.adbListener?.let { if (it.loopbackOnly) "local TCP" else "open TCP" },
        ).joinToString(", ").let { if (it.isEmpty()) "Off on this phone" else "On: $it" }
    }
    val open = Sessions.sessions.size
    val running = Sessions.sessions.count { !it.finished.value }
    Panel {
        ActionRow("Debugging (ADB)", adb, Icons.Default.PhoneAndroid, leads = true) { model.open(Tab.DEVICES) }
        ThinDivider()
        ActionRow(
            "Terminal",
            if (open == 0) "No open sessions" else "$running running, ${open - running} finished",
            Icons.Default.Terminal,
            leads = true,
        ) { model.go(Page.TERMINAL) }
    }
}

@Composable
private fun FavoritesPanel(model: AppModel) {
    var adding by remember { mutableStateOf(false) }
    Panel(
        title = stringResource(R.string.sec_favorites),
        icon = Icons.Default.Star,
        action = { TextButton(onClick = { adding = true }) { Text(stringResource(R.string.add)) } },
    ) {
        if (model.favorites.isEmpty()) Hint("Commands you save appear here and as shortcuts on the app icon.")
        for ((i, f) in model.favorites.withIndex()) {
            CommandRow(
                title = f.title, command = f.command, where = f.chroot.label, gui = f.gui,
                onRun = { model.runFavorite(f) },
            ) {
                FavoriteMenu(model, f, first = i == 0, last = i == model.favorites.lastIndex)
            }
        }
    }
    if (adding) AddFavoriteDialog(onDismiss = { adding = false }) { c, title, cmd, gui ->
        adding = false
        model.addFavorite(c, title, cmd, gui)
    }
}

@Composable
private fun FavoriteMenu(model: AppModel, f: Fav, first: Boolean, last: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Options for ${f.title}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text("Pin to home screen") }, onClick = { open = false; model.pin(f) })
            if (!first) DropdownMenuItem({ Text("Move up") }, onClick = { open = false; model.moveFavorite(f, up = true) })
            if (!last) DropdownMenuItem({ Text("Move down") }, onClick = { open = false; model.moveFavorite(f, up = false) })
            DropdownMenuItem(
                { Text("Delete", color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; model.deleteFavorite(f) },
            )
        }
    }
}

/** "now", "5 min ago", "3 h ago", "2 d ago". */
private fun ago(at: Long): String {
    val d = System.currentTimeMillis() - at
    return when {
        at <= 0L || d < 0 -> ""
        d < 60_000L -> "now"
        d < 3_600_000L -> "${d / 60_000L} min ago"
        d < 86_400_000L -> "${d / 3_600_000L} h ago"
        else -> "${d / 86_400_000L} d ago"
    }
}

@Composable
private fun RecentPanel(model: AppModel) {
    var all by rememberSaveable { mutableStateOf(false) }
    val recent = model.recent
    if (recent.isEmpty()) return
    Panel(
        title = stringResource(R.string.sec_recent),
        action = { TextButton(onClick = { model.clearRecent() }) { Text(stringResource(R.string.clear)) } },
    ) {
        for (r in recent.take(if (all) recent.size else RECENT_SHOWN)) {
            val name = r.command.substringBefore(' ')
            CommandRow(
                title = name, command = r.command, gui = r.gui,
                where = listOf(r.chroot.label, ago(r.at)).filter { it.isNotEmpty() }.joinToString(", "),
                onRun = { if (r.gui) model.launchGui(r.chroot, name, r.command) else model.run(r.chroot, name, r.command) },
            ) {
                IconButton(onClick = { model.addFavorite(r.chroot, name, r.command, r.gui) }) {
                    Icon(Icons.Default.StarBorder, "Save $name to favorites")
                }
            }
        }
        if (recent.size > RECENT_SHOWN) {
            TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show all ${recent.size}") }
        }
    }
}

/** A saved command: tap to run it. */
@Composable
private fun CommandRow(
    title: String,
    command: String,
    where: String,
    gui: Boolean,
    onRun: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .clickable(role = SemanticsRole.Button, onClickLabel = "Run", onClick = onRun)
                .heightIn(min = TOUCH).padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val badgeTint = if (gui) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (gui) Icons.Default.DesktopWindows else Icons.Default.PlayArrow,
                    if (gui) "Graphical" else "Run",
                    Modifier.size(18.dp),
                    tint = badgeTint,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    command, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Hint(where)
            }
        }
        trailing()
    }
}

/** Battery, memory, temperature and storage. Closed by default, because it samples while it is open. */
@Composable
private fun HealthPanel() {
    val ctx = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    FoldPanel("Device health", "Battery, memory, temperature and storage", open, { open = !open }, icon = Icons.Default.MonitorHeart) {
        DevicePulse()
        var report by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            report = withContext(Dispatchers.IO) {
                val info = android.os.Debug.MemoryInfo()
                android.os.Debug.getMemoryInfo(info)
                val minutes = android.os.SystemClock.elapsedRealtime() / 60_000
                "RyuHeart uses ${info.totalPss / 1024} MiB. The phone has been on for ${minutes / 60} h ${minutes % 60} min."
            }
        }
        if (report.isNotEmpty()) Hint(report)
        TextButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) } }) { Text("Battery usage") }
    }
}

/** Bare-metal Linux in the other boot slot (shown only when kaeru-ota-guard confirms Linux on the inactive slot). */
@Composable
private fun RyuLinuxPanel(model: AppModel) {
    var probe by remember { mutableStateOf<RootTakeoverStatus?>(null) }
    LaunchedEffect(Unit) {
        probe = RootTakeover.probe()
    }
    val status = probe ?: return
    val targetSlot = LinuxSlot.target(status) ?: return

    var confirm by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Panel {
        ActionRow(
            "Restart into Ryu Linux",
            if (switching) "Switching to slot $targetSlot" else "The separate Linux system in slot $targetSlot",
            Icons.Default.RestartAlt,
            enabled = !switching,
        ) { confirm = true }
    }
    if (confirm) ConfirmDialog(
        title = "Restart into Ryu Linux?",
        text = "This switches the active boot slot to $targetSlot and restarts now. Open LUKS2 vaults are closed first, " +
            "and unsaved work or open terminal sessions are lost. To come back, use Boot Android in Linux.",
        confirm = "Restart",
        onDismiss = { confirm = false },
    ) {
        switching = true
        scope.launch {
            val res = RootTakeover.switchSlotAndReboot(status.activeSlot)
            if (!res.ok) {
                switching = false
                model.message.value = "Could not switch to Ryu Linux: ${res.err.ifBlank { res.out }}"
            }
        }
    }
}
