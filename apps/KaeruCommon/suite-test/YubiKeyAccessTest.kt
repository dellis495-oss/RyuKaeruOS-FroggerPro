// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import java.nio.charset.StandardCharsets
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

fun main() {
    // 1. APDU encode & select AID
    val sel = YubiKeyApdu.selectAid(YubiKeyApdu.AID_OATH).encode()
    check(sel[0] == 0x00.toByte() && sel[1] == 0xA4.toByte() && sel[2] == 0x04.toByte()) { "SELECT header" }
    check(sel[4].toInt() == YubiKeyApdu.AID_OATH.size) { "SELECT Lc" }

    // 2. OTP HMAC-SHA1 challenge-response builder + validation
    val ch = ByteArray(32) { it.toByte() }
    val c1 = YubiKeyApdu.otpChallengeHmacSha1(1, ch)
    val c2 = YubiKeyApdu.otpChallengeHmacSha1(2, ch)
    check(c1.p1 == 0x30 && c2.p1 == 0x38) { "OTP slot P1" }
    check(runCatching { YubiKeyApdu.otpChallengeHmacSha1(3, ch) }.isFailure) { "invalid slot must fail" }
    check(runCatching { YubiKeyApdu.otpChallengeHmacSha1(1, ByteArray(0)) }.isFailure) { "empty challenge must fail" }

    val hmacBytes = ByteArray(20) { (0x80 + it).toByte() } // non-ASCII bytes test raw PBKDF2 parity
    val okResp = ApduResponse.parse(hmacBytes + byteArrayOf(0x90.toByte(), 0x00))
    check(YubiKeyApdu.parseHmacResponse(okResp).contentEquals(hmacBytes)) { "HMAC parse" }
    val errResp = ApduResponse.parse(byteArrayOf(0x69, 0x85.toByte()))
    check(runCatching { YubiKeyApdu.parseHmacResponse(errResp) }.isFailure) { "SW error must fail" }

    // 3. Management TLV parser
    val mgmtTlv = byteArrayOf(
        0x0E,                         // total len (5 + 6 + 3 = 14)
        0x05, 0x03, 0x05, 0x04, 0x03, // firmware 5.4.3
        0x02, 0x04, 0x01, 0x02, 0x03, 0x04, // serial 0x01020304 = 16909060
        0x04, 0x01, 0x03,             // form factor
    )
    val info = YubiKeyApdu.parseMgmtInfo(mgmtTlv)
    check(info.firmware == "5.4.3") { "got ${info.firmware}" }
    check(info.serial == 0x01020304L) { "got ${info.serial}" }

    // 4. OATH CALCULATE ALL parser (truncated + touch-required)
    val nameBytes = "Kaeru:alice".toByteArray(StandardCharsets.UTF_8)
    val oathPayload = byteArrayOf(0x71, nameBytes.size.toByte()) + nameBytes +
        byteArrayOf(0x76, 0x05, 0x06, 0x00, 0x12, 0xD6.toByte(), 0x87.toByte()) // 1234567 % 1000000 = 234567
    val codes = YubiKeyApdu.parseOathCalculateAll(oathPayload)
    check(codes.size == 1 && codes[0].issuer == "Kaeru" && codes[0].account == "alice" && codes[0].code == "234567") {
        "got $codes"
    }

    // 5. Continuation frame chaining (SW1=0x61)
    var call = 0
    val chained = YubiKeyApdu.transceiveAll(YubiKeyApdu.mgmtReadConfig()) { _ ->
        call++
        if (call == 1) byteArrayOf(0xAA.toByte(), 0x61, 0x01) else byteArrayOf(0xBB.toByte(), 0x90.toByte(), 0x00)
    }
    check(chained.isOk && chained.data.contentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte()))) { "SW 61 chaining" }

    // 6. YubiKeyVaultKdf matches standard RFC 2898 PBKDF2-HMAC-SHA256 & handles binary HMAC bytes > 0x7F
    val salt = ByteArray(16) { (it + 1).toByte() }
    val header = YubiKeyVaultHeader(serial = "16909060", slot = 2, challengeHex = "ab".repeat(32))
    val asciiPw = "test-pass"
    val refSpec = PBEKeySpec(asciiPw.toCharArray(), salt, 1000, 256)
    val refKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(refSpec).encoded
    val rawKey = YubiKeyVaultKdf.pbkdf2HmacSha256Raw(asciiPw.toByteArray(StandardCharsets.UTF_8), salt, 1000, 32)
    check(refKey.contentEquals(rawKey)) { "raw PBKDF2-HMAC-SHA256 mismatch vs JCA" }

    val compInput = YubiKeyVaultKdf.composeInput("pw", hmacBytes, YubiKeyVaultHeader.MODE_COMPOSITE)
    check(compInput.size == 2 + 1 + 20 && compInput[2] == 0x00.toByte()) { "composite input layout" }
    val onlyInput = YubiKeyVaultKdf.composeInput("", hmacBytes, YubiKeyVaultHeader.MODE_HMAC_ONLY)
    check(onlyInput.contentEquals(hmacBytes)) { "hmac-only input layout" }

    val dk1 = YubiKeyVaultKdf.deriveKey("pw", hmacBytes, salt, 1000, header.mode)
    val dk2 = YubiKeyVaultKdf.deriveKey("pw", hmacBytes, salt, 1000, header.mode)
    val dkWrong = YubiKeyVaultKdf.deriveKey("pw", ByteArray(20) { 0x01 }, salt, 1000, header.mode)
    check(dk1.contentEquals(dk2) && !dk1.contentEquals(dkWrong)) { "KDF determinism & sensitivity" }

    // 7. Reject malformed header
    check(runCatching { YubiKeyVaultHeader("123", 2, "short") }.isFailure) { "short challenge hex" }
    check(runCatching { YubiKeyVaultHeader("123", 2, "aa".repeat(32), mode = "bogus") }.isFailure) { "bad mode" }

    println("YubiKeyAccessTest PASS")
}
