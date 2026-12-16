// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun Picker(selected: Chroot, onSelect: (Chroot) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in Chroot.values()) FilterChip(selected = c == selected, onClick = { onSelect(c) }, label = { Text(c.label) })
    }
}

/** Workspace section title: accent bar, small caps, optional count and trailing action. */
@Composable
private fun Section(title: String, count: Int? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(
            Modifier.width(3.dp).height(14.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = androidx.compose.ui.unit.TextUnit(1f, androidx.compose.ui.unit.TextUnitType.Sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (count != null && count > 0) {
            Spacer(Modifier.width(6.dp))
            StatusPill("$count", MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** "now", "5m", "3h", "2d" for the Recent list. */
private fun ago(at: Long): String {
    val d = System.currentTimeMillis() - at
    return when {
        at <= 0L || d < 0 -> ""
        d < 60_000L -> "now"
        d < 3_600_000L -> "${d / 60_000L}m"
        d < 86_400_000L -> "${d / 3_600_000L}h"
        else -> "${d / 86_400_000L}d"
    }
}

@Composable
private fun Mono(s: String, maxLines: Int = 2) = Text(
    s, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickScreen(model: AppModel) {
    var guiChroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    var adding by remember { mutableStateOf(false) }
    var showUtils by remember { mutableStateOf(false) }
    var newVar by rememberSaveable { mutableStateOf("") }
    // Red Teamer: the engine workspace (favorites/GUI/recent/variables) collapses under the board.
    var wsExpanded by rememberSaveable { mutableStateOf(model.red.active() == null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        HealthPanel(model)
        OsPostureCard(model)
        RolePicker(model)
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = { showUtils = true },
                leadingIcon = { Icon(Icons.Default.Build, null) },
                label = { Text("Offline Utilities · CIDR · Codec · Hash · Defang") },
            )
        }
        when (model.role.value) {
            Role.RED -> { RedBoard(model); if (model.red.openTargetId.value == null) RedQuickTools(model) } // then the collapsible Workspace below
            Role.BLUE -> { BlueQuick(model); return@Column }
            Role.DARK -> { DarkQuick(model); return@Column }
            Role.OSINT -> { OsintQuick(model); return@Column }
            Role.MOBILE -> { MobileQuick(model); return@Column }
            Role.WIRELESS -> { WirelessQuick(model); return@Column }
            Role.HARDWARE -> { HardwareQuick(model); return@Column }
            else -> { RoleQuick(model); return@Column }
        }
        // -------------------------------------------------- collapsible workspace
        Section(stringResource(R.string.red_workspace)) {
            TextButton(onClick = { wsExpanded = !wsExpanded }) {
                Text(stringResource(if (wsExpanded) R.string.hide else R.string.show))
            }
        }
        if (wsExpanded) {
        // ------------------------------------------------------------ favorites
        Section(stringResource(R.string.sec_favorites), count = model.favorites.size) {
            TextButton(onClick = { adding = true }) { Text(stringResource(R.string.add)) }
        }
        if (model.favorites.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.StarBorder,
                title = stringResource(R.string.fav_empty_title),
                subtitle = stringResource(R.string.fav_empty_body),
                actionLabel = stringResource(R.string.add),
                onAction = { adding = true },
            )
        }
        for ((i, f) in model.favorites.withIndex()) {
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.fillMaxWidth().clickable { model.runFavorite(f) }.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (f.gui) Icon(Icons.Default.DesktopWindows, "GUI", Modifier.padding(end = 6.dp), tint = MaterialTheme.colorScheme.secondary)
                        Text(f.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        StatusPill(f.chroot.label, MaterialTheme.colorScheme.primary, Modifier.padding(horizontal = 6.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Mono(f.command)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { model.pin(f) }) { Icon(Icons.Default.PushPin, "Pin to home screen") }
                        if (i > 0) IconButton(onClick = { model.moveFavorite(f, up = true) }) { Icon(Icons.Default.ArrowUpward, "Move up") }
                        else if (model.favorites.size > 1) IconButton(onClick = { model.moveFavorite(f, up = false) }) {
                            Icon(Icons.Default.ArrowDownward, "Move down")
                        }
                        IconButton(onClick = { model.deleteFavorite(f) }) { Icon(Icons.Default.Delete, "Delete") }
                        Button(onClick = { model.runFavorite(f) }, modifier = Modifier.padding(start = 4.dp)) {
                            Icon(Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.run))
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------ GUI tools
        Section(stringResource(R.string.sec_graphical_tools))
        GuiDisplaySettingsCard(model)
        val backend = model.displayBackend
        Text(
            when (backend) {
                GuiBackend.X11 -> stringResource(R.string.gui_x11_hint)
                GuiBackend.EMBEDDED -> "Built-in RyuHeart Viewer (loopback 127.0.0.1:${Gui.port(guiChroot)}) — zero external X11 or VNC app required."
                GuiBackend.VNC -> stringResource(R.string.gui_vnc_hint, Gui.port(guiChroot).toString())
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Picker(guiChroot) { guiChroot = it }
        model.busy[guiChroot]?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = model.busy[guiChroot] == null,
                onClick = { model.startGuiX11(guiChroot) },
            ) {
                Icon(Icons.Default.DesktopWindows, null)
                Spacer(Modifier.width(6.dp))
                Text("${guiChroot.label} Desktop")
            }
            OutlinedButton(onClick = { model.showDisplay(guiChroot) }) { Text(stringResource(R.string.show)) }
            OutlinedButton(enabled = model.busy[guiChroot] == null, onClick = { model.reapplyIsoDesktop(guiChroot) }) { Text("Re-apply ISO") }
            TextButton(onClick = { model.stopGui(guiChroot) }) { Text(stringResource(R.string.stop)) }
            TextButton(onClick = { model.guiSetup.value = guiChroot; model.guiSetupCanSkip.value = false }) { Text(stringResource(R.string.setup)) }
            TextButton(onClick = { model.readGuiLog(guiChroot) }) { Text("Logs") }
            TextButton(
                enabled = !model.stoppingSessions.value,
                onClick = { model.stopAllSessions() },
            ) { Text(stringResource(R.string.kill_all_sessions)) }
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (app in Gui.APPS) {
                val cmd = app.command(guiChroot) ?: continue
                AssistChip(
                    onClick = { model.launchGui(guiChroot, app.label, cmd) },
                    label = { Text(app.label) },
                    leadingIcon = { Icon(Icons.Default.DesktopWindows, null) },
                )
            }
        }

        // ------------------------------------------------------------ recent
        Section(stringResource(R.string.sec_recent), count = model.recent.size.coerceAtMost(15)) {
            if (model.recent.isNotEmpty()) TextButton(onClick = { model.clearRecent() }) { Text(stringResource(R.string.clear)) }
        }
        if (model.recent.isEmpty()) Text(stringResource(R.string.commands_you_run_from_tools_quick_or_sha), style = MaterialTheme.typography.bodySmall)
        for (r in model.recent.take(15)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).clickable {
                        if (r.gui) model.launchGui(r.chroot, r.command.substringBefore(' '), r.command)
                        else model.run(r.chroot, r.command.substringBefore(' '), r.command)
                    }.padding(vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill(r.chroot.label, MaterialTheme.colorScheme.primary)
                        if (r.gui) StatusPill("GUI", MaterialTheme.colorScheme.secondary)
                        val age = ago(r.at)
                        if (age.isNotEmpty()) Text(age, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(3.dp))
                    Mono(r.command)
                }
                IconButton(onClick = { model.addFavorite(r.chroot, r.command.substringBefore(' '), r.command, r.gui) }) {
                    Icon(Icons.Default.StarBorder, "Add to favorites")
                }
            }
            HorizontalDivider()
        }

        // ------------------------------------------------------------ variables
        Section(stringResource(R.string.sec_variables), count = model.vars.values.count { it.isNotEmpty() })
        Text(stringResource(R.string.vars_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (name in model.vars.keys.sortedWith(compareBy({ it !in Vars.DEFAULTS }, { Vars.DEFAULTS.keys.indexOf(it) }, { it }))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(96.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = model.vars[name].orEmpty(), onValueChange = { model.setVar(name, it) },
                    singleLine = true, placeholder = { Text(Vars.DEFAULTS[name].orEmpty()) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f).padding(vertical = 2.dp),
                )
                if (name !in Vars.DEFAULTS || model.vars[name].orEmpty().isNotEmpty()) {
                    IconButton(onClick = { model.removeVar(name) }) { Icon(Icons.Default.Delete, "Clear $name") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newVar, onValueChange = { newVar = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '_' }.take(32) },
                singleLine = true, label = { Text(stringResource(R.string.new_variable)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f),
            )
            TextButton(enabled = Vars.NAME.matches(newVar) && newVar !in model.vars, onClick = {
                model.setVar(newVar, ""); newVar = ""
            }) { Text(stringResource(R.string.add)) }
        }
        Spacer(Modifier.height(24.dp))
        } // end collapsible workspace
    }

    if (adding) AddFavoriteDialog(onDismiss = { adding = false }) { c, title, cmd, gui ->
        adding = false
        model.addFavorite(c, title, cmd, gui)
    }
    if (showUtils) OfflineUtilityDialog(model) { showUtils = false }
}

@Composable
private fun AddFavoriteDialog(onDismiss: () -> Unit, onSave: (Chroot, String, String, Boolean) -> Unit) {
    var c by remember { mutableStateOf(Chroot.KALI) }
    var title by remember { mutableStateOf("") }
    var cmd by remember { mutableStateOf("") }
    var gui by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_favorite)) },
        text = {
            Column {
                Picker(c) { c = it }
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    cmd, { cmd = it }, label = { Text(stringResource(R.string.command_runs_as_root)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(gui, { gui = it })
                    Text(stringResource(R.string.graphical_run_on_termux_x11_vnc_display))
                }
            }
        },
        confirmButton = { Button(enabled = cmd.isNotBlank(), onClick = { onSave(c, title, cmd, gui) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Shared URL / host: pick a chroot and an action, edit, then run. Nothing runs without a tap. */
@Composable
fun ShareDialog(model: AppModel, target: SharedTarget) {
    var c by remember { mutableStateOf(Store.lastChroot(model.getApplication<android.app.Application>())) }
    var cmd by remember(target) { mutableStateOf(SHARE_ACTIONS.first().build(target)) }
    val dismiss = { model.shared.value = null }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.shared_target)) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Mono(target.url ?: target.host, maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Picker(c) { c = it }
                Spacer(Modifier.height(8.dp))
                if (target.url == null) {
                    Text(stringResource(R.string.web_tools_use_1_s, target.webUrl), style = MaterialTheme.typography.labelSmall)
                }
                for (a in SHARE_ACTIONS) {
                    Text(a.label, Modifier.fillMaxWidth().clickable { cmd = a.build(target) }.padding(vertical = 8.dp))
                }
                OutlinedTextField(
                    value = cmd, onValueChange = { cmd = it }, label = { Text(stringResource(R.string.run_in_1_s_as_root, c.label)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    model.setVar("TARGET", target.host)
                    target.url?.let { model.setVar("URL", it) }
                    model.message.value = "Saved as \$TARGET" + if (target.url != null) " and \$URL." else "."
                }) { Text("Save as \$TARGET" + if (target.url != null) " / \$URL" else "") }
            }
        },
        confirmButton = {
            Button(enabled = cmd.isNotBlank(), onClick = {
                dismiss()
                model.run(c, cmd.substringBefore(' '), cmd)
            }) { Text(stringResource(R.string.run)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** First use of a chroot's display (or missing ISO look): install base XFCE + authentic distro ISO desktop. */
@Composable
fun GuiSetupDialog(model: AppModel, c: Chroot) {
    val dismiss = { model.guiSetup.value = null; model.guiSetupCanSkip.value = false }
    val b = model.displayBackend
    val canSkip = model.guiSetupCanSkip.value
    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Text(
                if (canSkip) "${c.label} ISO Desktop Look"
                else stringResource(R.string.s_1_s_display_setup, c.label),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (canSkip)
                        "Basic XFCE is installed, but ${c.label}'s authentic ISO desktop theme, icon pack, wallpaper, and Whisker menu are not installed yet."
                    else
                        stringResource(R.string.graphical_tools_in_1_s_need_these_packag, c.label),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text("${c.label} ISO look (theme, icons, wallpaper & menus):", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                Mono(Gui.isoProfilePackages(c), maxLines = 4)
                Spacer(Modifier.height(6.dp))
                Text("Base display & window manager:", style = MaterialTheme.typography.labelMedium)
                Mono(Gui.setupPackages(c, b), maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Text(
                    when (b) {
                        GuiBackend.X11 -> "Installs in the Terminal tab and automatically launches ${c.label}'s full ISO desktop in Termux:X11 when complete."
                        GuiBackend.EMBEDDED -> "Installs the desktop and seeds a localhost VNC password (127.0.0.1:${Gui.port(c)}), then opens directly inside RyuHeart's Built-in Viewer (no extra app needed)."
                        GuiBackend.VNC -> "Installs the desktop and sets a localhost-only VNC password (127.0.0.1:${Gui.port(c)}), then opens your external VNC viewer."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = { dismiss(); model.setupGuiAndConnect(c) }) {
                Text(if (b.usesVncServer) "Install ISO + Password" else "Install ISO Desktop")
            }
        },
        dismissButton = {
            Row {
                if (canSkip) {
                    TextButton(onClick = { model.launchPendingGuiWithoutSetup() }) { Text("Basic XFCE") }
                }
                if (b.usesVncServer) {
                    TextButton(onClick = { dismiss(); model.terminal(c, "VNC password", Gui.passwordCommand()) }) { Text(stringResource(R.string.password_only)) }
                }
                TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
fun GuiMissingDialog(model: AppModel, c: Chroot, exe: String) {
    val pkg = Gui.APPS.firstOrNull { it.command(c) == exe }?.pkg(c)
        ?: (Blue.TOOLS + Role.values().flatMap { it.tools })
            .firstOrNull { it.exe == exe }
            ?.let { Blue.pkgSpec(c, it) }
        ?: exe
    val dismiss = { model.guiMissing.value = null }
    val canInstall = pkg.isNotBlank()
    val displayPkg = pkg.removePrefix("pipx:").removePrefix("recipe:").ifBlank { exe }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.s_1_s_is_not_installed, exe)) },
        text = {
            Text(
                if (canInstall) stringResource(R.string.install_the_1_s_package_in_2_s_it_runs_i, displayPkg, c.label)
                else "$exe is not packaged for ${c.label}. Try another chroot (e.g. Kali or Parrot) or install it manually.",
            )
        },
        confirmButton = {
            if (canInstall) {
                Button(onClick = { dismiss(); model.terminal(c, "install $displayPkg", Pkg.installSpec(c, pkg, exe)) }) {
                    Text(stringResource(R.string.install))
                }
            } else {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = { if (canInstall) TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
