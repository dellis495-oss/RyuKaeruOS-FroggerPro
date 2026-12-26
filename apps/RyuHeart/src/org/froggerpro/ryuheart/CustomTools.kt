// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Tools the user adds to a role. They run exactly like that role's built-in ones.
package org.froggerpro.ryuheart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader

/** A tool saved by the user. [role] is a [Role] name; [pkg] may be empty when nothing needs installing. */
data class CustomTool(
    val id: String,
    val role: String,
    val title: String,
    val command: String,
    val pkg: String = "",
    val gui: Boolean = false,
) {
    /** The program the command starts with, or null when it starts with something else. */
    val program: String? get() = command.trim().substringBefore(' ').takeIf { PROGRAM.matches(it) }

    fun asTool() = Blue.Tool(
        title = title, desc = command, exe = program.orEmpty(), kaliPkg = pkg, archPkg = pkg, cmd = command,
        gui = gui, customId = id,
    )

    companion object {
        private val PROGRAM = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")

        /** Why these values cannot be saved, or null when they can. */
        fun problem(title: String, command: String, pkg: String): String? = when {
            title.isBlank() -> "Give the tool a name."
            command.isBlank() -> "Enter the command to run."
            '\n' in command.trim() -> "Keep the command on one line."
            pkg.isBlank() -> null
            Pkg.quotePackages(pkg) == null -> "That is not a valid package name."
            CustomTool("", "", title, command).program == null ->
                "To install a package, the command has to start with the program's name."
            else -> null
        }
    }
}

/** The user's own tools for the current role, with adding, editing and removing. */
@Composable
internal fun CustomToolsSection(model: AppModel, query: String, allowGui: Boolean, onRun: (Blue.Tool) -> Unit) {
    val role = model.role.value
    // Only the id is kept, so an open dialog survives rotation. An empty id is a new tool.
    var editingId by rememberSaveable(role) { mutableStateOf<String?>(null) }
    var removing by remember(role) { mutableStateOf<CustomTool?>(null) }
    val all = model.customTools.toList()
    val mine = remember(all, role, allowGui) { all.filter { it.role == role.name && (allowGui || !it.gui) } }
    val hiddenGui = remember(all, role, allowGui) { if (allowGui) 0 else all.count { it.role == role.name && it.gui } }
    val shown = remember(mine, query) { filterRoleTools(mine.map { it.asTool() }, query) }
    if (query.isNotBlank() && shown.isEmpty()) return

    SectionHeader("Your tools", count = mine.size, accent = KaeruTokens.Cyan) {
        FilledTonalButton(onClick = { editingId = "" }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.add))
        }
    }
    if (mine.isEmpty() && hiddenGui == 0) {
        EmptyStateCard(
            icon = Icons.Default.Build,
            title = "No custom tools yet",
            subtitle = "Save a command you run often so it launches with one tap.",
            actionLabel = stringResource(R.string.add),
            onAction = { editingId = "" },
        )
    }
    if (hiddenGui > 0) Hint("Graphical tools you added ($hiddenGui) are hidden while the airgap is on.")
    for (tool in shown) {
        val source = mine.first { it.id == tool.customId }
        RoleToolCard(tool, trailing = {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Options for ${tool.title}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        leadingIcon = { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) },
                        onClick = { menu = false; editingId = source.id },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.remove)) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp)) },
                        onClick = { menu = false; removing = source },
                    )
                }
            }
        }) { onRun(tool) }
    }

    val editing = editingId?.let { id ->
        if (id.isEmpty()) CustomTool("", role.name, "", "") else mine.firstOrNull { it.id == id }
    }
    editing?.let { tool ->
        CustomToolDialog(tool, role.label, onDismiss = { editingId = null }) { model.saveCustomTool(it); editingId = null }
    }
    removing?.let { tool ->
        ConfirmDialog(
            title = "Remove ${tool.title}?", text = "Only the entry is removed. Installed packages stay.",
            confirm = stringResource(R.string.remove), onDismiss = { removing = null },
        ) { model.deleteCustomTool(tool); removing = null }
    }
}

@Composable
internal fun CustomToolDialog(tool: CustomTool, role: String, onDismiss: () -> Unit, onSave: (CustomTool) -> Unit) {
    var title by rememberSaveable { mutableStateOf(tool.title) }
    var command by rememberSaveable { mutableStateOf(tool.command) }
    var pkg by rememberSaveable { mutableStateOf(tool.pkg) }
    var gui by rememberSaveable { mutableStateOf(tool.gui) }
    val problem = CustomTool.problem(title, command, pkg)
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Build, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text(if (tool.id.isEmpty()) "Add to $role" else "Edit tool", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    title, { title = it }, label = { Text(stringResource(R.string.name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    command, { command = it }, label = { Text(stringResource(R.string.command_runs_as_root)) },
                    textStyle = mono, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Variables such as \"\$TARGET\" work here.") },
                )
                OutlinedTextField(
                    pkg, { pkg = it }, label = { Text("Package (optional)") }, singleLine = true,
                    textStyle = mono, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Offered for install when the program is missing.") },
                )
                SettingSwitchRow("Graphical", "Opens on the Linux display", gui) { gui = it }
                // Empty fields are plain to see; only explain what is not.
                if (problem != null && title.isNotBlank() && command.isNotBlank()) {
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = problem == null,
                onClick = { onSave(tool.copy(title = title.trim(), command = command.trim(), pkg = pkg.trim(), gui = gui)) },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
