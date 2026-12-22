// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.common.KaeruTokens
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun Mono(s: String, maxLines: Int = 2) = Text(
    s, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

@Composable
internal fun AddFavoriteDialog(onDismiss: () -> Unit, onSave: (Chroot, String, String, Boolean) -> Unit) {
    var c by remember { mutableStateOf(Chroot.KALI) }
    var title by remember { mutableStateOf("") }
    var cmd by remember { mutableStateOf("") }
    var gui by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_favorite)) },
        text = {
            Column {
                ChrootChips(c) { c = it }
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
                ChrootChips(c) { c = it }
                Spacer(Modifier.height(8.dp))
                if (target.url == null) {
                    Text(stringResource(R.string.web_tools_use_1_s, target.webUrl), style = MaterialTheme.typography.labelSmall)
                }
                for (a in SHARE_ACTIONS) {
                    ActionRow(a.label) { cmd = a.build(target) }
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
        ?: (model.customTools.map { it.asTool() } + Blue.TOOLS + Role.values().flatMap { it.tools })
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
