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
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import org.froggerpro.drop.core.CoverCarrier
import org.froggerpro.drop.core.CoverCarrierPayload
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
    var selectedFiles by remember { mutableStateOf<List<Pair<String, ByteArray>>>(emptyList()) }
    var sendPass by remember { mutableStateOf("") }
    var chunkBytes by remember { mutableIntStateOf(QrStreamCodec.DEFAULT_CHUNK_BYTES) }
    var fps by remember { mutableIntStateOf(4) }
    var frames by remember { mutableStateOf<List<String>>(emptyList()) }
    var framesEncrypted by remember { mutableStateOf(false) }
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
    var verifyJob by remember { mutableStateOf<Job?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var verifiedPayload by remember { mutableStateOf<QrStreamPayload?>(null) }
    var archiveEntries by remember { mutableStateOf<List<QrStreamCodec.ArchiveEntry>?>(null) }
    var pendingSave by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }

    fun clearSelectedFiles() {
        selectedFiles.forEach { (_, bytes) -> bytes.fill(0) }
        selectedFiles = emptyList()
    }

    fun clearVerified() {
        verifiedPayload?.data?.fill(0)
        verifiedPayload = null
        archiveEntries?.forEach { it.data.fill(0) }
        archiveEntries = null
    }

    fun clearReceived() {
        verifyJob?.cancel()
        verifyJob = null
        verifying = false
        assembler.reset()
        clearVerified()
        pendingSave = null
        recvInput = ""
        recvPass = ""
        recvReceived = 0
        recvTotal = 0
    }

    // The sender picks the PBKDF2 rounds (up to 2 million), so this never runs on the main thread.
    fun verifyReceived() {
        val chunks = assembler.snapshot()
        val pass = recvPass.ifEmpty { null }
        verifying = true
        recvError = false
        recvStatus = "All chunks received. Verifying…"
        verifyJob = scope.launch {
            val res = withContext(Dispatchers.Default) {
                val payload = runCatching { chunks.assemble(pass) }
                chunks.reset()
                payload.map { p ->
                    p to if (QrStreamCodec.isArchivePayload(p.data)) runCatching { QrStreamCodec.unpackArchive(p.data) } else null
                }
            }
            verifying = false
            clearVerified()
            res.onSuccess { (verified, unpacked) ->
                verifiedPayload = verified
                if (unpacked == null) {
                    recvStatus = "Verified: ${verified.filename} (${verified.data.size} B) · ${verified.payloadSha256.take(16)}…"
                } else {
                    unpacked.onSuccess { entries ->
                        archiveEntries = entries
                        recvStatus = "Verified KQA1 archive: ${entries.size} file(s), ${verified.data.size} B total."
                    }.onFailure { err ->
                        recvError = true
                        recvStatus = "Archive verify failed: ${err.message}"
                    }
                }
            }.onFailure { err ->
                recvError = true
                recvStatus = "Verify failed: ${err.message}"
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clearSelectedFiles()
            clearReceived()
            sendPass = ""
            frames = emptyList()
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (uris.size > QrStreamCodec.MAX_ARCHIVE_FILES) {
            sendError = "Select at most ${QrStreamCodec.MAX_ARCHIVE_FILES} files for a KQA1 archive"
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val out = ArrayList<Pair<String, ByteArray>>(uris.size)
                    val seen = HashSet<String>()
                    var totalSize = 0
                    for (uri in uris) {
                        val rawName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "airgap.bin"
                        val safeName = QrStreamCodec.sanitizeFilename(rawName)
                        if (!seen.add(safeName.lowercase())) {
                            out.forEach { (_, b) -> b.fill(0) }
                            error("Duplicate filename in selection: $safeName")
                        }
                        val bytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                            val buf = ByteArrayOutputStream()
                            val tmp = ByteArray(8192)
                            while (true) {
                                val n = inp.read(tmp)
                                if (n <= 0) break
                                if (totalSize + buf.size() + n > QrStreamCodec.MAX_PAYLOAD_BYTES) {
                                    out.forEach { (_, b) -> b.fill(0) }
                                    error("Selection exceeds ${QrStreamCodec.MAX_PAYLOAD_BYTES / 1024} KiB KQR1/KQA1 limit")
                                }
                                buf.write(tmp, 0, n)
                            }
                            buf.toByteArray()
                        } ?: run {
                            out.forEach { (_, b) -> b.fill(0) }
                            error("Could not open $safeName")
                        }
                        totalSize += bytes.size
                        out.add(safeName to bytes)
                    }
                    out
                }
            }
            loaded.onSuccess { list ->
                clearSelectedFiles()
                selectedFiles = list
                sendError = null
            }.onFailure { err ->
                sendError = err.message ?: "File load failed"
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val target = pendingSave ?: verifiedPayload?.let { it.filename to it.data } ?: return@rememberLauncherForActivityResult
        pendingSave = null
        if (uri == null) return@rememberLauncherForActivityResult
        val data = target.second.copyOf() // Reset or leaving the tab wipes the original
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }.isSuccess.also { data.fill(0) }
            }
            Toast.makeText(ctx, if (ok) "Saved ${target.first}" else "Save failed", Toast.LENGTH_SHORT).show()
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
            eyebrow = "ZERO RADIOS · KQR1 / KQA1 PROTOCOL",
            title = "Air-Gapped QR Stream",
            body = "Transfer notes, single files, or KQA1 multi-file archives (max 256 KiB) over animated QR codes with CRC-32, per-file SHA-256 verification, and optional AES-256-GCM encryption.",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Upload, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when {
                            selectedFiles.isEmpty() -> "Pick file(s)"
                            selectedFiles.size == 1 -> selectedFiles[0].first
                            else -> "${selectedFiles.size} files (KQA1)"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (selectedFiles.isNotEmpty()) {
                    IconButton(onClick = { clearSelectedFiles() }) {
                        Icon(Icons.Default.Delete, "Clear files", tint = KaeruTokens.TextSecondary)
                    }
                }
            }
        }

        KaeruCard {
            Text("SEND ANIMATED QR", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            if (selectedFiles.isEmpty()) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Note text to stream (no history)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val totalBytes = selectedFiles.sumOf { it.second.size }
                val summary = if (selectedFiles.size == 1) {
                    "Loaded: ${selectedFiles[0].first} ($totalBytes B)"
                } else {
                    "KQA1 Archive: ${selectedFiles.size} files ($totalBytes B) — ${selectedFiles.joinToString(", ") { it.first }}"
                }
                Text(summary, color = KaeruTokens.Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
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
                enabled = !encoding && (selectedFiles.isNotEmpty() || noteText.isNotEmpty()),
                onClick = {
                    encoding = true
                    sendError = null
                    // Own copies: clearing or replacing the selection wipes the originals.
                    val filesSnap = selectedFiles.map { (name, bytes) -> name to bytes.copyOf() }
                    val noteSnap = noteText
                    val pw = sendPass.ifEmpty { null }
                    scope.launch {
                        val res = withContext(Dispatchers.Default) {
                            runCatching {
                                when {
                                    filesSnap.size > 1 -> QrStreamCodec.encodeArchiveStream(files = filesSnap, chunkBytes = chunkBytes, passphrase = pw)
                                    filesSnap.size == 1 -> QrStreamCodec.encodeStream(data = filesSnap[0].second, filename = filesSnap[0].first, chunkBytes = chunkBytes, passphrase = pw)
                                    else -> QrStreamCodec.encodeStream(data = noteSnap.toByteArray(Charsets.UTF_8), filename = "note.txt", chunkBytes = chunkBytes, passphrase = pw)
                                }
                            }.also { filesSnap.forEach { (_, bytes) -> bytes.fill(0) } }
                        }
                        encoding = false
                        res.onSuccess { list ->
                            frames = list
                            framesEncrypted = pw != null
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
                Text(if (encoding) "Encoding…" else if (selectedFiles.size > 1) "Encode KQA1 Archive Stream" else "Encode KQR1 Stream")
            }
            sendError?.let { Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp) }
        }

        if (frames.isNotEmpty() && currentBmp != null) {
            KaeruCard(accent = KaeruTokens.Emerald) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("FRAME ${frameIdx + 1}/${frames.size}", KaeruTokens.EmeraldGlow)
                    StatusPill(if (framesEncrypted) "AES-256-GCM" else "NOT ENCRYPTED", if (framesEncrypted) KaeruTokens.Cyan else KaeruTokens.Amber)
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
                    enabled = !verifying,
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
                            verifyReceived()
                        } else if (recvTotal > 0) {
                            recvError = false
                            recvStatus = "Collected $recvReceived/$recvTotal chunks. Missing: ${assembler.missingIndices.take(10)}"
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (verifying) "Verifying…" else "Add / Verify") }
                OutlinedButton(
                    onClick = {
                        clearReceived()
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
            val entries = archiveEntries
            if (entries != null) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entries.forEach { entry ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(KaeruTokens.SurfaceHighest)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${entry.data.size} B · ${entry.sha256.take(12)}…", color = KaeruTokens.Cyan, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = {
                                pendingSave = entry.name to entry.data
                                saveLauncher.launch(entry.name)
                            }) {
                                Icon(Icons.Default.Save, null, Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save")
                            }
                        }
                    }
                }
            } else {
                verifiedPayload?.let { vp ->
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            pendingSave = vp.filename to vp.data
                            saveLauncher.launch(vp.filename)
                        }, modifier = Modifier.weight(1f)) {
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
        CoverCarrierCard()
    }
}

@Composable
private fun CoverCarrierCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var coverName by remember { mutableStateOf<String?>(null) }
    var coverBytes by remember { mutableStateOf<ByteArray?>(null) }
    var payloadName by remember { mutableStateOf<String?>(null) }
    var payloadBytes by remember { mutableStateOf<ByteArray?>(null) }
    var packPass by remember { mutableStateOf("") }
    var packBusy by remember { mutableStateOf(false) }
    var packStatus by remember { mutableStateOf("Embed AES-256-GCM payload (<=256 KiB) in PNG kaEr chunk before IEND.") }
    var packError by remember { mutableStateOf(false) }
    var packedOut by remember { mutableStateOf<ByteArray?>(null) }

    var carrierName by remember { mutableStateOf<String?>(null) }
    var carrierBytes by remember { mutableStateOf<ByteArray?>(null) }
    var unpackPass by remember { mutableStateOf("") }
    var unpackBusy by remember { mutableStateOf(false) }
    var unpackStatus by remember { mutableStateOf("Select a KCV1 carrier PNG to verify CRC-32 and decrypt.") }
    var unpackError by remember { mutableStateOf(false) }
    var unpacked by remember { mutableStateOf<CoverCarrierPayload?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            coverBytes?.fill(0)
            payloadBytes?.fill(0)
            packedOut?.fill(0)
            carrierBytes?.fill(0)
            unpacked?.zeroize()
            packPass = ""
            unpackPass = ""
        }
    }

    fun readBounded(uri: android.net.Uri, maxBytes: Int, fallbackName: String): Pair<String, ByteArray> {
        val rawName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: fallbackName
        val safe = CoverCarrier.sanitizeFilename(rawName)
        val data = ctx.contentResolver.openInputStream(uri)?.use { inp ->
            val buf = ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            while (true) {
                val n = inp.read(tmp)
                if (n <= 0) break
                if (buf.size() + n > maxBytes) error("File exceeds ${maxBytes / 1024} KiB limit")
                buf.write(tmp, 0, n)
            }
            buf.toByteArray()
        } ?: error("Could not read $safe")
        return safe to data
    }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { readBounded(uri, CoverCarrier.MAX_COVER_BYTES, "cover.png") }
            }
            res.onSuccess { (n, b) ->
                coverBytes?.fill(0)
                coverName = n
                coverBytes = b
                packError = false
                packStatus = "Cover loaded: $n (${b.size} B)"
            }.onFailure { err ->
                packError = true
                packStatus = err.message ?: "Cover load failed"
            }
        }
    }

    val payloadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { readBounded(uri, CoverCarrier.MAX_PAYLOAD_BYTES, "payload.bin") }
            }
            res.onSuccess { (n, b) ->
                payloadBytes?.fill(0)
                payloadName = n
                payloadBytes = b
                packError = false
                packStatus = "Payload loaded: $n (${b.size} B)"
            }.onFailure { err ->
                packError = true
                packStatus = err.message ?: "Payload load failed"
            }
        }
    }

    val saveCarrierLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val out = packedOut ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val data = out.copyOf() // leaving the tab wipes the original
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }.isSuccess.also { data.fill(0) }
            }
            if (ok && packedOut === out) { // after a failed save it stays here to try again
                out.fill(0)
                packedOut = null
            }
            Toast.makeText(ctx, if (ok) "Carrier PNG saved" else "Save failed", Toast.LENGTH_SHORT).show()
        }
    }

    val carrierPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { readBounded(uri, CoverCarrier.MAX_COVER_BYTES, "carrier.png") }
            }
            res.onSuccess { (n, b) ->
                carrierBytes?.fill(0)
                unpacked?.zeroize()
                unpacked = null
                carrierName = n
                carrierBytes = b
                unpackError = false
                unpackStatus = "Carrier loaded: $n (${b.size} B)"
            }.onFailure { err ->
                unpackError = true
                unpackStatus = err.message ?: "Carrier load failed"
            }
        }
    }

    val saveExtractedLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = unpacked ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val data = item.data.copyOf() // another unpack or leaving the tab wipes the original
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }.isSuccess.also { data.fill(0) }
            }
            Toast.makeText(ctx, if (ok) "Extracted ${item.filename}" else "Save failed", Toast.LENGTH_SHORT).show()
        }
    }

    KaeruCard {
        Text("PNG COVER CARRIER (KCV1)", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { coverPicker.launch(arrayOf("image/png")) }, modifier = Modifier.weight(1f)) {
                Text(coverName ?: "Cover PNG", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { payloadPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                Text(payloadName ?: "Payload", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = packPass,
            onValueChange = { packPass = it },
            label = { Text("KCV1 passphrase (masked)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Button(
            enabled = !packBusy && coverBytes != null && payloadBytes != null && packPass.isNotEmpty(),
            onClick = {
                // Own copies: picking another file or leaving the tab wipes the originals.
                val c = coverBytes?.copyOf() ?: return@Button
                val p = payloadBytes?.copyOf() ?: return@Button
                val name = payloadName ?: "payload.bin"
                val pwChars = packPass.toCharArray()
                packPass = ""
                packBusy = true
                scope.launch {
                    val res = withContext(Dispatchers.Default) {
                        try {
                            runCatching { CoverCarrier.pack(c, p, pwChars, filename = name) }
                        } finally {
                            c.fill(0)
                            p.fill(0)
                            pwChars.fill('\u0000')
                        }
                    }
                    packBusy = false
                    res.onSuccess { out ->
                        packedOut?.fill(0)
                        packedOut = out
                        packError = false
                        packStatus = "Packed KCV1 carrier (${out.size} B). Ready to save PNG."
                    }.onFailure { err ->
                        packError = true
                        packStatus = "Pack failed: ${err.message}"
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (packBusy) "Encrypting…" else "Pack Cover PNG") }
        packedOut?.let {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    val base = (coverName ?: "cover.png").substringBeforeLast('.')
                    saveCarrierLauncher.launch("$base-kcv1.png")
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Save, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save Carrier PNG")
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(packStatus, color = if (packError) KaeruTokens.Crimson else KaeruTokens.TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)

        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = { carrierPicker.launch(arrayOf("image/png")) }, modifier = Modifier.fillMaxWidth()) {
            Text(carrierName ?: "Pick Carrier PNG to Unpack", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = unpackPass,
            onValueChange = { unpackPass = it },
            label = { Text("Carrier passphrase (masked)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Button(
            enabled = !unpackBusy && carrierBytes != null && unpackPass.isNotEmpty(),
            onClick = {
                val c = carrierBytes?.copyOf() ?: return@Button
                val pwChars = unpackPass.toCharArray()
                unpackPass = ""
                unpackBusy = true
                scope.launch {
                    val res = withContext(Dispatchers.Default) {
                        try {
                            runCatching { CoverCarrier.unpack(c, pwChars) }
                        } finally {
                            pwChars.fill('\u0000')
                        }
                    }
                    unpackBusy = false
                    res.onSuccess { vp ->
                        unpacked?.zeroize()
                        unpacked = vp
                        unpackError = false
                        unpackStatus = "Verified: ${vp.filename} (${vp.data.size} B) · ${vp.payloadSha256.take(12)}…"
                    }.onFailure { err ->
                        unpacked?.zeroize()
                        unpacked = null
                        unpackError = true
                        unpackStatus = "Unpack failed: ${err.message}"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (unpackBusy) "Decrypting…" else "Unpack & Verify PNG") }
        unpacked?.let { vp ->
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { saveExtractedLauncher.launch(vp.filename) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Save, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save ${vp.filename}")
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(unpackStatus, color = if (unpackError) KaeruTokens.Crimson else KaeruTokens.TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
    }
}
