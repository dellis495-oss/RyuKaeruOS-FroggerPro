// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Air-gapped chunked animated QR transfer protocol (KQR1), wire-compatible with kaeru_qr_stream.py.
package org.froggerpro.qr.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class QrStreamException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class QrStreamFrame(
    val transferId: String,
    val index: Int,
    val total: Int,
    val crc32Hex: String,
    val sha256Prefix: String,
    val data: ByteArray,
    val raw: String,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is QrStreamFrame && raw == other.raw && data.contentEquals(other.data))

    override fun hashCode(): Int = raw.hashCode()
}

data class QrStreamPayload(
    val transferId: String,
    val filename: String,
    val data: ByteArray,
    val payloadSha256: String,
    val envelopeSha256: String,
    val encrypted: Boolean,
    val totalChunks: Int,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is QrStreamPayload &&
            transferId == other.transferId &&
            filename == other.filename &&
            payloadSha256 == other.payloadSha256 &&
            envelopeSha256 == other.envelopeSha256 &&
            encrypted == other.encrypted &&
            totalChunks == other.totalChunks &&
            data.contentEquals(other.data))

    override fun hashCode(): Int = payloadSha256.hashCode()
}

enum class FrameAddStatus { ACCEPTED, DUPLICATE }

data class AddFrameResult(
    val status: FrameAddStatus,
    val received: Int,
    val total: Int,
    val complete: Boolean,
    val transferId: String,
)

/**
 * Pure Kotlin codec for `KQR1` air-gapped chunked QR streams.
 *
 * Frame format:
 *   `KQR1|<transfer_id>|<index>/<total>|<crc32_hex>|<sha256_prefix>|<b64url_chunk>`
 *
 * Envelope format:
 *   Plain (`KQE0`): `"KQE0" + u16be(name_len) + name_utf8 + u32be(data_len) + sha256(data) + data`
 *   Encrypted (`KQE1`): `"KQE1" + u32be(iter) + salt(16) + nonce(12) + u32be(ct_len) + AES-256-GCM(KQE0)`
 *     AAD = `"KQE1" + u32be(iter) + salt + nonce`
 *     Key = PBKDF2-HMAC-SHA256(passphrase_utf8, salt, iter, 32 bytes)
 */
object QrStreamCodec {
    const val PROTOCOL_MAGIC = "KQR1"
    private val ENVELOPE_PLAIN_MAGIC = "KQE0".toByteArray(Charsets.US_ASCII)
    private val ENVELOPE_ENC_MAGIC = "KQE1".toByteArray(Charsets.US_ASCII)
    private val ARCHIVE_MAGIC = "KQA1".toByteArray(Charsets.US_ASCII)
    const val MAX_ARCHIVE_FILES = 64

    const val MAX_PAYLOAD_BYTES = 256 * 1024
    const val MAX_NAME_BYTES = 200
    const val MAX_CHUNKS = 2048
    const val MIN_CHUNK_BYTES = 32
    const val MAX_CHUNK_BYTES = 1024
    const val DEFAULT_CHUNK_BYTES = 480

    const val DEFAULT_KDF_ITERATIONS = 200_000
    const val MIN_KDF_ITERATIONS = 10_000
    const val MAX_KDF_ITERATIONS = 2_000_000
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val KEY_BYTES = 32
    private const val SHA256_PREFIX_LEN = 16
    const val MAX_ENVELOPE_BYTES = MAX_PAYLOAD_BYTES + 512

    private val TRANSFER_ID_RE = Regex("^[0-9a-f]{8,32}$")
    private val INDEX_RE = Regex("^[1-9][0-9]*$")
    private val CRC_RE = Regex("^[0-9a-f]{8}$")
    private val SHA_PREFIX_RE = Regex("^[0-9a-f]{16}$")
    private val B64URL_RE = Regex("^[A-Za-z0-9_-]+$")
    private val BIDI_CHARS = setOf(
        '\u202a', '\u202b', '\u202c', '\u202d', '\u202e',
        '\u2066', '\u2067', '\u2068', '\u2069',
    )
    private val rng = SecureRandom()

    fun isQrStreamFrame(raw: String): Boolean =
        raw.trim().startsWith("$PROTOCOL_MAGIC|")

    fun b64UrlEncode(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    fun b64UrlDecodeStrict(text: String): ByteArray {
        if (text.isEmpty() || !B64URL_RE.matches(text)) {
            throw QrStreamException("Invalid base64url characters in KQR1 frame")
        }
        if (text.length % 4 == 1) {
            throw QrStreamException("Invalid base64url length in KQR1 frame")
        }
        val decoded = try {
            Base64.getUrlDecoder().decode(text)
        } catch (e: Exception) {
            throw QrStreamException("Failed to decode base64url chunk", e)
        }
        if (b64UrlEncode(decoded) != text) {
            throw QrStreamException("Non-canonical base64url encoding in KQR1 frame")
        }
        return decoded
    }

    fun crc32Hex(data: ByteArray): String {
        val crc = CRC32()
        crc.update(data)
        return "%08x".format(crc.value and 0xFFFFFFFFL)
    }

    fun sha256Bytes(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256Hex(data: ByteArray): String =
        sha256Bytes(data).joinToString("") { "%02x".format(it) }

    fun validateFilename(name: String): String {
        if ('\u0000' in name) throw QrStreamException("Filename contains NUL byte")
        if ('/' in name || '\\' in name) throw QrStreamException("Filename must not contain path separators")
        if (name.isEmpty() || name == "." || name == ".." || ".." in name) {
            throw QrStreamException("Unsafe filename rejected")
        }
        if (name.startsWith('.')) throw QrStreamException("Hidden/dot-prefixed filename rejected")
        for (ch in name) {
            val type = Character.getType(ch).toByte()
            if (type == Character.CONTROL || type == Character.SURROGATE || type == Character.FORMAT || ch in BIDI_CHARS) {
                if (ch in BIDI_CHARS || ch.isISOControl() || ch.isSurrogate()) {
                    throw QrStreamException("Filename contains control or bidi character")
                }
            }
        }
        if (name.trim() != name || name.isBlank()) {
            throw QrStreamException("Filename must not be empty or have leading/trailing whitespace")
        }
        if (name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
            throw QrStreamException("Filename exceeds $MAX_NAME_BYTES UTF-8 bytes")
        }
        return name
    }

    fun sanitizeFilename(name: String): String {
        var base = name.replace('\\', '/').substringAfterLast('/')
            .filterNot { it.isISOControl() || it.isSurrogate() || it in BIDI_CHARS }
            .replace("..", "_")
            .trim()
            .trimStart('.')
            .trim()
        if (base.isEmpty()) return "kaeru_airgap.bin"
        if (base.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
            val ext = base.substringAfterLast('.', "").takeIf {
                it.isNotEmpty() && base.contains('.') && it.length <= 16 && it.all { c -> c.code < 128 }
            }
            val tail = if (ext != null) ".$ext" else ""
            var stem = base.removeSuffix(tail)
            while (stem.isNotEmpty() && (stem + tail).toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
                stem = stem.dropLast(if (stem.length > 1 && stem.last().isLowSurrogate()) 2 else 1)
            }
            base = (stem.trim() + tail).trimStart('.').trim()
            if (base.isEmpty()) return "kaeru_airgap.bin"
        }
        return validateFilename(base)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        if (passphrase.isEmpty()) throw QrStreamException("Passphrase is required for encrypted KQR1 stream")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun randomHex(byteCount: Int): String {
        val b = ByteArray(byteCount)
        rng.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    fun buildEnvelope(
        data: ByteArray,
        filename: String = "payload.bin",
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): ByteArray {
        if (data.size > MAX_PAYLOAD_BYTES) {
            throw QrStreamException("Payload exceeds maximum $MAX_PAYLOAD_BYTES bytes")
        }
        val safeName = validateFilename(filename)
        val nameBytes = safeName.toByteArray(Charsets.UTF_8)
        val digest = sha256Bytes(data)
        val inner = ByteBuffer.allocate(4 + 2 + nameBytes.size + 4 + 32 + data.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(ENVELOPE_PLAIN_MAGIC)
            .putShort(nameBytes.size.toShort())
            .put(nameBytes)
            .putInt(data.size)
            .put(digest)
            .put(data)
            .array()
        if (passphrase.isNullOrEmpty()) return inner

        if (iterations !in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) {
            throw QrStreamException("KDF iterations out of allowed bounds")
        }
        val useSalt = salt?.copyOf() ?: ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val useNonce = nonce?.copyOf() ?: ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
        if (useSalt.size != SALT_BYTES) throw QrStreamException("Salt must be $SALT_BYTES bytes")
        if (useNonce.size != NONCE_BYTES) throw QrStreamException("Nonce must be $NONCE_BYTES bytes")

        val header = ByteBuffer.allocate(4 + 4 + SALT_BYTES + NONCE_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(ENVELOPE_ENC_MAGIC)
            .putInt(iterations)
            .put(useSalt)
            .put(useNonce)
            .array()
        val key = deriveKey(passphrase, useSalt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, useNonce))
            cipher.updateAAD(header)
            val ct = cipher.doFinal(inner)
            ByteBuffer.allocate(header.size + 4 + ct.size)
                .order(ByteOrder.BIG_ENDIAN)
                .put(header)
                .putInt(ct.size)
                .put(ct)
                .array()
        } finally {
            key.fill(0)
        }
    }

    data class OpenedEnvelope(
        val filename: String,
        val data: ByteArray,
        val payloadSha256: String,
        val encrypted: Boolean,
    )

    fun openEnvelope(envelope: ByteArray, passphrase: String? = null): OpenedEnvelope {
        if (envelope.size < 4 || envelope.size > MAX_ENVELOPE_BYTES) {
            throw QrStreamException("Envelope size out of bounds")
        }
        val magic = envelope.copyOfRange(0, 4)
        var encrypted = false
        val inner: ByteArray
        if (magic.contentEquals(ENVELOPE_ENC_MAGIC)) {
            encrypted = true
            val minLen = 4 + 4 + SALT_BYTES + NONCE_BYTES + 4 + TAG_BYTES
            if (envelope.size < minLen) throw QrStreamException("Truncated KQE1 encrypted envelope")
            val bb = ByteBuffer.wrap(envelope).order(ByteOrder.BIG_ENDIAN)
            bb.position(4)
            val iterations = bb.int
            if (iterations !in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) {
                throw QrStreamException("KDF iterations out of allowed bounds")
            }
            val salt = ByteArray(SALT_BYTES)
            val nonce = ByteArray(NONCE_BYTES)
            bb.get(salt)
            bb.get(nonce)
            val headerEnd = bb.position()
            val ctLen = bb.int
            val ctStart = bb.position()
            if (ctLen < TAG_BYTES || ctStart + ctLen != envelope.size) {
                throw QrStreamException("Malformed KQE1 ciphertext length")
            }
            if (passphrase.isNullOrEmpty()) {
                throw QrStreamException("Passphrase required to decrypt KQR1 envelope")
            }
            val header = envelope.copyOfRange(0, headerEnd)
            val ct = envelope.copyOfRange(ctStart, envelope.size)
            val key = deriveKey(passphrase, salt, iterations)
            inner = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                cipher.updateAAD(header)
                cipher.doFinal(ct)
            } catch (e: Exception) {
                throw QrStreamException("Decryption failed: wrong passphrase or tampered data", e)
            } finally {
                key.fill(0)
            }
        } else if (magic.contentEquals(ENVELOPE_PLAIN_MAGIC)) {
            inner = envelope
        } else {
            throw QrStreamException("Unknown KQR1 envelope magic")
        }

        if (inner.size < 4 + 2 + 4 + 32 || !inner.copyOfRange(0, 4).contentEquals(ENVELOPE_PLAIN_MAGIC)) {
            throw QrStreamException("Malformed KQE0 inner envelope")
        }
        val bb = ByteBuffer.wrap(inner).order(ByteOrder.BIG_ENDIAN)
        bb.position(4)
        val nameLen = bb.short.toInt() and 0xFFFF
        if (nameLen > MAX_NAME_BYTES) throw QrStreamException("Envelope filename length exceeds limit")
        if (bb.remaining() < nameLen + 4 + 32) throw QrStreamException("Truncated KQE0 envelope header")
        val nameBytes = ByteArray(nameLen)
        bb.get(nameBytes)
        val filename = validateFilename(String(nameBytes, Charsets.UTF_8))
        val payloadLenLong = bb.int.toLong() and 0xFFFFFFFFL
        if (payloadLenLong > MAX_PAYLOAD_BYTES.toLong()) {
            throw QrStreamException("Payload exceeds maximum $MAX_PAYLOAD_BYTES bytes")
        }
        val payloadLen = payloadLenLong.toInt()
        val expectedSha = ByteArray(32)
        bb.get(expectedSha)
        if (bb.remaining() != payloadLen) throw QrStreamException("KQE0 payload length mismatch")
        val payload = ByteArray(payloadLen)
        bb.get(payload)
        val actualSha = sha256Bytes(payload)
        if (!MessageDigest.isEqual(actualSha, expectedSha)) {
            throw QrStreamException("Full payload SHA-256 verification failed")
        }
        return OpenedEnvelope(
            filename = filename,
            data = payload,
            payloadSha256 = actualSha.joinToString("") { "%02x".format(it) },
            encrypted = encrypted,
        )
    }

    fun encodeStream(
        data: ByteArray,
        filename: String = "payload.bin",
        chunkBytes: Int = DEFAULT_CHUNK_BYTES,
        transferId: String? = null,
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): List<String> {
        if (chunkBytes !in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES) {
            throw QrStreamException("chunkBytes must be in $MIN_CHUNK_BYTES..$MAX_CHUNK_BYTES")
        }
        val tid = transferId ?: randomHex(8)
        if (!TRANSFER_ID_RE.matches(tid)) {
            throw QrStreamException("transferId must be 8..32 lowercase hex chars")
        }
        val envelope = buildEnvelope(
            data = data,
            filename = filename,
            passphrase = passphrase,
            salt = salt,
            nonce = nonce,
            iterations = iterations,
        )
        val shaPrefix = sha256Hex(envelope).substring(0, SHA256_PREFIX_LEN)
        val total = (envelope.size + chunkBytes - 1) / chunkBytes
        if (total < 1 || total > MAX_CHUNKS) {
            throw QrStreamException("Chunk count $total exceeds maximum $MAX_CHUNKS")
        }
        val frames = ArrayList<String>(total)
        for (i in 0 until total) {
            val start = i * chunkBytes
            val end = minOf(start + chunkBytes, envelope.size)
            val chunk = envelope.copyOfRange(start, end)
            val crc = crc32Hex(chunk)
            val b64 = b64UrlEncode(chunk)
            frames.add("$PROTOCOL_MAGIC|$tid|${i + 1}/$total|$crc|$shaPrefix|$b64")
        }
        return frames
    }

    fun parseFrame(raw: String): QrStreamFrame {
        val text = raw.trim()
        val parts = text.split('|')
        if (parts.size != 6 || parts[0] != PROTOCOL_MAGIC) {
            throw QrStreamException("Invalid KQR1 frame header or field count")
        }
        val tid = parts[1]
        val seq = parts[2]
        val crc = parts[3]
        val shaPrefix = parts[4]
        val b64 = parts[5]
        if (!TRANSFER_ID_RE.matches(tid)) throw QrStreamException("Invalid transfer_id in KQR1 frame")
        val slash = seq.indexOf('/')
        if (slash <= 0 || slash == seq.lastIndex) throw QrStreamException("Invalid index/total field in KQR1 frame")
        val idxStr = seq.substring(0, slash)
        val totStr = seq.substring(slash + 1)
        if (!INDEX_RE.matches(idxStr) || !INDEX_RE.matches(totStr)) {
            throw QrStreamException("Non-canonical index/total in KQR1 frame")
        }
        val idx = idxStr.toIntOrNull() ?: throw QrStreamException("Chunk index overflow")
        val total = totStr.toIntOrNull() ?: throw QrStreamException("Chunk total overflow")
        if (total > MAX_CHUNKS) throw QrStreamException("Chunk count $total exceeds maximum $MAX_CHUNKS")
        if (idx !in 1..total) throw QrStreamException("Chunk index $idx out of range 1..$total")
        if (!CRC_RE.matches(crc)) throw QrStreamException("Invalid CRC-32 hex field in KQR1 frame")
        if (!SHA_PREFIX_RE.matches(shaPrefix)) throw QrStreamException("Invalid SHA-256 prefix in KQR1 frame")

        val data = b64UrlDecodeStrict(b64)
        if (data.isEmpty()) throw QrStreamException("Empty chunk payload in KQR1 frame")
        if (data.size > MAX_CHUNK_BYTES) throw QrStreamException("Chunk size ${data.size} exceeds maximum $MAX_CHUNK_BYTES")
        val actualCrc = crc32Hex(data)
        if (!MessageDigest.isEqual(actualCrc.toByteArray(Charsets.US_ASCII), crc.toByteArray(Charsets.US_ASCII))) {
            throw QrStreamException("CRC-32 mismatch on chunk $idx/$total")
        }
        return QrStreamFrame(tid, idx, total, crc, shaPrefix, data, text)
    }

    fun decodeStream(frames: List<String>, passphrase: String? = null): QrStreamPayload {
        if (frames.isEmpty()) throw QrStreamException("No KQR1 frames provided")
        val asm = StreamReassembler()
        for (f in frames) asm.addFrame(f)
        return asm.assemble(passphrase)
    }

    class StreamReassembler {
        var transferId: String? = null
            private set
        var total: Int? = null
            private set
        var sha256Prefix: String? = null
            private set
        private val chunks = LinkedHashMap<Int, ByteArray>()
        private var totalBytes = 0

        val receivedCount: Int get() = chunks.size
        val isComplete: Boolean get() = total != null && chunks.size == total
        val missingIndices: List<Int>
            get() = total?.let { t -> (1..t).filter { it !in chunks } } ?: emptyList()

        fun reset() {
            transferId = null
            total = null
            sha256Prefix = null
            chunks.values.forEach { it.fill(0) }
            chunks.clear()
            totalBytes = 0
        }

        fun addFrame(raw: String): AddFrameResult = addFrame(parseFrame(raw))

        fun addFrame(frame: QrStreamFrame): AddFrameResult {
            val curTid = transferId
            if (curTid == null) {
                transferId = frame.transferId
                total = frame.total
                sha256Prefix = frame.sha256Prefix
            } else {
                if (frame.transferId != curTid) throw QrStreamException("Conflicting transfer_id in KQR1 stream")
                if (frame.total != total) throw QrStreamException("Conflicting chunk total in KQR1 stream")
                if (frame.sha256Prefix != sha256Prefix) {
                    throw QrStreamException("Conflicting envelope SHA-256 prefix in KQR1 stream")
                }
            }
            val existing = chunks[frame.index]
            if (existing != null) {
                if (!existing.contentEquals(frame.data)) {
                    throw QrStreamException("Conflicting data for duplicate chunk ${frame.index}/${frame.total}")
                }
                return AddFrameResult(
                    status = FrameAddStatus.DUPLICATE,
                    received = chunks.size,
                    total = total!!,
                    complete = chunks.size == total,
                    transferId = transferId!!,
                )
            }
            if (totalBytes + frame.data.size > MAX_ENVELOPE_BYTES) {
                throw QrStreamException("Reassembled stream exceeds maximum allowed envelope size")
            }
            chunks[frame.index] = frame.data.copyOf()
            totalBytes += frame.data.size
            return AddFrameResult(
                status = FrameAddStatus.ACCEPTED,
                received = chunks.size,
                total = total!!,
                complete = chunks.size == total,
                transferId = transferId!!,
            )
        }

        fun assemble(passphrase: String? = null): QrStreamPayload {
            val t = total
            val tid = transferId
            val pfx = sha256Prefix
            if (!isComplete || t == null || tid == null || pfx == null) {
                throw QrStreamException("Incomplete KQR1 stream: missing ${missingIndices.size} chunk(s)")
            }
            val env = ByteArray(totalBytes)
            var pos = 0
            for (i in 1..t) {
                val c = chunks[i]!!
                System.arraycopy(c, 0, env, pos, c.size)
                pos += c.size
            }
            val envSha = sha256Hex(env)
            val envPfx = envSha.substring(0, SHA256_PREFIX_LEN)
            if (!MessageDigest.isEqual(envPfx.toByteArray(Charsets.US_ASCII), pfx.toByteArray(Charsets.US_ASCII))) {
                throw QrStreamException("Envelope SHA-256 prefix verification failed")
            }
            val opened = openEnvelope(env, passphrase)
            return QrStreamPayload(
                transferId = tid,
                filename = opened.filename,
                data = opened.data,
                payloadSha256 = opened.payloadSha256,
                envelopeSha256 = envSha,
                encrypted = opened.encrypted,
                totalChunks = t,
            )
        }

        fun toSessionJson(): String {
            val tid = transferId
            val t = total
            val pfx = sha256Prefix
            if (tid == null || t == null || pfx == null || chunks.isEmpty()) {
                throw QrStreamException("Cannot save an empty KQR1 receiver session")
            }
            val framesJson = chunks.keys.sorted().joinToString(",") { idx ->
                val c = chunks[idx]!!
                val f = "$PROTOCOL_MAGIC|$tid|$idx/$t|${crc32Hex(c)}|$pfx|${b64UrlEncode(c)}"
                "\"$f\""
            }
            return "{\"frames\":[$framesJson],\"sha256_prefix\":\"$pfx\",\"total\":$t,\"transfer_id\":\"$tid\",\"version\":1}"
        }
    }

    const val MAX_SESSION_BYTES = 2 * 1024 * 1024

    fun saveSessionJson(reassembler: StreamReassembler): String = reassembler.toSessionJson()

    fun loadSessionJson(jsonText: String): StreamReassembler {
        if (jsonText.toByteArray(Charsets.UTF_8).size > MAX_SESSION_BYTES) {
            throw QrStreamException("Session JSON size out of bounds")
        }
        val verMatch = Regex("\"version\"\\s*:\\s*(\\d+)").find(jsonText)
            ?: throw QrStreamException("Missing KQR1 session version")
        if (verMatch.groupValues[1].toIntOrNull() != 1) {
            throw QrStreamException("Unsupported KQR1 session version")
        }
        val tid = Regex("\"transfer_id\"\\s*:\\s*\"([^\"]+)\"").find(jsonText)?.groupValues?.get(1)
            ?: throw QrStreamException("Missing transfer_id in KQR1 session")
        if (!TRANSFER_ID_RE.matches(tid)) throw QrStreamException("Invalid transfer_id in KQR1 session")
        val total = Regex("\"total\"\\s*:\\s*(\\d+)").find(jsonText)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw QrStreamException("Missing total in KQR1 session")
        if (total !in 1..MAX_CHUNKS) throw QrStreamException("Invalid total chunk count in KQR1 session")
        val shaPfx = Regex("\"sha256_prefix\"\\s*:\\s*\"([^\"]+)\"").find(jsonText)?.groupValues?.get(1)
            ?: throw QrStreamException("Missing sha256_prefix in KQR1 session")
        if (!SHA_PREFIX_RE.matches(shaPfx)) throw QrStreamException("Invalid sha256_prefix in KQR1 session")

        val arrMatch = Regex("\"frames\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(jsonText)
            ?: throw QrStreamException("Missing frames array in KQR1 session")
        val frames = Regex("\"([^\"]+)\"").findAll(arrMatch.groupValues[1]).map { it.groupValues[1] }.toList()
        if (frames.isEmpty() || frames.size > total) {
            throw QrStreamException("Invalid frames list in KQR1 session")
        }
        val asm = StreamReassembler()
        for (f in frames) asm.addFrame(f)
        if (asm.transferId != tid || asm.total != total || asm.sha256Prefix != shaPfx) {
            throw QrStreamException("KQR1 session header metadata mismatch")
        }
        return asm
    }

    // ---------------------------------------------------------------- Multi-file Archive (KQA1)

    data class ArchiveEntry(
        val name: String,
        val data: ByteArray,
        val sha256: String,
    ) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is ArchiveEntry && name == other.name && sha256 == other.sha256 && data.contentEquals(other.data))

        override fun hashCode(): Int = 31 * name.hashCode() + sha256.hashCode()
    }

    fun isArchivePayload(data: ByteArray): Boolean =
        data.size >= 6 && data.copyOfRange(0, 4).contentEquals(ARCHIVE_MAGIC)

    /**
     * Pack multiple `(filename, bytes)` entries into a canonical `KQA1` manifest archive:
     * `"KQA1" + u16be(file_count) + repeated(u16be(name_len) + name_utf8 + u32be(data_len) + sha256(data) + data)`
     */
    fun packArchive(files: List<Pair<String, ByteArray>>): ByteArray {
        if (files.isEmpty()) throw QrStreamException("Archive must contain at least one file")
        if (files.size > MAX_ARCHIVE_FILES) {
            throw QrStreamException("Archive exceeds maximum $MAX_ARCHIVE_FILES files")
        }
        val seen = HashSet<String>()
        var totalSize = 6
        val encodedEntries = ArrayList<Triple<ByteArray, ByteArray, ByteArray>>(files.size)
        for ((name, raw) in files) {
            val safeName = validateFilename(name)
            val normKey = safeName.lowercase()
            if (!seen.add(normKey)) {
                throw QrStreamException("Duplicate filename in KQA1 archive: $safeName")
            }
            val nameBytes = safeName.toByteArray(Charsets.UTF_8)
            val entryLen = 2 + nameBytes.size + 4 + 32 + raw.size
            if (totalSize.toLong() + entryLen.toLong() > MAX_PAYLOAD_BYTES.toLong()) {
                throw QrStreamException("KQA1 archive exceeds maximum $MAX_PAYLOAD_BYTES bytes")
            }
            totalSize += entryLen
            encodedEntries.add(Triple(nameBytes, sha256Bytes(raw), raw))
        }
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        bb.put(ARCHIVE_MAGIC)
        bb.putShort(files.size.toShort())
        for ((nameBytes, digest, raw) in encodedEntries) {
            bb.putShort(nameBytes.size.toShort())
            bb.put(nameBytes)
            bb.putInt(raw.size)
            bb.put(digest)
            bb.put(raw)
        }
        return bb.array()
    }

    /** Unpack and strictly verify a canonical `KQA1` multi-file archive. */
    fun unpackArchive(blob: ByteArray): List<ArchiveEntry> {
        if (blob.size < 6 || blob.size > MAX_PAYLOAD_BYTES) {
            throw QrStreamException("KQA1 archive size out of bounds")
        }
        if (!blob.copyOfRange(0, 4).contentEquals(ARCHIVE_MAGIC)) {
            throw QrStreamException("Invalid KQA1 archive magic")
        }
        val bb = ByteBuffer.wrap(blob).order(ByteOrder.BIG_ENDIAN)
        bb.position(4)
        val count = bb.short.toInt() and 0xFFFF
        if (count !in 1..MAX_ARCHIVE_FILES) {
            throw QrStreamException("KQA1 file count $count out of bounds (1..$MAX_ARCHIVE_FILES)")
        }
        val seen = HashSet<String>()
        val entries = ArrayList<ArchiveEntry>(count)
        for (i in 0 until count) {
            if (bb.remaining() < 2) throw QrStreamException("Truncated KQA1 entry name length")
            val nameLen = bb.short.toInt() and 0xFFFF
            if (nameLen < 1 || nameLen > MAX_NAME_BYTES || bb.remaining() < nameLen + 4 + 32) {
                throw QrStreamException("Truncated or invalid KQA1 entry header")
            }
            val nameBytes = ByteArray(nameLen)
            bb.get(nameBytes)
            val safeName = validateFilename(String(nameBytes, Charsets.UTF_8))
            if (!seen.add(safeName.lowercase())) {
                throw QrStreamException("Duplicate filename in KQA1 archive: $safeName")
            }
            val entryLenLong = bb.int.toLong() and 0xFFFFFFFFL
            val expectedSha = ByteArray(32)
            bb.get(expectedSha)
            if (entryLenLong > MAX_PAYLOAD_BYTES.toLong() || bb.remaining().toLong() < entryLenLong) {
                throw QrStreamException("Truncated KQA1 entry payload")
            }
            val entryData = ByteArray(entryLenLong.toInt())
            bb.get(entryData)
            val actualSha = sha256Bytes(entryData)
            if (!MessageDigest.isEqual(actualSha, expectedSha)) {
                entryData.fill(0)
                throw QrStreamException("SHA-256 mismatch for archive entry '$safeName'")
            }
            entries.add(
                ArchiveEntry(
                    name = safeName,
                    data = entryData,
                    sha256 = actualSha.joinToString("") { "%02x".format(it) },
                ),
            )
        }
        if (bb.hasRemaining()) {
            throw QrStreamException("Trailing bytes detected in KQA1 archive")
        }
        return entries
    }

    fun encodeArchiveStream(
        files: List<Pair<String, ByteArray>>,
        archiveName: String = "bundle.kqa1",
        chunkBytes: Int = DEFAULT_CHUNK_BYTES,
        transferId: String? = null,
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): List<String> {
        val blob = packArchive(files)
        return encodeStream(
            data = blob,
            filename = validateFilename(archiveName),
            chunkBytes = chunkBytes,
            transferId = transferId,
            passphrase = passphrase,
            salt = salt,
            nonce = nonce,
            iterations = iterations,
        )
    }

    fun decodeArchiveStream(frames: List<String>, passphrase: String? = null): List<ArchiveEntry> {
        val payload = decodeStream(frames, passphrase)
        return unpackArchive(payload.data)
    }
}
