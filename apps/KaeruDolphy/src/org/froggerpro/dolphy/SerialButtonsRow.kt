// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.dolphy

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens

/** Your own serial commands as buttons. Save takes what is typed in the command field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SerialButtonsRow(
    input: String,
    inputIsHex: Boolean,
    enabled: Boolean,
    connected: Boolean,
    onPress: (SerialButton) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("serial_buttons", Context.MODE_PRIVATE) }
    var buttons by remember { mutableStateOf(SerialButtons.decode(prefs.getString("list", null))) }
    var adding by remember { mutableStateOf<SerialButton?>(null) }
    var removing by remember { mutableStateOf(false) }
    fun keep(next: List<SerialButton>) {
        buttons = next
        prefs.edit().putString("list", SerialButtons.encode(next)).apply()
        if (next.isEmpty()) removing = false
    }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("My buttons", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            if (buttons.isNotEmpty()) TextButton(onClick = { removing = !removing }) { Text(if (removing) "Done" else "Remove") }
            TextButton(enabled = input.isNotBlank(), onClick = { adding = SerialButton("", input, inputIsHex) }) { Text("Save command") }
        }
        if (buttons.isEmpty()) {
            Text("Type a command below, then save it here as a button.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (removing) {
            Text("Tap a button to remove it.", style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Amber)
        } else if (!connected) {
            Text("Not connected: a button only fills in the command.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (b in buttons) {
                if (removing) OutlinedButton(onClick = { keep(buttons - b) }) { Text(b.label, color = KaeruTokens.Crimson) }
                else Button(enabled = enabled, onClick = { onPress(b) }) { Text(b.label) }
            }
        }
    }
    adding?.let { draft ->
        val problem = SerialButtons.problem(draft)
        KaeruAlertDialog(
            onDismissRequest = { adding = null },
            title = { Text("Save as a button") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text((if (draft.hex) "Bytes: " else "Command: ") + draft.command)
                    OutlinedTextField(draft.label, { adding = draft.copy(label = it.take(24)) }, label = { Text("Name on the button") }, singleLine = true)
                    if (buttons.any { it.label == draft.label.trim() }) Text("This replaces the button with the same name.", color = KaeruTokens.Amber)
                    if (problem != null) Text(problem, color = KaeruTokens.Crimson)
                }
            },
            confirmButton = { Button(enabled = problem == null, onClick = { keep(SerialButtons.save(buttons, draft)); adding = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }
}
