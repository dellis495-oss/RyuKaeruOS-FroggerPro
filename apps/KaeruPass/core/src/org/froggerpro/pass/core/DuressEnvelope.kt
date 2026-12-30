// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-OS dual-slot Duress / Decoy Vault envelope for KaeruPass (KPV2).
// Wire-compatible byte-for-byte with Python nethunter-ryu/apps/lib/kaeru_duress.py.
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.froggerpro.common.YubiKeyVaultHeader
import org.froggerpro.common.YubiKeyVaultKdf

data class PassVaultOpenResult(
    val vault: PassVault,
    val isDuress: Boolean,
    val hasDualSlots: Boolean,
    val format: String,
    val slotIndex: Int? = null,
)

internal data class DualSlotOpenResult(
    val payload: ByteArray,
    val isDuress: Boolean,
    val slotIndex: Int,
    val role: Int,
    val iterations: Int,
    val yubikey: YubiKeyVaultHeader?,
)

object DuressEnvelope {
    const val VERSION_DUAL = 2
    const val ROLE_PRIMARY = 0x01
    const val ROLE_DECOY = 0x02
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val TAG_LEN = 16
    const val INNER_HEADER_LEN = 5
    const val SLOT_BLOCK_SIZE = 512
    const val MIN_SLOT_PLAINTEXT = 65_536
    const val MAX_HEADER_BYTES = 65_536
    const val MAX_SLOT_BYTES = 64 * 1024 * 1024
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 10_000_000
    private const val SLOT_COUNT = 2
    private const val GCM_TAG_BITS = 128

    private val rng = SecureRandom()

    private fun uniformAuthError(hasYubiKey: Boolean): IllegalArgumentException =
        IllegalArgumentException(
            if (hasYubiKey) "Wrong passphrase, wrong YubiKey, or tampered vault"
            else "Wrong passphrase or tampered vault",
        )

    private fun paddedInnerLen(lenA: Int, lenB: Int = 0): Int {
        val raw = maxOf(lenA, lenB) + INNER_HEADER_LEN
        // A slot cannot grow later without the other passphrase, so leave room for twice the content.
        val target = maxOf(raw, minOf(raw.toLong() * 2, MAX_SLOT_BYTES.toLong()).toInt(), MIN_SLOT_PLAINTEXT)
        val rem = target % SLOT_BLOCK_SIZE
        return if (rem == 0) target else target + (SLOT_BLOCK_SIZE - rem)
    }

    private fun frameInner(role: Int, payload: ByteArray, paddedLen: Int): ByteArray {
        require(role == ROLE_PRIMARY || role == ROLE_DECOY) { "Invalid slot role" }
        require(payload.size + INNER_HEADER_LEN <= paddedLen) { "Payload exceeds padded slot length" }
        require(paddedLen <= MAX_SLOT_BYTES) { "Slot payload exceeds maximum allowed size" }
        val buf = ByteArray(paddedLen)
        buf[0] = role.toByte()
        ByteBuffer.wrap(buf, 1, 4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size)
        System.arraycopy(payload, 0, buf, INNER_HEADER_LEN, payload.size)
        return buf
    }

    private fun unframeInner(plaintext: ByteArray): Pair<Int, ByteArray>? {
        if (plaintext.size < INNER_HEADER_LEN) return null
        val role = plaintext[0].toInt() and 0xFF
        if (role != ROLE_PRIMARY && role != ROLE_DECOY) return null
        val payloadLen = ByteBuffer.wrap(plaintext, 1, 4).order(ByteOrder.BIG_ENDIAN).int
        if (payloadLen < 0) return null
        val end = INNER_HEADER_LEN + payloadLen
        if (end > plaintext.size) return null
        for (i in end until plaintext.size) {
            if (plaintext[i] != 0.toByte()) return null
        }
        return role to plaintext.copyOfRange(INNER_HEADER_LEN, end)
    }

    private fun deriveSlotKey(
        passphrase: String,
        salt: ByteArray,
        iterations: Int,
        hmacResponse: ByteArray?,
        ykHeader: YubiKeyVaultHeader?,
    ): ByteArray {
        if (ykHeader != null) {
            require(hmacResponse != null) { "YubiKey response required" }
            return YubiKeyVaultKdf.deriveKey(passphrase, hmacResponse, salt, iterations, ykHeader.mode)
        }
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        return YubiKeyVaultKdf.derivePassphraseKey(passphrase, salt, iterations)
    }

    private fun encodeHeader(
        magic: ByteArray,
        iterations: Int,
        slotsMeta: List<Map<String, Any?>>,
        ykHeader: YubiKeyVaultHeader?,
    ): ByteArray {
        val meta = linkedMapOf<String, Any?>(
            "iterations" to iterations,
            "slots" to slotsMeta,
            "version" to VERSION_DUAL,
        )
        if (ykHeader != null) {
            meta["yubikey"] = linkedMapOf(
                "challenge_hex" to ykHeader.challengeHex.lowercase(),
                "mode" to ykHeader.mode,
                "serial" to ykHeader.serial,
                "slot" to ykHeader.slot,
            )
        }
        val metaBytes = MiniJson.stringify(meta).toByteArray(StandardCharsets.UTF_8)
        require(metaBytes.size <= MAX_HEADER_BYTES) { "Envelope header metadata exceeds maximum size" }
        return ByteBuffer.allocate(8 + metaBytes.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(magic)
            putInt(metaBytes.size)
            put(metaBytes)
        }.array()
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseHeader(blob: ByteArray, magic: ByteArray): Triple<ByteArray, Map<String, Any?>, Int> {
        require(magic.size == 4) { "Envelope magic must be 4 bytes" }
        require(blob.size >= 8 && (0 until 4).all { blob[it] == magic[it] }) { "Invalid dual-slot vault envelope" }
        val hdrLen = ByteBuffer.wrap(blob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        require(hdrLen in 2..MAX_HEADER_BYTES && 8 + hdrLen <= blob.size) { "Corrupted dual-slot vault header length" }
        val headerBytes = blob.copyOfRange(0, 8 + hdrLen)
        val meta = MiniJson.parse(String(blob, 8, hdrLen, StandardCharsets.UTF_8)) as? Map<String, Any?>
            ?: throw IllegalArgumentException("Malformed dual-slot vault header")
        return Triple(headerBytes, meta, 8 + hdrLen)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseYubiKey(meta: Map<String, Any?>): YubiKeyVaultHeader? {
        val yk = meta["yubikey"] as? Map<String, Any?> ?: return null
        val serial = yk["serial"]?.toString()?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Invalid yubikey.serial")
        val slot = (yk["slot"] as? Number)?.toInt() ?: throw IllegalArgumentException("Missing yubikey.slot")
        val challengeHex = yk["challenge_hex"] as? String ?: throw IllegalArgumentException("Missing yubikey.challenge_hex")
        val mode = (yk["mode"] as? String) ?: YubiKeyVaultHeader.MODE_COMPOSITE
        return YubiKeyVaultHeader(serial, slot, challengeHex, mode)
    }

    private data class SlotSpan(val salt: ByteArray, val start: Int, val end: Int)

    @Suppress("UNCHECKED_CAST")
    private fun parseSlots(meta: Map<String, Any?>, blob: ByteArray, payloadOffset: Int): List<SlotSpan> {
        val rawSlots = meta["slots"] as? List<*> ?: throw IllegalArgumentException("Dual-slot envelope missing slots")
        require(rawSlots.size == SLOT_COUNT) { "Dual-slot envelope must contain exactly 2 slots" }
        val out = ArrayList<SlotSpan>(SLOT_COUNT)
        var offset = payloadOffset
        val minSlotLen = NONCE_LEN + INNER_HEADER_LEN + TAG_LEN
        val b64d = Base64.getDecoder()
        for (item in rawSlots) {
            val m = item as? Map<String, Any?> ?: throw IllegalArgumentException("Malformed slot descriptor")
            val salt = b64d.decode(m["salt"] as? String ?: throw IllegalArgumentException("Missing slot salt"))
            val slotLen = (m["len"] as? Number)?.toInt() ?: throw IllegalArgumentException("Missing slot len")
            require(salt.size == SALT_LEN) { "Invalid slot salt length" }
            require(slotLen in minSlotLen..MAX_SLOT_BYTES) { "Invalid slot length" }
            val end = offset + slotLen
            require(end <= blob.size) { "Truncated dual-slot vault ciphertext" }
            out.add(SlotSpan(salt, offset, end))
            offset = end
        }
        require(offset == blob.size) { "Unexpected trailing data in dual-slot vault" }
        return out
    }

    private fun buildAad(headerBytes: ByteArray, slotIndex: Int, nonce: ByteArray): ByteArray {
        val out = ByteArray(headerBytes.size + 1 + nonce.size)
        System.arraycopy(headerBytes, 0, out, 0, headerBytes.size)
        out[headerBytes.size] = slotIndex.toByte()
        System.arraycopy(nonce, 0, out, headerBytes.size + 1, nonce.size)
        return out
    }

    fun isDualSlot(blob: ByteArray, magic: ByteArray): Boolean {
        if (blob.size < 8 || magic.size != 4 || !(0 until 4).all { blob[it] == magic[it] }) return false
        val meta = runCatching { parseHeader(blob, magic).second }.getOrNull() ?: return false
        val slots = meta["slots"] as? List<*>
        return slots != null && slots.size == SLOT_COUNT
    }

    fun sealDualSlot(
        magic: ByteArray,
        primaryPayload: ByteArray,
        primaryPassphrase: String,
        decoyPayload: ByteArray,
        decoyPassphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        yubikeyHeader: YubiKeyVaultHeader? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
    ): ByteArray {
        require(magic.size == 4) { "Envelope magic must be 4 bytes" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }
        require(primaryPassphrase.isNotEmpty() && decoyPassphrase.isNotEmpty()) { "Both passphrases must be non-empty" }
        require(primaryPassphrase != decoyPassphrase) { "Decoy passphrase must differ from primary passphrase" }
        if (yubikeyHeader != null) require(hmacResponse != null) { "YubiKey response required" }

        val s0 = salt0 ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val n0 = nonce0 ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        val s1 = salt1 ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val n1 = nonce1 ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(s0.size == SALT_LEN && s1.size == SALT_LEN && n0.size == NONCE_LEN && n1.size == NONCE_LEN) {
            "Invalid salt or nonce length"
        }

        val paddedLen = paddedInnerLen(primaryPayload.size, decoyPayload.size)
        val slotLen = NONCE_LEN + paddedLen + TAG_LEN
        val doSwap = swap ?: rng.nextBoolean()
        data class Spec(val role: Int, val payload: ByteArray, val pw: String, val salt: ByteArray, val nonce: ByteArray)
        val specs = if (doSwap) {
            listOf(Spec(ROLE_DECOY, decoyPayload, decoyPassphrase, s0, n0), Spec(ROLE_PRIMARY, primaryPayload, primaryPassphrase, s1, n1))
        } else {
            listOf(Spec(ROLE_PRIMARY, primaryPayload, primaryPassphrase, s0, n0), Spec(ROLE_DECOY, decoyPayload, decoyPassphrase, s1, n1))
        }

        val b64 = Base64.getEncoder()
        val slotsMeta = specs.map { spec ->
            linkedMapOf<String, Any?>("len" to slotLen, "salt" to b64.encodeToString(spec.salt))
        }
        val headerBytes = encodeHeader(magic, iterations, slotsMeta, yubikeyHeader)

        val out = java.io.ByteArrayOutputStream(headerBytes.size + 2 * slotLen)
        out.write(headerBytes)
        specs.forEachIndexed { idx, spec ->
            val key = deriveSlotKey(spec.pw, spec.salt, iterations, hmacResponse, yubikeyHeader)
            val inner = frameInner(spec.role, spec.payload, paddedLen)
            val aad = buildAad(headerBytes, idx, spec.nonce)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, spec.nonce))
                cipher.updateAAD(aad)
                val ct = cipher.doFinal(inner)
                out.write(spec.nonce)
                out.write(ct)
            } finally {
                YubiKeyVaultKdf.zeroize(key, inner)
            }
        }
        return out.toByteArray()
    }

    fun sealChaffSlot(
        magic: ByteArray,
        primaryPayload: ByteArray,
        primaryPassphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        yubikeyHeader: YubiKeyVaultHeader? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
        chaffBytes: ByteArray? = null,
    ): ByteArray {
        require(magic.size == 4) { "Envelope magic must be 4 bytes" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }
        require(primaryPassphrase.isNotEmpty()) { "Passphrase must not be empty" }
        if (yubikeyHeader != null) require(hmacResponse != null) { "YubiKey response required" }

        val s0 = salt0 ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val n0 = nonce0 ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        val s1 = salt1 ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val n1 = nonce1 ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(s0.size == SALT_LEN && s1.size == SALT_LEN && n0.size == NONCE_LEN && n1.size == NONCE_LEN) {
            "Invalid salt or nonce length"
        }

        val paddedLen = paddedInnerLen(primaryPayload.size, 0)
        val slotLen = NONCE_LEN + paddedLen + TAG_LEN
        val chaff = chaffBytes ?: ByteArray(slotLen).also { rng.nextBytes(it) }
        require(chaff.size == slotLen) { "Invalid chaff length" }

        val primaryIdx = if (swap ?: rng.nextBoolean()) 1 else 0
        val salts = arrayOf(s0, s1)
        val nonces = arrayOf(n0, n1)
        val b64 = Base64.getEncoder()
        val slotsMeta = (0 until SLOT_COUNT).map { i ->
            linkedMapOf<String, Any?>("len" to slotLen, "salt" to b64.encodeToString(salts[i]))
        }
        val headerBytes = encodeHeader(magic, iterations, slotsMeta, yubikeyHeader)

        val key = deriveSlotKey(primaryPassphrase, salts[primaryIdx], iterations, hmacResponse, yubikeyHeader)
        val inner = frameInner(ROLE_PRIMARY, primaryPayload, paddedLen)
        val aad = buildAad(headerBytes, primaryIdx, nonces[primaryIdx])
        val primaryBlob = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonces[primaryIdx]))
            cipher.updateAAD(aad)
            nonces[primaryIdx] + cipher.doFinal(inner)
        } finally {
            YubiKeyVaultKdf.zeroize(key, inner)
        }

        val out = java.io.ByteArrayOutputStream(headerBytes.size + 2 * slotLen)
        out.write(headerBytes)
        for (i in 0 until SLOT_COUNT) {
            out.write(if (i == primaryIdx) primaryBlob else chaff)
        }
        return out.toByteArray()
    }

    internal fun openDualSlot(
        blob: ByteArray,
        magic: ByteArray,
        passphrase: String,
        hmacResponse: ByteArray? = null,
    ): DualSlotOpenResult {
        val (headerBytes, meta, payloadOffset) = parseHeader(blob, magic)
        val version = (meta["version"] as? Number)?.toInt() ?: 0
        require(version == VERSION_DUAL) { "Unsupported dual-slot vault version: $version" }
        val iterations = (meta["iterations"] as? Number)?.toInt() ?: 0
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }
        val ykHeader = parseYubiKey(meta)
        val hasYk = ykHeader != null
        if (hasYk && hmacResponse == null) throw uniformAuthError(true)
        if (!hasYk && passphrase.isEmpty()) throw uniformAuthError(false)

        val slots = parseSlots(meta, blob, payloadOffset)
        // Always attempt ALL slots to avoid leaking slot index or decoy presence via timing.
        val matches = ArrayList<DualSlotOpenResult>(1)
        slots.forEachIndexed { idx, span ->
            val nonce = blob.copyOfRange(span.start, span.start + NONCE_LEN)
            val ct = blob.copyOfRange(span.start + NONCE_LEN, span.end)
            var key: ByteArray? = null
            var pt: ByteArray? = null
            try {
                key = deriveSlotKey(passphrase, span.salt, iterations, hmacResponse, ykHeader)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
                cipher.updateAAD(buildAad(headerBytes, idx, nonce))
                pt = cipher.doFinal(ct)
                val unframed = unframeInner(pt)
                if (unframed != null) {
                    val (role, payload) = unframed
                    matches.add(DualSlotOpenResult(payload, role == ROLE_DECOY, idx, role, iterations, ykHeader))
                }
            } catch (_: Exception) {
                // Uniform failure handling across all slots
            } finally {
                YubiKeyVaultKdf.zeroize(key, pt)
            }
        }
        if (matches.size != 1) throw uniformAuthError(hasYk)
        return matches[0]
    }

    fun updateSlot(
        blob: ByteArray,
        magic: ByteArray,
        slotIndex: Int,
        role: Int,
        newPayload: ByteArray,
        passphrase: String,
        hmacResponse: ByteArray? = null,
        newNonce: ByteArray? = null,
    ): ByteArray {
        require(slotIndex == 0 || slotIndex == 1) { "slotIndex must be 0 or 1" }
        require(role == ROLE_PRIMARY || role == ROLE_DECOY) { "Invalid slot role" }
        val (headerBytes, meta, payloadOffset) = parseHeader(blob, magic)
        val version = (meta["version"] as? Number)?.toInt() ?: 0
        require(version == VERSION_DUAL) { "Unsupported dual-slot vault version: $version" }
        val iterations = (meta["iterations"] as? Number)?.toInt() ?: 0
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }
        val ykHeader = parseYubiKey(meta)
        if (ykHeader != null) require(hmacResponse != null) { "YubiKey response required" }

        val slots = parseSlots(meta, blob, payloadOffset)
        val span = slots[slotIndex]
        val oldNonce = blob.copyOfRange(span.start, span.start + NONCE_LEN)
        val paddedLen = (span.end - span.start) - NONCE_LEN - TAG_LEN
        require(newPayload.size + INNER_HEADER_LEN <= paddedLen) {
            "Updated vault exceeds current dual-slot capacity; re-seal with both passphrases"
        }

        val nonce = newNonce ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(nonce.size == NONCE_LEN) { "Invalid nonce length" }
        require(!nonce.contentEquals(oldNonce)) { "Refusing to reuse GCM nonce when updating slot" }

        val key = deriveSlotKey(passphrase, span.salt, iterations, hmacResponse, ykHeader)
        val inner = frameInner(role, newPayload, paddedLen)
        val newSlot = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(buildAad(headerBytes, slotIndex, nonce))
            nonce + cipher.doFinal(inner)
        } finally {
            YubiKeyVaultKdf.zeroize(key, inner)
        }

        val out = blob.copyOf()
        System.arraycopy(newSlot, 0, out, span.start, newSlot.size)
        return out
    }
}
