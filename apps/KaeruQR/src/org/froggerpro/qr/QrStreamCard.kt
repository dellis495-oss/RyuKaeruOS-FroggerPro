// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr

import android.graphics.Bitmap
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import org.froggerpro.qr.core.QrStreamCodec
import org.froggerpro.qr.core.QrStreamPayload

/** In-memory state snapshot for a KQR1 chunked receive session (never persisted to history). */
internal data class QrStreamRecvState(
    val transferId: String? = null,
    val received: Int = 0,
    val total: Int = 0,
    val missing: List<Int> = emptyList(),
    val status: String = "Point the camera at an animated KQR1 stream.",
    val isError: Boolean = false,
    val complete: Boolean = false,
    val verifying: Boolean = false,
    val verifiedPayload: QrStreamPayload? = null,
)

/** Animated QR sender card for KQR1 air-gapped transfers. */
@Composable
internal fun QrStreamSenderCard(initialText: String = "") {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var textInput by remember(initialText) { mutableStateOf(initialText) }
    var passphrase by remember { mutableStateOf("") }
    var chunkBytes by remember { mutableIntStateOf(QrStreamCodec.DEFAULT_CHUNK_BYTES) }
    var fps by remember { mutableIntStateOf(4) }
    var fileLabel by remember { mutableStateOf<String?>(null) }
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }

    var frames by remember { mutableStateOf<List<String>>(emptyList()) }
    var framesEncrypted by remember { mutableStateOf(false) }
    var frameIdx by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var currentBmp by remember { mutableStateOf<Bitmap?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var encoding by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "airgap.bin"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val buf = java.io.ByteArrayOutputStream()
                        val tmp = ByteArray(8192)
                        while (true) {
                            val n = inp.read(tmp)
                            if (n <= 0) break
                            if (buf.size() + n > QrStreamCodec.MAX_PAYLOAD_BYTES) {
                                error("File exceeds ${QrStreamCodec.MAX_PAYLOAD_BYTES / 1024} KiB air-gap limit")
                            }
                            buf.write(tmp, 0, n)
                        }
                        buf.toByteArray()
                    } ?: error("Could not open file")
                    QrStreamCodec.sanitizeFilename(name) to bytes
                }
            }
            loaded.onSuccess { (name, bytes) ->
                fileLabel = name
                fileBytes = bytes
                errorMsg = null
            }.onFailure { err ->
                errorMsg = err.message ?: "Could not load file"
            }
        }
    }

    LaunchedEffect(frames, playing, fps) {
        if (frames.size <= 1 || !playing) return@LaunchedEffect
        val intervalMs = (1000L / fps.coerceIn(1, 10))
        while (true) {
            delay(intervalMs)
            frameIdx = (frameIdx + 1) % frames.size
        }
    }

    LaunchedEffect(frames, frameIdx) {
        val raw = frames.getOrNull(frameIdx)
        if (raw == null) {
            currentBmp = null
            return@LaunchedEffect
        }
        QrCodec.generateQrBitmap(raw, sizePx = 720, ecc = QrEccLevel.MEDIUM)
            .onSuccess { bmp -> currentBmp = bmp }
            .onFailure { err -> errorMsg = err.message }
    }

    KaeruCard(accent = KaeruTokens.Cyan) {
        SectionHeader("Air-Gap Stream (KQR1)")
        Text(
            "Splits a note or small file (max 256 KiB) into CRC-32 + SHA-256 verified QR frames. Optional AES-256-GCM encryption hides contents and filename.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Upload, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(fileLabel ?: "Pick file", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (fileBytes != null) {
                IconButton(onClick = { fileLabel = null; fileBytes = null }) {
                    Icon(Icons.Filled.Delete, "Clear file", tint = KaeruTokens.SlateMuted)
                }
            }
        }
        if (fileBytes == null) {
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                label = { Text("Text payload to stream") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                "Loaded: $fileLabel (${fileBytes!!.size} bytes)",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = KaeruTokens.EmeraldGlow,
            )
        }
        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = { Text("Optional AES-256-GCM passphrase") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(240, 480, 720).forEach { sz ->
                FilterChip(
                    selected = chunkBytes == sz,
                    onClick = { chunkBytes = sz },
                    label = { Text("${sz}B/frame", fontSize = 12.sp) },
                )
            }
            listOf(2, 4, 6).forEach { f ->
                FilterChip(
                    selected = fps == f,
                    onClick = { fps = f },
                    label = { Text("${f} FPS", fontSize = 12.sp) },
                )
            }
        }
        Button(
            enabled = !encoding && (fileBytes != null || textInput.isNotEmpty()),
            onClick = {
                encoding = true
                errorMsg = null
                val data = fileBytes ?: textInput.toByteArray(Charsets.UTF_8)
                val name = fileLabel ?: "note.txt"
                val pw = passphrase.ifEmpty { null }
                scope.launch {
                    val res = withContext(Dispatchers.Default) {
                        runCatching {
                            QrStreamCodec.encodeStream(
                                data = data,
                                filename = name,
                                chunkBytes = chunkBytes,
                                passphrase = pw,
                            )
                        }
                    }
                    encoding = false
                    res.onSuccess { list ->
                        frames = list
                        framesEncrypted = pw != null
                        frameIdx = 0
                        playing = list.size > 1
                    }.onFailure { err ->
                        errorMsg = err.message ?: "Encode failed"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.Lock, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (encoding) "Encoding…" else "Start Animated Stream")
        }
        errorMsg?.let { Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp) }
    }

    if (frames.isNotEmpty() && currentBmp != null) {
        KaeruCard(accent = KaeruTokens.Emerald) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                StatusPill("FRAME ${frameIdx + 1}/${frames.size}", KaeruTokens.Emerald)
                StatusPill(if (framesEncrypted) "AES-256-GCM" else "NOT ENCRYPTED", if (framesEncrypted) KaeruTokens.Cyan else KaeruTokens.Amber)
                StatusPill("${fps} FPS", KaeruTokens.Violet)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (frameIdx + 1).toFloat() / frames.size.toFloat() },
                modifier = Modifier.fillMaxWidth(),
                color = KaeruTokens.EmeraldGlow,
                trackColor = KaeruTokens.SurfaceHighest,
            )
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = currentBmp!!.asImageBitmap(),
                    contentDescription = "KQR1 stream frame ${frameIdx + 1}",
                    modifier = Modifier
                        .size(260.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(10.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { playing = false; frameIdx = (frameIdx - 1 + frames.size) % frames.size }) {
                    Icon(Icons.Filled.ChevronLeft, "Previous frame")
                }
                IconButton(onClick = { playing = !playing }) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play")
                }
                IconButton(onClick = { playing = false; frameIdx = (frameIdx + 1) % frames.size }) {
                    Icon(Icons.Filled.ChevronRight, "Next frame")
                }
            }
        }
    }
}

/** Chunked KQR1 receiver card (in-memory only, zero persistent history). */
@Composable
internal fun QrStreamReceiverCard(
    state: QrStreamRecvState,
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
    onAssembleWithPassphrase: () -> Unit,
    onReset: () -> Unit,
    onEnd: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val verified = state.verifiedPayload

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null || verified == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(verified.data) }
                }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "Saved ${verified.filename}" else "Save failed", Toast.LENGTH_SHORT).show()
        }
    }

    KaeruCard(accent = if (verified != null) KaeruTokens.Emerald else if (state.isError) KaeruTokens.Crimson else KaeruTokens.Cyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("AIR-GAP RECEIVER · KQR1", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            if (state.total > 0) StatusPill("${state.received}/${state.total}", KaeruTokens.Cyan)
        }
        Spacer(Modifier.height(6.dp))
        val progress = if (state.total > 0) state.received.toFloat() / state.total.toFloat() else 0f
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
            color = if (verified != null) KaeruTokens.EmeraldGlow else KaeruTokens.Cyan,
            trackColor = KaeruTokens.SurfaceHighest,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            state.status,
            color = if (state.isError) KaeruTokens.Crimson else KaeruTokens.TextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        if (state.missing.isNotEmpty() && state.missing.size <= 16) {
            Text(
                "Missing chunks: ${state.missing.joinToString(", ")}",
                fontSize = 11.5.sp,
                color = KaeruTokens.TextSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = passphrase,
            onValueChange = onPassphraseChange,
            label = { Text("Passphrase (if encrypted)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.complete && verified == null) {
            Spacer(Modifier.height(6.dp))
            Button(enabled = !state.verifying, onClick = onAssembleWithPassphrase, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.verifying) "Verifying…" else "Decrypt & Verify")
            }
        }
        if (verified != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Verified: ${verified.filename} (${verified.data.size} B)\nSHA-256: ${verified.payloadSha256}",
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                color = KaeruTokens.EmeraldGlow,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { saveLauncher.launch(verified.filename) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Save, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save File")
                }
                OutlinedButton(
                    onClick = {
                        val txt = runCatching { verified.data.toString(Charsets.UTF_8) }.getOrDefault("")
                        copyText(ctx, verified.filename, txt)
                        Toast.makeText(ctx, "Copied with sensitive flag", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy Text")
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) { Text("Reset") }
            OutlinedButton(onClick = onEnd, modifier = Modifier.weight(1f)) { Text("Close") }
        }
    }
}
