// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin ISO-7816 APDU builder/parser and composite vault KDF for YubiKey (VID 0x1050)
// over USB-C CCID or NFC IsoDep. Zero Android imports so host JVM tests run directly.
package org.froggerpro.common

import java.nio.charset.StandardCharsets
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** ISO-7816-4 command APDU with short or extended length encoding. */
data class ApduCommand(
    val cla: Int,
    val ins: Int,
    val p1: Int,
    val p2: Int,
    val data: ByteArray = ByteArray(0),
    val le: Int? = null,
) {
    fun encode(): ByteArray {
        require(data.size <= 65535) { "APDU payload too large: ${data.size}" }
        val extended = data.size > 255 || (le != null && le > 256)
        val out = java.io.ByteArrayOutputStream()
        out.write(cla and 0xFF)
        out.write(ins and 0xFF)
        out.write(p1 and 0xFF)
        out.write(p2 and 0xFF)
        if (data.isNotEmpty()) {
            if (extended) {
                out.write(0)
                out.write((data.size ushr 8) and 0xFF)
                out.write(data.size and 0xFF)
            } else {
                out.write(data.size and 0xFF)
            }
            out.write(data)
        }
        if (le != null) {
            if (extended) {
                if (data.isEmpty()) out.write(0)
                val v = if (le >= 65536) 0 else le
                out.write((v ushr 8) and 0xFF)
                out.write(v and 0xFF)
            } else {
                out.write(if (le >= 256) 0 else le and 0xFF)
            }
        }
        return out.toByteArray()
    }

    override fun equals(other: Any?): Boolean =
        other is ApduCommand && cla == other.cla && ins == other.ins && p1 == other.p1 && p2 == other.p2 &&
            data.contentEquals(other.data) && le == other.le

    override fun hashCode(): Int {
        var h = cla
        h = 31 * h + ins
        h = 31 * h + p1
        h = 31 * h + p2
        h = 31 * h + data.contentHashCode()
        h = 31 * h + (le ?: 0)
        return h
    }
}

/** Parsed ISO-7816-4 response APDU. */
data class ApduResponse(
    val data: ByteArray,
    val sw1: Int,
    val sw2: Int,
) {
    val sw: Int get() = ((sw1 and 0xFF) shl 8) or (sw2 and 0xFF)
    val isOk: Boolean get() = sw == 0x9000
    val hasMoreBytes: Boolean get() = (sw1 and 0xFF) == 0x61
    val remainingBytes: Int get() = if (hasMoreBytes) (if (sw2 == 0) 256 else sw2 and 0xFF) else 0
    val swHex: String get() = "%04X".format(sw)

    companion object {
        fun parse(raw: ByteArray): ApduResponse {
            require(raw.size >= 2) { "APDU response too short: ${raw.size}" }
            val sw1 = raw[raw.size - 2].toInt() and 0xFF
            val sw2 = raw[raw.size - 1].toInt() and 0xFF
            return ApduResponse(raw.copyOfRange(0, raw.size - 2), sw1, sw2)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ApduResponse && sw1 == other.sw1 && sw2 == other.sw2 && data.contentEquals(other.data)

    override fun hashCode(): Int = 31 * (31 * data.contentHashCode() + sw1) + sw2
}

/** YubiKey hardware device summary parsed from Management applet TLV data. */
data class YubiKeyDeviceInfo(
    val versionMajor: Int = 0,
    val versionMinor: Int = 0,
    val versionPatch: Int = 0,
    val serial: Long? = null,
    val usbEnabledMask: Int = 0,
    val nfcEnabledMask: Int = 0,
    val formFactor: Int = 0,
) {
    val firmware: String get() = "$versionMajor.$versionMinor.$versionPatch"
}

/** One hardware OATH TOTP credential calculated by the YubiKey OATH applet. */
data class YubiKeyOathCode(
    val issuer: String,
    val account: String,
    val digits: Int,
    val code: String,
    val touchRequired: Boolean = false,
)

/**
 * ISO-7816 APDU builders and response parsers for YubiKey VID 0x1050 (USB-C CCID and NFC IsoDep).
 * Supports Management, OTP HMAC-SHA1 Challenge-Response (slots 1/2), OATH CALCULATE ALL, and FIDO2 AID probe.
 */
object YubiKeyApdu {
    const val YUBICO_VID = 0x1050

    // Standard ISO-7816 Application Identifiers (AIDs)
    val AID_MGMT: ByteArray = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x47, 0x11, 0x17)
    val AID_OTP: ByteArray = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x20, 0x01, 0x01)
    val AID_OATH: ByteArray = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x21, 0x01)
    val AID_FIDO2: ByteArray = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x06, 0x47, 0x2F, 0x00, 0x01)

    const val SLOT_1 = 1
    const val SLOT_2 = 2
    const val HMAC_SHA1_LEN = 20

    private const val INS_SELECT = 0xA4
    private const val INS_SEND_REMAINING = 0xC0
    private const val INS_MGMT_READ_CONFIG = 0x1D
    private const val INS_OTP_CMD = 0x01
    private const val OTP_P1_CHAL_HMAC_1 = 0x30
    private const val OTP_P1_CHAL_HMAC_2 = 0x38
    private const val INS_OATH_CALCULATE_ALL = 0xA4

    private const val TAG_MGMT_USB_ENABLED = 0x03
    private const val TAG_MGMT_SERIAL = 0x02
    private const val TAG_MGMT_FORM_FACTOR = 0x04
    private const val TAG_MGMT_VERSION = 0x05
    private const val TAG_MGMT_NFC_ENABLED = 0x0E

    private const val TAG_OATH_NAME = 0x71
    private const val TAG_OATH_TRUNCATED = 0x76
    private const val TAG_OATH_FULL = 0x75
    private const val TAG_OATH_TOUCH = 0x7C

    /** SELECT by AID (ISO 7816-4). */
    fun selectAid(aid: ByteArray): ApduCommand =
        ApduCommand(cla = 0x00, ins = INS_SELECT, p1 = 0x04, p2 = 0x00, data = aid.copyOf(), le = 0x00)

    /** Probe whether the FIDO2/CTAP2 applet is present on this token. */
    fun probeFido2(): ApduCommand = selectAid(AID_FIDO2)

    /** Management applet READ CONFIG command (YubiKey 4.1+ / 5 series). */
    fun mgmtReadConfig(): ApduCommand =
        ApduCommand(cla = 0x00, ins = INS_MGMT_READ_CONFIG, p1 = 0x00, p2 = 0x00, le = 0x00)

    /** GET RESPONSE / SEND REMAINING for multi-frame APDU replies (SW1=0x61). */
    fun sendRemaining(le: Int = 0x00): ApduCommand =
        ApduCommand(cla = 0x00, ins = INS_SEND_REMAINING, p1 = 0x00, p2 = 0x00, le = le)

    /** OTP applet HMAC-SHA1 Challenge-Response for [slot] (1 or 2). */
    fun otpChallengeHmacSha1(slot: Int, challenge: ByteArray): ApduCommand {
        require(slot == SLOT_1 || slot == SLOT_2) { "YubiKey OTP slot must be 1 or 2, got $slot" }
        require(challenge.size in 1..64) { "Challenge must be 1..64 bytes, got ${challenge.size}" }
        val p1 = if (slot == SLOT_1) OTP_P1_CHAL_HMAC_1 else OTP_P1_CHAL_HMAC_2
        return ApduCommand(cla = 0x00, ins = INS_OTP_CMD, p1 = p1, p2 = 0x00, data = challenge.copyOf(), le = 0x00)
    }

    /** OATH applet CALCULATE ALL using an 8-byte big-endian time-step challenge (tag 0x74). */
    fun oathCalculateAll(challenge: ByteArray, truncate: Boolean = true): ApduCommand {
        require(challenge.size == 8) { "OATH challenge must be 8 bytes, got ${challenge.size}" }
        val payload = ByteArray(10)
        payload[0] = 0x74
        payload[1] = 0x08
        System.arraycopy(challenge, 0, payload, 2, 8)
        return ApduCommand(
            cla = 0x00,
            ins = INS_OATH_CALCULATE_ALL,
            p1 = 0x00,
            p2 = if (truncate) 0x01 else 0x00,
            data = payload,
            le = 0x00,
        )
    }

    /** Parses the 20-byte HMAC-SHA1 output from an OTP Challenge-Response reply. */
    fun parseHmacResponse(resp: ApduResponse): ByteArray {
        require(resp.isOk) { "YubiKey HMAC-SHA1 failed with SW=${resp.swHex}" }
        require(resp.data.size == HMAC_SHA1_LEN) {
            "Expected $HMAC_SHA1_LEN-byte HMAC-SHA1 response, got ${resp.data.size}"
        }
        return resp.data.copyOf()
    }

    /**
     * Parses Management applet READ CONFIG TLV payload (1-byte length prefix followed by tag/len/val tuples).
     */
    fun parseMgmtInfo(data: ByteArray): YubiKeyDeviceInfo {
        if (data.isEmpty()) return YubiKeyDeviceInfo()
        val totalLen = data[0].toInt() and 0xFF
        val limit = minOf(data.size, 1 + totalLen)
        var pos = 1
        var maj = 0
        var min = 0
        var pat = 0
        var serial: Long? = null
        var usbMask = 0
        var nfcMask = 0
        var formFactor = 0
        while (pos + 2 <= limit) {
            val tag = data[pos++].toInt() and 0xFF
            val len = data[pos++].toInt() and 0xFF
            if (len > limit - pos) break
            when (tag) {
                TAG_MGMT_VERSION -> if (len >= 3) {
                    maj = data[pos].toInt() and 0xFF
                    min = data[pos + 1].toInt() and 0xFF
                    pat = data[pos + 2].toInt() and 0xFF
                }
                TAG_MGMT_SERIAL -> if (len in 1..4) {
                    var s = 0L
                    for (i in 0 until len) s = (s shl 8) or (data[pos + i].toLong() and 0xFFL)
                    serial = s
                }
                TAG_MGMT_USB_ENABLED -> usbMask = readBigEndianInt(data, pos, len)
                TAG_MGMT_NFC_ENABLED -> nfcMask = readBigEndianInt(data, pos, len)
                TAG_MGMT_FORM_FACTOR -> if (len >= 1) formFactor = data[pos].toInt() and 0xFF
            }
            pos += len
        }
        return YubiKeyDeviceInfo(maj, min, pat, serial, usbMask, nfcMask, formFactor)
    }

    /**
     * Parses OATH CALCULATE ALL TLV response (`0x71` name followed by `0x76` truncated, `0x75` full, or `0x7C` touch).
     */
    fun parseOathCalculateAll(data: ByteArray): List<YubiKeyOathCode> {
        val out = ArrayList<YubiKeyOathCode>()
        var pos = 0
        var currentName: String? = null
        while (pos + 2 <= data.size) {
            val tag = data[pos++].toInt() and 0xFF
            val len = data[pos++].toInt() and 0xFF
            if (len > data.size - pos) break
            when (tag) {
                TAG_OATH_NAME -> {
                    currentName = String(data, pos, len, StandardCharsets.UTF_8)
                }
                TAG_OATH_TRUNCATED -> {
                    val label = currentName
                    if (label != null && len == 5) {
                        val digits = (data[pos].toInt() and 0xFF).coerceIn(6, 8)
                        val raw = ((data[pos + 1].toInt() and 0x7F) shl 24) or
                            ((data[pos + 2].toInt() and 0xFF) shl 16) or
                            ((data[pos + 3].toInt() and 0xFF) shl 8) or
                            (data[pos + 4].toInt() and 0xFF)
                        var mod = 1
                        repeat(digits) { mod *= 10 }
                        val code = (raw % mod).toString().padStart(digits, '0')
                        val (issuer, account) = splitOathLabel(label)
                        out += YubiKeyOathCode(issuer, account, digits, code, touchRequired = false)
                        currentName = null
                    }
                }
                TAG_OATH_FULL -> {
                    val label = currentName
                    if (label != null && len >= 5) {
                        val digits = (data[pos].toInt() and 0xFF).coerceIn(6, 8)
                        val digestOffset = data[pos + len - 1].toInt() and 0x0F
                        val start = pos + 1 + digestOffset
                        if (start + 4 <= pos + len) {
                            val raw = ((data[start].toInt() and 0x7F) shl 24) or
                                ((data[start + 1].toInt() and 0xFF) shl 16) or
                                ((data[start + 2].toInt() and 0xFF) shl 8) or
                                (data[start + 3].toInt() and 0xFF)
                            var mod = 1
                            repeat(digits) { mod *= 10 }
                            val code = (raw % mod).toString().padStart(digits, '0')
                            val (issuer, account) = splitOathLabel(label)
                            out += YubiKeyOathCode(issuer, account, digits, code, touchRequired = false)
                        }
                        currentName = null
                    }
                }
                TAG_OATH_TOUCH -> {
                    val label = currentName
                    if (label != null) {
                        val digits = if (len >= 1) (data[pos].toInt() and 0xFF).coerceIn(6, 8) else 6
                        val (issuer, account) = splitOathLabel(label)
                        out += YubiKeyOathCode(issuer, account, digits, "", touchRequired = true)
                        currentName = null
                    }
                }
            }
            pos += len
        }
        return out
    }

    private fun readBigEndianInt(data: ByteArray, offset: Int, len: Int): Int {
        var v = 0
        val count = minOf(len, 4)
        for (i in 0 until count) v = (v shl 8) or (data[offset + i].toInt() and 0xFF)
        return v
    }

    private fun splitOathLabel(label: String): Pair<String, String> {
        val colon = label.indexOf(':')
        return if (colon > 0) {
            label.substring(0, colon).trim() to label.substring(colon + 1).trim()
        } else {
            "" to label.trim()
        }
    }

    /** Executes an APDU via [transceive], automatically draining SW1=0x61 continuation frames. */
    fun transceiveAll(cmd: ApduCommand, transceive: (ByteArray) -> ByteArray): ApduResponse {
        val acc = java.io.ByteArrayOutputStream()
        var resp = ApduResponse.parse(transceive(cmd.encode()))
        if (resp.data.isNotEmpty()) acc.write(resp.data)
        var hops = 0
        while (resp.hasMoreBytes && hops < 16) {
            val next = ApduResponse.parse(transceive(sendRemaining(resp.remainingBytes).encode()))
            if (next.data.isNotEmpty()) acc.write(next.data)
            resp = next
            hops++
        }
        return ApduResponse(acc.toByteArray(), resp.sw1, resp.sw2)
    }

    fun bytesToHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase()
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private const val HEX = "0123456789abcdef"
}

/**
 * Shared contract metadata header for YubiKey-protected vaults (v1):
 * `yubikey: {serial, slot (1|2), challenge_hex (64 hex chars = 32 bytes), mode}`
 */
data class YubiKeyVaultHeader(
    /** Empty when the vault was bound without a serial (optional on Linux and in Notes 1.0.10): any key may answer. */
    val serial: String,
    val slot: Int,
    val challengeHex: String,
    val mode: String = MODE_COMPOSITE,
) {
    init {
        require(serial.length <= 32) { "Invalid YubiKey serial" }
        require(slot == YubiKeyApdu.SLOT_1 || slot == YubiKeyApdu.SLOT_2) { "YubiKey slot must be 1 or 2" }
        require(CHALLENGE_HEX_RE.matches(challengeHex)) { "challenge_hex must be 64 hex chars (32 bytes)" }
        require(mode == MODE_COMPOSITE || mode == MODE_HMAC_ONLY) { "Unsupported YubiKey vault mode: $mode" }
    }

    fun challengeBytes(): ByteArray = YubiKeyApdu.hexToBytes(challengeHex)

    companion object {
        const val MODE_COMPOSITE = "hmac-sha1-composite"
        const val MODE_HMAC_ONLY = "hmac-sha1-only"
        private val CHALLENGE_HEX_RE = Regex("^[0-9a-fA-F]{64}$")
    }
}

/**
 * Cross-OS YubiKey composite vault KDF (Shared Contract #27 §4).
 * Composite input to PBKDF2-HMAC-SHA256:
 *   - `hmac-sha1-composite`: `utf8(passphrase) + 0x00 + hmac_20bytes`
 *   - `hmac-sha1-only`: `hmac_20bytes`
 * Zeroizes intermediate key/passphrase/HMAC buffers in `finally`.
 */
object YubiKeyVaultKdf {
    const val MIN_ITERATIONS = 1_000
    const val DEFAULT_ITERATIONS = 600_000

    fun zeroize(vararg buffers: ByteArray?) {
        for (b in buffers) b?.fill(0)
    }

    fun composeInput(passphrase: String, hmacResponse: ByteArray, mode: String): ByteArray {
        require(hmacResponse.size == YubiKeyApdu.HMAC_SHA1_LEN) {
            "Expected ${YubiKeyApdu.HMAC_SHA1_LEN}-byte HMAC-SHA1 response, got ${hmacResponse.size}"
        }
        return when (mode) {
            YubiKeyVaultHeader.MODE_HMAC_ONLY -> hmacResponse.copyOf()
            YubiKeyVaultHeader.MODE_COMPOSITE -> {
                require(passphrase.isNotEmpty()) { "Passphrase must not be empty in composite mode" }
                val pwBytes = passphrase.toByteArray(StandardCharsets.UTF_8)
                val out = ByteArray(pwBytes.size + 1 + hmacResponse.size)
                try {
                    System.arraycopy(pwBytes, 0, out, 0, pwBytes.size)
                    out[pwBytes.size] = 0x00
                    System.arraycopy(hmacResponse, 0, out, pwBytes.size + 1, hmacResponse.size)
                    out
                } finally {
                    pwBytes.fill(0)
                }
            }
            else -> throw IllegalArgumentException("Unsupported YubiKey vault mode: $mode")
        }
    }

    /**
     * Derives a 256-bit key using raw-byte RFC 2898 PBKDF2-HMAC-SHA256 matching Python
     * `hashlib.pbkdf2_hmac("sha256", raw_bytes, ...)` byte-for-byte, zeroizing intermediate buffers.
     */
    fun deriveKey(
        passphrase: String,
        hmacResponse: ByteArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_ITERATIONS,
        mode: String = YubiKeyVaultHeader.MODE_COMPOSITE,
    ): ByteArray {
        require(iterations >= MIN_ITERATIONS) { "PBKDF2 iterations must be >= $MIN_ITERATIONS" }
        val composite = composeInput(passphrase, hmacResponse, mode)
        return try {
            pbkdf2HmacSha256Raw(composite, salt, iterations, 32)
        } finally {
            composite.fill(0)
        }
    }

    /**
     * Byte-exact RFC 2898 PBKDF2-HMAC-SHA256 accepting arbitrary binary password bytes
     * (unlike JCA PBEKeySpec which corrupts non-ASCII bytes > 0x7F when converting char[] to UTF-8).
     */
    fun pbkdf2HmacSha256Raw(password: ByteArray, salt: ByteArray, iterations: Int, dkLen: Int = 32): ByteArray {
        require(iterations >= 1) { "iterations must be >= 1" }
        require(dkLen >= 1) { "dkLen must be >= 1" }
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(password, "HmacSHA256"))
        val hLen = mac.macLength
        val blocks = (dkLen + hLen - 1) / hLen
        val out = ByteArray(dkLen)
        val u = ByteArray(hLen)
        val t = ByteArray(hLen)
        val blockIdx = ByteArray(4)
        try {
            var pos = 0
            for (b in 1..blocks) {
                blockIdx[0] = (b ushr 24).toByte()
                blockIdx[1] = (b ushr 16).toByte()
                blockIdx[2] = (b ushr 8).toByte()
                blockIdx[3] = b.toByte()
                mac.reset()
                mac.update(salt)
                mac.update(blockIdx)
                val first = mac.doFinal()
                System.arraycopy(first, 0, u, 0, hLen)
                System.arraycopy(first, 0, t, 0, hLen)
                first.fill(0)
                for (i in 2..iterations) {
                    mac.reset()
                    val next = mac.doFinal(u)
                    System.arraycopy(next, 0, u, 0, hLen)
                    for (j in 0 until hLen) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                    next.fill(0)
                }
                val take = minOf(hLen, dkLen - pos)
                System.arraycopy(t, 0, out, pos, take)
                pos += take
            }
            return out
        } finally {
            u.fill(0)
            t.fill(0)
        }
    }

    /** Convenience helper for standard UTF-8 passphrase-only PBKDF2-HMAC-SHA256 with buffer zeroing. */
    fun derivePassphraseKey(passphrase: String, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= MIN_ITERATIONS) { "PBKDF2 iterations must be >= $MIN_ITERATIONS" }
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
