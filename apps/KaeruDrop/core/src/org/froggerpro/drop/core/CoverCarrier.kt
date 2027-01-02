// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Authenticated PNG Cover Carrier (KCV1), wire-compatible with kaeru_drop_core.py.
package org.froggerpro.drop.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class CoverCarrierException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class CoverCarrierPayload(
    val filename: String,
    val data: ByteArray,
    val payloadSha256: String,
    val coverSha256: String,
    val iterations: Int,
) {
    fun zeroize() {
        data.fill(0)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is CoverCarrierPayload &&
            filename == other.filename &&
            payloadSha256 == other.payloadSha256 &&
            coverSha256 == other.coverSha256 &&
            iterations == other.iterations &&
            data.contentEquals(other.data))

    override fun hashCode(): Int = payloadSha256.hashCode()
}

/**
 * Pure Kotlin codec for `KCV1` authenticated PNG cover carriers.
 *
 * Embeds `KCV1` (4B) + `iter` (u32be) + `salt` (16B) + `nonce` (12B) + AES-256-GCM ciphertext/tag
 * inside a PNG private ancillary chunk (`kaEr`, valid IEEE CRC-32) inserted right before `IEND`.
 * Inner plaintext: `u16be(name_len) | name_utf8 | u32be(payload_len) | sha256(payload) | payload`.
 * AAD = 36-byte header (`KCV1` + `iter` + `salt` + `nonce`).
 */
object CoverCarrier {
    private val MAGIC = "KCV1".toByteArray(Charsets.US_ASCII)
    private val CHUNK_TYPE = "kaEr".toByteArray(Charsets.US_ASCII)
    private val IHDR_TYPE = "IHDR".toByteArray(Charsets.US_ASCII)
    private val IEND_TYPE = "IEND".toByteArray(Charsets.US_ASCII)
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    const val MAX_COVER_BYTES = 16 * 1024 * 1024       // 16 MiB
    const val MAX_PAYLOAD_BYTES = 256 * 1024           // 256 KiB
    const val DEFAULT_KDF_ITERATIONS = 210_000
    const val MIN_KDF_ITERATIONS = 10_000
    const val MAX_KDF_ITERATIONS = 2_000_000
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    private const val HEADER_BYTES = 4 + 4 + SALT_BYTES + NONCE_BYTES // 36
    private const val TAG_BYTES = 16
    private const val KEY_BYTES = 32
    const val MAX_NAME_BYTES = 200

    private val BIDI_CHARS = setOf(
        '\u202a', '\u202b', '\u202c', '\u202d', '\u202e',
        '\u2066', '\u2067', '\u2068', '\u2069',
    )
    private val rng = SecureRandom()

    private class PngChunk(val type: ByteArray, val data: ByteArray)

    private fun crc32(type: ByteArray, data: ByteArray): Int {
        val c = CRC32()
        c.update(type)
        c.update(data)
        return (c.value and 0xFFFFFFFFL).toInt()
    }

    private fun sha256Bytes(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    private fun toHex(data: ByteArray): String =
        data.joinToString("") { "%02x".format(it) }

    fun validateFilename(name: String): String {
        if (name.isEmpty() || name.trim() != name) {
            throw CoverCarrierException("Invalid cover payload filename")
        }
        if ('\u0000' in name || '/' in name || '\\' in name || ".." in name || name.startsWith('.')) {
            throw CoverCarrierException("Unsafe cover payload filename rejected")
        }
        if (name == "." || name == "..") {
            throw CoverCarrierException("Unsafe cover payload filename rejected")
        }
        for (ch in name) {
            if (ch.isISOControl() || ch.isSurrogate() || ch in BIDI_CHARS) {
                throw CoverCarrierException("Cover payload filename contains control or bidi character")
            }
        }
        if (name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
            throw CoverCarrierException("Cover payload filename exceeds $MAX_NAME_BYTES UTF-8 bytes")
        }
        return name
    }

    fun sanitizeFilename(name: String): String {
        val base = name.replace('\\', '/').substringAfterLast('/')
            .filterNot { it.isISOControl() || it.isSurrogate() || it in BIDI_CHARS }
            .replace("..", "_")
            .trim()
            .trimStart('.')
            .trim()
        if (base.isEmpty()) return "payload.bin"
        val trimmed = if (base.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) {
            base
        } else {
            val ext = base.substringAfterLast('.', "").takeIf {
                it.isNotEmpty() && '.' in base && it.length <= 16 && it.all { c -> c.code < 128 }
            }
            val tail = if (ext != null) ".$ext" else ""
            var stem = base.removeSuffix(tail)
            while (stem.isNotEmpty() && (stem + tail).toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
                stem = stem.dropLast(if (stem.length > 1 && stem.last().isLowSurrogate()) 2 else 1)
            }
            (stem.trim() + tail).trimStart('.').trim().ifEmpty { "payload.bin" }
        }
        return validateFilename(trimmed)
    }

    private fun parsePngChunks(pngBytes: ByteArray): List<PngChunk> {
        if (pngBytes.size > MAX_COVER_BYTES) {
            throw CoverCarrierException("Cover PNG exceeds ${MAX_COVER_BYTES / (1024 * 1024)} MiB limit")
        }
        if (pngBytes.size < 8 + 12) {
            throw CoverCarrierException("Invalid PNG signature")
        }
        for (i in PNG_SIGNATURE.indices) {
            if (pngBytes[i] != PNG_SIGNATURE[i]) {
                throw CoverCarrierException("Invalid PNG signature")
            }
        }
        val chunks = mutableListOf<PngChunk>()
        var pos = 8
        val total = pngBytes.size
        while (pos < total) {
            if (pos + 12 > total) {
                throw CoverCarrierException("Truncated PNG chunk header")
            }
            val lenLong = ByteBuffer.wrap(pngBytes, pos, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val type = pngBytes.copyOfRange(pos + 4, pos + 8)
            val dataStart = pos + 8
            val remaining = (total - dataStart).toLong()
            if (lenLong + 4L > remaining) {
                throw CoverCarrierException("Truncated PNG chunk body")
            }
            val len = lenLong.toInt()
            val dataEnd = dataStart + len
            val crcEnd = dataEnd + 4
            val cdata = pngBytes.copyOfRange(dataStart, dataEnd)
            val expectedCrc = ByteBuffer.wrap(pngBytes, dataEnd, 4).order(ByteOrder.BIG_ENDIAN).int
            val actualCrc = crc32(type, cdata)
            if (actualCrc != expectedCrc) {
                throw CoverCarrierException("PNG chunk CRC-32 mismatch in ${type.toString(Charsets.US_ASCII)}")
            }
            if (chunks.isEmpty() && !type.contentEquals(IHDR_TYPE)) {
                throw CoverCarrierException("PNG must start with IHDR chunk")
            }
            chunks.add(PngChunk(type, cdata))
            pos = crcEnd
            if (type.contentEquals(IEND_TYPE)) {
                if (len != 0) throw CoverCarrierException("PNG IEND chunk must be empty")
                if (pos != total) throw CoverCarrierException("Trailing garbage after PNG IEND chunk rejected")
                break
            }
        }
        if (chunks.isEmpty() || !chunks.last().type.contentEquals(IEND_TYPE)) {
            throw CoverCarrierException("PNG missing terminating IEND chunk")
        }
        return chunks
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: ByteArray, data: ByteArray) {
        val lenBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.size).array()
        val crcBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc32(type, data)).array()
        out.write(lenBuf)
        out.write(type)
        out.write(data)
        out.write(crcBuf)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        if (passphrase.isEmpty()) {
            throw CoverCarrierException("Passphrase is required for KCV1 PNG cover carrier")
        }
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun pack(
        coverPng: ByteArray,
        payload: ByteArray,
        passphrase: CharArray,
        filename: String = "payload.bin",
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): ByteArray {
        if (payload.size > MAX_PAYLOAD_BYTES) {
            throw CoverCarrierException("Payload exceeds ${MAX_PAYLOAD_BYTES / 1024} KiB KCV1 limit")
        }
        if (iterations !in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) {
            throw CoverCarrierException("KCV1 KDF iterations out of allowed bounds")
        }
        val safeName = validateFilename(filename)
        val nameBytes = safeName.toByteArray(Charsets.UTF_8)
        val chunks = parsePngChunks(coverPng)
        if (chunks.any { it.type.contentEquals(CHUNK_TYPE) }) {
            throw CoverCarrierException("Cover PNG already contains a kaEr carrier chunk")
        }

        val useSalt = salt?.copyOf() ?: ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val useNonce = nonce?.copyOf() ?: ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
        if (useSalt.size != SALT_BYTES) throw CoverCarrierException("Salt must be $SALT_BYTES bytes")
        if (useNonce.size != NONCE_BYTES) throw CoverCarrierException("Nonce must be $NONCE_BYTES bytes")

        val header = ByteBuffer.allocate(HEADER_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(iterations)
            .put(useSalt)
            .put(useNonce)
            .array()

        val digest = sha256Bytes(payload)
        val inner = ByteBuffer.allocate(2 + nameBytes.size + 4 + 32 + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putShort(nameBytes.size.toShort())
            .put(nameBytes)
            .putInt(payload.size)
            .put(digest)
            .put(payload)
            .array()

        val key = deriveKey(passphrase, useSalt, iterations)
        val ct = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, useNonce))
            cipher.updateAAD(header)
            cipher.doFinal(inner)
        } finally {
            key.fill(0)
            inner.fill(0)
        }

        val chunkData = ByteArray(header.size + ct.size)
        System.arraycopy(header, 0, chunkData, 0, header.size)
        System.arraycopy(ct, 0, chunkData, header.size, ct.size)

        val out = ByteArrayOutputStream(coverPng.size + chunkData.size + 12)
        out.write(PNG_SIGNATURE)
        for (i in 0 until chunks.size - 1) {
            writeChunk(out, chunks[i].type, chunks[i].data)
        }
        writeChunk(out, CHUNK_TYPE, chunkData)
        val iend = chunks.last()
        writeChunk(out, iend.type, iend.data)
        val result = out.toByteArray()
        if (result.size > MAX_COVER_BYTES) {
            throw CoverCarrierException("Resulting cover PNG exceeds ${MAX_COVER_BYTES / (1024 * 1024)} MiB limit")
        }
        return result
    }

    fun pack(
        coverPng: ByteArray,
        payload: ByteArray,
        passphrase: String,
        filename: String = "payload.bin",
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): ByteArray {
        val chars = passphrase.toCharArray()
        return try {
            pack(coverPng, payload, chars, filename, salt, nonce, iterations)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun unpack(carrierPng: ByteArray, passphrase: CharArray): CoverCarrierPayload {
        if (passphrase.isEmpty()) {
            throw CoverCarrierException("Passphrase is required to unlock KCV1 cover PNG")
        }
        val chunks = parsePngChunks(carrierPng)
        val kaer = chunks.filter { it.type.contentEquals(CHUNK_TYPE) }
        if (kaer.isEmpty()) {
            throw CoverCarrierException("No KCV1 kaEr chunk found in PNG")
        }
        if (kaer.size > 1) {
            throw CoverCarrierException("Duplicate kaEr chunks rejected (fail-closed)")
        }

        val blob = kaer[0].data
        val minBlob = HEADER_BYTES + TAG_BYTES + 2 + 4 + 32
        if (blob.size < minBlob || !blob.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw CoverCarrierException("Invalid or truncated KCV1 header")
        }
        val header = blob.copyOfRange(0, HEADER_BYTES)
        val iterations = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        if (iterations !in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) {
            throw CoverCarrierException("KCV1 KDF iterations out of allowed bounds")
        }
        val salt = header.copyOfRange(8, 8 + SALT_BYTES)
        val nonce = header.copyOfRange(8 + SALT_BYTES, HEADER_BYTES)
        val ct = blob.copyOfRange(HEADER_BYTES, blob.size)

        val key = deriveKey(passphrase, salt, iterations)
        var plain: ByteArray? = null
        try {
            plain = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
                cipher.updateAAD(header)
                cipher.doFinal(ct)
            } catch (e: Exception) {
                throw CoverCarrierException("KCV1 authentication failed (wrong passphrase or tampered carrier)", e)
            }

            if (plain.size < 2 + 4 + 32) {
                throw CoverCarrierException("Truncated KCV1 inner payload")
            }
            val buf = ByteBuffer.wrap(plain).order(ByteOrder.BIG_ENDIAN)
            val nameLen = buf.short.toInt() and 0xFFFF
            if (nameLen == 0 || nameLen > MAX_NAME_BYTES || 2 + nameLen + 4 + 32 > plain.size) {
                throw CoverCarrierException("Invalid KCV1 filename length")
            }
            val nameBytes = ByteArray(nameLen)
            buf.get(nameBytes)
            val filename = try {
                validateFilename(String(nameBytes, Charsets.UTF_8))
            } catch (e: CoverCarrierException) {
                throw e
            }
            val payloadLen = buf.int
            if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES) {
                throw CoverCarrierException("KCV1 payload length exceeds limit")
            }
            val expectedSha = ByteArray(32)
            buf.get(expectedSha)
            if (buf.remaining() != payloadLen) {
                throw CoverCarrierException("KCV1 inner payload length mismatch")
            }
            val data = ByteArray(payloadLen)
            buf.get(data)
            val actualSha = sha256Bytes(data)
            if (!MessageDigest.isEqual(actualSha, expectedSha)) {
                data.fill(0)
                throw CoverCarrierException("KCV1 payload SHA-256 verification failed")
            }
            return CoverCarrierPayload(
                filename = filename,
                data = data,
                payloadSha256 = toHex(actualSha),
                coverSha256 = toHex(sha256Bytes(carrierPng)),
                iterations = iterations,
            )
        } finally {
            key.fill(0)
            plain?.fill(0)
        }
    }

    fun unpack(carrierPng: ByteArray, passphrase: String): CoverCarrierPayload {
        val chars = passphrase.toCharArray()
        return try {
            unpack(carrierPng, chars)
        } finally {
            chars.fill('\u0000')
        }
    }
}
