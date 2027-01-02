// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-compatible PCM16 WAV analyzer & AES-256-GCM .kvoc encrypted voice memo vault.
// Byte-for-byte compatible with Linux `kaeru_voice_core.py`.
package org.froggerpro.voice.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class WavStats(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val numSamples: Int,
    val durationMs: Int,
    val rmsDbfs: Double,
    val peakDbfs: Double,
    val peaks: List<Float>,
)

data class VoiceMetadata(
    val id: String,
    val title: String,
    val createdUtc: String,
    val durationMs: Int,
    val sampleRate: Int = 16000,
    val channels: Int = 1,
    val transcript: String = "",
    val version: Int = VoiceVault.KVOC_VERSION,
)

object VoiceVault {
    val KVOC_MAGIC = byteArrayOf('K'.code.toByte(), 'V'.code.toByte(), 'O'.code.toByte(), 'C'.code.toByte())
    const val KVOC_VERSION = 1
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val TAG_LEN = 16
    const val HEADER_PREFIX_LEN = 41
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 10_000_000

    /** Enough of a file for [peekHeader]. */
    const val HEADER_READ = 4096

    private val rng = SecureRandom()

    fun utcNowIso(): String = DateTimeFormatter.ISO_INSTANT
        .format(Instant.now().atOffset(ZoneOffset.UTC).toInstant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))

    fun encodeWavPcm16(samples: ShortArray, sampleRate: Int = 16000, channels: Int = 1): ByteArray {
        val dataSize = samples.size * 2
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(16) // bits per sample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    fun makeTestToneWav(durationSec: Double = 1.5, freqHz: Double = 440.0, sampleRate: Int = 16000): ByteArray {
        val n = (sampleRate * durationSec).toInt().coerceAtLeast(1)
        val samples = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val env = min(1.0, min(i / 400.0, (n - 1 - i) / 400.0))
            val mod = 0.55 + 0.45 * sin(2.0 * Math.PI * 3.0 * t)
            val v = (sin(2.0 * Math.PI * freqHz * t) * env * mod * 22000.0).roundToInt()
            samples[i] = v.coerceIn(-32768, 32767).toShort()
        }
        return encodeWavPcm16(samples, sampleRate, 1)
    }

    /** A WAV file around raw 16-bit little-endian mono samples. */
    fun wavFromPcm(pcm: ByteArray, sampleRate: Int): ByteArray =
        encodeWavPcm16(ShortArray(0), sampleRate).copyOf(44 + pcm.size).also { wav ->
            pcm.copyInto(wav, 44)
            ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 36 + pcm.size).putInt(40, pcm.size)
        }

    /** The loudest sample (0..1) in the first [size] bytes of 16-bit little-endian audio. */
    fun loudest(pcm: ByteArray, size: Int): Float {
        var max = 0
        for (i in 0 until size - 1 step 2) {
            max = maxOf(max, abs((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)))
        }
        return (max / 32768f).coerceIn(0f, 1f)
    }

    /** Start and length of the samples in a WAV file. */
    fun dataChunk(data: ByteArray): Pair<Int, Int> {
        var pos = 12
        while (pos + 8 <= data.size) {
            val len = ByteBuffer.wrap(data, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (String(data, pos, 4, Charsets.US_ASCII) == "data") return (pos + 8) to min(len, data.size - pos - 8).coerceAtLeast(0)
            require(len in 0..data.size) { "Damaged WAV file" }
            pos += 8 + len + (len and 1)
        }
        throw IllegalArgumentException("WAV missing data chunk")
    }

    private fun dbfs(linear: Double): Double {
        if (linear <= 1e-6) return -96.0
        val db = 20.0 * log10(linear)
        return ((db.coerceAtLeast(-96.0)) * 100.0).roundToInt() / 100.0
    }

    fun analyzeWav(data: ByteArray, bars: Int = 64): WavStats {
        require(data.size >= 44) { "WAV data too short" }
        val hdr = ByteBuffer.wrap(data, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        val riff = String(data, 0, 4, Charsets.US_ASCII)
        val wave = String(data, 8, 4, Charsets.US_ASCII)
        require(riff == "RIFF" && wave == "WAVE") { "Not a RIFF/WAVE file" }
        val channels = hdr.getShort(22).toInt() and 0xFFFF
        val sampleRate = hdr.getInt(24)
        val bitsPerSample = hdr.getShort(34).toInt() and 0xFFFF
        require(bitsPerSample == 16) { "Only 16-bit PCM WAV supported, got $bitsPerSample-bit" }

        val (dataStart, dataSize) = dataChunk(data)
        val totalVals = dataSize / 2
        if (totalVals == 0) {
            return WavStats(sampleRate, channels, 16, 0, 0, -96.0, -96.0, List(bars) { 0f })
        }
        val pcm = ByteBuffer.wrap(data, dataStart, totalVals * 2).order(ByteOrder.LITTLE_ENDIAN)
        val samples = ShortArray(totalVals)
        var sumSq = 0.0
        var maxAbs = 0
        for (i in 0 until totalVals) {
            val s = pcm.short
            samples[i] = s
            val a = abs(s.toInt())
            if (a > maxAbs) maxAbs = a
            val nf = s / 32768.0
            sumSq += nf * nf
        }
        val rms = sqrt(sumSq / totalVals)
        val peak = maxAbs / 32768.0
        val peaks = ArrayList<Float>(bars)
        val step = (totalVals / bars.coerceAtLeast(1)).coerceAtLeast(1)
        for (b in 0 until bars) {
            val start = b * step
            val end = if (b < bars - 1) min(totalVals, start + step) else totalVals
            if (start >= end) {
                peaks.add(0f)
            } else {
                var chunkMax = 0
                for (i in start until end) {
                    val a = abs(samples[i].toInt())
                    if (a > chunkMax) chunkMax = a
                }
                peaks.add((chunkMax / 32768.0).toFloat().coerceIn(0f, 1f))
            }
        }
        val numFrames = totalVals / channels.coerceAtLeast(1)
        val durationMs = if (sampleRate > 0) ((numFrames.toDouble() / sampleRate) * 1000.0).roundToInt() else 0
        return WavStats(sampleRate, channels, 16, numFrames, durationMs, dbfs(rms), dbfs(peak), peaks)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= MIN_ITERATIONS) { "Iterations must be >= $MIN_ITERATIONS" }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val raw = factory.generateSecret(spec).encoded
            try {
                SecretKeySpec(raw, "AES")
            } finally {
                raw.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    private fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun readJsonString(json: String, key: String): String {
        val pattern = "\"$key\":\""
        val start = json.indexOf(pattern)
        if (start < 0) return ""
        val sb = StringBuilder()
        var i = start + pattern.length
        while (i < json.length) {
            val c = json[i]
            if (c == '\\' && i + 1 < json.length) {
                when (val n = json[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '"', '\\', '/' -> sb.append(n)
                    'u' -> if (i + 5 < json.length) {
                        val cp = json.substring(i + 2, i + 6).toIntOrNull(16)
                        if (cp != null) sb.append(cp.toChar())
                        i += 4
                    }
                    else -> sb.append(n)
                }
                i += 2
            } else if (c == '"') {
                break
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }

    private fun readJsonInt(json: String, key: String, fallback: Int = 0): Int {
        val m = Regex("\"$key\":\\s*(-?\\d+)").find(json) ?: return fallback
        return m.groupValues[1].toIntOrNull() ?: fallback
    }

    fun encryptKvoc(
        audioBytes: ByteArray,
        passphrase: String,
        metadata: VoiceMetadata,
        iterations: Int = DEFAULT_ITERATIONS,
        saltOverride: ByteArray? = null,
        nonceOverride: ByteArray? = null,
    ): ByteArray {
        val salt = saltOverride ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val nonce = nonceOverride ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(salt.size == SALT_LEN && nonce.size == NONCE_LEN) { "Invalid salt or nonce length" }

        val id = metadata.id.ifEmpty { UUID.randomUUID().toString().replace("-", "").take(16) }
        val created = metadata.createdUtc.ifEmpty { utcNowIso() }
        // Sorted compact JSON matching Python kaeru_voice_core.py
        val headerJson = buildString {
            append('{')
            append("\"channels\":").append(metadata.channels).append(',')
            append("\"created_utc\":").append(escapeJson(created)).append(',')
            append("\"duration_ms\":").append(metadata.durationMs).append(',')
            append("\"id\":").append(escapeJson(id)).append(',')
            append("\"sample_rate\":").append(metadata.sampleRate).append(',')
            append("\"version\":").append(KVOC_VERSION)
            append('}')
        }.toByteArray(Charsets.UTF_8)

        val innerJson = buildString {
            append('{')
            append("\"title\":").append(escapeJson(metadata.title)).append(',')
            append("\"transcript\":").append(escapeJson(metadata.transcript))
            append('}')
        }.toByteArray(Charsets.UTF_8)

        val plaintext = ByteBuffer.allocate(4 + innerJson.size + audioBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(innerJson.size)
            .put(innerJson)
            .put(audioBytes)
            .array()

        val aadBuf = ByteBuffer.allocate(HEADER_PREFIX_LEN + headerJson.size).order(ByteOrder.BIG_ENDIAN)
        aadBuf.put(KVOC_MAGIC)
        aadBuf.put(KVOC_VERSION.toByte())
        aadBuf.put(salt)
        aadBuf.putInt(iterations)
        aadBuf.put(nonce)
        aadBuf.putInt(headerJson.size)
        aadBuf.put(headerJson)
        val aad = aadBuf.array()

        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val ct = cipher.doFinal(plaintext)

        val out = ByteArrayOutputStream(aad.size + ct.size)
        out.write(aad)
        out.write(ct)
        return out.toByteArray()
    }

    fun peekHeader(blob: ByteArray): VoiceMetadata {
        require(blob.size >= HEADER_PREFIX_LEN + TAG_LEN) { "KVOC container too short" }
        require(blob.copyOfRange(0, 4).contentEquals(KVOC_MAGIC)) { "Invalid KVOC magic" }
        val buf = ByteBuffer.wrap(blob).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get(4).toInt() and 0xFF
        require(version == KVOC_VERSION) { "Unsupported KVOC version $version" }
        val iterations = buf.getInt(21)
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe KVOC iteration count" }
        val headerLen = buf.getInt(37)
        val headerEnd = HEADER_PREFIX_LEN + headerLen
        require(headerLen >= 0 && headerEnd + TAG_LEN <= blob.size) { "Truncated KVOC header" }
        val json = String(blob, HEADER_PREFIX_LEN, headerLen, Charsets.UTF_8)
        return VoiceMetadata(
            id = readJsonString(json, "id"),
            title = "[encrypted]",
            createdUtc = readJsonString(json, "created_utc"),
            durationMs = readJsonInt(json, "duration_ms"),
            sampleRate = readJsonInt(json, "sample_rate", 16000),
            channels = readJsonInt(json, "channels", 1),
            transcript = "",
            version = readJsonInt(json, "version", version),
        )
    }

    fun decryptKvoc(blob: ByteArray, passphrase: String): Pair<VoiceMetadata, ByteArray> {
        require(blob.size >= HEADER_PREFIX_LEN + TAG_LEN) { "KVOC container too short" }
        require(blob.copyOfRange(0, 4).contentEquals(KVOC_MAGIC)) { "Invalid KVOC magic" }
        val buf = ByteBuffer.wrap(blob).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get(4).toInt() and 0xFF
        require(version == KVOC_VERSION) { "Unsupported KVOC version $version" }
        val salt = blob.copyOfRange(5, 21)
        val iterations = buf.getInt(21)
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe KVOC iteration count" }
        val nonce = blob.copyOfRange(25, 37)
        val headerLen = buf.getInt(37)
        val headerEnd = HEADER_PREFIX_LEN + headerLen
        require(headerLen >= 0 && headerEnd + TAG_LEN <= blob.size) { "Truncated KVOC container" }

        val aad = blob.copyOfRange(0, headerEnd)
        val ciphertext = blob.copyOfRange(headerEnd, blob.size)
        val headerJson = String(blob, HEADER_PREFIX_LEN, headerLen, Charsets.UTF_8)
        val key = deriveKey(passphrase, salt, iterations)
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong passphrase or tampered KVOC container", e)
        }
        require(plaintext.size >= 4) { "Malformed KVOC payload" }
        val innerLen = ByteBuffer.wrap(plaintext, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        require(innerLen >= 0 && 4 + innerLen <= plaintext.size) { "Truncated KVOC inner metadata" }
        val innerJson = String(plaintext, 4, innerLen, Charsets.UTF_8)
        val audio = plaintext.copyOfRange(4 + innerLen, plaintext.size)
        val meta = VoiceMetadata(
            id = readJsonString(headerJson, "id"),
            title = readJsonString(innerJson, "title"),
            createdUtc = readJsonString(headerJson, "created_utc"),
            durationMs = readJsonInt(headerJson, "duration_ms"),
            sampleRate = readJsonInt(headerJson, "sample_rate", 16000),
            channels = readJsonInt(headerJson, "channels", 1),
            transcript = readJsonString(innerJson, "transcript"),
            version = readJsonInt(headerJson, "version", version),
        )
        return meta to audio
    }

    fun formatMs(ms: Int): String {
        val s = ms.coerceAtLeast(0) / 1000
        return String.format("%02d:%02d", s / 60, s % 60)
    }
}
