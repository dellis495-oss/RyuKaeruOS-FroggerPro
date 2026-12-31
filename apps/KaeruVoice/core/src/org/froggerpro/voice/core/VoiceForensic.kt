// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin forensic PCM16 WAV span redaction, acoustic chain-of-custody receipts,
// FieldCaseBundle-compatible .kcase packing, and cross-OS ryu_shared voice index LWW sync.
package org.froggerpro.voice.core

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.froggerpro.common.KaeruCaseBundle

data class WavLayout(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val blockAlign: Int,
    val dataOffset: Int,
    val dataSize: Int,
    val frameCount: Int,
    val durationMs: Int,
)

data class RedactSpan(
    val startMs: Int,
    val endMs: Int,
    val mode: String = "silence",
)

data class VoiceReceipt(
    val byteLength: Int,
    val captureSha256: String,
    val channels: Int,
    val durationMs: Int,
    val redactedSpans: List<RedactSpan>,
    val sampleRate: Int,
    val timestampUtc: String,
    val hmacSha256: String? = null,
) {
    fun toCanonicalJson(includeSeal: Boolean = true): String = buildString {
        val sortedSpans = redactedSpans.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.mode }))
        val spansJson = buildString {
            append('[')
            sortedSpans.forEachIndexed { idx, sp ->
                if (idx > 0) append(',')
                append("{\"end_ms\":").append(sp.endMs)
                append(",\"mode\":").append(VoiceForensic.jsonString(sp.mode))
                append(",\"start_ms\":").append(sp.startMs)
                append('}')
            }
            append(']')
        }
        val fields = ArrayList<Pair<String, String>>(8)
        fields.add("byte_length" to byteLength.toString())
        fields.add("capture_sha256" to VoiceForensic.jsonString(captureSha256.lowercase()))
        fields.add("channels" to channels.toString())
        fields.add("duration_ms" to durationMs.toString())
        if (includeSeal && hmacSha256 != null) {
            fields.add("hmac_sha256" to VoiceForensic.jsonString(hmacSha256.lowercase()))
        }
        fields.add("redacted_spans" to spansJson)
        fields.add("sample_rate" to sampleRate.toString())
        fields.add("timestamp_utc" to VoiceForensic.jsonString(timestampUtc))
        fields.sortBy { it.first }
        append('{')
        fields.forEachIndexed { idx, (k, v) ->
            if (idx > 0) append(',')
            append(VoiceForensic.jsonString(k)).append(':').append(v)
        }
        append('}')
    }
}

data class VoiceReceiptVerification(
    val valid: Boolean,
    val errors: List<String>,
)

data class VoiceIndexEntry(
    val id: String,
    val title: String,
    val createdUtc: String,
    val updatedUtc: String,
    val durationMs: Int,
    val sampleRate: Int = 16000,
    val channels: Int = 1,
    val deleted: Boolean = false,
    val sha256: String = "",
)

data class PiiScanResult(
    val spans: List<RedactSpan>,
    val counts: Map<String, Int>,
    val totalMatches: Int,
)

object VoiceForensic {
    const val MAX_WAV_BYTES = 64 * 1024 * 1024
    const val BEEP_FREQ_HZ = 1000L
    const val BEEP_AMPLITUDE = 12000L
    const val VOICE_INDEX_FORMAT = "kaeru-voice-index-v1"
    private val ALLOWED_MODES = setOf("silence", "beep")
    internal val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    fun hmacSha256Hex(key: ByteArray, data: ByteArray): String {
        require(key.isNotEmpty()) { "HMAC key must not be empty" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    internal fun constantTimeHexEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(
            a.lowercase().toByteArray(StandardCharsets.US_ASCII),
            b.lowercase().toByteArray(StandardCharsets.US_ASCII),
        )

    private fun u16le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    /** Strictly parses a 16-bit PCM RIFF/WAVE buffer (64 MiB cap, fail-closed on malformed chunks). */
    fun parseWavPcm16(data: ByteArray): WavLayout {
        require(data.size >= 44) { "WAV data too short" }
        require(data.size <= MAX_WAV_BYTES) { "WAV data exceeds 64 MiB limit" }
        require(
            data[0] == 'R'.code.toByte() && data[1] == 'I'.code.toByte() &&
                data[2] == 'F'.code.toByte() && data[3] == 'F'.code.toByte() &&
                data[8] == 'W'.code.toByte() && data[9] == 'A'.code.toByte() &&
                data[10] == 'V'.code.toByte() && data[11] == 'E'.code.toByte(),
        ) { "Invalid RIFF/WAVE header" }
        val riffSize = u32le(data, 4)
        require(riffSize >= 4L && 8L + riffSize <= data.size.toLong()) { "Truncated or invalid RIFF size" }
        val riffEnd = (8L + riffSize).toInt()

        var pos = 12
        var sampleRate = 0
        var channels = 0
        var blockAlign = 0
        var hasFmt = false
        var dataOffset = -1
        var dataSize = -1

        while (pos + 8 <= riffEnd) {
            val id = String(data, pos, 4, StandardCharsets.US_ASCII)
            val csizeLong = u32le(data, pos + 4)
            val bodyStart = pos + 8L
            val bodyEnd = bodyStart + csizeLong
            require(bodyEnd <= riffEnd.toLong()) { "Truncated WAV chunk: $id" }
            val csize = csizeLong.toInt()
            when (id) {
                "fmt " -> {
                    require(!hasFmt) { "Duplicate WAV fmt chunk" }
                    require(csize >= 16) { "WAV fmt chunk too short" }
                    val bs = bodyStart.toInt()
                    val audioFmt = u16le(data, bs)
                    channels = u16le(data, bs + 2)
                    sampleRate = u32le(data, bs + 4).toInt()
                    val byteRate = u32le(data, bs + 8)
                    blockAlign = u16le(data, bs + 12)
                    val bits = u16le(data, bs + 14)
                    require(audioFmt == 1) { "Only uncompressed PCM WAV supported (got format $audioFmt)" }
                    require(bits == 16) { "Only 16-bit PCM WAV supported (got $bits-bit)" }
                    require(channels in 1..8) { "Unsupported channel count: $channels" }
                    require(sampleRate in 1..384_000) { "Unsupported sample rate: $sampleRate" }
                    val expectedAlign = channels * 2
                    require(blockAlign == expectedAlign && byteRate == sampleRate.toLong() * expectedAlign.toLong()) {
                        "Inconsistent WAV block_align / byte_rate"
                    }
                    hasFmt = true
                }
                "data" -> {
                    require(dataOffset < 0) { "Duplicate WAV data chunk" }
                    dataOffset = bodyStart.toInt()
                    dataSize = csize
                }
            }
            val nextPos = bodyEnd + (csizeLong and 1L)
            require(nextPos <= Int.MAX_VALUE.toLong()) { "WAV offset overflow" }
            pos = nextPos.toInt()
        }
        require(hasFmt) { "Missing WAV fmt chunk" }
        require(dataOffset >= 0) { "Missing WAV data chunk" }
        require(dataSize % blockAlign == 0) { "WAV data size is not aligned to sample frame size" }
        val frameCount = dataSize / blockAlign
        val durationMs = ((frameCount.toLong() * 1000L) / sampleRate.toLong()).toInt()
        return WavLayout(sampleRate, channels, 16, blockAlign, dataOffset, dataSize, frameCount, durationMs)
    }

    /** Exact integer 1 kHz triangle wave in [-12000, +12000], byte-for-byte identical to Python. */
    internal fun deterministicBeepSample(frameOffset: Long, sampleRate: Int): Short {
        val sr = sampleRate.toLong()
        val p = (frameOffset * BEEP_FREQ_HZ) % sr
        val p4 = p * 4L
        val q = p4 / sr
        val rem = p4 % sr
        val step = (BEEP_AMPLITUDE * rem) / sr
        val v = when (q) {
            0L -> step
            1L -> BEEP_AMPLITUDE - step
            2L -> -step
            else -> -BEEP_AMPLITUDE + step
        }
        return v.toShort()
    }

    /** Losslessly redacts [startMs, endMs) spans in-place with silence or deterministic 1 kHz beep. */
    fun redactWavSpans(wavBytes: ByteArray, spans: List<RedactSpan>): Pair<ByteArray, List<RedactSpan>> {
        val layout = parseWavPcm16(wavBytes)
        val normalized = spans.map { sp ->
            val mode = sp.mode.trim().lowercase()
            require(mode in ALLOWED_MODES) { "Unsupported redaction mode: ${sp.mode}" }
            require(sp.startMs >= 0 && sp.endMs > sp.startMs) { "Invalid redaction span [${sp.startMs}, ${sp.endMs})" }
            RedactSpan(sp.startMs, sp.endMs, mode)
        }.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.mode }))

        val out = wavBytes.copyOf()
        val applied = ArrayList<RedactSpan>()
        for (sp in normalized) {
            val sr = layout.sampleRate.toLong()
            val startFrame = minOf(layout.frameCount.toLong(), (sp.startMs.toLong() * sr) / 1000L).toInt()
            // The length in ms is rounded down: a span up to it must also cover the last samples.
            val endFrame = if (sp.endMs >= layout.durationMs) layout.frameCount
                else ((sp.endMs.toLong() * sr) / 1000L).toInt()
            if (endFrame <= startFrame) continue
            if (sp.mode == "silence") {
                val bStart = layout.dataOffset + startFrame * layout.blockAlign
                val bEnd = layout.dataOffset + endFrame * layout.blockAlign
                out.fill(0, bStart, bEnd)
            } else {
                for (f in startFrame until endFrame) {
                    val sample = deterministicBeepSample((f - startFrame).toLong(), layout.sampleRate).toInt()
                    val lo = (sample and 0xFF).toByte()
                    val hi = ((sample shr 8) and 0xFF).toByte()
                    val fOff = layout.dataOffset + f * layout.blockAlign
                    for (ch in 0 until layout.channels) {
                        val cOff = fOff + ch * 2
                        out[cOff] = lo
                        out[cOff + 1] = hi
                    }
                }
            }
            // The receipt states what was overwritten, not what was asked for.
            applied.add(sp.copy(endMs = minOf(sp.endMs, maxOf(layout.durationMs, sp.startMs + 1))))
        }
        return out to applied
    }

    fun buildReceipt(
        wavBytes: ByteArray,
        redactedSpans: List<RedactSpan> = emptyList(),
        timestampUtc: String = VoiceVault.utcNowIso(),
        hmacKey: ByteArray? = null,
    ): VoiceReceipt {
        val layout = parseWavPcm16(wavBytes)
        val sortedSpans = redactedSpans.map {
            val mode = it.mode.trim().lowercase()
            require(mode in ALLOWED_MODES) { "Unsupported redaction mode: ${it.mode}" }
            RedactSpan(it.startMs, it.endMs, mode)
        }.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.mode }))
        val unsigned = VoiceReceipt(
            byteLength = wavBytes.size,
            captureSha256 = sha256Hex(wavBytes),
            channels = layout.channels,
            durationMs = layout.durationMs,
            redactedSpans = sortedSpans,
            sampleRate = layout.sampleRate,
            timestampUtc = timestampUtc,
            hmacSha256 = null,
        )
        val seal = hmacKey?.let {
            hmacSha256Hex(it, unsigned.toCanonicalJson(includeSeal = false).toByteArray(StandardCharsets.UTF_8))
        }
        return unsigned.copy(hmacSha256 = seal)
    }

    fun verifyReceipt(
        receipt: VoiceReceipt,
        wavBytes: ByteArray,
        hmacKey: ByteArray? = null,
        requireHmac: Boolean = false,
    ): VoiceReceiptVerification {
        val errors = ArrayList<String>()
        val layout = try {
            parseWavPcm16(wavBytes)
        } catch (exc: IllegalArgumentException) {
            return VoiceReceiptVerification(false, listOf(exc.message ?: "Invalid WAV"))
        }
        if (receipt.byteLength != wavBytes.size) errors.add("byte_length mismatch")
        if (!constantTimeHexEquals(sha256Hex(wavBytes), receipt.captureSha256)) errors.add("capture_sha256 mismatch")
        if (receipt.sampleRate != layout.sampleRate) errors.add("sample_rate mismatch")
        if (receipt.channels != layout.channels) errors.add("channels mismatch")
        if (receipt.durationMs != layout.durationMs) errors.add("duration_ms mismatch")

        val seal = receipt.hmacSha256
        if (requireHmac && seal == null) errors.add("Missing required HMAC seal")
        if (seal != null) {
            if (hmacKey == null) {
                errors.add("HMAC seal present but no verification key supplied")
            } else if (hmacKey.isEmpty()) {
                errors.add("HMAC key must not be empty")
            } else {
                val expected = hmacSha256Hex(
                    hmacKey,
                    receipt.toCanonicalJson(includeSeal = false).toByteArray(StandardCharsets.UTF_8),
                )
                if (!constantTimeHexEquals(seal, expected)) errors.add("hmac_sha256 mismatch")
            }
        }
        return VoiceReceiptVerification(errors.isEmpty(), errors)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseReceiptJson(json: String): VoiceReceipt {
        val root = JsonReader(json).parseRoot() as? Map<String, Any?> ?: error("Invalid receipt JSON")
        val rawSpans = root["redacted_spans"] as? List<*> ?: error("Missing redacted_spans")
        val spans = rawSpans.map { item ->
            val m = item as? Map<String, Any?> ?: error("Invalid span object")
            RedactSpan(
                startMs = (m["start_ms"] as? Number)?.toInt() ?: error("Missing start_ms"),
                endMs = (m["end_ms"] as? Number)?.toInt() ?: error("Missing end_ms"),
                mode = m["mode"] as? String ?: "silence",
            )
        }
        return VoiceReceipt(
            byteLength = (root["byte_length"] as? Number)?.toInt() ?: error("Missing byte_length"),
            captureSha256 = (root["capture_sha256"] as? String ?: error("Missing capture_sha256")).lowercase(),
            channels = (root["channels"] as? Number)?.toInt() ?: error("Missing channels"),
            durationMs = (root["duration_ms"] as? Number)?.toInt() ?: error("Missing duration_ms"),
            redactedSpans = spans,
            sampleRate = (root["sample_rate"] as? Number)?.toInt() ?: error("Missing sample_rate"),
            timestampUtc = root["timestamp_utc"] as? String ?: error("Missing timestamp_utc"),
            hmacSha256 = (root["hmac_sha256"] as? String)?.lowercase(),
        )
    }

    // ------------------------------------------------------------ Cross-OS Voice Index LWW Sync

    private fun compareEntries(a: VoiceIndexEntry, b: VoiceIndexEntry): Int {
        val tsA = a.updatedUtc.ifEmpty { a.createdUtc }
        val tsB = b.updatedUtc.ifEmpty { b.createdUtc }
        val cmpTs = tsA.compareTo(tsB)
        if (cmpTs != 0) return cmpTs
        val delA = if (a.deleted) 1 else 0
        val delB = if (b.deleted) 1 else 0
        if (delA != delB) return delA - delB
        val cmpTitle = a.title.compareTo(b.title)
        if (cmpTitle != 0) return cmpTitle
        return a.sha256.lowercase().compareTo(b.sha256.lowercase())
    }

    fun mergeVoiceIndexes(local: List<VoiceIndexEntry>, remote: List<VoiceIndexEntry>): List<VoiceIndexEntry> {
        val map = LinkedHashMap<String, VoiceIndexEntry>()
        for (e in local + remote) {
            if (e.id.isBlank()) continue
            val cur = map[e.id]
            if (cur == null || compareEntries(e, cur) > 0) map[e.id] = e
        }
        return map.values.sortedBy { it.id }
    }

    fun encodeVoiceIndex(entries: List<VoiceIndexEntry>): ByteArray {
        val ordered = entries.sortedBy { it.id }
        val json = buildString {
            append("{\"entries\":[")
            ordered.forEachIndexed { i, e ->
                if (i > 0) append(',')
                append("{\"channels\":").append(e.channels)
                append(",\"created_utc\":").append(jsonString(e.createdUtc))
                append(",\"deleted\":").append(e.deleted)
                append(",\"duration_ms\":").append(e.durationMs)
                append(",\"id\":").append(jsonString(e.id))
                append(",\"sample_rate\":").append(e.sampleRate)
                append(",\"sha256\":").append(jsonString(e.sha256.lowercase()))
                append(",\"title\":").append(jsonString(e.title))
                append(",\"updated_utc\":").append(jsonString(e.updatedUtc))
                append('}')
            }
            append("],\"format\":").append(jsonString(VOICE_INDEX_FORMAT)).append('}')
        }
        return json.toByteArray(StandardCharsets.UTF_8)
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeVoiceIndex(raw: ByteArray): List<VoiceIndexEntry> {
        val root = JsonReader(String(raw, StandardCharsets.UTF_8)).parseRoot() as? Map<String, Any?>
            ?: error("Invalid voice index JSON")
        require(root["format"] == VOICE_INDEX_FORMAT) { "Unsupported voice index format" }
        val items = root["entries"] as? List<*> ?: error("Voice index entries must be a list")
        return items.map { elem ->
            val m = elem as? Map<String, Any?> ?: error("Malformed voice index entry")
            val id = (m["id"] as? String)?.trim().orEmpty()
            require(id.isNotEmpty()) { "Voice index entry missing id" }
            val created = m["created_utc"] as? String ?: ""
            VoiceIndexEntry(
                id = id,
                title = m["title"] as? String ?: "",
                createdUtc = created,
                updatedUtc = (m["updated_utc"] as? String)?.ifEmpty { created } ?: created,
                durationMs = (m["duration_ms"] as? Number)?.toInt() ?: 0,
                sampleRate = (m["sample_rate"] as? Number)?.toInt() ?: 16000,
                channels = (m["channels"] as? Number)?.toInt() ?: 1,
                deleted = m["deleted"] as? Boolean ?: false,
                sha256 = (m["sha256"] as? String ?: "").lowercase(),
            )
        }
    }

    private fun atomicWrite0600(target: File, data: ByteArray) {
        val targetPath = target.toPath()
        require(!Files.isSymbolicLink(targetPath)) { "Refusing symlink target: ${target.name}" }
        target.parentFile?.mkdirs()
        val tmp = File.createTempFile(".${target.name}.", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(data)
            runCatching {
                Files.setPosixFilePermissions(
                    tmp.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                )
            }
            Files.move(tmp.toPath(), targetPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (exc: Exception) {
            tmp.delete()
            throw exc
        }
    }

    fun syncVoiceIndex(localFile: File, sharedFile: File): Pair<List<VoiceIndexEntry>, File?> {
        require(!Files.isSymbolicLink(localFile.toPath())) { "Refusing symlink local index" }
        require(!Files.isSymbolicLink(sharedFile.toPath())) { "Refusing symlink shared index" }
        var backup: File? = null
        val localEntries = if (localFile.exists()) {
            require(localFile.isFile) { "Local index is not a regular file" }
            val bytes = localFile.readBytes()
            val bak = File(localFile.parentFile, "${localFile.name}.bak")
            atomicWrite0600(bak, bytes)
            backup = bak
            decodeVoiceIndex(bytes)
        } else emptyList()

        val remoteEntries = if (sharedFile.exists()) {
            require(sharedFile.isFile) { "Shared index is not a regular file" }
            decodeVoiceIndex(sharedFile.readBytes())
        } else emptyList()

        val merged = mergeVoiceIndexes(localEntries, remoteEntries)
        val payload = encodeVoiceIndex(merged)
        atomicWrite0600(localFile, payload)
        atomicWrite0600(sharedFile, payload)
        return merged to backup
    }

    // ------------------------------------------------------------ Transcript PII / Keyword Auto-Redaction Mapper

    private val PII_PATTERNS: List<Pair<String, Regex>> = listOf(
        "email" to Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
        "ssn" to Regex("""(?<!\d)\d{3}-\d{2}-\d{4}(?!\d)"""),
        "phone" to Regex("""(?<!\w)(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]\d{3}[\s.-]\d{4}(?!\w)"""),
        "gps" to Regex("""(?<![\w.])-?(?:90(?:\.0+)?|[1-8]?\d\.\d{4,})\s*,\s*-?(?:180(?:\.0+)?|(?:1[0-7]\d|[1-9]?\d)\.\d{4,})(?![\w.])"""),
        "credit_card" to Regex("""(?<!\d)(?:\d[ -]?){13,19}(?!\d)"""),
    )

    private fun mergeSpans(spans: List<RedactSpan>): List<RedactSpan> {
        if (spans.isEmpty()) return emptyList()
        val ordered = spans.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.mode }))
        val merged = ArrayList<RedactSpan>(ordered.size)
        merged.add(ordered.first())
        for (cur in ordered.drop(1)) {
            val prev = merged.last()
            if (cur.mode == prev.mode && cur.startMs <= prev.endMs) {
                merged[merged.lastIndex] = RedactSpan(prev.startMs, maxOf(prev.endMs, cur.endMs), prev.mode)
            } else {
                merged.add(cur)
            }
        }
        return merged
    }

    /**
     * Scans timestamped [TranscriptSegment]s for PII/custom keywords.
     * Privacy guarantee: returns merged spans + category-only counts — NEVER returns or logs raw PII strings.
     */
    fun detectPiiRedactionSpans(
        segments: List<TranscriptSegment>,
        keywords: List<String> = emptyList(),
        mode: String = "silence",
    ): PiiScanResult {
        val normMode = mode.trim().lowercase()
        require(normMode in ALLOWED_MODES) { "Unsupported redaction mode: $mode" }
        val kwPatterns = keywords.mapNotNull { raw ->
            val clean = raw.trim()
            if (clean.isEmpty()) null
            else Regex("""(?<!\w)${Regex.escape(clean)}(?!\w)""", RegexOption.IGNORE_CASE)
        }
        val counts = sortedMapOf<String, Int>()
        val rawSpans = ArrayList<RedactSpan>()
        for (seg in segments) {
            if (seg.startMs < 0 || seg.endMs <= seg.startMs || seg.text.isEmpty()) continue
            var matchedAny = false
            for ((category, pat) in PII_PATTERNS) {
                var hits = 0
                for (m in pat.findAll(seg.text)) {
                    if (category == "credit_card") {
                        val digits = m.value.count { it.isDigit() }
                        if (digits !in 13..19) continue
                    }
                    hits++
                }
                if (hits > 0) {
                    counts[category] = (counts[category] ?: 0) + hits
                    matchedAny = true
                }
            }
            var kwHits = 0
            for (pat in kwPatterns) {
                kwHits += pat.findAll(seg.text).count()
            }
            if (kwHits > 0) {
                counts["keyword"] = (counts["keyword"] ?: 0) + kwHits
                matchedAny = true
            }
            if (matchedAny) {
                rawSpans.add(RedactSpan(seg.startMs, seg.endMs, normMode))
            }
        }
        val merged = mergeSpans(rawSpans)
        return PiiScanResult(merged, counts.toMap(), counts.values.sum())
    }

    internal fun jsonString(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    internal class JsonReader(private val s: String) {
        private var p = 0
        fun parseRoot(): Any? {
            ws(); val v = value(); ws()
            require(p == s.length) { "Trailing JSON at $p" }
            return v
        }
        private fun ws() { while (p < s.length && s[p].isWhitespace()) p++ }
        private fun value(): Any? {
            ws(); require(p < s.length) { "Unexpected EOF" }
            return when (s[p]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                '-', in '0'..'9' -> num()
                else -> error("Bad JSON char '${s[p]}' at $p")
            }
        }
        private fun lit(t: String, v: Any?): Any? {
            require(s.startsWith(t, p)) { "Expected $t at $p" }
            p += t.length; return v
        }
        private fun obj(): Map<String, Any?> {
            p++; val m = LinkedHashMap<String, Any?>(); ws()
            if (p < s.length && s[p] == '}') { p++; return m }
            while (true) {
                ws(); require(p < s.length && s[p] == '"') { "Expected key at $p" }
                val k = str(); ws(); require(p < s.length && s[p] == ':') { "Expected ':'" }; p++
                m[k] = value(); ws(); require(p < s.length) { "Unterminated object" }
                when (s[p++]) { ',' -> continue; '}' -> return m; else -> error("Expected ',' or '}'") }
            }
        }
        private fun arr(): List<Any?> {
            p++; val l = ArrayList<Any?>(); ws()
            if (p < s.length && s[p] == ']') { p++; return l }
            while (true) {
                l.add(value()); ws(); require(p < s.length) { "Unterminated array" }
                when (s[p++]) { ',' -> continue; ']' -> return l; else -> error("Expected ',' or ']'") }
            }
        }
        private fun str(): String {
            p++; val sb = StringBuilder()
            while (p < s.length) {
                val c = s[p++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    require(p < s.length) { "Unterminated escape" }
                    when (val e = s[p++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                        'u' -> {
                            require(p + 4 <= s.length) { "Truncated \\u escape" }
                            sb.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4
                        }
                        else -> error("Invalid escape \\$e")
                    }
                } else sb.append(c)
            }
            error("Unterminated string")
        }
        private fun num(): Number {
            val st = p
            if (s[p] == '-') p++
            while (p < s.length && s[p].isDigit()) p++
            var flt = false
            if (p < s.length && s[p] == '.') { flt = true; p++; while (p < s.length && s[p].isDigit()) p++ }
            if (p < s.length && (s[p] == 'e' || s[p] == 'E')) {
                flt = true; p++; if (p < s.length && (s[p] == '+' || s[p] == '-')) p++
                while (p < s.length && s[p].isDigit()) p++
            }
            val tok = s.substring(st, p)
            return if (flt) tok.toDouble() else tok.toLong()
        }
    }
}

/** Thin KaeruVoice adapter delegating `.kcase` (KCASE1\0\0) packing/unpacking to `KaeruCaseBundle`. */
object VoiceCaseBundle {
    val MAGIC: ByteArray get() = KaeruCaseBundle.MAGIC
    const val SALT_LEN = KaeruCaseBundle.SALT_LEN
    const val NONCE_LEN = KaeruCaseBundle.NONCE_LEN
    const val HEADER_LEN = KaeruCaseBundle.HEADER_LEN
    const val DEFAULT_ITERATIONS = KaeruCaseBundle.DEFAULT_ITERATIONS
    const val MAX_ENTRIES = KaeruCaseBundle.MAX_ENTRIES
    const val MAX_ENTRY_BYTES = KaeruCaseBundle.MAX_ENTRY_BYTES
    const val MAX_TOTAL_BYTES = KaeruCaseBundle.MAX_TOTAL_BYTES
    const val MANIFEST_ENTRY = KaeruCaseBundle.MANIFEST_ENTRY
    const val AUDIO_PATH = "voice/audio.wav"
    const val RECEIPT_PATH = "voice/receipt.json"
    const val KIND_VOICE_NOTE = "voice_note"

    data class ManifestItem(val kind: String, val path: String, val sha256: String)
    data class Manifest(val caseId: String, val createdAt: String, val origin: String, val items: List<ManifestItem>)
    data class Unpacked(val manifest: Manifest, val files: Map<String, ByteArray>)

    fun isSafeRelativePath(path: String): Boolean = KaeruCaseBundle.isSafeRelativePath(path)

    fun packVoice(
        wavBytes: ByteArray,
        passphrase: CharArray,
        redactedSpans: List<RedactSpan> = emptyList(),
        hmacKey: ByteArray? = null,
        caseId: String = "voice-${DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())}",
        createdAt: String = VoiceVault.utcNowIso(),
        origin: String = "android",
        iterations: Int = DEFAULT_ITERATIONS,
    ): Pair<ByteArray, VoiceReceipt> {
        val receipt = VoiceForensic.buildReceipt(wavBytes, redactedSpans, createdAt, hmacKey)
        val receiptBytes = receipt.toCanonicalJson().toByteArray(StandardCharsets.UTF_8)
        val blob = try {
            KaeruCaseBundle.pack(
                caseId = caseId,
                createdAt = createdAt,
                origin = origin,
                inputs = listOf(
                    KaeruCaseBundle.CaseBundleInput(KIND_VOICE_NOTE, AUDIO_PATH, wavBytes),
                    KaeruCaseBundle.CaseBundleInput(KIND_VOICE_NOTE, RECEIPT_PATH, receiptBytes),
                ),
                passphrase = passphrase,
                iterations = iterations,
            )
        } finally {
            receiptBytes.fill(0)
        }
        return blob to receipt
    }

    fun unpackAndVerify(blob: ByteArray, passphrase: CharArray, iterations: Int = DEFAULT_ITERATIONS): Unpacked {
        val u = KaeruCaseBundle.unpackAndVerify(blob, passphrase, iterations)
        return Unpacked(
            manifest = Manifest(
                caseId = u.manifest.caseId,
                createdAt = u.manifest.createdAt,
                origin = u.manifest.origin,
                items = u.manifest.items.map { ManifestItem(it.kind, it.path, it.sha256) },
            ),
            files = u.files,
        )
    }
}
