// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline LUKS2 Recovery QR URI builder, validator, and parser (Shared Contract #27).
package org.froggerpro.qr.core

import java.security.MessageDigest

data class RecoveryQrPayload(
    val target: String,
    val slot: Int,
    val keyBytes: ByteArray,
    val crcHex: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RecoveryQrPayload) return false
        return target == other.target && slot == other.slot && crcHex == other.crcHex &&
            keyBytes.contentEquals(other.keyBytes)
    }

    override fun hashCode(): Int {
        var r = target.hashCode()
        r = 31 * r + slot
        r = 31 * r + keyBytes.contentHashCode()
        r = 31 * r + crcHex.hashCode()
        return r
    }

    fun zeroize() {
        keyBytes.fill(0)
    }
}

/**
 * Codec for `ryu-luks-recovery://v1?target=<ryu-root|ryu-shared>&slot=<n>&key=<base32-no-pad>&crc=<8-hex-sha256-prefix>`.
 * Always flagged `sensitive = true` and excluded from plaintext QR history.
 */
object RecoveryQrCard {
    const val SCHEME_PREFIX = "ryu-luks-recovery://v1?"
    val ALLOWED_TARGETS: Set<String> = setOf("ryu-root", "ryu-shared")
    private const val MAX_SLOT = 31
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun isRecoveryUri(raw: String): Boolean =
        raw.trim().startsWith("ryu-luks-recovery://", ignoreCase = true)

    fun crcHex(target: String, slot: Int, keyB32: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$target:$slot:$keyB32".toByteArray(Charsets.US_ASCII))
        return (0 until 4).joinToString("") { "%02x".format(digest[it]) }
    }

    fun format(target: String, slot: Int, keyBytes: ByteArray): String {
        val cleanTarget = target.trim().lowercase()
        require(cleanTarget in ALLOWED_TARGETS) { "Unsupported recovery target: $target" }
        require(slot in 0..MAX_SLOT) { "LUKS2 slot out of range: $slot" }
        require(keyBytes.isNotEmpty()) { "Recovery key must not be empty" }
        val keyB32 = base32EncodeNoPad(keyBytes)
        val crc = crcHex(cleanTarget, slot, keyB32)
        return "${SCHEME_PREFIX}target=$cleanTarget&slot=$slot&key=$keyB32&crc=$crc"
    }

    fun parse(uri: String): RecoveryQrPayload {
        val trimmed = uri.trim()
        require(trimmed.startsWith(SCHEME_PREFIX, ignoreCase = true)) {
            "Expected ryu-luks-recovery://v1?... URI"
        }
        val params = LinkedHashMap<String, String>()
        val query = trimmed.substringAfter('?')
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            require(eq > 0) { "Malformed parameter in recovery URI" }
            val k = pair.substring(0, eq).lowercase()
            val v = pair.substring(eq + 1)
            params[k] = v
        }
        val target = params["target"].orEmpty().lowercase()
        require(target in ALLOWED_TARGETS) { "Invalid recovery target: $target" }
        val slot = params["slot"]?.toIntOrNull() ?: throw IllegalArgumentException("Invalid slot")
        require(slot in 0..MAX_SLOT) { "Slot out of range: $slot" }
        val keyB32 = params["key"].orEmpty()
        require(keyB32.isNotEmpty()) { "Missing recovery key" }
        val crc = params["crc"].orEmpty().lowercase()
        require(Regex("^[0-9a-f]{8}$").matches(crc)) { "Invalid CRC format (expected 8 hex chars)" }

        val keyB32Norm = keyB32.trim().uppercase().trimEnd('=')
        val keyBytes = base32DecodeNoPad(keyB32Norm)
        require(keyBytes.isNotEmpty()) { "Decoded recovery key is empty" }
        val actualCrc = crcHex(target, slot, keyB32Norm)
        if (!MessageDigest.isEqual(actualCrc.toByteArray(Charsets.US_ASCII), crc.toByteArray(Charsets.US_ASCII))) {
            keyBytes.fill(0)
            throw IllegalArgumentException("Recovery key CRC mismatch")
        }
        return RecoveryQrPayload(target, slot, keyBytes, crc)
    }

    fun base32EncodeNoPad(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val idx = (buffer ushr (bitsLeft - 5)) and 0x1F
                out.append(BASE32_ALPHABET[idx])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) {
            val idx = (buffer shl (5 - bitsLeft)) and 0x1F
            out.append(BASE32_ALPHABET[idx])
        }
        return out.toString()
    }

    fun base32DecodeNoPad(encoded: String): ByteArray {
        val clean = encoded.trim().uppercase().trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val out = ByteArray((clean.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var outIdx = 0
        for (ch in clean) {
            val val5 = BASE32_ALPHABET.indexOf(ch)
            require(val5 >= 0) { "Invalid Base32 character: $ch" }
            buffer = (buffer shl 5) or val5
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out[outIdx++] = ((buffer ushr (bitsLeft - 8)) and 0xFF).toByte()
                bitsLeft -= 8
            }
        }
        return if (outIdx == out.size) out else out.copyOf(outIdx)
    }
}
