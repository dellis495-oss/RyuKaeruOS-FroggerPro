// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Local Whisper CLI wrapper, model validator, timestamp parser, and ryu_shared exporter.
package org.froggerpro.voice.core

import java.io.File
import java.security.MessageDigest

data class TranscriptSegment(
    val startMs: Int,
    val endMs: Int,
    val text: String,
)

object WhisperRunner {
    const val MIN_MODEL_BYTES = 1_048_576L
    val CANDIDATES = listOf("ryu-voice", "whisper-cli", "whisper-cpp")
    private val SEGMENT_RE = Regex(
        """^\s*\[(?:(\d{2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(?:(\d{2}):)?(\d{2}):(\d{2})[.,](\d{3})]\s*(.*)$""",
    )

    fun detectBinary(searchDirs: List<String> = emptyList()): File? {
        val envDirs = (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { it.isNotBlank() }
        val dirs = searchDirs + envDirs + listOf("/system_ext/bin", "/vendor/bin")
        for (name in CANDIDATES) {
            for (dir in dirs) {
                val f = File(dir, name)
                if (f.isFile && f.canExecute()) return f
            }
        }
        return null
    }

    fun validateModelPath(path: String): Pair<Boolean, String> {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return false to "No model path provided"
        val f = File(trimmed)
        if (!f.exists()) return false to "Model not found: $trimmed"
        if (!f.isFile) return false to "Not a regular file: $trimmed"
        if (!f.canRead()) return false to "Model file is not readable: $trimmed"
        val ext = f.extension.lowercase()
        if (ext !in setOf("bin", "gguf", "pt")) return false to "Unexpected model extension: .$ext"
        if (f.length() < MIN_MODEL_BYTES) return false to "Model file is unexpectedly small (< 1 MiB)"
        return true to "Model ready"
    }

    private fun tsToMs(h: String, m: String, s: String, ms: String): Int =
        (((h.ifEmpty { "0" }).toInt() * 60 + m.toInt()) * 60 + s.toInt()) * 1000 + ms.toInt()

    fun parseOutput(text: String): Pair<List<TranscriptSegment>, String> {
        val segments = ArrayList<TranscriptSegment>()
        val lines = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = SEGMENT_RE.matchEntire(line)
            if (m != null) {
                val g = m.groupValues
                val startMs = tsToMs(g[1], g[2], g[3], g[4])
                val endMs = tsToMs(g[5], g[6], g[7], g[8])
                val body = g[9].trim()
                if (body.isNotEmpty()) {
                    segments.add(TranscriptSegment(startMs, endMs, body))
                    lines.add(body)
                }
            } else if (!line.startsWith("whisper_") && !line.startsWith("main:")) {
                lines.add(line)
            }
        }
        return segments to lines.joinToString(" ").trim()
    }

    fun exportMarkdown(meta: VoiceMetadata, segments: List<TranscriptSegment>): String = buildString {
        appendLine("# ${meta.title.ifBlank { "Voice Memo" }}")
        appendLine()
        appendLine("- **ID**: `${meta.id}`")
        appendLine("- **Created**: ${meta.createdUtc}")
        appendLine("- **Duration**: ${VoiceVault.formatMs(meta.durationMs)}")
        appendLine("- **Audio**: ${meta.sampleRate} Hz, ${meta.channels}ch PCM16")
        appendLine()
        appendLine("## Transcript")
        appendLine()
        if (segments.isNotEmpty()) {
            for (seg in segments) {
                appendLine("- `[${VoiceVault.formatMs(seg.startMs)}]` ${seg.text}")
            }
        } else {
            appendLine(meta.transcript.trim().ifEmpty { "_No transcript yet._" })
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    fun buildSharedManifest(meta: VoiceMetadata, filename: String, body: ByteArray, sourceSlot: String = "android"): String {
        return buildString {
            appendLine("{")
            appendLine("  \"version\": 1,")
            appendLine("  \"id\": \"${escapeJson(meta.id)}\",")
            appendLine("  \"created_utc\": \"${escapeJson(meta.createdUtc)}\",")
            appendLine("  \"source_slot\": \"${escapeJson(sourceSlot)}\",")
            appendLine("  \"kind\": \"voice_transcript\",")
            appendLine("  \"title\": \"${escapeJson(meta.title)}\",")
            appendLine("  \"filename\": \"${escapeJson(filename)}\",")
            appendLine("  \"sha256\": \"${sha256Hex(body)}\",")
            appendLine("  \"bytes\": ${body.size}")
            append('}')
        }
    }
}
