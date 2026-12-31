// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.notes.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

private const val PYTHON_KNV1_B64 =
    "S05WMQEAAAPoAAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaG7QEi/mDZGm/WNlPqWJ1/ykjPDDLEsle15MOxiboH1QIAMkmkmcRLTLIhyA+5pk96aPSXohBb8D9FzbbdJxH+BIJZkyiW7w4A49F5niC5VHgLjxxnyxAFuqa/bIJyIrVNXAtLo2PRIjTfh/zdVTqXfW3FPkmfyj4SenXgWOpaclU/1wONqqSEocBAk63dMGPygDZsKpMlGInjkEc2Jcz6fdrsQ49UjrCYx2JDPI3FWG2oIPrBzX40p4p/yuj/nbLWTKlBQVhSm2PdoFXcc4/Lv0OWN/9fSitv+tySunkMn2e3e/tyO/7/L6W9qusA+YNY16TQXqBliijjztQtCTYOUaMSKlWD3zx5GUmsyQCSzIY56n0fY9OvkmEnJ58IeOOh/2E3Or8JBugiKwaI7HvP3z19Efm3xGnVm6nRFzRYUok/YrjsxvIrH1oa4/EP/EAtfB0HBMw60Za0XCQfTe3+OdqN/Qh2U8tdI4rSXXX0EW2/5HGjupqbFL7/9B7bCWmI+Sgvu4xcMbHrNmetKwDHPvDq+NnORTkK+ZCDCEXYO9QobGLqYx6MUYOid1Ya0qe8cV1Vod5If5NvScz4Iy86QzxlZADASHl3RPqqFWBpOV6aum4PWjr3IF9lkNb/rvi"

fun main() {
    // 1. Cross-OS: decrypt blob created by Python kaeru_notes_core.py
    val pyBlob = Base64.getDecoder().decode(PYTHON_KNV1_B64)
    val fromPy = NotesVaultCodec.decrypt(pyBlob, "cross-os-notes-pass")
    check(fromPy.name == "CrossOS Notes") { "name mismatch: ${fromPy.name}" }
    check(fromPy.notes.size == 1)
    val n = fromPy.notes[0]
    check(n.title == "Site Survey")
    check(n.template == "wifi")
    check(n.pinned)
    check(n.burnAtEpoch == 1_900_000_000L)
    check(n.tags == listOf("wifi", "recon"))
    check(n.attachments.size == 1 && n.attachments[0].name == "cap.txt")

    // 2. Tamper & wrong passphrase rejection
    check(runCatching { NotesVaultCodec.decrypt(pyBlob, "wrong") }.isFailure)
    val tampered = pyBlob.copyOf().also { it[4] = 2 }
    check(runCatching { NotesVaultCodec.decrypt(tampered, "cross-os-notes-pass") }.isFailure)

    // 3. Default 200k iterations round-trip
    val v200 = NotesVault(notes = listOf(NotesVaultCodec.newFromTemplate("pentest", "Alpha")))
    val blob200 = NotesVaultCodec.encrypt(v200, "pass-200k")
    val iters = ByteBuffer.wrap(blob200, 5, 4).order(ByteOrder.BIG_ENDIAN).int
    check(iters == 600_000) { "expected 600000, got $iters" }
    check(NotesVaultCodec.decrypt(blob200, "pass-200k").notes.single().title == "Alpha")

    // 4. Templates, tag filter, search
    check(NotesVaultCodec.TEMPLATES.map { it.key }.toSet() == setOf("pentest", "wifi", "incident", "quick"))
    val v = NotesVault(
        notes = listOf(
            NotesVaultCodec.newFromTemplate("wifi", "Lobby Survey"),
            NotesVaultCodec.newFromTemplate("incident", "Alert 42"),
        ),
    )
    check(v.search(query = "lobby").size == 1)
    check(v.search(tag = "dfir").size == 1)
    check("recon" in v.tags())

    // 5. Burn notes prune + shred file
    val keep = NotesVaultCodec.newFromTemplate("quick", "Keep", burnSeconds = 0L)
    val burn = NotesVaultCodec.newFromTemplate("quick", "Burn", burnSeconds = 10L, nowEpoch = 1000L)
    val bv = NotesVault(notes = listOf(keep, burn))
    check(!burn.isExpired(1005L) && burn.isExpired(1010L))
    val (pruned, burnedIds) = bv.pruneExpired(1010L)
    check(burnedIds == listOf(burn.id) && pruned.notes.map { it.id } == listOf(keep.id))

    val secretExpired = NotesVaultCodec.newFromTemplate("incident", "TOP-SECRET-PURGED-TITLE", burnSeconds = 5L, nowEpoch = 2000L)
        .copy(body = "classified payload")
    val sweepVault = NotesVault(notes = listOf(keep, secretExpired))
    val sweepRes = sweepVault.sweepExpiredBurnNotes(nowEpoch = 2005L)
    check(sweepRes.sweptCount == 1)
    check(sweepRes.burnedIds == listOf(secretExpired.id))
    check(sweepRes.remainingCount == 1)
    check(sweepRes.checkedEpoch == 2005L)
    check(sweepRes.vault.notes.map { it.id } == listOf(keep.id))
    val summaryMeta = "${sweepRes.sweptCount}:${sweepRes.burnedIds}:${sweepRes.remainingCount}:${sweepRes.checkedEpoch}"
    check("TOP-SECRET-PURGED-TITLE" !in summaryMeta && "classified payload" !in summaryMeta)

    val tmp = File.createTempFile("kaeru_burn_test", ".md")
    tmp.writeText("sensitive ephemeral note")
    check(NotesVaultCodec.shredFile(tmp))
    check(!tmp.exists())
    check(!NotesVaultCodec.shredFile(tmp))

    // 6. Transcript & attachment hooks
    val attTmp = File.createTempFile("kaeru_tx", ".txt")
    attTmp.writeText("Rogue AP on channel 6")
    val att = NotesVaultCodec.buildAttachmentFromFile(attTmp, kind = "transcript")
    check(att.bytes > 0L && "Rogue AP" in att.preview)
    attTmp.delete()
    val txNote = NotesVaultCodec.buildTranscriptNote("Voice Memo", "All clear", source = "KaeruVoice")
    check("KaeruVoice" in txNote.body && txNote.attachments.size == 1 && "transcript" in txNote.tags)

    val dated = NotesVault(notes = listOf("2026-01-01" to false, "2026-03-01" to false, "2025-01-01" to true, "2026-02-01" to false)
        .map { (day, pin) -> NoteEntry(title = day, pinned = pin, updatedUtc = "${day}T00:00:00Z") })
    check(dated.search().map { it.title } == listOf("2025-01-01", "2026-03-01", "2026-02-01", "2026-01-01")) { "pinned, then newest first" }
    println("ALL KaeruNotes core checks passed (including Python->Kotlin KNV1 vector)")
}
