// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.chroots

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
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
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in Chroot.values()) FilterChip(selected = c == selected, onClick = { onSelect(c) }, label = { Text(c.label) })
    }
}

@Composable
private fun Section(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        action?.invoke()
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
    var newVar by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        OsPostureCard(model)
        RolePicker(model)
        when (model.role.value) {
            Role.RED -> {}                 // falls through to the favorites workspace below
            Role.BLUE -> { BlueQuick(model); return@Column }
            Role.DARK -> { DarkQuick(model); return@Column }
            Role.OSINT -> { OsintQuick(model); return@Column }
            Role.MOBILE -> { MobileQuick(model); return@Column }
            Role.WIRELESS -> { WirelessQuick(model); return@Column }
            Role.HARDWARE -> { HardwareQuick(model); return@Column }
            else -> { RoleQuick(model); return@Column }
        }
        // ------------------------------------------------------------ favorites
        Section("Favorites") { TextButton(onClick = { adding = true }) { Text("Add") } }
        if (model.favorites.isEmpty()) {
            Text(
                "Star a command in a tool's Run dialog or in Recent, or tap Add. The first three also appear when you " +
                    "long-press the RyuHeart icon, and any of them can be pinned to the home screen.",
                style = MaterialTheme.typography.bodySmall,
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
                        Text(
                            f.chroot.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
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
                            Text("Run")
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------ GUI tools
        Section("Graphical tools")
        val backend = model.guiBackend.value
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Display", style = MaterialTheme.typography.labelMedium)
            for (b in GuiBackend.values()) {
                FilterChip(selected = b == backend, onClick = { model.setGuiBackend(b) }, label = { Text(b.label) })
            }
        }
        Text(
            if (backend == GuiBackend.X11)
                "Termux:X11 shows the chroot's X display natively (touch, keyboard, full speed). Its socket stays " +
                    "inside the chroot's /tmp, out of other apps' reach."
            else
                "Runs on a VNC display inside the chroot (127.0.0.1:${Gui.port(guiChroot)}, password protected) and " +
                    "opens it in your VNC viewer (AVNC from F-Droid works).",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Picker(guiChroot) { guiChroot = it }
        model.busy[guiChroot]?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { model.launchGui(guiChroot, "display", "") }) { Text("Start display") }
            OutlinedButton(onClick = { model.showDisplay(guiChroot) }) { Text("Show") }
            TextButton(onClick = { model.stopGui(guiChroot) }) { Text("Stop") }
            TextButton(onClick = { model.guiSetup.value = guiChroot }) { Text("Setup…") }
        }

        // ------------------------------------------------------------ recent
        Section("Recent") { if (model.recent.isNotEmpty()) TextButton(onClick = { model.clearRecent() }) { Text("Clear") } }
        if (model.recent.isEmpty()) Text("Commands you run from Tools, Quick or Share show up here.", style = MaterialTheme.typography.bodySmall)
        for (r in model.recent.take(15)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).clickable {
                        if (r.gui) model.launchGui(r.chroot, r.command.substringBefore(' '), r.command)
                        else model.run(r.chroot, r.command.substringBefore(' '), r.command)
                    }.padding(vertical = 6.dp)
                ) {
                    Text((if (r.gui) "GUI · " else "") + r.chroot.label, style = MaterialTheme.typography.labelSmall)
                    Mono(r.command)
                }
                IconButton(onClick = { model.addFavorite(r.chroot, r.command.substringBefore(' '), r.command, r.gui) }) {
                    Icon(Icons.Default.StarBorder, "Add to favorites")
                }
            }
            HorizontalDivider()
        }

        // ------------------------------------------------------------ variables
        Section("Variables")
        Text(
            "Exported into every command you run from here (use \"\$TARGET\" in saved commands). " +
                "In a tool's Run dialog, Fill replaces matching <placeholders> with them.",
            style = MaterialTheme.typography.bodySmall,
        )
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
                singleLine = true, label = { Text("New variable") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f),
            )
            TextButton(enabled = Vars.NAME.matches(newVar) && newVar !in model.vars, onClick = {
                model.setVar(newVar, ""); newVar = ""
            }) { Text("Add") }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (adding) AddFavoriteDialog(onDismiss = { adding = false }) { c, title, cmd, gui ->
        adding = false
        model.addFavorite(c, title, cmd, gui)
    }
}

@Composable
private fun AddFavoriteDialog(onDismiss: () -> Unit, onSave: (Chroot, String, String, Boolean) -> Unit) {
    var c by remember { mutableStateOf(Chroot.KALI) }
    var title by remember { mutableStateOf("") }
    var cmd by remember { mutableStateOf("") }
    var gui by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New favorite") },
        text = {
            Column {
                Picker(c) { c = it }
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    cmd, { cmd = it }, label = { Text("Command (runs as root)") },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(gui, { gui = it })
                    Text("Graphical (run on Termux:X11 / VNC display)")
                }
            }
        },
        confirmButton = { Button(enabled = cmd.isNotBlank(), onClick = { onSave(c, title, cmd, gui) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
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
        title = { Text("Shared target") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Mono(target.url ?: target.host, maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Picker(c) { c = it }
                Spacer(Modifier.height(8.dp))
                if (target.url == null) {
                    Text("Web tools use ${target.webUrl}", style = MaterialTheme.typography.labelSmall)
                }
                for (a in SHARE_ACTIONS) {
                    Text(a.label, Modifier.fillMaxWidth().clickable { cmd = a.build(target) }.padding(vertical = 8.dp))
                }
                OutlinedTextField(
                    value = cmd, onValueChange = { cmd = it }, label = { Text("Run in ${c.label} (as root)") },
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
            }) { Text("Run") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

/** First use of a chroot's display: install the X server bits and set the VNC password. */
@Composable
fun GuiSetupDialog(model: AppModel, c: Chroot) {
    val dismiss = { model.guiSetup.value = null }
    val b = model.guiBackend.value
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("${c.label} display setup") },
        text = {
            Column {
                Text("Graphical tools in ${c.label} need these packages:", style = MaterialTheme.typography.bodyMedium)
                Mono(Gui.setupPackages(c, b), maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (b == GuiBackend.X11)
                        "Termux:X11 itself is an Android app; it reads the keyboard layouts from the chroot."
                    else
                        "Then it asks for a VNC password (6-8 characters). The display only listens on 127.0.0.1, " +
                            "but other apps on the phone can reach that, so the password is required.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = { dismiss(); model.setupGuiAndConnect(c) }) {
                Text(if (b == GuiBackend.VNC) "Install + set password" else "Install & Connect")
            }
        },
        dismissButton = {
            Row {
                if (b == GuiBackend.VNC) {
                    TextButton(onClick = { dismiss(); model.terminal(c, "VNC password", Gui.passwordCommand()) }) { Text("Password only") }
                }
                TextButton(onClick = dismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
fun GuiMissingDialog(model: AppModel, c: Chroot, exe: String) {
    val pkg = Gui.APPS.firstOrNull { it.command(c) == exe }?.pkg(c)
        ?: (Blue.TOOLS + Role.values().flatMap { it.tools })
            .firstOrNull { it.exe == exe }
            ?.let { if (c.usesPacman) it.archPkg else it.kaliPkg }
        ?: exe
    val dismiss = { model.guiMissing.value = null }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("$exe is not installed") },
        text = { Text("Install the $pkg package in ${c.label}? It runs in a terminal tab; start the tool again when it finishes.") },
        confirmButton = { Button(onClick = { dismiss(); model.terminal(c, "install $pkg", Pkg.install(c, Root.q(pkg))) }) { Text("Install") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}
