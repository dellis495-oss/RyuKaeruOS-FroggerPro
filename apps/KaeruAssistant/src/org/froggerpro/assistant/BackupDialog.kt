// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable internal fun BackupDialog(
    writing: Boolean, count: Int, close: () -> Unit, proceed: (String, Boolean, Boolean) -> Unit
) {
    var secret by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var rom by remember { mutableStateOf(false) }
    val ready = secret.length in 12..256 && (!writing || repeat == secret)
    AlertDialog(onDismissRequest = close,
        title = { Text(if (writing) "Encrypt backup" else "Open backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (writing) {
                    Text("Includes chat text, model preference and power profile. Attachments, accounts and lock settings stay on this device.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(all, { all = it })
                        Text(if (all) "All chats ($count)" else "Include other chats")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(rom, { rom = it })
                        Text("Include supported ROM settings (root)")
                    }
                    Text("Use at least 12 characters. A lost password cannot be recovered.")
                } else Text("Review the contents before replacing anything.")
                OutlinedTextField(secret, { if (it.length <= 256) secret = it },
                    label = { Text("Backup password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (writing) OutlinedTextField(repeat, { if (it.length <= 256) repeat = it },
                    label = { Text("Confirm password") }, singleLine = true,
                    isError = repeat.isNotEmpty() && repeat != secret,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = { TextButton(enabled = ready, onClick = { proceed(secret, all, rom) }) {
            Text(if (writing) "Encrypt and save" else "Preview")
        } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}
