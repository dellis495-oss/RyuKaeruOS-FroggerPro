// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.StrengthMeter

@Composable internal fun BackupDialog(
    writing: Boolean, count: Int, close: () -> Unit, proceed: (String, Boolean, Boolean) -> Unit
) {
    var secret by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var rom by remember { mutableStateOf(false) }
    val ready = secret.length in 12..256 && (!writing || repeat == secret)
    val accent = if (writing) KaeruTokens.Emerald else KaeruTokens.Cyan
    val estBits = remember(secret) {
        if (secret.isEmpty()) 0.0
        else {
            val classes = (if (secret.any { it.isLowerCase() }) 26 else 0) +
                (if (secret.any { it.isUpperCase() }) 26 else 0) +
                (if (secret.any { it.isDigit() }) 10 else 0) +
                (if (secret.any { !it.isLetterOrDigit() }) 32 else 0)
            secret.length * (kotlin.math.ln(classes.coerceAtLeast(10).toDouble()) / kotlin.math.ln(2.0))
        }
    }
    AlertDialog(
        onDismissRequest = close,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (writing) Icons.Filled.Lock else Icons.Filled.LockOpen,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Column {
                    Text(
                        if (writing) "Encrypt backup" else "Open backup",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (writing) "AES-GCM portable archive" else "Preview before restoring",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (writing) {
                    Text(
                        "Includes chat text, model preference and power profile. Attachments, accounts and lock settings stay on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(all, { all = it })
                            Text(if (all) "All chats ($count)" else "Include other chats", fontSize = 13.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(rom, { rom = it })
                            Text("Include supported ROM settings (root)", fontSize = 13.sp)
                        }
                    }
                    Text(
                        "Use at least 12 characters. A lost password cannot be recovered.",
                        style = MaterialTheme.typography.labelSmall,
                        color = KaeruTokens.Amber,
                    )
                } else {
                    Text(
                        "Review the contents before replacing anything.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    secret,
                    { if (it.length <= 256) secret = it },
                    label = { Text("Backup password") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (writing && secret.isNotEmpty()) {
                    val tierLabel = when {
                        secret.length < 12 -> "Too short (${secret.length}/12 chars)"
                        estBits >= 110 -> "Very strong · ${estBits.toInt()} bits"
                        estBits >= 80 -> "Strong · ${estBits.toInt()} bits"
                        estBits >= 60 -> "Fair · ${estBits.toInt()} bits"
                        else -> "Weak · ${estBits.toInt()} bits"
                    }
                    StrengthMeter(estBits, tierLabel)
                }
                if (writing) OutlinedTextField(
                    repeat,
                    { if (it.length <= 256) repeat = it },
                    label = { Text("Confirm password") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    isError = repeat.isNotEmpty() && repeat != secret,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            val view = LocalView.current
            SideEffect {
                var p = view.parent
                while (p != null) {
                    if (p is DialogWindowProvider) {
                        KaeruWindow.hardenWindow(p.window)
                        break
                    }
                    p = p.parent
                }
            }
            FilledTonalButton(enabled = ready, onClick = { proceed(secret, all, rom) }) {
                Text(if (writing) "Encrypt and save" else "Preview")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}
