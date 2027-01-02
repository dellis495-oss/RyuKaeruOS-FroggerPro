// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.notes.core

import java.nio.file.Files

fun main() {
    // 1. Composite KDF matches contract: utf8(passphrase) + 0x00 + hmac_20bytes (and hmac-only)
    val hmac = ByteArray(20) { (it + 1).toByte() }
    val comp = NotesYubiKey.buildCompositeInput("secret", hmac, YubiKeyMeta.MODE_COMPOSITE)
    check(comp.size == 6 + 1 + 20 && comp[6] == 0.toByte()) { "composite format mismatch" }
    val only = NotesYubiKey.buildCompositeInput("ignored", hmac, YubiKeyMeta.MODE_ONLY)
    check(only.contentEquals(hmac)) { "hmac-only mismatch" }
    check(runCatching { NotesYubiKey.buildCompositeInput("pw", ByteArray(19), YubiKeyMeta.MODE_COMPOSITE) }.isFailure)

    // Cross-OS Python hashlib.pbkdf2_hmac vector with high-bit HMAC bytes (0x80..0x93)
    val hiHmac = ByteArray(20) { (0x80 + it).toByte() }
    val hiSalt = ByteArray(16) { it.toByte() }
    val derived = NotesYubiKey.deriveCompositeKey("secret", hiHmac, hiSalt, iterations = 2000, mode = YubiKeyMeta.MODE_COMPOSITE)
    val derivedHex = derived.joinToString("") { "%02x".format(it) }
    check(derivedHex == "779a49d5e5ba2755213a73442f4dd053eb3cfbaebd07b37363cc08c4c83fcc17") {
        "PBKDF2 cross-OS mismatch: $derivedHex"
    }

    // 2. KNV2 YubiKey composite round-trip + wrong passphrase/response/tamper rejection
    val challenge = NotesYubiKey.generateChallengeHex()
    check(challenge.length == 64)
    val ykMeta = YubiKeyMeta(serial = 12345678L, slot = 2, challengeHex = challenge, mode = YubiKeyMeta.MODE_COMPOSITE)
    val vault = NotesVault(
        name = "YK Notes",
        notes = listOf(NotesVaultCodec.newFromTemplate("incident", "Case Alpha")),
    )
    val knv2 = NotesYubiKey.encryptKnv2(vault, "master-pw", ykMeta, hmacResponse = hmac, iterations = 2000)
    check(NotesYubiKey.isKnv2(knv2))
    val hdr = NotesYubiKey.peekHeader(knv2)
    check(hdr.yubikey == ykMeta.normalized()) { "header mismatch: ${hdr.yubikey}" }
    val opened = NotesYubiKey.decryptAuto(knv2, "master-pw", hmacResponse = hmac)
    check(opened.notes.single().title == "Case Alpha")
    check(runCatching { NotesYubiKey.decryptAuto(knv2, "wrong-pw", hmacResponse = hmac) }.isFailure)
    check(runCatching { NotesYubiKey.decryptAuto(knv2, "master-pw", hmacResponse = ByteArray(20) { 9 }) }.isFailure)
    check(runCatching { NotesYubiKey.decryptAuto(knv2, "master-pw", hmacResponse = null) }.isFailure)
    val tampered = knv2.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
    check(runCatching { NotesYubiKey.decryptAuto(tampered, "master-pw", hmacResponse = hmac) }.isFailure)

    // 3. KNV1 backward compatibility through decryptAuto
    val legacyBlob = NotesVaultCodec.encrypt(vault, "legacy-pw", iterations = 2000)
    check(!NotesYubiKey.isKnv2(legacyBlob))
    check(NotesYubiKey.decryptAuto(legacyBlob, "legacy-pw").name == "YK Notes")

    // 4. Cross-slot deterministic sync merge by (updatedAt, deviceId) + tombstones
    val n1Local = NoteEntry("Local Old", "v1", id = "a", updatedUtc = "2026-01-01T00:00:00Z")
    val n1Remote = NoteEntry("Remote New", "v2", id = "a", updatedUtc = "2026-01-02T00:00:00Z")
    val n2Local = NoteEntry("Tie A", "a", id = "b", updatedUtc = "2026-01-03T00:00:00Z")
    val n2Remote = NoteEntry("Tie Z", "z", id = "b", updatedUtc = "2026-01-03T00:00:00Z")
    val localRecs = listOf(
        SyncNoteRecord("a", 1000L, false, "android", n1Local),
        SyncNoteRecord("b", 2000L, false, "android", n2Local),
        SyncNoteRecord("c", 1500L, false, "android", NoteEntry("Deleted remotely", "", id = "c")),
    )
    val remoteRecs = listOf(
        SyncNoteRecord("a", 2000L, false, "linux", n1Remote),
        SyncNoteRecord("b", 2000L, false, "linux", n2Remote), // "linux" > "android" tie-breaker
        SyncNoteRecord("c", 3000L, true, "linux", null),
    )
    val merge1 = NotesSync.mergeRecords(localRecs, remoteRecs)
    val merge2 = NotesSync.mergeRecords(remoteRecs, localRecs)
    check(merge1.mergedVault.notes.map { it.title } == listOf("Remote New", "Tie Z")) { "got ${merge1.mergedVault.notes}" }
    check(merge1.mergedRecords == merge2.mergedRecords) { "merge must be commutative/deterministic" }

    // 5. Encrypted pre-sync backup + symlink refusal
    val tmpDir = Files.createTempDirectory("kaerunotes-sync-test").toFile()
    try {
        val vaultFile = tmpDir.resolve("kaerunotes.knv").apply { writeBytes(knv2) }
        val bak = NotesSync.writeEncryptedPreSyncBackup(vaultFile, tmpDir, nowEpochSec = 1797000000L)
        check(bak.name == "kaerunotes.knv.pre-sync-1797000000.bak")
        check(bak.readBytes().contentEquals(knv2))

        val plain = tmpDir.resolve("plain.knv").apply { writeText("not encrypted") }
        check(runCatching { NotesSync.writeEncryptedPreSyncBackup(plain, tmpDir, 1L) }.isFailure)

        val link = tmpDir.resolve("link.knv")
        Files.createSymbolicLink(link.toPath(), vaultFile.toPath())
        check(runCatching { NotesSync.writeEncryptedPreSyncBackup(link, tmpDir, 2L) }.isFailure)
    } finally {
        tmpDir.deleteRecursively()
    }
    println("ALL KaeruNotes YubiKey + Sync checks passed")
}
