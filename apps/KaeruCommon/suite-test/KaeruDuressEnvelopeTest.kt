// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun main() {
    val magicKp = "KPV2".toByteArray(StandardCharsets.US_ASCII)
    val magicKn = "KNV2".toByteArray(StandardCharsets.US_ASCII)
    val salt0 = ByteArray(16) { it.toByte() }
    val nonce0 = ByteArray(12) { (16 + it).toByte() }
    val salt1 = ByteArray(16) { (32 + it).toByte() }
    val nonce1 = ByteArray(12) { (48 + it).toByte() }
    val hiHmac = ByteArray(20) { (0x80 + it).toByte() }

    // 1. Exact KPV2 dual-slot SHA-256 parity with kaeru_duress.py
    val ykHdr = YubiKeyVaultHeader(serial = "99887766", slot = 2, challengeHex = "ab".repeat(32), mode = YubiKeyVaultHeader.MODE_COMPOSITE)
    val pReal = """{"entries":[{"title":"Real"}],"name":"Primary","updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)
    val pDecoy = """{"entries":[{"title":"Decoy"}],"name":"Daily","updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)
    val kpBlob = KaeruDuressEnvelope.sealDualSlot(
        magicKp, pReal, "real-yk-pass", pDecoy, "decoy-yk-pass",
        iterations = 1_000, yubikeyHeader = ykHdr, hmacResponse = hiHmac,
        swap = true, salt0 = salt0, nonce0 = nonce0, salt1 = salt1, nonce1 = nonce1,
    )
    check(sha256Hex(kpBlob) == "eef1495f132736ef2fb5e4a2891855ea3f3c61c582d2cdefff0394a1a58e4f88")
    check(KaeruDuressEnvelope.isDualSlot(kpBlob, magicKp))
    val rReal = KaeruDuressEnvelope.openDualSlot(kpBlob, magicKp, "real-yk-pass", hiHmac)
    val rDecoy = KaeruDuressEnvelope.openDualSlot(kpBlob, magicKp, "decoy-yk-pass", hiHmac)
    check(!rReal.isDuress && rReal.payload.contentEquals(pReal))
    check(rDecoy.isDuress && rDecoy.payload.contentEquals(pDecoy))

    // 2. Decoy growth past 4 KB without affecting sibling slot (454993c)
    val bigDecoy = ByteArray(10_000) { 'D'.code.toByte() }
    val updated = KaeruDuressEnvelope.updateSlot(kpBlob, magicKp, rDecoy.slotIndex, KaeruDuressEnvelope.ROLE_DECOY, bigDecoy, "decoy-yk-pass", hiHmac)
    check(KaeruDuressEnvelope.openDualSlot(updated, magicKp, "decoy-yk-pass", hiHmac).payload.contentEquals(bigDecoy))
    check(KaeruDuressEnvelope.openDualSlot(updated, magicKp, "real-yk-pass", hiHmac).payload.contentEquals(pReal))

    // 3. Chaff slot + uniform auth failure
    val chaffBlob = KaeruDuressEnvelope.sealChaffSlot(magicKn, pReal, "only-real", iterations = 1_000)
    check(KaeruDuressEnvelope.isDualSlot(chaffBlob, magicKn))
    check(!KaeruDuressEnvelope.openDualSlot(chaffBlob, magicKn, "only-real").isDuress)
    check(runCatching { KaeruDuressEnvelope.openDualSlot(chaffBlob, magicKn, "wrong") }.isFailure)
    check(runCatching { KaeruDuressEnvelope.openDualSlot(kpBlob, magicKp, "wrong", hiHmac) }.isFailure)

    println("ALL KaeruDuressEnvelope checks passed")
}
