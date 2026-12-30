// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline M-of-N Recovery Split / Combine dialog for KaeruPass (KSS1, GF(256)).
package org.froggerpro.pass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.pass.core.ShamirSplit

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShamirRecoveryDialog(
    onCopySecret: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = Split, 1 = Combine
    var secretInput by remember { mutableStateOf("") }
    var threshold by remember { mutableIntStateOf(3) }
    var total by remember { mutableIntStateOf(5) }
    var sharesOut by remember { mutableStateOf<List<String>>(emptyList()) }
    var sharesInput by remember { mutableStateOf("") }
    var recovered by remember { mutableStateOf<String?>(null) }
    var revealRecovered by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    fun wipeAll() {
        secretInput = ""
        sharesOut = emptyList()
        sharesInput = ""
        recovered = null
        revealRecovered = false
        errorMsg = ""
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
        title = { Text("Recovery Split (M-of-N)", color = KaeruTokens.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == 0,
                        onClick = {
                            mode = 0
                            errorMsg = ""
                            recovered = null
                            revealRecovered = false
                        },
                        label = { Text("Split") },
                    )
                    FilterChip(
                        selected = mode == 1,
                        onClick = {
                            mode = 1
                            errorMsg = ""
                            sharesOut = emptyList()
                            secretInput = ""
                        },
                        label = { Text("Combine") },
                    )
                }

                if (mode == 0) {
                    Text(
                        "Splits a recovery secret into KSS1 shares over GF(256) (AES polynomial 0x11B). Compatible with Linux kaeru_shamir.",
                        fontSize = 11.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it; errorMsg = "" },
                        label = { Text("Secret to split") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Threshold (M): $threshold · Total (N): $total", fontSize = 12.sp, color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2 to 3, 2 to 4, 3 to 5, 4 to 6).forEach { (m, n) ->
                            FilterChip(
                                selected = threshold == m && total == n,
                                onClick = {
                                    threshold = m
                                    total = n
                                },
                                label = { Text("$m-of-$n") },
                            )
                        }
                    }
                    Button(
                        enabled = secretInput.isNotEmpty(),
                        onClick = {
                            val sec = secretInput
                            secretInput = ""
                            runCatching { ShamirSplit.splitText(sec, threshold, total) }
                                .onSuccess {
                                    sharesOut = it
                                    errorMsg = ""
                                }
                                .onFailure {
                                    sharesOut = emptyList()
                                    errorMsg = it.message ?: "Split failed"
                                }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Generate Shares") }

                    if (sharesOut.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        sharesOut.forEachIndexed { idx, share ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Share ${idx + 1}: ${share.take(26)}…",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = KaeruTokens.EmeraldGlow,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onCopySecret("KSS1 Share ${idx + 1}", share) }) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy share",
                                        tint = KaeruTokens.Cyan,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        "Paste M or more KSS1 shares (one per line) to reconstruct and verify the secret.",
                        fontSize = 11.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    OutlinedTextField(
                        value = sharesInput,
                        onValueChange = { sharesInput = it; errorMsg = ""; recovered = null },
                        label = { Text("KSS1 shares (one per line)") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = sharesInput.isNotBlank(),
                        onClick = {
                            val lines = sharesInput.lineSequence()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .toList()
                            runCatching { ShamirSplit.combineText(lines) }
                                .onSuccess {
                                    recovered = it
                                    revealRecovered = false
                                    errorMsg = ""
                                }
                                .onFailure {
                                    recovered = null
                                    errorMsg = it.message ?: "Combine failed"
                                }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Reconstruct Secret") }

                    val rec = recovered
                    if (rec != null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                if (revealRecovered) rec else "••••••••••••••••",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = KaeruTokens.EmeraldGlow,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { revealRecovered = !revealRecovered }) {
                                Icon(
                                    if (revealRecovered) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle secret",
                                    tint = KaeruTokens.TextMuted,
                                )
                            }
                            IconButton(onClick = { onCopySecret("Recovered Secret", rec) }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy recovered secret", tint = KaeruTokens.Cyan)
                            }
                        }
                    }
                }

                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = KaeruTokens.Crimson, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                wipeAll()
                onDismiss()
            }) { Text("Close") }
        },
    )
}
