// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruVoice: Offline Private Voice Memo + AES-256-GCM .kvoc vault.
package org.froggerpro.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.AutoLock
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
import org.froggerpro.common.VaultFiles
import org.froggerpro.common.copyText
import org.froggerpro.voice.core.RedactSpan
import org.froggerpro.voice.core.TranscriptSegment
import org.froggerpro.voice.core.VoiceCaseBundle
import org.froggerpro.voice.core.VoiceForensic
import org.froggerpro.voice.core.VoiceMetadata
import org.froggerpro.voice.core.VoiceReceipt
import org.froggerpro.voice.core.VoiceVault

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val vaultDir = File(filesDir, "vault")
        setContent {
            KaeruTheme {
                VoiceApp(vaultDir = vaultDir)
            }
        }
    }
}

private fun memoFiles(dir: File): List<File> =
    dir.listFiles { f -> f.extension == "kvoc" }.orEmpty().sortedByDescending { it.lastModified() }

private fun readHeader(file: File): VoiceMetadata? = runCatching {
    file.inputStream().use { input ->
        val start = ByteArray(VoiceVault.HEADER_READ)
        var size = 0
        while (size < start.size) {
            val n = input.read(start, size, start.size - size)
            if (n < 0) break
            size += n
        }
        VoiceVault.peekHeader(start.copyOf(size))
    }
}.getOrNull()

/** A recording in memory; [file] is null until it is saved. */
private class Memo(val wav: ByteArray, val title: String, val transcript: String, val file: File?) {
    val stats = VoiceVault.analyzeWav(wav, 64)
}

@Composable
private fun VoiceApp(vaultDir: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var files by remember { mutableStateOf(memoFiles(vaultDir)) }
    var headers by remember { mutableStateOf<Map<File, VoiceMetadata>>(emptyMap()) }
    var passphrase by remember { mutableStateOf("") } // checked; empty while locked
    var passInput by remember { mutableStateOf("") }
    var repeatInput by remember { mutableStateOf("") }
    var memo by remember { mutableStateOf<Memo?>(null) }
    var title by remember { mutableStateOf("") }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Offline · no network permission") }
    var busy by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<AtomicBoolean?>(null) }
    var playing by remember { mutableStateOf<AtomicBoolean?>(null) }
    var seconds by remember { mutableFloatStateOf(0f) }
    var levels by remember { mutableStateOf<List<Float>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf<File?>(null) }
    var redactedSpans by remember { mutableStateOf<List<RedactSpan>>(emptyList()) }
    var lastReceipt by remember { mutableStateOf<VoiceReceipt?>(null) }
    var showRedactDialog by remember { mutableStateOf(false) }
    var redactStartText by remember { mutableStateOf("0") }
    var redactEndText by remember { mutableStateOf("500") }
    var redactMode by remember { mutableStateOf("silence") }
    var redactKeywordsText by remember { mutableStateOf("") }
    var detectedPiiSpans by remember { mutableStateOf<List<RedactSpan>>(emptyList()) }
    var piiPreviewText by remember { mutableStateOf("") }
    var pendingKcaseUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var kcasePassInput by remember { mutableStateOf("") }
    var kcaseHmacInput by remember { mutableStateOf("") }
    val unlocked = passphrase.isNotEmpty()

    val kcaseExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            kcasePassInput = ""
            kcaseHmacInput = ""
            pendingKcaseUri = uri
        }
    }

    LaunchedEffect(files) {
        headers = withContext(Dispatchers.IO) { files.mapNotNull { f -> readHeader(f)?.let { f to it } }.toMap() }
    }

    fun show(next: Memo?) {
        memo = next
        title = next?.title.orEmpty()
        transcript = next?.transcript.orEmpty()
        redactedSpans = emptyList()
        lastReceipt = null
        // An open dialog belongs to the memo it was opened on.
        showRedactDialog = false
        detectedPiiSpans = emptyList()
        piiPreviewText = ""
        pendingKcaseUri = null
        kcasePassInput = ""
        kcaseHmacInput = ""
    }

    /** Runs [work] off the main thread; one at a time. */
    fun run(work: () -> Unit, onFail: (() -> Unit)? = null, done: () -> Unit) {
        busy = true
        scope.launch {
            val failure = withContext(Dispatchers.IO) { runCatching(work).exceptionOrNull() }
            busy = false
            if (failure == null) done() else {
                status = failure.message ?: "That did not work"
                onFail?.invoke()
            }
        }
    }

    fun save(then: () -> Unit = {}, onFail: (() -> Unit)? = null) {
        val current = memo ?: return
        val pass = passphrase
        val name = title.trim().ifEmpty { "Voice memo" }
        val text = transcript
        var saved: File? = null
        run({
            val old = current.file?.let { VoiceVault.decryptKvoc(it.readBytes(), pass).first }
            val id = old?.id ?: java.util.UUID.randomUUID().toString().replace("-", "").take(12)
            val meta = VoiceMetadata(
                id, name, old?.createdUtc ?: VoiceVault.utcNowIso(), current.stats.durationMs, current.stats.sampleRate, current.stats.channels, text,
            )
            val target = current.file ?: File(vaultDir, "$id.kvoc")
            VaultFiles.writeAtomic(target, VoiceVault.encryptKvoc(current.wav, pass, meta))
            saved = target
        }, onFail = onFail) {
            files = memoFiles(vaultDir)
            status = "Saved: $name"
            if (memo === current) {
                val spans = redactedSpans
                val receipt = lastReceipt
                show(Memo(current.wav, name, text, saved))
                // Same audio: a receipt exported after saving must still list what was redacted.
                redactedSpans = spans
                lastReceipt = receipt
            }
            then()
        }
    }

    fun lock() {
        recording?.set(true)
        playing?.set(true)
        passphrase = ""
        show(null)
        status = "Locked"
    }

    fun startRecording() {
        val stop = AtomicBoolean(false)
        playing?.set(true)
        recording = stop
        seconds = 0f
        levels = emptyList()
        status = "Recording…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AudioIo.record(stop) { s, level -> scope.launch { seconds = s; levels = (levels + level).takeLast(64) } } }
            }
            recording = null
            result.onSuccess { wav ->
                show(Memo(wav, "", "", null))
                status = if (memo!!.stats.peakDbfs <= -90.0) "Only silence was recorded. Is the microphone switched off in quick settings?"
                    else "Recorded. Not saved yet."
            }.onFailure { status = it.message ?: "Recording failed" }
        }
    }

    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else status = "KaeruVoice may not use the microphone. Allow it in the app's settings."
    }

    // Android silences the microphone of a hidden app, so end the recording there and keep it.
    LifecycleStop { recording?.set(true); playing?.set(true) }
    AutoLock(active = unlocked) {
        // Always fail closed: lock even if saving the unsaved recording fails.
        if (memo != null && memo?.file == null && !busy) save(then = ::lock, onFail = ::lock) else lock()
    }

    val navItems = remember {
        listOf(
            KaeruNavItem("Record", Icons.Rounded.Mic),
            KaeruNavItem("Vault", Icons.Rounded.Lock),
            KaeruNavItem("Transcript", Icons.Rounded.Description),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                KaeruTopBar(
                    title = "Kaeru Voice",
                    subtitle = status,
                    icon = Icons.Rounded.GraphicEq,
                    accent = KaeruTokens.Emerald,
                    liveDot = recording != null,
                    actions = {
                        if (unlocked) IconButton(onClick = { lock() }) {
                            Icon(Icons.Rounded.Lock, contentDescription = "Lock vault", tint = KaeruTokens.TextSecondary)
                        }
                    },
                )
            }
        },
        bottomBar = {
            KaeruNavBar(items = navItems, selectedIndex = tab, onSelect = { tab = it }, modifier = Modifier.navigationBarsPadding())
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!unlocked) {
                SectionCard(if (files.isEmpty()) "Choose a passphrase" else "Unlock your memos", Icons.Rounded.Lock) {
                    PassField(passInput, "Passphrase") { passInput = it }
                    if (files.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        PassField(repeatInput, "Repeat passphrase") { repeatInput = it }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "At least ${VaultFiles.MIN_PASSPHRASE} characters. If you forget it, nobody can open your memos.",
                            color = KaeruTokens.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        enabled = !busy && passInput.isNotEmpty(),
                        onClick = {
                            val pass = passInput
                            val newest = files.firstOrNull()
                            val problem = if (newest == null) VaultFiles.newPassphraseProblem(pass, repeatInput) else null
                            if (problem != null) {
                                status = problem
                                return@Button
                            }
                            // Every memo must open with the same passphrase, so try it on one first.
                            run({ if (newest != null) VoiceVault.decryptKvoc(newest.readBytes(), pass) }) {
                                passphrase = pass
                                passInput = ""
                                repeatInput = ""
                                status = "Unlocked"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "Working…" else if (files.isEmpty()) "Set passphrase" else "Unlock") }
                }
                return@Column
            }
            when (tab) {
                0 -> {
                    val stats = memo?.stats
                    val live = recording
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val length = if (live != null) (seconds * 1000).toInt() else stats?.durationMs ?: 0
                        MetricTile("Length", VoiceVault.formatMs(length), KaeruTokens.EmeraldGlow, modifier = Modifier.weight(1f))
                        MetricTile("Average", stats?.let { "${it.rmsDbfs} dB" } ?: "–", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                        MetricTile("Peak", stats?.let { "${it.peakDbfs} dB" } ?: "–", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                    }
                    SectionCard(if (live != null) "Recording" else "Recorder", Icons.Rounded.GraphicEq) {
                        WaveformCanvas(if (live != null) levels else stats?.peaks.orEmpty(), Modifier.fillMaxWidth().height(128.dp))
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                enabled = live != null || (!busy && (memo == null || memo?.file != null)),
                                onClick = {
                                    if (live != null) live.set(true)
                                    else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                                    else askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = if (live != null) KaeruTokens.Crimson else KaeruTokens.Emerald),
                                modifier = Modifier.weight(1f),
                            ) { Text(if (live != null) "Stop" else "Record") }
                            OutlinedButton(
                                enabled = memo != null && live == null,
                                onClick = {
                                    val now = playing
                                    if (now != null) {
                                        now.set(true)
                                        return@OutlinedButton
                                    }
                                    val wav = memo?.wav ?: return@OutlinedButton
                                    val stop = AtomicBoolean(false)
                                    playing = stop
                                    scope.launch {
                                        withContext(Dispatchers.IO) { runCatching { AudioIo.play(wav, stop) } }
                                            .onFailure { status = it.message ?: "Playback failed" }
                                        playing = null
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (playing != null) "Stop playing" else "Play") }
                        }
                        Text(
                            "Up to ${AudioIo.MAX_SECONDS / 60} minutes. Recording stops when you leave the app.",
                            color = KaeruTokens.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (memo != null && live == null) SectionCard(if (memo?.file == null) "Save this recording" else "Saved memo", Icons.Rounded.Save) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text("Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { show(null); status = "Ready" }, modifier = Modifier.weight(1f)) {
                                Text(if (memo?.file == null) "Discard" else "Close")
                            }
                            Button(enabled = !busy, onClick = { save() }, modifier = Modifier.weight(1f)) { Text(if (busy) "Saving…" else "Encrypt and save") }
                        }
                    }
                    if (memo != null && live == null) SectionCard(
                        "Forensic Redaction & Custody",
                        Icons.Rounded.Lock,
                        trailing = { StatusPill("${redactedSpans.size} spans", if (redactedSpans.isEmpty()) KaeruTokens.Cyan else KaeruTokens.Amber) },
                    ) {
                        val rcpt = lastReceipt
                        Text(
                            "Receipts list the spans redacted since this memo was opened. Earlier ones are not stored.",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        Spacer(Modifier.height(6.dp))
                        if (rcpt != null) {
                            Text(
                                "SHA-256: ${rcpt.captureSha256.take(16)}…${if (rcpt.hmacSha256 != null) " · HMAC SEALED" else ""}",
                                fontSize = 12.sp,
                                color = KaeruTokens.EmeraldGlow,
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    redactStartText = "0"
                                    redactEndText = minOf(500, memo?.stats?.durationMs ?: 500).toString()
                                    detectedPiiSpans = emptyList()
                                    piiPreviewText = ""
                                    showRedactDialog = true
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Redact span") }
                            Button(
                                enabled = !busy,
                                onClick = { kcaseExportLauncher.launch("voice-evidence.kcase") },
                                modifier = Modifier.weight(1f),
                            ) { Text("Export .kcase") }
                        }
                        if (rcpt != null) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { copyText(ctx, "Voice custody receipt", rcpt.toCanonicalJson()) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Copy custody receipt") }
                        }
                    }
                }
                1 -> {
                    SectionCard("Encrypted memos", Icons.Rounded.Lock, trailing = { StatusPill("${files.size} files", KaeruTokens.Cyan) }) {
                        Text(
                            "AES-256-GCM. Titles and transcripts are encrypted too. Linux Kaeru Voice reads the same file format.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KaeruTokens.TextSecondary,
                        )
                    }
                    if (files.isEmpty()) KaeruCard { Text("No memos yet. Record one first.", color = KaeruTokens.TextSecondary) }
                    for (file in files) {
                        val header = headers[file]
                        KaeruCard(
                            onClick = {
                                if (busy || recording != null) return@KaeruCard
                                if (memo != null && memo?.file == null) {
                                    status = "Save or discard the new recording first"
                                    return@KaeruCard
                                }
                                val pass = passphrase
                                var opened: Memo? = null
                                run({
                                    val (meta, audio) = VoiceVault.decryptKvoc(file.readBytes(), pass)
                                    opened = Memo(audio, meta.title, meta.transcript, file)
                                }) {
                                    show(opened)
                                    status = "Opened: ${opened?.title}"
                                    tab = 0
                                }
                            },
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(header?.createdUtc ?: file.name, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                    Text(if (header != null) "Tap to open" else "Damaged file", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                                }
                                if (header != null) StatusPill(VoiceVault.formatMs(header.durationMs), KaeruTokens.EmeraldGlow)
                                TextButton(onClick = {
                                    if (confirmDelete != file) confirmDelete = file else {
                                        confirmDelete = null
                                        if (file.delete() && memo?.file == file) show(null)
                                        files = memoFiles(vaultDir)
                                    }
                                }) { Text(if (confirmDelete == file) "Tap again" else "Delete", color = KaeruTokens.Crimson) }
                            }
                        }
                    }
                }
                else -> {
                    SectionCard("Transcript", Icons.Rounded.Description) {
                        Text(
                            "Type or dictate the text of the open memo. Automatic transcription is not part of the Android app; " +
                                "on Linux, Kaeru Voice can use a local Whisper program.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KaeruTokens.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = transcript,
                            onValueChange = { transcript = it },
                            enabled = memo != null,
                            label = { Text(if (memo == null) "Open or record a memo first" else "Transcript") },
                            minLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                enabled = transcript.isNotBlank(),
                                onClick = {
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, transcript)
                                    ctx.startActivity(Intent.createChooser(send, "Share transcript"))
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Share") }
                            Button(enabled = memo != null && !busy, onClick = { save() }, modifier = Modifier.weight(1f)) { Text("Save") }
                        }
                    }
                }
            }
        }
    }

    if (showRedactDialog && memo != null) {
        AlertDialog(
            onDismissRequest = { showRedactDialog = false },
            title = { Text("Redact Audio Span") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Overwrites the samples in memory. The transcript text is not changed: edit it yourself before you save.", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                    OutlinedTextField(
                        value = redactStartText,
                        onValueChange = {
                            redactStartText = it.filter(Char::isDigit).take(9)
                            detectedPiiSpans = emptyList()
                            piiPreviewText = ""
                        },
                        label = { Text("Start (ms)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = redactEndText,
                        onValueChange = {
                            redactEndText = it.filter(Char::isDigit).take(9)
                            detectedPiiSpans = emptyList()
                            piiPreviewText = ""
                        },
                        label = { Text("End (ms)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = redactMode == "silence", onClick = { redactMode = "silence" }, label = { Text("Silence") })
                        FilterChip(selected = redactMode == "beep", onClick = { redactMode = "beep" }, label = { Text("1 kHz beep") })
                    }
                    OutlinedTextField(
                        value = redactKeywordsText,
                        onValueChange = { redactKeywordsText = it.take(256) },
                        label = { Text("Custom keywords (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = {
                            val cur = memo ?: return@OutlinedButton
                            if (transcript.isBlank()) {
                                detectedPiiSpans = emptyList()
                                piiPreviewText = "No transcript text available for PII scan."
                                return@OutlinedButton
                            }
                            val kws = redactKeywordsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            val seg = TranscriptSegment(0, cur.stats.durationMs.coerceAtLeast(1), transcript)
                            val scan = VoiceForensic.detectPiiRedactionSpans(listOf(seg), kws, redactMode)
                            detectedPiiSpans = scan.spans
                            piiPreviewText = if (scan.spans.isEmpty()) {
                                "No email, phone, card, SSN or coordinate pattern and no keyword found. Spoken numbers written as words are missed."
                            } else {
                                val cats = scan.counts.entries.joinToString(", ") { "${it.key}=${it.value}" }
                                "Found: $cats. The transcript has no times, so the whole recording will be overwritten. Enter start and end to keep the rest."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Auto-detect PII spans") }
                    if (piiPreviewText.isNotEmpty()) {
                        Text(piiPreviewText, fontSize = 12.sp, color = KaeruTokens.Cyan)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cur = memo ?: return@Button
                    val toApply = if (detectedPiiSpans.isNotEmpty()) {
                        detectedPiiSpans.map { it.copy(mode = redactMode) }
                    } else {
                        val sMs = redactStartText.toIntOrNull()
                        val eMs = redactEndText.toIntOrNull()
                        if (sMs == null || eMs == null || eMs <= sMs) {
                            status = "Enter valid start/end ms"
                            return@Button
                        }
                        listOf(RedactSpan(sMs, eMs, redactMode))
                    }
                    showRedactDialog = false
                    var updatedWav: ByteArray? = null
                    var applied: List<RedactSpan> = emptyList()
                    run({
                        val (w, sp) = VoiceForensic.redactWavSpans(cur.wav, toApply)
                        updatedWav = w
                        applied = sp
                    }) {
                        val w = updatedWav
                        if (w != null && applied.isNotEmpty() && memo === cur) {
                            memo = Memo(w, title, transcript, cur.file)
                            redactedSpans = redactedSpans + applied
                            lastReceipt = VoiceForensic.buildReceipt(w, redactedSpans)
                            status = "Redacted ${applied.size} span(s) (${applied.first().mode})"
                        } else {
                            status = "Span outside audio duration"
                        }
                    }
                }) { Text("Redact") }
            },
            dismissButton = { TextButton(onClick = { showRedactDialog = false }) { Text("Cancel") } },
        )
    }

    val exportUri = pendingKcaseUri
    if (exportUri != null && memo != null) {
        AlertDialog(
            onDismissRequest = {
                kcasePassInput = ""
                kcaseHmacInput = ""
                pendingKcaseUri = null
            },
            title = { Text("Export Voice .kcase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AES-256-GCM encrypted bundle (PBKDF2 210k) containing WAV + canonical receipt.", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                    PassField(kcasePassInput, "Bundle passphrase") { kcasePassInput = it }
                    PassField(kcaseHmacInput, "Optional HMAC seal key") { kcaseHmacInput = it }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && kcasePassInput.isNotEmpty(),
                    onClick = {
                        val cur = memo ?: return@Button
                        val pwChars = kcasePassInput.toCharArray()
                        val hmacBytes = kcaseHmacInput.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
                        val spansSnapshot = redactedSpans.toList()
                        kcasePassInput = ""
                        kcaseHmacInput = ""
                        pendingKcaseUri = null
                        var exportedReceipt: VoiceReceipt? = null
                        run({
                            try {
                                val (blob, rcpt) = VoiceCaseBundle.packVoice(cur.wav, pwChars, spansSnapshot, hmacBytes)
                                try {
                                    ctx.contentResolver.openOutputStream(exportUri)?.use { it.write(blob) }
                                        ?: error("Could not open destination stream")
                                    exportedReceipt = rcpt
                                } finally {
                                    blob.fill(0)
                                }
                            } finally {
                                pwChars.fill('\u0000')
                                hmacBytes?.fill(0)
                            }
                        }) {
                            lastReceipt = exportedReceipt
                            status = "Exported .kcase (${exportedReceipt?.captureSha256?.take(12)}…)"
                        }
                    },
                ) { Text("Export") }
            },
            dismissButton = {
                TextButton(onClick = {
                    kcasePassInput = ""
                    kcaseHmacInput = ""
                    pendingKcaseUri = null
                }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PassField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Runs [onStop] when the app leaves the screen. */
@Composable
private fun LifecycleStop(onStop: () -> Unit) {
    val activity = LocalContext.current as ComponentActivity
    val latest by rememberUpdatedState(onStop)
    DisposableEffect(activity) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) latest() }
        activity.lifecycle.addObserver(watcher)
        onDispose { activity.lifecycle.removeObserver(watcher) }
    }
}

@Composable
private fun WaveformCanvas(peaks: List<Float>, modifier: Modifier = Modifier) {
    val activeBrush = remember {
        Brush.verticalGradient(listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald, KaeruTokens.EmeraldGlow))
    }
    Spacer(
        modifier
            .background(KaeruTokens.CodeSurface, MaterialTheme.shapes.medium)
            .drawWithCache {
                val mid = size.height / 2f
                onDrawBehind {
                    drawLine(KaeruTokens.BorderSubtle, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.5f)
                    if (peaks.isEmpty()) return@onDrawBehind
                    val slot = size.width / peaks.size
                    val barW = (slot * 0.56f).coerceAtLeast(3f)
                    for (i in peaks.indices) {
                        val v = peaks[i].coerceIn(0.05f, 1f)
                        val half = v * size.height * 0.42f
                        val x = i * slot + (slot - barW) / 2f
                        val color = if (v > 0.7f) KaeruTokens.EmeraldGlow else if (v > 0.35f) KaeruTokens.Emerald else Color(0xFF285947)
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x, mid - half),
                            size = Size(barW, half * 2f),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                        )
                    }
                }
            },
    )
}
