// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.froggerpro.common.YubiKeyVaultHeader

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun main() {
    // 1. Exact byte-for-byte cross-OS parity with Python kaeru_duress.py (KPV2 + YubiKey + high-bit HMAC + swap=true)
    val salt0 = ByteArray(16) { it.toByte() }
    val nonce0 = ByteArray(12) { (16 + it).toByte() }
    val salt1 = ByteArray(16) { (32 + it).toByte() }
    val nonce1 = ByteArray(12) { (48 + it).toByte() }
    val hiHmac = ByteArray(20) { (0x80 + it).toByte() }
    val ykHdr = YubiKeyVaultHeader(serial = "99887766", slot = 2, challengeHex = "ab".repeat(32), mode = YubiKeyVaultHeader.MODE_COMPOSITE)

    val pReal = """{"entries":[{"title":"Real"}],"name":"Primary","updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)
    val pDecoy = """{"entries":[{"title":"Decoy"}],"name":"Daily","updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)

    val kpBlob = DuressEnvelope.sealDualSlot(
        PassVaultCodec.MAGIC_YK,
        pReal, "real-yk-pass",
        pDecoy, "decoy-yk-pass",
        iterations = 1000,
        yubikeyHeader = ykHdr,
        hmacResponse = hiHmac,
        swap = true,
        salt0 = salt0, nonce0 = nonce0,
        salt1 = salt1, nonce1 = nonce1,
    )
    val kpDigest = sha256Hex(kpBlob)
    check(kpBlob.size == 131426) { "KPV2 dual-slot size mismatch: ${kpBlob.size}" }
    check(kpDigest == "eef1495f132736ef2fb5e4a2891855ea3f3c61c582d2cdefff0394a1a58e4f88") {
        "Python<->Kotlin KPV2 dual-slot SHA-256 mismatch: $kpDigest"
    }

    // 2. Zero plaintext duress/decoy markers
    val hdrLen = ByteBuffer.wrap(kpBlob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
    val hdrText = String(kpBlob, 8, hdrLen, StandardCharsets.UTF_8).lowercase()
    for (forbidden in listOf("duress", "decoy", "panic", "fake", "hidden", "primary")) {
        check(forbidden !in hdrText) { "Forbidden plaintext marker '$forbidden' in header" }
    }
    check(PassVaultCodec.hasDualSlots(kpBlob))
    check(PassVaultCodec.peekYubiKeyHeader(kpBlob)?.serial == "99887766")

    // 3. Open both real & decoy slots + uniform failure behavior
    val realRes = DuressEnvelope.openDualSlot(kpBlob, PassVaultCodec.MAGIC_YK, "real-yk-pass", hiHmac)
    check(!realRes.isDuress && realRes.slotIndex == 1 && realRes.payload.contentEquals(pReal))
    val decoyRes = DuressEnvelope.openDualSlot(kpBlob, PassVaultCodec.MAGIC_YK, "decoy-yk-pass", hiHmac)
    check(decoyRes.isDuress && decoyRes.slotIndex == 0 && decoyRes.payload.contentEquals(pDecoy))

    val wrongPw = runCatching { DuressEnvelope.openDualSlot(kpBlob, PassVaultCodec.MAGIC_YK, "bad-pass", hiHmac) }.exceptionOrNull()
    val wrongKey = runCatching { DuressEnvelope.openDualSlot(kpBlob, PassVaultCodec.MAGIC_YK, "real-yk-pass", ByteArray(20)) }.exceptionOrNull()
    val missingKey = runCatching { DuressEnvelope.openDualSlot(kpBlob, PassVaultCodec.MAGIC_YK, "real-yk-pass", null) }.exceptionOrNull()
    check(wrongPw?.message == "Wrong passphrase, wrong YubiKey, or tampered vault")
    check(wrongKey?.message == wrongPw?.message && missingKey?.message == wrongPw?.message)

    // 4. Slot swap & header tamper rejection
    val hdrEnd = 8 + hdrLen
    val slotLen = (kpBlob.size - hdrEnd) / 2
    val swapped = kpBlob.copyOfRange(0, hdrEnd) + kpBlob.copyOfRange(hdrEnd + slotLen, kpBlob.size) + kpBlob.copyOfRange(hdrEnd, hdrEnd + slotLen)
    check(runCatching { DuressEnvelope.openDualSlot(swapped, PassVaultCodec.MAGIC_YK, "real-yk-pass", hiHmac) }.isFailure)
    check(runCatching { DuressEnvelope.openDualSlot(swapped, PassVaultCodec.MAGIC_YK, "decoy-yk-pass", hiHmac) }.isFailure)
    val badHdr = kpBlob.copyOf().also { it[8] = (it[8].toInt() xor 1).toByte() }
    check(runCatching { DuressEnvelope.openDualSlot(badHdr, PassVaultCodec.MAGIC_YK, "real-yk-pass", hiHmac) }.isFailure)

    // 5. High-level PassVaultCodec dual-slot, chaff equality, same-passphrase rejection, and in-place update
    val realVault = PassVault(name = "Ops", entries = listOf(PassEntry(title = "HQ", password = "secret")))
    val decoyVault = PassVault(name = "Cafe", entries = listOf(PassEntry(title = "WiFi", password = "beans")))
    check(runCatching { PassVaultCodec.encryptWithDuress(realVault, "same-pass-1234", decoyVault, "same-pass-1234", iterations = 1000) }.isFailure)

    val duplex = PassVaultCodec.encryptWithDuress(realVault, "real-pass-1234", decoyVault, "decoy-pass-5678", iterations = 1000, swap = false)
    val chaff = PassVaultCodec.encryptWithChaff(realVault, "real-pass-1234", iterations = 1000, swap = false)
    check(duplex.size == chaff.size) { "Duress and chaff vaults must have identical sizes" }

    val rOpen = PassVaultCodec.decryptOpen(duplex, "real-pass-1234")
    val dOpen = PassVaultCodec.decryptOpen(duplex, "decoy-pass-5678")
    check(!rOpen.isDuress && rOpen.hasDualSlots && rOpen.format == "KPV2" && rOpen.vault.entries.single().title == "HQ")
    check(dOpen.isDuress && dOpen.hasDualSlots && dOpen.format == "KPV2" && dOpen.vault.entries.single().title == "WiFi")
    // Backward-compatible decrypt() works on dual-slot too
    check(PassVaultCodec.decrypt(duplex, "decoy-pass-5678").name == "Cafe")

    val errDuplex = runCatching { PassVaultCodec.decryptOpen(duplex, "nope") }.exceptionOrNull()?.message
    val errChaff = runCatching { PassVaultCodec.decryptOpen(chaff, "nope") }.exceptionOrNull()?.message
    check(errDuplex == "Wrong passphrase or tampered vault" && errDuplex == errChaff)

    // In-place update preserves sibling slot byte-for-byte
    val dhLen = ByteBuffer.wrap(duplex, 4, 4).order(ByteOrder.BIG_ENDIAN).int
    val dhEnd = 8 + dhLen
    val dSlotLen = (duplex.size - dhEnd) / 2
    val origSlot1 = duplex.copyOfRange(dhEnd + dSlotLen, duplex.size)

    val updatedReal = realVault.upsert(PassEntry(title = "VPN", password = "tunnel"))
    val updatedBlob = PassVaultCodec.updateDualSlot(duplex, rOpen, updatedReal, "real-pass-1234")
    check(updatedBlob.copyOfRange(0, dhEnd).contentEquals(duplex.copyOfRange(0, dhEnd))) { "header must stay immutable" }
    check(updatedBlob.copyOfRange(dhEnd + dSlotLen, updatedBlob.size).contentEquals(origSlot1)) { "sibling slot must be untouched" }
    check(PassVaultCodec.decryptOpen(updatedBlob, "real-pass-1234").vault.entries.size == 2)
    check(PassVaultCodec.decryptOpen(updatedBlob, "decoy-pass-5678").vault.entries.single().title == "WiFi")

    // Hundreds of entries must still fit after the decoy was set up on a small vault.
    val grown = PassVault(entries = List(150) { PassEntry(title = "Account $it", username = "user$it@example.org", password = "p".repeat(20)) })
    val grownBlob = PassVaultCodec.updateDualSlot(updatedBlob, PassVaultCodec.decryptOpen(updatedBlob, "real-pass-1234"), grown, "real-pass-1234")
    check(PassVaultCodec.decryptOpen(grownBlob, "real-pass-1234").vault.entries.size == 150)

    println("ALL KaeruPass duress checks passed (byte-for-byte Python<->Kotlin KPV2 SHA-256 verified)")
}
