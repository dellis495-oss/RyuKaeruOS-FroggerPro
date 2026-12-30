// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.drop

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import org.froggerpro.drop.core.QrStreamCodec
import org.froggerpro.drop.core.QrStreamPayload

private suspend fun encodeQrBitmap(content: String, sizePx: Int = 640): Result<Bitmap> =
    withContext(Dispatchers.Default) {
        runCatching {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val off = y * w
                for (x in 0 until w) {
                    pixels[off + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
                }
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }

@Composable
internal fun AirGapTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var noteText by remember { mutableStateOf("") }
    var fileLabel by remember { mutableStateOf<String?>(null) }
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var sendPass by remember { mutableStateOf("") }
    var chunkBytes by remember { mutableIntStateOf(QrStreamCodec.DEFAULT_CHUNK_BYTES) }
    var fps by remember { mutableIntStateOf(4) }
    var frames by remember { mutableStateOf<List<String>>(emptyList()) }
    var frameIdx by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var currentBmp by remember { mutableStateOf<Bitmap?>(null) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var encoding by remember { mutableStateOf(false) }

    val assembler = remember { QrStreamCodec.StreamReassembler() }
    var recvInput by remember { mutableStateOf("") }
    var recvPass by remember { mutableStateOf("") }
    var recvReceived by remember { mutableIntStateOf(0) }
    var recvTotal by remember { mutableIntStateOf(0) }
    var recvStatus by remember { mutableStateOf("Paste KQR1|... frames in any order. Kept in memory only.") }
    var recvError by remember { mutableStateOf(false) }
    var verifiedPayload by remember { mutableStateOf<QrStreamPayload?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "airgap.bin"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        val buf = ByteArrayOutputStream()
                        val tmp = ByteArray(8192)
                        while (true) {
                            val n = inp.read(tmp)
                            if (n <= 0) break
                            if (buf.size() + n > QrStreamCodec.MAX_PAYLOAD_BYTES) {
                                error("File exceeds ${QrStreamCodec.MAX_PAYLOAD_BYTES / 1024} KiB KQR1 limit")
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
                sendError = null
            }.onFailure { err ->
                sendError = err.message ?: "File load failed"
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val p = verifiedPayload ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(p.data) } }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "Saved ${p.filename}" else "Save failed", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(frames, playing, fps) {
        if (frames.size <= 1 || !playing) return@LaunchedEffect
        val waitMs = 1000L / fps.coerceIn(1, 10)
        while (true) {
            delay(waitMs)
            frameIdx = (frameIdx + 1) % frames.size
        }
    }

    LaunchedEffect(frames, frameIdx) {
        val raw = frames.getOrNull(frameIdx)
        if (raw == null) {
            currentBmp = null
            return@LaunchedEffect
        }
        encodeQrBitmap(raw)
            .onSuccess { bmp -> currentBmp = bmp }
            .onFailure { err -> sendError = err.message }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HeroPanel(
            eyebrow = "ZERO RADIOS · KQR1 PROTOCOL",
            title = "Air-Gapped QR Stream",
            body = "Transfer notes or small files (max 256 KiB) over animated QR codes with CRC-32, full SHA-256 verification, and optional AES-256-GCM encryption.",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Upload, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(fileLabel ?: "Pick file", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (fileBytes != null) {
                    IconButton(onClick = { fileLabel = null; fileBytes = null }) {
                        Icon(Icons.Default.Delete, "Clear file", tint = KaeruTokens.TextSecondary)
                    }
                }
            }
        }

        KaeruCard {
            Text("SEND ANIMATED QR", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            if (fileBytes == null) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Note text to stream (no history)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text("Loaded: $fileLabel (${fileBytes!!.size} B)", color = KaeruTokens.Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = sendPass,
                onValueChange = { sendPass = it },
                label = { Text("Optional AES-256-GCM passphrase") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(240, 480, 720).forEach { sz ->
                    FilterChip(selected = chunkBytes == sz, onClick = { chunkBytes = sz }, label = { Text("${sz}B") })
                }
                listOf(2, 4, 6).forEach { f ->
                    FilterChip(selected = fps == f, onClick = { fps = f }, label = { Text("${f} FPS") })
                }
            }
            Spacer(Modifier.height(6.dp))
            Button(
                enabled = !encoding && (fileBytes != null || noteText.isNotEmpty()),
                onClick = {
                    encoding = true
                    sendError = null
                    val data = fileBytes ?: noteText.toByteArray(Charsets.UTF_8)
                    val name = fileLabel ?: "note.txt"
                    val pw = sendPass.ifEmpty { null }
                    scope.launch {
                        val res = withContext(Dispatchers.Default) {
                            runCatching { QrStreamCodec.encodeStream(data = data, filename = name, chunkBytes = chunkBytes, passphrase = pw) }
                        }
                        encoding = false
                        res.onSuccess { list ->
                            frames = list
                            frameIdx = 0
                            playing = list.size > 1
                        }.onFailure { err ->
                            sendError = err.message ?: "Encode failed"
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Lock, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (encoding) "Encoding…" else "Encode KQR1 Stream")
            }
            sendError?.let { Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp) }
        }

        if (frames.isNotEmpty() && currentBmp != null) {
            KaeruCard(accent = KaeruTokens.Emerald) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("FRAME ${frameIdx + 1}/${frames.size}", KaeruTokens.EmeraldGlow)
                    if (sendPass.isNotEmpty()) StatusPill("AES-256-GCM", KaeruTokens.Cyan)
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.SurfaceHighest)
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = currentBmp!!.asImageBitmap(),
                        contentDescription = "KQR1 animated frame ${frameIdx + 1}",
                        modifier = Modifier
                            .size(252.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(8.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { playing = false; frameIdx = (frameIdx - 1 + frames.size) % frames.size }) {
                        Icon(Icons.Default.ChevronLeft, "Previous")
                    }
                    IconButton(onClick = { playing = !playing }) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause")
                    }
                    IconButton(onClick = { playing = false; frameIdx = (frameIdx + 1) % frames.size }) {
                        Icon(Icons.Default.ChevronRight, "Next")
                    }
                    IconButton(onClick = {
                        copyText(ctx, "KQR1 frame", frames[frameIdx])
                        Toast.makeText(ctx, "Frame copied (sensitive)", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.ContentCopy, "Copy frame")
                    }
                }
            }
        }

        KaeruCard {
            Text("RECEIVE KQR1 FRAMES", color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = recvInput,
                onValueChange = { recvInput = it },
                label = { Text("Paste KQR1|... frames (one per line)") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = recvPass,
                onValueChange = { recvPass = it },
                label = { Text("Passphrase (if encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val lines = recvInput.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                        var errText: String? = null
                        for (line in lines) {
                            runCatching { assembler.addFrame(line) }.onFailure { err ->
                                errText = err.message ?: "Invalid frame"
                            }
                            if (errText != null) break
                        }
                        if (errText != null) {
                            recvError = true
                            recvStatus = "Rejected: $errText"
                            return@Button
                        }
                        if (lines.isNotEmpty()) recvInput = ""
                        recvReceived = assembler.receivedCount
                        recvTotal = assembler.total ?: 0
                        if (assembler.isComplete) {
                            runCatching { assembler.assemble(recvPass.ifEmpty { null }) }
                                .onSuccess { verified ->
                                    verifiedPayload = verified
                                    recvError = false
                                    recvStatus = "Verified: ${verified.filename} (${verified.data.size} B) · ${verified.payloadSha256.take(16)}…"
                                }
                                .onFailure { err ->
                                    verifiedPayload = null
                                    recvError = true
                                    recvStatus = "Verify failed: ${err.message}"
                                }
                        } else if (recvTotal > 0) {
                            recvError = false
                            recvStatus = "Collected $recvReceived/$recvTotal chunks. Missing: ${assembler.missingIndices.take(10)}"
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Add / Verify") }
                OutlinedButton(
                    onClick = {
                        assembler.reset()
                        verifiedPayload = null
                        recvInput = ""
                        recvPass = ""
                        recvReceived = 0
                        recvTotal = 0
                        recvError = false
                        recvStatus = "Cleared. Nothing saved to history."
                    },
                ) { Text("Reset") }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { if (recvTotal > 0) recvReceived.toFloat() / recvTotal.toFloat() else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = if (verifiedPayload != null) KaeruTokens.EmeraldGlow else KaeruTokens.Cyan,
                trackColor = KaeruTokens.SurfaceHighest,
            )
            Spacer(Modifier.height(6.dp))
            Text(recvStatus, color = if (recvError) KaeruTokens.Crimson else KaeruTokens.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            verifiedPayload?.let { vp ->
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saveLauncher.launch(vp.filename) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Save, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save File")
                    }
                    OutlinedButton(onClick = {
                        copyText(ctx, vp.filename, vp.data.toString(Charsets.UTF_8))
                        Toast.makeText(ctx, "Copied (sensitive)", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy Text")
                    }
                }
            }
        }
    }
}
