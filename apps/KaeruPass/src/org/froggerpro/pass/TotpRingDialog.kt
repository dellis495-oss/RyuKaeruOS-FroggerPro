// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline encrypted TOTP Ring Export / Import dialog (KOTP1) for KaeruPass.
package org.froggerpro.pass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.pass.core.PassVault
import org.froggerpro.pass.core.TotpRingCodec
import org.froggerpro.pass.core.TotpSpec

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TotpRingDialog(
    vault: PassVault,
    onCopySecret: (String, String) -> Unit,
    onImportSpecs: (List<TotpSpec>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0 = Export, 1 = Import
    var passphrase by remember { mutableStateOf("") }
    var importB64 by remember { mutableStateOf("") }
    var exportedB64 by remember { mutableStateOf<String?>(null) }
    var exportedCount by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var infoMsg by remember { mutableStateOf("") }

    fun wipeAll() {
        passphrase = ""
        importB64 = ""
        exportedB64 = null
        exportedCount = 0
        busy = false
        errorMsg = ""
        infoMsg = ""
    }

    DisposableEffect(Unit) {
        onDispose { wipeAll() }
    }

    AlertDialog(
        onDismissRequest = {
            wipeAll()
            onDismiss()
        },
        containerColor = KaeruTokens.Surface,
        title = { Text("Encrypted TOTP Ring (KOTP1)", color = KaeruTokens.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == 0,
                        onClick = {
                            mode = 0
                            importB64 = ""
                            errorMsg = ""
                            infoMsg = ""
                        },
                        label = { Text("Export") },
                    )
                    FilterChip(
                        selected = mode == 1,
                        onClick = {
                            mode = 1
                            exportedB64 = null
                            exportedCount = 0
                            errorMsg = ""
                            infoMsg = ""
                        },
                        label = { Text("Import") },
                    )
                }

                Text(
                    "AES-256-GCM encrypted KOTP1 ring (PBKDF2 210k). Byte-compatible with Linux kaeru-pass.",
                    fontSize = 11.sp,
                    color = KaeruTokens.TextSecondary,
                )

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; errorMsg = "" },
                    label = { Text("Ring passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (mode == 0) {
                    val totpCount = remember(vault) { vault.entries.count { it.totpUri.isNotBlank() } }
                    Text(
                        "$totpCount TOTP entries available for encrypted export.",
                        fontSize = 12.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    Button(
                        enabled = !busy && passphrase.isNotEmpty() && totpCount > 0,
                        onClick = {
                            val pw = passphrase
                            passphrase = ""
                            busy = true
                            errorMsg = ""
                            infoMsg = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val blob = TotpRingCodec.exportVault(vault, pw)
                                        Base64.getEncoder().encodeToString(blob) to blob.size
                                    }
                                }
                                busy = false
                                result.onSuccess { (b64, size) ->
                                    exportedB64 = b64
                                    exportedCount = totpCount
                                    infoMsg = "Encrypted $totpCount entries ($size bytes). Ready to copy."
                                }.onFailure {
                                    errorMsg = it.message ?: "Export failed"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "Encrypting…" else "Export KOTP1") }

                    val out = exportedB64
                    if (out != null) {
                        OutlinedButton(
                            onClick = {
                                onCopySecret("KOTP1 Ring", out)
                                exportedB64 = null
                                infoMsg = "Copied to sensitive clipboard (45s clear)."
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Copy KOTP1 ($exportedCount entries, 45s)") }
                    }
                } else {
                    OutlinedTextField(
                        value = importB64,
                        onValueChange = { importB64 = it; errorMsg = "" },
                        label = { Text("Paste Base64 KOTP1 bundle") },
                        minLines = 3,
                        maxLines = 5,
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = !busy && passphrase.isNotEmpty() && importB64.isNotBlank(),
                        onClick = {
                            val pw = passphrase
                            val rawB64 = importB64.trim()
                            passphrase = ""
                            importB64 = ""
                            busy = true
                            errorMsg = ""
                            infoMsg = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val bytes = Base64.getDecoder().decode(rawB64.filterNot { it.isWhitespace() })
                                        TotpRingCodec.importSpecs(bytes, pw)
                                    }
                                }
                                busy = false
                                result.onSuccess { specs ->
                                    onImportSpecs(specs)
                                    wipeAll()
                                    onDismiss()
                                }.onFailure {
                                    errorMsg = it.message ?: "Import failed"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "Decrypting…" else "Decrypt & Import") }
                }

                if (infoMsg.isNotEmpty()) {
                    Text(infoMsg, color = KaeruTokens.EmeraldGlow, fontSize = 12.sp)
                }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = KaeruTokens.Crimson, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = {
                wipeAll()
                onDismiss()
            }) { Text("Close") }
        },
    )
}
