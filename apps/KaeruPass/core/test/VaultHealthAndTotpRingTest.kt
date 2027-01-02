// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

private const val PYTHON_KOTP1_SHA256 =
    "b9b06bd601ef55a365a7eb1e3aa7057923bb52a93aea2b6cf45fb16a7ec1b469"

private fun hexToBytes(hex: String): ByteArray =
    ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

private fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it) }

fun main() {
    // 1. Exact cross-OS Python <-> Kotlin KOTP1 vector parity
    val salt = hexToBytes("00112233445566778899aabbccddeeff")
    val nonce = hexToBytes("102030405060708090a0b0c0")
    val vaultForKot = PassVault(
        entries = listOf(
            PassEntry(
                title = "Proton",
                totpUri = "otpauth://totp/Proton:ops%40example.com?secret=GEZDGNBVGY3TQOJQ&issuer=Proton&algorithm=SHA256&digits=8&period=60",
            ),
            PassEntry(
                title = "GitHub",
                totpUri = "otpauth://totp/GitHub:reaper?secret=JBSWY3DPEHPK3PXP&issuer=GitHub",
            ),
            PassEntry(title = "NoTotp", password = "pw"),
        ),
    )
    val blob = TotpRingCodec.exportVault(vaultForKot, "kotp-cross-os-pass", iterations = 10_000, salt = salt, nonce = nonce)
    val sha256 = bytesToHex(MessageDigest.getInstance("SHA-256").digest(blob))
    check(sha256 == PYTHON_KOTP1_SHA256) { "KOTP1 SHA-256 mismatch: expected $PYTHON_KOTP1_SHA256 got $sha256" }
    check(blob.size == 520) { "KOTP1 len mismatch: ${blob.size}" }

    val imported = TotpRingCodec.importSpecs(blob, "kotp-cross-os-pass")
    check(imported.size == 2)
    check(imported[0].issuer == "GitHub" && imported[0].account == "reaper" && imported[0].secret == "JBSWY3DPEHPK3PXP")
    check(imported[1].issuer == "Proton" && imported[1].algorithm == "SHA256" && imported[1].digits == 8 && imported[1].period == 60)

    // 2. Default iterations == 210_000
    val defaultBlob = TotpRingCodec.exportVault(vaultForKot, "default-pass")
    val defaultIters = ByteBuffer.wrap(defaultBlob, 6, 4).order(ByteOrder.BIG_ENDIAN).int
    check(defaultIters == 210_000) { "expected 210000 got $defaultIters" }

    // 3. Fail-closed KOTP1 validation
    check(runCatching { TotpRingCodec.importSpecs(blob, "wrong-pass") }.isFailure)
    check(runCatching { TotpRingCodec.exportVault(vaultForKot, "", iterations = 10_000) }.isFailure)
    val badHdr = blob.copyOf().also { it[12] = (it[12].toInt() xor 0x01).toByte() }
    check(runCatching { TotpRingCodec.importSpecs(badHdr, "kotp-cross-os-pass") }.isFailure)
    val badCt = blob.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
    check(runCatching { TotpRingCodec.importSpecs(badCt, "kotp-cross-os-pass") }.isFailure)
    val badMagic = blob.copyOf().also { it[4] = '9'.code.toByte() }
    check(runCatching { TotpRingCodec.importSpecs(badMagic, "kotp-cross-os-pass") }.isFailure)
    check(runCatching { TotpRingCodec.importSpecs(blob.copyOf(20), "kotp-cross-os-pass") }.isFailure)
    check(runCatching { TotpRingCodec.exportVault(PassVault(entries = listOf(PassEntry(title = "Empty"))), "pw", 10_000) }.isFailure)

    // 4. VaultHealthAudit parity + zero plaintext password leakage
    val now = 1_750_000_000L
    val oldUtc = "2024-01-01T00:00:00Z"
    val freshUtc = "2025-06-15T00:00:00Z"
    val sharedPw = "Reused!Pass99"
    val weakPw = "abc123"
    val strongPw = "K9!vX2#pQ8\$mL4@zR7&tN1"
    val auditVault = PassVault(
        entries = listOf(
            PassEntry(
                id = "e1",
                title = "Bank",
                password = sharedPw,
                totpUri = "otpauth://totp/Bank:ops?secret=JBSWY3DPEHPK3PXP&issuer=Bank",
                updatedUtc = oldUtc,
            ),
            PassEntry(id = "e2", title = "Portal", password = sharedPw, totpUri = "", updatedUtc = freshUtc),
            PassEntry(id = "e3", title = "Legacy", password = weakPw, totpUri = "", updatedUtc = freshUtc),
            PassEntry(
                id = "e4",
                title = "Healthy",
                password = strongPw,
                totpUri = "otpauth://totp/Healthy:ops?secret=GEZDGNBVGY3TQOJQ&issuer=Healthy",
                updatedUtc = freshUtc,
            ),
        ),
    )
    val report = VaultHealthAudit.audit(auditVault, nowEpoch = now)
    check(report.totalEntries == 4)
    check(report.reusedCount == 2)
    check(report.reusedGroups.size == 1)
    check(report.reusedGroups[0].entries.map { it.id } == listOf("e1", "e2"))
    check(report.weakEntries.any { it.id == "e3" })
    check(report.staleEntries.map { it.id } == listOf("e1"))
    check(report.missingTotpEntries.map { it.id } == listOf("e3", "e2"))
    check(report.score in 0..99)
    val reportText = report.toString()
    for (secret in listOf(sharedPw, weakPw, strongPw, "JBSWY3DPEHPK3PXP")) {
        check(secret !in reportText) { "Secret leaked in VaultHealthReport!" }
    }

    val emptyReport = VaultHealthAudit.audit(PassVault(), nowEpoch = now)
    check(emptyReport.score == 100 && emptyReport.rating == "Strong")
    check(runCatching { VaultHealthAudit.audit(auditVault, hmacKey = ByteArray(4)) }.isFailure)

    println("ALL KaeruPass VaultHealthAudit & KOTP1 checks passed (SHA-256 parity=$sha256)")
}
