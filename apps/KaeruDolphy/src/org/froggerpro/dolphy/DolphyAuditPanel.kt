// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.dolphy

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText

@Composable
internal fun DolphyAuditPanel() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var filename by remember { mutableStateOf("capture.sub") }
    var signalText by remember { mutableStateOf("") }
    var signalAudit by remember { mutableStateOf<SignalAudit?>(null) }
    var baselineAudit by remember { mutableStateOf<SignalAudit?>(null) }
    var duckyText by remember { mutableStateOf("") }
    var duckyAudit by remember { mutableStateOf<DuckyAuditReport?>(null) }
    var statusMsg by remember { mutableStateOf("Offline auditor (4 MiB max, zero execution).") }
    var askExportPass by remember { mutableStateOf(false) }
    var pendingKcaseBytes by remember { mutableStateOf<ByteArray?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            pendingKcaseBytes?.fill(0)
            pendingKcaseBytes = null
        }
    }

    val openCapture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "capture.sub"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            if (out.size() + n > DolphySignalAudit.MAX_AUDIT_BYTES) error("File exceeds 4 MiB audit limit")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    } ?: error("Could not read file")
                    name to bytes.toString(Charsets.UTF_8)
                }
            }
            loaded.onSuccess { (name, text) ->
                filename = name
                val low = name.lowercase()
                if (low.endsWith(".sub") || low.endsWith(".ir") || low.endsWith(".nfc") || low.endsWith(".rfid")) {
                    signalText = text
                    signalAudit = runCatching { DolphySignalAudit.auditSignalCapture(name, text) }.getOrNull()
                    statusMsg = "Audited $name"
                } else {
                    duckyText = text
                    duckyAudit = runCatching { DolphySignalAudit.auditDuckyScript(text) }.getOrNull()
                    statusMsg = "Scanned BadUSB script $name (static only)"
                }
            }.onFailure { err ->
                statusMsg = err.message ?: "Load failed"
            }
        }
    }

    val saveKcase = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val blob = pendingKcaseBytes
        pendingKcaseBytes = null
        if (uri == null || blob == null) {
            blob?.fill(0)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(blob) } != null
                } catch (_: Exception) {
                    false
                } finally {
                    blob.fill(0)
                }
            }
            Toast.makeText(ctx, if (ok) "Exported .kcase audit" else "Export failed", Toast.LENGTH_SHORT).show()
            statusMsg = if (ok) "Encrypted .kcase audit saved." else "Failed to save .kcase bundle."
        }
    }

    if (askExportPass) {
        var pw by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var errMsg by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) { pw = ""; askExportPass = false } },
            containerColor = Color(0xFF16161C),
            title = { Text("Export Encrypted .kcase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Encrypts capture + audit JSON (AES-256-GCM, PBKDF2 210k).", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it; errMsg = "" },
                        label = { Text("Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (errMsg.isNotEmpty()) Text(errMsg, color = KaeruTokens.Crimson, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && pw.isNotEmpty(),
                    onClick = {
                        busy = true
                        val passChars = pw.toCharArray()
                        pw = ""
                        val sig = signalAudit
                        val dky = duckyAudit
                        val rawBytes = (if (sig != null) signalText else duckyText).toByteArray(Charsets.UTF_8)
                        val auditJson = (sig?.toJson() ?: dky?.toJson() ?: "{}").toByteArray(Charsets.UTF_8)
                        val fname = if (sig != null) filename else "payload.txt"
                        scope.launch {
                            val res = withContext(Dispatchers.Default) {
                                try {
                                    Result.success(DolphyKcaseBundle.packAudit("kaerudolphy-audit", fname, rawBytes, auditJson, passChars))
                                } catch (e: Exception) {
                                    Result.failure(e)
                                } finally {
                                    passChars.fill('\u0000')
                                    rawBytes.fill(0)
                                    auditJson.fill(0)
                                }
                            }
                            busy = false
                            res.onSuccess { blob ->
                                pendingKcaseBytes = blob
                                askExportPass = false
                                saveKcase.launch("dolphy-audit.kcase")
                            }.onFailure { err ->
                                errMsg = err.message ?: "Pack failed"
                            }
                        }
                    },
                ) { Text(if (busy) "Encrypting…" else "Export") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pw = ""; askExportPass = false }) { Text("Cancel") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        KaeruCard(accent = KaeruTokens.Cyan) {
            SectionHeader("Signal Auditor & Diff")
            Text(statusMsg, fontSize = 12.sp, color = KaeruTokens.TextSecondary)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { openCapture.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("Open file") }
                OutlinedButton(
                    enabled = signalAudit != null,
                    onClick = {
                        baselineAudit = signalAudit
                        statusMsg = "Baseline pinned for diff."
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Pin baseline") }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = signalText,
                onValueChange = {
                    signalText = it
                    signalAudit = if (it.isBlank()) null else runCatching { DolphySignalAudit.auditSignalCapture(filename, it) }.getOrNull()
                },
                label = { Text("Paste .sub, .ir, .nfc, or .rfid capture") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            signalAudit?.let { cur ->
                Spacer(Modifier.height(8.dp))
                val pillColor = when {
                    cur.weakKeys.isNotEmpty() -> KaeruTokens.Crimson
                    cur.securityClass == DolphySecurityClass.ROLLING_AUTHENTICATED -> KaeruTokens.EmeraldGlow
                    else -> KaeruTokens.Amber
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(cur.securityClass.name, pillColor)
                    TextButton(onClick = {
                        copyText(ctx, "Signal fingerprint", cur.signalFingerprint)
                        Toast.makeText(ctx, "Fingerprint copied (sensitive)", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy FP") }
                }
                Text(cur.summary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = KaeruTokens.Cyan)
                cur.findings.forEach { f ->
                    Text("• $f", fontSize = 12.sp, color = if ("weak" in f.lowercase()) KaeruTokens.Crimson else KaeruTokens.TextPrimary)
                }
                baselineAudit?.takeIf { it !== cur }?.let { base ->
                    val diff = DolphySignalAudit.diffSignals(base, cur)
                    Spacer(Modifier.height(6.dp))
                    Text("DIFF VS BASELINE", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = KaeruTokens.Amber)
                    if (diff.items.isEmpty()) {
                        Text("Identical signal fingerprint.", fontSize = 12.sp, color = KaeruTokens.EmeraldGlow)
                    } else {
                        diff.items.forEach { it ->
                            Text("• ${it.category}: ${it.detail}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }

        KaeruCard(accent = KaeruTokens.Amber) {
            SectionHeader("DuckyScript Static Scanner")
            OutlinedTextField(
                value = duckyText,
                onValueChange = {
                    duckyText = it
                    duckyAudit = if (it.isBlank()) null else runCatching { DolphySignalAudit.auditDuckyScript(it) }.getOrNull()
                },
                label = { Text("Paste DuckyScript (never executed)") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            duckyAudit?.let { rep ->
                Spacer(Modifier.height(6.dp))
                val c = when (rep.level) {
                    "CRITICAL", "HIGH" -> KaeruTokens.Crimson
                    "MEDIUM" -> KaeruTokens.Amber
                    else -> KaeruTokens.EmeraldGlow
                }
                StatusPill("${rep.level} ${rep.score}/100 · ${rep.commandCount} ops", c)
                rep.findings.forEach { f ->
                    Text("• L${f.line} ${f.rule} (+${f.weight}): ${f.detail}", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        Button(
            enabled = signalAudit != null || duckyAudit != null,
            onClick = { askExportPass = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Export Encrypted .kcase Audit") }
    }
}
