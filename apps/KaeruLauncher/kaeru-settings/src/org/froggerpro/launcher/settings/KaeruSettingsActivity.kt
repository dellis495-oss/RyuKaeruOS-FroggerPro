// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.settings

import org.froggerpro.common.RoninPicture
import org.froggerpro.common.HeroArt
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.core.LauncherSettings
import org.froggerpro.launcher.core.PrefsCodec

/** Nova-style Kaeru Launcher settings (home, icons, drawer, terminal, backup), KaeruColors, dark only. */
class KaeruSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SettingsScreen() }
            }
        }
    }
}

private val TERMINAL_TAB_CHOICES = listOf(
    "android" to "Android Shell",
    "termux" to "Termux",
    "cli" to "Launcher CLI",
)

private val EDGE_SIDE_CHOICES = listOf(
    "left" to "Left",
    "right" to "Right",
)

@Composable
private fun SettingsScreen() {
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(Prefs.get(ctx)) }
    fun set(change: (LauncherSettings) -> LauncherSettings) { s = Prefs.update(ctx, change) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val msg = runCatching { Prefs.Backup.exportToUri(ctx, uri) }
            .getOrElse { "Export failed: ${it.message ?: it.javaClass.simpleName}" }
        backupStatus = msg
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { Prefs.Backup.prepareImport(ctx, uri) }
            .onSuccess { pendingImport = it }
            .onFailure {
                val msg = "Nothing was imported: ${it.message ?: it.javaClass.simpleName}"
                backupStatus = msg
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
    }

    pendingImport?.let { pending ->
        KaeruAlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(PendingImport.TITLE) },
            text = { Text(pending.message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    val msg = runCatching { pending.apply() }
                        .getOrElse { "Import failed: ${it.message ?: it.javaClass.simpleName}" }
                    s = Prefs.get(ctx)
                    backupStatus = msg
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }) { Text(PendingImport.CONFIRM) }
            },
            dismissButton = { Button(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        KaeruTopBar(title = "Kaeru Launcher", subtitle = "Home · icons · drawer · terminal", icon = Icons.Filled.Home)
        RoninPicture(HeroArt.FACE, MaterialTheme.colorScheme.background)
        KaeruCard {
            Section("Home")
            Stepper("Grid columns", s.gridCols, PrefsCodec.GRID_RANGE) { v -> set { it.copy(gridCols = v) } }
            Stepper("Grid rows", s.gridRows, PrefsCodec.GRID_RANGE) { v -> set { it.copy(gridRows = v) } }
            Stepper("Dock icons", s.dockSize, PrefsCodec.DOCK_RANGE) { v -> set { it.copy(dockSize = v) } }
            Text("Icon size ${(s.iconScale * 100).toInt()}%")
            Slider(
                value = s.iconScale,
                onValueChange = { v -> s = s.copy(iconScale = v) },
                onValueChangeFinished = { set { it.copy(iconScale = s.iconScale) } },
                valueRange = PrefsCodec.SCALE_MIN..PrefsCodec.SCALE_MAX,
                steps = 7,
            )
            Toggle("Show labels", s.showLabels) { v -> set { it.copy(showLabels = v) } }
            Toggle("Show clock", s.showClock) { v -> set { it.copy(showClock = v) } }
            Choice("Double-tap", PrefsCodec.DOUBLE_TAP, s.doubleTap) { v -> set { it.copy(doubleTap = v) } }
        }
        KaeruCard {
            Section("Icons")
            Choice("Shape", PrefsCodec.SHAPES, s.iconShape) { v -> set { it.copy(iconShape = v) } }
            Row(Modifier.fillMaxWidth().clickable { dialog = "pack" }.padding(vertical = 8.dp)) {
                Text("Icon pack", Modifier.weight(1f))
                Text(s.iconPack ?: "System", color = MaterialTheme.colorScheme.primary)
            }
        }
        KaeruCard {
            Section("Drawer")
            Choice("Sort", PrefsCodec.SORTS, s.drawerSort) { v -> set { it.copy(drawerSort = v) } }
            Row(Modifier.fillMaxWidth().clickable { dialog = "hidden" }.padding(vertical = 8.dp)) {
                Text("Hidden apps", Modifier.weight(1f))
                Text("${s.hiddenApps.size}", color = MaterialTheme.colorScheme.primary)
            }
            Row(Modifier.fillMaxWidth().clickable { dialog = "folders" }.padding(vertical = 8.dp)) {
                Text("Drawer folders", Modifier.weight(1f))
                Text("${s.drawerFolders.size}", color = MaterialTheme.colorScheme.primary)
            }
        }
        KaeruCard {
            Section("Terminal & Drop-Down")
            LabeledChoice("Default tab", TERMINAL_TAB_CHOICES, s.terminalDefaultTab) { v ->
                set { it.copy(terminalDefaultTab = v) }
            }
            Stepper("Terminal font (sp)", s.terminalFontSp, PrefsCodec.TERM_FONT_RANGE) { v ->
                set { it.copy(terminalFontSp = v) }
            }
            Toggle("Drop-down edge handle", s.edgeHandleEnabled) { v ->
                set { it.copy(edgeHandleEnabled = v) }
            }
            LabeledChoice("Edge handle side", EDGE_SIDE_CHOICES, s.edgeHandleSide) { v ->
                set { it.copy(edgeHandleSide = v) }
            }
        }
        KaeruCard {
            Section("Backup & Restore")
            Text(
                "Export or import Kaeru Launcher layout, drawer categories, and settings as JSON.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { exportLauncher.launch("kaeru-launcher-backup.json") },
                    modifier = Modifier.weight(1f),
                ) { Text("Export backup") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f),
                ) { Text("Import backup") }
            }
            backupStatus?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }

    when (dialog) {
        "pack" -> {
            val packs = remember { IconPacks.available(ctx) }
            PickDialog("Icon pack", listOf(null to "System") + packs.map { it.pkg to it.label }, onDismiss = { dialog = null }) { pkg ->
                set { it.copy(iconPack = pkg) }; dialog = null
            }
        }
        "hidden" -> AppChecklist("Hidden apps", s.hiddenApps, onDismiss = { dialog = null }) { keys ->
            set { it.copy(hiddenApps = keys) }
        }
        "folders" -> FoldersDialog(s.drawerFolders, onDismiss = { dialog = null }) { m -> set { it.copy(drawerFolders = m) } }
    }
}

@Composable
private fun Section(title: String) =
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton(onClick = { onChange(value - 1) }, enabled = value > range.first) { Text("−") }
        Text("$value")
        TextButton(onClick = { onChange(value + 1) }, enabled = value < range.last) { Text("+") }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun Choice(label: String, options: List<String>, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (o in options) FilterChip(selected = o == value, onClick = { onChange(o) }, label = { Text(o) })
        }
    }
}

@Composable
private fun LabeledChoice(label: String, options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for ((k, title) in options) {
                FilterChip(selected = k == value, onClick = { onChange(k) }, label = { Text(title) })
            }
        }
    }
}

@Composable
private fun <T> PickDialog(title: String, items: List<Pair<T, String>>, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((v, l) in items) TextButton(onClick = { onPick(v) }) { Text(l) }
            }
        },
    )
}

@Composable
private fun AppChecklist(title: String, selected: Set<String>, onDismiss: () -> Unit, onChange: (Set<String>) -> Unit) {
    val apps = remember { runCatching { KaeruLauncherHost.apps.apps() }.getOrDefault(emptyList()).sortedBy { it.label.lowercase() } }
    var sel by rememberSaveable { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onChange(sel); onDismiss() }) { Text("Done") } },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (a in apps) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = a.key in sel, onCheckedChange = { on -> sel = if (on) sel + a.key else sel - a.key })
                    Text(a.label)
                }
            }
        },
    )
}

@Composable
private fun FoldersDialog(folders: Map<String, List<String>>, onDismiss: () -> Unit, onChange: (Map<String, List<String>>) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val e = editing
    if (e != null) {
        AppChecklist(e, folders[e].orEmpty().toSet(), onDismiss = { editing = null }) { keys ->
            onChange(if (keys.isEmpty()) folders - e else folders + (e to keys.sorted()))
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Drawer folders") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (f in folders.keys.sorted()) TextButton(onClick = { editing = f }) { Text("$f (${folders[f]?.size ?: 0})") }
                Spacer(Modifier.padding(4.dp))
                OutlinedTextField(value = name, onValueChange = { name = it.take(32) }, singleLine = true, label = { Text("New folder") })
                TextButton(enabled = name.isNotBlank() && name.trim() !in folders, onClick = { editing = name.trim(); name = "" }) {
                    Text("Create and pick apps")
                }
                Text("A folder with no apps is removed.", style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}
