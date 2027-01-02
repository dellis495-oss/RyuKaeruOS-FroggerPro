// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.notes.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun main() {
    // 1. Exact byte-for-byte cross-OS parity with Python kaeru_duress.py (KNV2 plain + KNV2 YubiKey high-bit HMAC)
    val salt0 = ByteArray(16) { it.toByte() }
    val nonce0 = ByteArray(12) { (16 + it).toByte() }
    val salt1 = ByteArray(16) { (32 + it).toByte() }
    val nonce1 = ByteArray(12) { (48 + it).toByte() }
    val hiHmac = ByteArray(20) { (0x80 + it).toByte() }
    val ykMeta = YubiKeyMeta(serial = 99887766L, slot = 2, challengeHex = "cd".repeat(32), mode = YubiKeyMeta.MODE_COMPOSITE)

    val nReal = """{"name":"Ops","notes":[{"title":"Alpha"}],"updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)
    val nDecoy = """{"name":"List","notes":[{"title":"Milk"}],"updated_utc":"2026-12-30T00:00:00Z","version":1}""".toByteArray(StandardCharsets.UTF_8)

    val knBlob = NotesDuressEnvelope.sealDualSlot(
        NotesYubiKey.KNV2_MAGIC,
        nReal, "real-notes-pass",
        nDecoy, "decoy-notes-pass",
        iterations = 1000,
        swap = false,
        salt0 = salt0, nonce0 = nonce0,
        salt1 = salt1, nonce1 = nonce1,
    )
    val knDigest = sha256Hex(knBlob)
    check(knBlob.size == 131273) { "KNV2 dual-slot size mismatch: ${knBlob.size}" }
    check(knDigest == "0ccf73f0a630761098f09200a6c780880b3e3816db3bef9c486b148383dc69de") {
        "Python<->Kotlin KNV2 dual-slot SHA-256 mismatch: $knDigest"
    }

    val knYkBlob = NotesDuressEnvelope.sealDualSlot(
        NotesYubiKey.KNV2_MAGIC,
        nReal, "real-notes-yk",
        nDecoy, "decoy-notes-yk",
        iterations = 1000,
        yubikey = ykMeta,
        hmacResponse = hiHmac,
        swap = true,
        salt0 = salt0, nonce0 = nonce0,
        salt1 = salt1, nonce1 = nonce1,
    )
    val knYkDigest = sha256Hex(knYkBlob)
    check(knYkBlob.size == 131426) { "KNV2 YK dual-slot size mismatch: ${knYkBlob.size}" }
    check(knYkDigest == "2e7465b8dc12de266dfbcce216d188ed0933c4974366308a0f0a6acf0e17be76") {
        "Python<->Kotlin KNV2 YK dual-slot SHA-256 mismatch: $knYkDigest"
    }
    check(NotesYubiKey.peekYubiKeyMeta(knYkBlob)?.serial == 99887766L)
    check(NotesYubiKey.peekYubiKeyMeta(knBlob) == null)

    // 2. Zero plaintext duress/decoy markers
    val hdrLen = ByteBuffer.wrap(knBlob, 4, 4).order(ByteOrder.BIG_ENDIAN).int
    val hdrText = String(knBlob, 8, hdrLen, StandardCharsets.UTF_8).lowercase()
    for (forbidden in listOf("duress", "decoy", "panic", "fake", "hidden", "primary")) {
        check(forbidden !in hdrText) { "Forbidden plaintext marker '$forbidden' in header" }
    }

    // 3. Round-trip high-level NotesYubiKey API + chaff equality + uniform error + slot-swap rejection
    val realV = NotesVault(name = "Ops Notes", notes = listOf(NoteEntry(title = "Brief", body = "classified")))
    val decoyV = NotesVault(name = "Errands", notes = listOf(NoteEntry(title = "Groceries", body = "eggs")))
    check(runCatching { NotesYubiKey.encryptWithDuress(realV, "same-pass-1234", decoyV, "same-pass-1234", iterations = 1000) }.isFailure)

    val duplex = NotesYubiKey.encryptWithDuress(realV, "real-pass-1234", decoyV, "decoy-pass-5678", iterations = 1000, swap = false)
    val chaff = NotesYubiKey.encryptWithChaff(realV, "real-pass-1234", iterations = 1000, swap = false)
    check(duplex.size == chaff.size) { "Duress and chaff notes vaults must have identical sizes" }
    check(NotesYubiKey.hasDualSlots(duplex))

    val rOpen = NotesYubiKey.decryptOpen(duplex, "real-pass-1234")
    val dOpen = NotesYubiKey.decryptOpen(duplex, "decoy-pass-5678")
    check(!rOpen.isDuress && rOpen.hasDualSlots && rOpen.vault.notes.single().title == "Brief")
    check(dOpen.isDuress && dOpen.hasDualSlots && dOpen.vault.notes.single().title == "Groceries")
    check(NotesYubiKey.decryptAuto(duplex, "decoy-pass-5678").name == "Errands")

    val errDuplex = runCatching { NotesYubiKey.decryptOpen(duplex, "wrong") }.exceptionOrNull()?.message
    val errChaff = runCatching { NotesYubiKey.decryptOpen(chaff, "wrong") }.exceptionOrNull()?.message
    check(errDuplex == "Wrong passphrase or tampered vault" && errDuplex == errChaff)

    val dhLen = ByteBuffer.wrap(duplex, 4, 4).order(ByteOrder.BIG_ENDIAN).int
    val dhEnd = 8 + dhLen
    val dSlotLen = (duplex.size - dhEnd) / 2
    val swapped = duplex.copyOfRange(0, dhEnd) + duplex.copyOfRange(dhEnd + dSlotLen, duplex.size) + duplex.copyOfRange(dhEnd, dhEnd + dSlotLen)
    check(runCatching { NotesYubiKey.decryptOpen(swapped, "real-pass-1234") }.isFailure)

    // 4. In-place single-slot update leaves sibling untouched
    val origSlot1 = duplex.copyOfRange(dhEnd + dSlotLen, duplex.size)
    val updatedReal = realV.upsert(NoteEntry(title = "Update", body = "note2"))
    val updatedBlob = NotesYubiKey.updateDualSlot(duplex, rOpen, updatedReal, "real-pass-1234")
    check(updatedBlob.copyOfRange(0, dhEnd).contentEquals(duplex.copyOfRange(0, dhEnd)))
    check(updatedBlob.copyOfRange(dhEnd + dSlotLen, updatedBlob.size).contentEquals(origSlot1))
    check(NotesYubiKey.decryptOpen(updatedBlob, "real-pass-1234").vault.notes.size == 2)
    check(NotesYubiKey.decryptOpen(updatedBlob, "decoy-pass-5678").vault.notes.single().title == "Groceries")

    println("ALL KaeruNotes duress checks passed (byte-for-byte Python<->Kotlin KNV2 SHA-256 verified)")
}
