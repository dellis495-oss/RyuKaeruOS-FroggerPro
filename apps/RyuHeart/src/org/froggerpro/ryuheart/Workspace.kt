// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization

/** The chosen role's controls and tools, then the helpers every role shares. */
@Composable
fun WorkspaceScreen(model: AppModel) = PageColumn {
    var utilities by remember { mutableStateOf(false) }
    RolePicker(model)
    when (model.role.value) {
        Role.RED -> {
            RedBoard(model)
            if (model.red.openTargetId.value == null) RedQuickTools(model)
        }
        Role.BLUE -> BlueQuick(model)
        Role.DARK -> DarkQuick(model)
        Role.OSINT -> OsintQuick(model)
        Role.MOBILE -> MobileQuick(model)
        Role.WIRELESS -> WirelessQuick(model)
        Role.HARDWARE -> HardwareQuick(model)
        else -> RoleQuick(model)
    }
    Panel {
        ActionRow(
            "Offline utilities", "Subnets, encoding, hashes and defanging", Icons.Default.Calculate, leads = true,
        ) { utilities = true }
    }
    VariablesPanel(model)
    if (utilities) OfflineUtilityDialog(model) { utilities = false }
}

/** Every saved variable. Commands use them as `$NAME`. */
@Composable
private fun VariablesPanel(model: AppModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    var newVar by rememberSaveable { mutableStateOf("") }
    val filled by remember { derivedStateOf { model.vars.values.count { it.isNotEmpty() } } }
    FoldPanel(
        stringResource(R.string.sec_variables), if (filled == 0) "None set" else "$filled set",
        open, { open = !open }, icon = Icons.Default.DataObject,
    ) {
        Hint(stringResource(R.string.vars_hint))
        val names by remember {
            derivedStateOf {
                val order = Vars.DEFAULTS.keys.withIndex().associate { it.value to it.index }
                model.vars.keys.sortedWith(compareBy({ order[it] ?: Int.MAX_VALUE }, { it }))
            }
        }
        for (name in names) VariableField(model, name)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newVar,
                onValueChange = { newVar = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '_' }.take(32) },
                singleLine = true, label = { Text(stringResource(R.string.new_variable)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f),
            )
            TextButton(enabled = Vars.NAME.matches(newVar) && newVar !in model.vars, onClick = {
                model.setVar(newVar, "")
                newVar = ""
            }) { Text(stringResource(R.string.add)) }
        }
    }
}

/** One variable. The label stays visible while typing, unlike a placeholder. */
@Composable
internal fun VariableField(model: AppModel, name: String) {
    val value = model.vars[name].orEmpty()
    OutlinedTextField(
        value = value,
        onValueChange = { model.setVar(name, it) },
        singleLine = true,
        label = { Text(name, fontFamily = FontFamily.Monospace) },
        placeholder = { Text(Vars.DEFAULTS[name].orEmpty(), maxLines = 1) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        trailingIcon = if (value.isNotEmpty() || name !in Vars.DEFAULTS) {
            { IconButton(onClick = { model.removeVar(name) }) { Icon(Icons.Default.Clear, "Clear $name") } }
        } else null,
        modifier = Modifier.fillMaxWidth(),
    )
}
