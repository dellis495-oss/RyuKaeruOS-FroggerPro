// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Shared Python <-> Kotlin host test vectors for KaeruFiles BinaryTriage.
package org.froggerpro.files

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

fun main() {
    fun check(cond: Boolean, msg: String) {
        if (!cond) throw AssertionError(msg)
    }

    // 1. Magic-byte & mismatch
    val pe = byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()) + ByteArray(16)
    val peMatch = BinaryTriage.detectMagic(pe, "notes.pdf")
    check(peMatch.id == "PE" && peMatch.extensionMismatch, "PE mismatch failed")
    check(BinaryTriage.detectMagic("#!/bin/sh\necho hi\n".toByteArray(), "run.sh").id == "SCRIPT", "SCRIPT failed")
    val macho = byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFA.toByte(), 0xCF.toByte()) + ByteArray(12)
    check(BinaryTriage.detectMagic(macho, "app.txt").id == "MACHO", "MACHO failed")

    // 2. Polyglot trailing payload (JPEG / PNG / PDF)
    val jpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x00, 0x00,
        0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x00, 0x00, 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte(),
    )
    val tailZip = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "hidden!".repeat(4).toByteArray()
    val pj = BinaryTriage.detectTrailingPayload(jpeg + tailZip)
    check(pj.containerType == "JPEG" && pj.polyglotWarning && pj.trailingBytes == tailZip.size && pj.trailingMagic == "ZIP", "JPEG polyglot failed")
    check(!BinaryTriage.detectTrailingPayload(jpeg).polyglotWarning, "clean JPEG failed")
    check(BinaryTriage.detectTrailingPayload(jpeg.copyOf(jpeg.size - 2)).truncated, "truncated JPEG failed")

    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 'I'.code.toByte(), 'E'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 0xAE.toByte(), 0x42, 0x60, 0x82.toByte())
    val pp = BinaryTriage.detectTrailingPayload(png + "secret".toByteArray())
    check(pp.containerType == "PNG" && pp.trailingBytes == 6 && pp.polyglotWarning, "PNG polyglot failed")

    val pdf = "%PDF-1.7\n%%EOF\n".toByteArray()
    val pd = BinaryTriage.detectTrailingPayload(pdf + byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()) + "extra".toByteArray())
    check(pd.containerType == "PDF" && pd.trailingBytes == 9 && pd.trailingMagic == "ELF", "PDF polyglot failed")

    // 3. Entropy profile (4 KiB windows)
    val entData = ByteArray(4096) + ByteArray(4096) { (it % 256).toByte() }
    val ep = BinaryTriage.entropyProfile(entData)
    check(ep.windowCount == 2 && ep.minWindow == 0.0 && ep.peakWindow == 8.0, "entropy profile failed: $ep")

    // 4. ELF64 hardening (PIE+NX+RELRO+stripped vs non-PIE+exec-stack+no-RELRO+symtab)
    fun buildElf64(eType: Short, stackFlags: Int, withRelro: Boolean, withSymtab: Boolean): ByteArray {
        val phCount = if (withRelro) 2 else 1
        val shCount = if (withSymtab) 2 else 0
        val phOff = 64L
        val shOff = if (shCount > 0) phOff + phCount * 56L else 0L
        val bb = ByteBuffer.allocate(64 + phCount * 56 + shCount * 64).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x7F).put('E'.code.toByte()).put('L'.code.toByte()).put('F'.code.toByte())
        bb.put(2).put(1).put(1) // 64-bit LE v1
        bb.position(16)
        bb.putShort(eType).putShort(183).putInt(1).putLong(0).putLong(phOff).putLong(shOff)
            .putInt(0).putShort(64).putShort(56).putShort(phCount.toShort()).putShort(64).putShort(shCount.toShort()).putShort(0)
        bb.position(phOff.toInt())
        bb.putInt(0x6474E551).putInt(stackFlags).putLong(0).putLong(0).putLong(0).putLong(0).putLong(0).putLong(16)
        if (withRelro) {
            bb.putInt(0x6474E552).putInt(4).putLong(0).putLong(0).putLong(0).putLong(0).putLong(0).putLong(16)
        }
        if (withSymtab) {
            bb.position((shOff + 64 + 4).toInt())
            bb.putInt(2) // SHT_SYMTAB
        }
        return bb.array()
    }

    val hard = BinaryTriage.inspectElfHardening(buildElf64(3, 6, true, false))!!
    check(hard.valid && hard.isPie && hard.nxEnabled && hard.hasRelro && hard.stripped, "hard ELF failed: $hard")
    val weak = BinaryTriage.inspectElfHardening(buildElf64(2, 7, false, true))!!
    check(weak.valid && !weak.isPie && !weak.nxEnabled && !weak.hasRelro && !weak.stripped, "weak ELF failed: $weak")

    // 5. Symlink refusal in triageFile
    val tmpDir = Files.createTempDirectory("kaeru-triage-test")
    try {
        val realFile = tmpDir.resolve("real.bin")
        Files.write(realFile, "#!/bin/sh\necho ok\n".toByteArray())
        val linkFile = tmpDir.resolve("link.bin")
        Files.createSymbolicLink(linkFile, realFile)
        var refused = false
        try {
            BinaryTriage.triageFile(linkFile.toFile())
        } catch (_: IllegalArgumentException) {
            refused = true
        }
        check(refused, "symlink was not refused")
        val rep = BinaryTriage.triageFile(realFile.toFile())
        check(rep.magic.id == "SCRIPT", "triageFile failed")
    } finally {
        tmpDir.toFile().deleteRecursively()
    }

    // 6. Byte-for-byte canonical wipe receipt JSON matching Python test_files_core.py
    val sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    val receipt = BinaryTriage.buildWipeReceipt(
        "../evil/my secret?.txt", 1024L, sha, 2, true, "2026-12-30T21:00:00Z"
    )
    val expected = """{"format":"ryu-wipe-receipt-v1","original_bytes":1024,"passes":2,"pre_wipe_sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855","sanitized_name":"my_secret_.txt","timestamp_utc":"2026-12-30T21:00:00Z","verified":true}"""
    check(receipt.toCanonicalJson() == expected, "receipt mismatch: ${receipt.toCanonicalJson()}")

    println("BINARY_TRIAGE_TEST_OK")
}
