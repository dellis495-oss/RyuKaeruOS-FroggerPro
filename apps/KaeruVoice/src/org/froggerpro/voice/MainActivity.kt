// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruVoice: Offline Private Voice Memo + AES-256-GCM .kvoc Vault + Local Whisper Transcription.
package org.froggerpro.voice

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
import org.froggerpro.voice.core.VoiceMetadata
import org.froggerpro.voice.core.VoiceVault
import org.froggerpro.voice.core.WhisperRunner
import java.io.File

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

@Composable
private fun VoiceApp(vaultDir: File) {
    var tab by remember { mutableIntStateOf(0) }
    var wavBytes by remember { mutableStateOf(VoiceVault.makeTestToneWav(1.5, 440.0)) }
    val stats = remember(wavBytes) { VoiceVault.analyzeWav(wavBytes, 64) }
    var memoTitle by remember { mutableStateOf("Field Memo") }
    var passphrase by remember { mutableStateOf("") }
    var modelPath by remember { mutableStateOf("") }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Offline · zero network permission") }
    var vaultFiles by remember {
        mutableStateOf(if (vaultDir.isDirectory) vaultDir.listFiles { f -> f.extension == "kvoc" }?.sortedByDescending { it.lastModified() } ?: emptyList() else emptyList())
    }
    val whisperBin = remember { WhisperRunner.detectBinary() }

    val navItems = remember {
        listOf(
            KaeruNavItem("Record", Icons.Rounded.Mic),
            KaeruNavItem("Vault", Icons.Rounded.Lock),
            KaeruNavItem("Whisper", Icons.Rounded.Description),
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
                )
            }
        },
        bottomBar = {
            KaeruNavBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.navigationBarsPadding(),
            )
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
            when (tab) {
                0 -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("Duration", VoiceVault.formatMs(stats.durationMs), KaeruTokens.EmeraldGlow, modifier = Modifier.weight(1f))
                        MetricTile("RMS", "${stats.rmsDbfs} dB", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                        MetricTile("Peak", "${stats.peakDbfs} dB", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                    }
                    SectionCard("Waveform Preview", Icons.Rounded.GraphicEq, trailing = { StatusPill("PCM16", KaeruTokens.EmeraldGlow) }) {
                        WaveformCanvas(stats.peaks, Modifier.fillMaxWidth().height(128.dp))
                    }
                    SectionCard("Encrypt & Save (.kvoc)", Icons.Rounded.Lock) {
                        OutlinedTextField(
                            value = memoTitle,
                            onValueChange = { memoTitle = it },
                            label = { Text("Memo title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("AES-256-GCM passphrase") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    wavBytes = VoiceVault.makeTestToneWav(1.8, 523.25)
                                    status = "Sample refreshed (16 kHz PCM16)"
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Sample")
                            }
                            Button(
                                onClick = {
                                    if (passphrase.isEmpty()) {
                                        status = "Enter a passphrase to encrypt"
                                        return@Button
                                    }
                                    vaultDir.mkdirs()
                                    val id = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                                    val meta = VoiceMetadata(id, memoTitle.ifBlank { "Field Memo" }, VoiceVault.utcNowIso(), stats.durationMs, stats.sampleRate, stats.channels, transcript)
                                    val blob = VoiceVault.encryptKvoc(wavBytes, passphrase, meta)
                                    File(vaultDir, "$id.kvoc").writeBytes(blob)
                                    vaultFiles = vaultDir.listFiles { f -> f.extension == "kvoc" }?.sortedByDescending { it.lastModified() } ?: emptyList()
                                    status = "Encrypted .kvoc saved (${blob.size} B)"
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruColorsOnPrimary),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Encrypt")
                            }
                        }
                    }
                }
                1 -> {
                    SectionCard("Encrypted Vault", Icons.Rounded.Lock, trailing = { StatusPill("${vaultFiles.size} files", KaeruTokens.Cyan) }) {
                        Text(
                            "AES-256-GCM + PBKDF2-HMAC-SHA256. Cross-compatible with Linux kaeru-voice. Titles and transcripts stay encrypted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KaeruTokens.TextSecondary,
                        )
                    }
                    if (vaultFiles.isEmpty()) {
                        KaeruCard {
                            Text("No encrypted memos yet. Encrypt a memo from the Record tab.", color = KaeruTokens.TextSecondary)
                        }
                    } else {
                        for (file in vaultFiles) {
                            val hdr = remember(file) { runCatching { VoiceVault.peekHeader(file.readBytes()) }.getOrNull() }
                            if (hdr != null) {
                                KaeruCard(
                                    onClick = {
                                        if (passphrase.isEmpty()) {
                                            status = "Enter passphrase on Record tab first"
                                            return@KaeruCard
                                        }
                                        runCatching { VoiceVault.decryptKvoc(file.readBytes(), passphrase) }
                                            .onSuccess { (meta, audio) ->
                                                memoTitle = meta.title
                                                transcript = meta.transcript
                                                wavBytes = audio
                                                status = "Unlocked: ${meta.title}"
                                            }
                                            .onFailure { status = it.message ?: "Decrypt failed" }
                                    },
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(hdr.id, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                        StatusPill(VoiceVault.formatMs(hdr.durationMs), KaeruTokens.EmeraldGlow)
                                    }
                                    Text(hdr.createdUtc, fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                                }
                            }
                        }
                    }
                }
                else -> {
                    val (modelOk, modelMsg) = remember(modelPath) { WhisperRunner.validateModelPath(modelPath) }
                    SectionCard(
                        "Local Whisper Engine",
                        Icons.Rounded.Description,
                        trailing = { StatusPill(if (whisperBin != null) "Ready" else "Missing CLI", if (whisperBin != null) KaeruTokens.EmeraldGlow else KaeruTokens.Amber) },
                    ) {
                        Text(
                            whisperBin?.absolutePath ?: "Install ryu-voice or whisper-cli on device for local transcription.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KaeruTokens.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = modelPath,
                            onValueChange = { modelPath = it },
                            label = { Text("Local model (.bin / .gguf)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(modelMsg, fontSize = 12.sp, color = if (modelOk) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary)
                    }
                    SectionCard("Transcript", Icons.Rounded.Share) {
                        Text(
                            transcript.ifBlank { "No transcript generated yet." },
                            color = if (transcript.isBlank()) KaeruTokens.TextSecondary else KaeruTokens.TextPrimary,
                        )
                    }
                }
            }
        }
    }
}

private val KaeruColorsOnPrimary = Color(0xFF040E09)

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
