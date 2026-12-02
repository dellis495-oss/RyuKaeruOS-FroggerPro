// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Shared log tab for the mode apps: add a note, read the log, copy it, clear it.
package org.froggerpro.common

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun LogPanel(log: EventLog, noteLabel: String = "Note") {
    val ctx: Context = LocalContext.current
    var entry by remember { mutableStateOf("") }
    var version by remember { mutableStateOf(0) }
    val lines = remember(version) { log.all() }
    SectionCard("Add note") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = entry,
                onValueChange = { entry = it },
                label = { Text(noteLabel) },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    if (entry.isNotBlank()) log.add("NOTE: ${entry.trim()}")
                    entry = ""
                    version++
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Add to log") }
        }
    }
    SectionCard("Log (${lines.size} entries)") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (lines.isEmpty()) Text("No entries yet.")
            lines.asReversed().forEach { Text(it) }
            Button(
                onClick = { copyText(ctx, "Log", lines.joinToString("\n")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy log") }
            OutlinedButton(
                onClick = { log.clear(); version++ },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Clear log") }
        }
    }
}
