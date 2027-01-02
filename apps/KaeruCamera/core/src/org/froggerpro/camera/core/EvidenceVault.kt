// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Canonical SHA-256 timestamped evidence receipt emitted for every Direct-to-Vault capture.
 * Pure Kotlin (JVM + Android compatible) with zero MediaStore/network dependencies.
 */
data class EvidenceReceipt(
    val version: Int = 1,
    val id: String,
    val capturedUtc: String,
    val mimeType: String,
    val plaintextBytes: Int,
    val ciphertextBytes: Int,
    val plaintextSha256: String,
    val ciphertextSha256: String,
    val exifStripped: Boolean,
    val signatureHmacSha256: String,
) {
    /** Deterministic JSON serialization suitable for verification and cross-slot handoff. */
    fun toJson(): String = buildString {
        append("{\n")
        append("  \"version\": ").append(version).append(",\n")
        append("  \"id\": \"").append(escapeJson(id)).append("\",\n")
        append("  \"captured_utc\": \"").append(escapeJson(capturedUtc)).append("\",\n")
        append("  \"mime_type\": \"").append(escapeJson(mimeType)).append("\",\n")
        append("  \"plaintext_bytes\": ").append(plaintextBytes).append(",\n")
        append("  \"ciphertext_bytes\": ").append(ciphertextBytes).append(",\n")
        append("  \"plaintext_sha256\": \"").append(plaintextSha256).append("\",\n")
        append("  \"ciphertext_sha256\": \"").append(ciphertextSha256).append("\",\n")
        append("  \"exif_stripped\": ").append(exifStripped).append(",\n")
        append("  \"signature_hmac_sha256\": \"").append(signatureHmacSha256).append("\"\n")
        append("}")
    }

    /** Canonical string signed by HMAC-SHA256. */
    fun canonicalPayload(): String =
        "$version|$id|$capturedUtc|$mimeType|$plaintextBytes|$ciphertextBytes|$plaintextSha256|$ciphertextSha256|$exifStripped"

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
}

/** Sealed encrypted capture envelope + accompanying receipt. */
data class SealedEvidence(
    val envelope: ByteArray,
    val receipt: EvidenceReceipt,
)

/**
 * Direct-to-Vault AES-256-GCM capture sealer (`KEV1` container format).
 * Format: `KEV1` (4B) + version (1B=1) + salt (16B) + nonce (12B) + ciphertext+GCMTag.
 * Zero MediaStore/DCIM writes; operates strictly on in-memory bytes.
 */
object EvidenceVault {
    val MAGIC: ByteArray = byteArrayOf('K'.code.toByte(), 'E'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val VERSION: Byte = 1
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 600_000
    private val rng = SecureRandom()

    /** Derive an AES-256 key from a passphrase and salt via PBKDF2-HMAC-SHA256. */
    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): SecretKey {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                SecretKeySpec(raw, "AES")
            } finally {
                raw.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    /** Generate a random 256-bit vault key (for device-local Keystore-wrapped or ephemeral session use). */
    fun generateKey(): SecretKey {
        val raw = ByteArray(32)
        rng.nextBytes(raw)
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    /** SHA-256 hex digest (lowercase). */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** HMAC-SHA256 hex signature using the vault key (domain-separated via prefix). */
    fun signCanonical(key: SecretKey, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.encoded, "HmacSHA256"))
        mac.update("KEV1-RECEIPT:".toByteArray(Charsets.UTF_8))
        return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Verify a receipt's HMAC-SHA256 signature in constant time. */
    fun verifyReceipt(key: SecretKey, receipt: EvidenceReceipt): Boolean {
        val expected = signCanonical(key, receipt.canonicalPayload())
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            receipt.signatureHmacSha256.toByteArray(Charsets.UTF_8),
        )
    }

    /** Encrypt plaintext image bytes into a `KEV1` envelope and emit a signed [EvidenceReceipt]. */
    fun seal(
        plaintext: ByteArray,
        key: SecretKey,
        mimeType: String = "image/jpeg",
        exifStripped: Boolean = true,
        salt: ByteArray = ByteArray(SALT_LEN).also { rng.nextBytes(it) },
        nonce: ByteArray = ByteArray(NONCE_LEN).also { rng.nextBytes(it) },
        capturedUtc: String = Instant.now().toString(),
        id: String = generateId(),
    ): SealedEvidence {
        require(salt.size == SALT_LEN) { "salt must be $SALT_LEN bytes" }
        require(nonce.size == NONCE_LEN) { "nonce must be $NONCE_LEN bytes" }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(MAGIC)
        cipher.updateAAD(byteArrayOf(VERSION))
        cipher.updateAAD(salt)
        val ciphertext = cipher.doFinal(plaintext)

        val buf = ByteBuffer.allocate(MAGIC.size + 1 + SALT_LEN + NONCE_LEN + ciphertext.size)
        buf.put(MAGIC)
        buf.put(VERSION)
        buf.put(salt)
        buf.put(nonce)
        buf.put(ciphertext)
        val envelope = buf.array()

        val ptHash = sha256Hex(plaintext)
        val ctHash = sha256Hex(envelope)
        val unsigned = EvidenceReceipt(
            version = 1,
            id = id,
            capturedUtc = capturedUtc,
            mimeType = mimeType,
            plaintextBytes = plaintext.size,
            ciphertextBytes = envelope.size,
            plaintextSha256 = ptHash,
            ciphertextSha256 = ctHash,
            exifStripped = exifStripped,
            signatureHmacSha256 = "",
        )
        val sig = signCanonical(key, unsigned.canonicalPayload())
        return SealedEvidence(
            envelope = envelope,
            receipt = unsigned.copy(signatureHmacSha256 = sig),
        )
    }

    /** Decrypt and authenticate a `KEV1` envelope. Throws on magic/version/tag mismatch. */
    fun open(envelope: ByteArray, key: SecretKey): ByteArray {
        val headerSize = MAGIC.size + 1 + SALT_LEN + NONCE_LEN
        require(envelope.size > headerSize + 16) { "envelope too short" }
        for (i in MAGIC.indices) {
            require(envelope[i] == MAGIC[i]) { "invalid KEV1 magic" }
        }
        val ver = envelope[MAGIC.size]
        require(ver == VERSION) { "unsupported KEV1 version: $ver" }
        val salt = envelope.copyOfRange(MAGIC.size + 1, MAGIC.size + 1 + SALT_LEN)
        val nonce = envelope.copyOfRange(MAGIC.size + 1 + SALT_LEN, headerSize)
        val ciphertext = envelope.copyOfRange(headerSize, envelope.size)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(MAGIC)
        cipher.updateAAD(byteArrayOf(ver))
        cipher.updateAAD(salt)
        return cipher.doFinal(ciphertext)
    }

    private fun generateId(): String {
        val b = ByteArray(9)
        rng.nextBytes(b)
        return "ev-" + Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }
}
