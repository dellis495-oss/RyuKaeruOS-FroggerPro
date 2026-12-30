// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// YubiKey HMAC-SHA1 composite KDF & KNV2 vault format for KaeruNotes (Shared Contract #27).
// Keeps KNV1 passphrase-only vaults 100% backward-compatible.
package org.froggerpro.notes.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class YubiKeyMeta(
    val serial: Long? = null,
    val slot: Int,
    val challengeHex: String,
    val mode: String = MODE_COMPOSITE,
) {
    init {
        require(slot == 1 || slot == 2) { "YubiKey slot must be 1 or 2" }
        require(CHALLENGE_HEX_RE.matches(challengeHex)) { "challenge_hex must be 64 hex chars (32 bytes)" }
        require(mode == MODE_COMPOSITE || mode == MODE_ONLY) { "Unsupported YubiKey KDF mode: $mode" }
    }

    fun normalized(): YubiKeyMeta = copy(challengeHex = challengeHex.lowercase())

    fun toMap(): Map<String, Any?> = linkedMapOf<String, Any?>().apply {
        if (serial != null) put("serial", serial)
        put("slot", slot)
        put("challenge_hex", challengeHex.lowercase())
        put("mode", mode)
    }

    companion object {
        const val MODE_COMPOSITE = "hmac-sha1-composite"
        const val MODE_ONLY = "hmac-sha1-only"
        const val HMAC_SHA1_BYTES = 20
        private val CHALLENGE_HEX_RE = Regex("^[0-9a-fA-F]{64}$")

        fun fromMap(m: Map<String, Any?>): YubiKeyMeta = YubiKeyMeta(
            serial = when (val s = m["serial"]) {
                is Number -> s.toLong()
                is String -> s.trim().toLongOrNull()
                else -> null
            },
            slot = ((m["slot"] as? Number)?.toInt() ?: throw IllegalArgumentException("Missing yubikey.slot")),
            challengeHex = (m["challenge_hex"] as? String ?: throw IllegalArgumentException("Missing yubikey.challenge_hex")).lowercase(),
            mode = (m["mode"] as? String) ?: MODE_COMPOSITE,
        )
    }
}

data class Knv2Header(
    val version: Int,
    val iterations: Int,
    val salt: ByteArray,
    val nonce: ByteArray,
    val yubikey: YubiKeyMeta?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Knv2Header) return false
        return version == other.version && iterations == other.iterations &&
            salt.contentEquals(other.salt) && nonce.contentEquals(other.nonce) && yubikey == other.yubikey
    }

    override fun hashCode(): Int {
        var r = version
        r = 31 * r + iterations
        r = 31 * r + salt.contentHashCode()
        r = 31 * r + nonce.contentHashCode()
        r = 31 * r + (yubikey?.hashCode() ?: 0)
        return r
    }
}

object NotesYubiKey {
    val KNV2_MAGIC: ByteArray = "KNV2".toByteArray(StandardCharsets.US_ASCII)
    const val KNV2_VERSION = 2
    private const val MAX_HEADER_BYTES = 65536
    private const val MAX_ITERATIONS = 10_000_000
    private val rng = SecureRandom()

    fun isKnv2(blob: ByteArray): Boolean =
        blob.size >= 4 && KNV2_MAGIC.indices.all { blob[it] == KNV2_MAGIC[it] }

    fun generateChallengeHex(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Builds the PBKDF2 input bytes per Shared Contract #27:
     * - `hmac-sha1-composite`: `utf8(passphrase) + 0x00 + hmac_20bytes`
     * - `hmac-sha1-only`: `hmac_20bytes`
     * Caller MUST zeroize the returned ByteArray after use.
     */
    fun buildCompositeInput(passphrase: String, hmacResponse: ByteArray, mode: String): ByteArray {
        require(hmacResponse.size == YubiKeyMeta.HMAC_SHA1_BYTES) {
            "HMAC-SHA1 response must be ${YubiKeyMeta.HMAC_SHA1_BYTES} bytes"
        }
        return when (mode) {
            YubiKeyMeta.MODE_ONLY -> hmacResponse.copyOf()
            YubiKeyMeta.MODE_COMPOSITE -> {
                require(passphrase.isNotEmpty()) { "Passphrase must not be empty in composite mode" }
                val pwBytes = passphrase.toByteArray(StandardCharsets.UTF_8)
                try {
                    ByteArray(pwBytes.size + 1 + hmacResponse.size).apply {
                        System.arraycopy(pwBytes, 0, this, 0, pwBytes.size)
                        this[pwBytes.size] = 0
                        System.arraycopy(hmacResponse, 0, this, pwBytes.size + 1, hmacResponse.size)
                    }
                } finally {
                    pwBytes.fill(0)
                }
            }
            else -> throw IllegalArgumentException("Unsupported YubiKey KDF mode: $mode")
        }
    }

    /**
     * Byte-exact RFC 2898 PBKDF2-HMAC-SHA256 over arbitrary raw password bytes (avoids JCE
     * `PBEKeySpec` UTF-8 re-encoding of HMAC bytes >= 0x80), matching Python `hashlib.pbkdf2_hmac`
     * and `KaeruCommon`'s `YubiKeyVaultKdf`.
     */
    internal fun pbkdf2HmacSha256Raw(password: ByteArray, salt: ByteArray, iterations: Int, dkLen: Int = 32): ByteArray {
        val hLen = 32
        val blocks = (dkLen + hLen - 1) / hLen
        val out = ByteArray(blocks * hLen)
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(password, "HmacSHA256")
        mac.init(keySpec)
        val saltBlock = ByteArray(salt.size + 4)
        System.arraycopy(salt, 0, saltBlock, 0, salt.size)
        var u = ByteArray(hLen)
        var t = ByteArray(hLen)
        try {
            for (b in 1..blocks) {
                saltBlock[salt.size] = ((b ushr 24) and 0xFF).toByte()
                saltBlock[salt.size + 1] = ((b ushr 16) and 0xFF).toByte()
                saltBlock[salt.size + 2] = ((b ushr 8) and 0xFF).toByte()
                saltBlock[salt.size + 3] = (b and 0xFF).toByte()
                u = mac.doFinal(saltBlock)
                System.arraycopy(u, 0, t, 0, hLen)
                for (i in 2..iterations) {
                    u = mac.doFinal(u)
                    for (j in 0 until hLen) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
                System.arraycopy(t, 0, out, (b - 1) * hLen, hLen)
            }
            return out.copyOf(dkLen)
        } finally {
            saltBlock.fill(0)
            u.fill(0)
            t.fill(0)
            out.fill(0)
        }
    }

    /**
     * Derives a 256-bit AES key via raw-byte PBKDF2-HMAC-SHA256 from composite bytes, zeroizing all
     * intermediate buffers in `finally`.
     */
    fun deriveCompositeKey(
        passphrase: String,
        hmacResponse: ByteArray,
        salt: ByteArray,
        iterations: Int = NotesVaultCodec.DEFAULT_ITERATIONS,
        mode: String = YubiKeyMeta.MODE_COMPOSITE,
    ): ByteArray {
        require(iterations in NotesVaultCodec.MIN_ITERATIONS..MAX_ITERATIONS) {
            "PBKDF2 iterations out of safe range: $iterations"
        }
        val composite = buildCompositeInput(passphrase, hmacResponse, mode)
        return try {
            pbkdf2HmacSha256Raw(composite, salt, iterations, 32)
        } finally {
            composite.fill(0)
        }
    }

    fun encryptKnv2(
        vault: NotesVault,
        passphrase: String,
        yubikey: YubiKeyMeta?,
        hmacResponse: ByteArray? = null,
        iterations: Int = NotesVaultCodec.DEFAULT_ITERATIONS,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
    ): ByteArray {
        require(iterations in NotesVaultCodec.MIN_ITERATIONS..MAX_ITERATIONS) {
            "Unsafe PBKDF2 iteration count: $iterations"
        }
        val useSalt = salt ?: ByteArray(NotesVaultCodec.SALT_LEN).also { rng.nextBytes(it) }
        val useNonce = nonce ?: ByteArray(NotesVaultCodec.NONCE_LEN).also { rng.nextBytes(it) }
        require(useSalt.size == NotesVaultCodec.SALT_LEN && useNonce.size == NotesVaultCodec.NONCE_LEN) {
            "Invalid salt or nonce length"
        }
        val metaNorm = yubikey?.normalized()
        val b64 = Base64.getEncoder()
        // Wire-compatible with Linux kaeru_notes_core.py KNV2 envelope:
        // MAGIC_V2 (4B) + headerLen uint32 BE (4B) + compact JSON header (AAD = 8 + headerLen).
        val headerMap = linkedMapOf<String, Any?>(
            "iterations" to iterations,
            "nonce" to b64.encodeToString(useNonce),
            "salt" to b64.encodeToString(useSalt),
            "version" to KNV2_VERSION,
        )
        if (metaNorm != null) headerMap["yubikey"] = metaNorm.toMap()
        val headerJson = MiniJson.stringify(headerMap).toByteArray(StandardCharsets.UTF_8)
        require(headerJson.size <= MAX_HEADER_BYTES) { "KNV2 header too large" }

        val prefix = ByteBuffer.allocate(8 + headerJson.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(KNV2_MAGIC)
            putInt(headerJson.size)
            put(headerJson)
        }.array()

        val key = if (metaNorm != null) {
            require(hmacResponse != null) { "YubiKey response required to encrypt KNV2 vault" }
            deriveCompositeKey(passphrase, hmacResponse, useSalt, iterations, metaNorm.mode)
        } else {
            NotesVaultCodec.deriveKey(passphrase, useSalt, iterations)
        }
        val plaintext = NotesVaultCodec.encryptPayloadBytes(vault)
        val ct = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(NotesVaultCodec.GCM_TAG_BITS, useNonce))
            cipher.updateAAD(prefix)
            cipher.doFinal(plaintext)
        } finally {
            key.fill(0)
            plaintext.fill(0)
        }
        return prefix + ct
    }

    @Suppress("UNCHECKED_CAST")
    fun peekHeader(blob: ByteArray): Knv2Header {
        require(blob.size >= 8 + 16 && isKnv2(blob)) { "Not a KNV2 KaeruNotes vault" }
        val headerLen = ByteBuffer.wrap(blob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        require(headerLen in 2..MAX_HEADER_BYTES && 8 + headerLen + 16 <= blob.size) {
            "Invalid KNV2 header length: $headerLen"
        }
        val json = String(blob, 8, headerLen, StandardCharsets.UTF_8)
        val map = MiniJson.parse(json) as? Map<String, Any?> ?: error("Malformed KNV2 header")
        val version = (map["version"] as? Number)?.toInt() ?: KNV2_VERSION
        val iterations = (map["iterations"] as? Number)?.toInt()
            ?: error("Missing KNV2 iterations")
        require(iterations in NotesVaultCodec.MIN_ITERATIONS..MAX_ITERATIONS) {
            "Unsafe PBKDF2 iteration count: $iterations"
        }
        val b64d = Base64.getDecoder()
        val salt = b64d.decode(map["salt"] as? String ?: error("Missing KNV2 salt"))
        val nonce = b64d.decode(map["nonce"] as? String ?: error("Missing KNV2 nonce"))
        require(salt.size == NotesVaultCodec.SALT_LEN && nonce.size == NotesVaultCodec.NONCE_LEN) {
            "Invalid KNV2 salt/nonce length"
        }
        val ykMap = map["yubikey"] as? Map<String, Any?>
        return Knv2Header(version, iterations, salt, nonce, ykMap?.let { YubiKeyMeta.fromMap(it) })
    }

    fun decryptKnv2(blob: ByteArray, passphrase: String, hmacResponse: ByteArray? = null): NotesVault {
        val header = peekHeader(blob)
        val headerLen = ByteBuffer.wrap(blob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        val prefixEnd = 8 + headerLen
        val prefix = blob.copyOfRange(0, prefixEnd)
        val ct = blob.copyOfRange(prefixEnd, blob.size)
        val key = if (header.yubikey != null) {
            require(hmacResponse != null) { "YubiKey challenge response required to unlock this vault" }
            deriveCompositeKey(passphrase, hmacResponse, header.salt, header.iterations, header.yubikey.mode)
        } else {
            NotesVaultCodec.deriveKey(passphrase, header.salt, header.iterations)
        }
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(NotesVaultCodec.GCM_TAG_BITS, header.nonce))
            cipher.updateAAD(prefix)
            cipher.doFinal(ct)
        } catch (exc: AEADBadTagException) {
            throw IllegalArgumentException("Wrong passphrase/YubiKey or tampered KNV2 notes vault", exc)
        } finally {
            key.fill(0)
        }
        return try {
            NotesVaultCodec.decryptPayloadBytes(plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    /** Safely extracts YubiKey metadata from either single-slot or dual-slot KNV2, or null for KNV1/plain. */
    @Suppress("UNCHECKED_CAST")
    fun peekYubiKeyMeta(blob: ByteArray): YubiKeyMeta? {
        if (blob.size < 8 || !isKnv2(blob)) return null
        val headerLen = ByteBuffer.wrap(blob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        if (headerLen !in 2..MAX_HEADER_BYTES || 8 + headerLen > blob.size) return null
        return runCatching {
            val json = String(blob, 8, headerLen, StandardCharsets.UTF_8)
            val map = MiniJson.parse(json) as? Map<String, Any?> ?: return@runCatching null
            val ykMap = map["yubikey"] as? Map<String, Any?> ?: return@runCatching null
            YubiKeyMeta.fromMap(ykMap)
        }.getOrNull()
    }

    fun hasDualSlots(blob: ByteArray): Boolean = NotesDuressEnvelope.isDualSlot(blob, KNV2_MAGIC)

    /** Seals real and decoy notebooks into an indistinguishable dual-slot KNV2 envelope. */
    fun encryptWithDuress(
        vault: NotesVault,
        passphrase: String,
        decoyVault: NotesVault,
        decoyPassphrase: String,
        iterations: Int = NotesVaultCodec.DEFAULT_ITERATIONS,
        yubikey: YubiKeyMeta? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
    ): ByteArray {
        val primaryBytes = NotesVaultCodec.encryptPayloadBytes(vault)
        val decoyBytes = NotesVaultCodec.encryptPayloadBytes(decoyVault)
        return try {
            NotesDuressEnvelope.sealDualSlot(
                KNV2_MAGIC,
                primaryBytes,
                passphrase,
                decoyBytes,
                decoyPassphrase,
                iterations = iterations,
                yubikey = yubikey,
                hmacResponse = hmacResponse,
                swap = swap,
                salt0 = salt0,
                nonce0 = nonce0,
                salt1 = salt1,
                nonce1 = nonce1,
            )
        } finally {
            primaryBytes.fill(0)
            decoyBytes.fill(0)
        }
    }

    /** Seals a real notebook alongside random chaff in an indistinguishable dual-slot KNV2 envelope. */
    fun encryptWithChaff(
        vault: NotesVault,
        passphrase: String,
        iterations: Int = NotesVaultCodec.DEFAULT_ITERATIONS,
        yubikey: YubiKeyMeta? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
        chaffBytes: ByteArray? = null,
    ): ByteArray {
        val primaryBytes = NotesVaultCodec.encryptPayloadBytes(vault)
        return try {
            NotesDuressEnvelope.sealChaffSlot(
                KNV2_MAGIC,
                primaryBytes,
                passphrase,
                iterations = iterations,
                yubikey = yubikey,
                hmacResponse = hmacResponse,
                swap = swap,
                salt0 = salt0,
                nonce0 = nonce0,
                salt1 = salt1,
                nonce1 = nonce1,
                chaffBytes = chaffBytes,
            )
        } finally {
            primaryBytes.fill(0)
        }
    }

    /** Opens KNV1, single-slot KNV2, or dual-slot KNV2 and returns [NotesVaultOpenResult]. */
    fun decryptOpen(blob: ByteArray, passphrase: String, hmacResponse: ByteArray? = null): NotesVaultOpenResult {
        require(blob.size >= 4) { "Notes vault is too short or truncated" }
        if (NotesDuressEnvelope.isDualSlot(blob, KNV2_MAGIC)) {
            val res = NotesDuressEnvelope.openDualSlot(blob, KNV2_MAGIC, passphrase, hmacResponse)
            return try {
                NotesVaultOpenResult(
                    vault = NotesVaultCodec.decryptPayloadBytes(res.payload),
                    isDuress = res.isDuress,
                    hasDualSlots = true,
                    format = "KNV2",
                    slotIndex = res.slotIndex,
                )
            } finally {
                res.payload.fill(0)
            }
        }
        val v2 = isKnv2(blob)
        val vault = if (v2) decryptKnv2(blob, passphrase, hmacResponse) else NotesVaultCodec.decrypt(blob, passphrase)
        return NotesVaultOpenResult(vault = vault, isDuress = false, hasDualSlots = false, format = if (v2) "KNV2" else "KNV1")
    }

    /** Updates ONLY the unlocked slot in a dual-slot KNV2 blob, preserving the sibling untouched. */
    fun updateDualSlot(
        blob: ByteArray,
        openResult: NotesVaultOpenResult,
        updatedVault: NotesVault,
        passphrase: String,
        hmacResponse: ByteArray? = null,
        newNonce: ByteArray? = null,
    ): ByteArray {
        val slotIdx = openResult.slotIndex ?: error("Notes vault is not a dual-slot KNV2 envelope")
        require(openResult.hasDualSlots) { "Notes vault is not a dual-slot KNV2 envelope" }
        val role = if (openResult.isDuress) NotesDuressEnvelope.ROLE_DECOY else NotesDuressEnvelope.ROLE_PRIMARY
        val payload = NotesVaultCodec.encryptPayloadBytes(updatedVault)
        return try {
            NotesDuressEnvelope.updateSlot(blob, KNV2_MAGIC, slotIdx, role, payload, passphrase, hmacResponse, newNonce)
        } finally {
            payload.fill(0)
        }
    }

    /** Decrypts either a legacy KNV1 passphrase-only vault or a KNV2 (single or dual-slot) vault. */
    fun decryptAuto(blob: ByteArray, passphrase: String, hmacResponse: ByteArray? = null): NotesVault =
        decryptOpen(blob, passphrase, hmacResponse).vault

    private fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Odd hex length" }
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
