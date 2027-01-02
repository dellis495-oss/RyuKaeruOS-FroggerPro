// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

private fun hexToBytes(hex: String): ByteArray =
    ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

fun main() {
    val vecPt = "Ryū KQR1 cross-OS test vector!\u0000".toByteArray(Charsets.UTF_8) + ByteArray(72) { i -> (128 + i).toByte() }
    val vecPlainFrames = listOf(
        "KQR1|0123456789abcdef|1/4|049a7b8a|8bf6f203c112fe84|S1FFMAALcnl1X3ZlYy5iaW4AAABo6B4OFwNrut_3okXpNrBz-CZNWj-zKlzIL_Uz",
        "KQR1|0123456789abcdef|2/4|6c864acb|8bf6f203c112fe84|gCKnc-5SecWrIEtRUjEgY3Jvc3MtT1MgdGVzdCB2ZWN0b3IhAICBgoOEhYaHiImK",
        "KQR1|0123456789abcdef|3/4|f9377143|8bf6f203c112fe84|i4yNjo-QkZKTlJWWl5iZmpucnZ6foKGio6SlpqeoqaqrrK2ur7CxsrO0tba3uLm6",
        "KQR1|0123456789abcdef|4/4|b90556a3|8bf6f203c112fe84|u7y9vr_AwcLDxMXGxw",
    )
    val vecEncFrames = listOf(
        "KQR1|fedcba9876543210|1/4|ecffc433|89dfc1750bd30635|S1FFMQAAJxAAESIzRFVmd4iZqrvM3e7_AQIDBAUGBwgJCgsMAAAAsW-l5FqUhkijmt2sRiwYEBi2D2ESzXCJOA",
        "KQR1|fedcba9876543210|2/4|6f9eaf72|89dfc1750bd30635|AMsRrYjsaTbD_EWTGBlxnLwHeGU1594QSXndAgoOjZZ2HLhILWP1ybCUQ057U22uVT6pT2Eg3S2OM5faTtYrsg",
        "KQR1|fedcba9876543210|3/4|c54703ad|89dfc1750bd30635|aJy9zNfavvPKnWx0cssAVV0-pJrGw1fPZ35gGZPbElkUICb7PmHIzcossvALPTbeCahy9DF6-yZnxvySMC-e2Q",
        "KQR1|fedcba9876543210|4/4|b82b8a4d|89dfc1750bd30635|pow7AzEWu65rXD-mnw0JB2myOchiqJn9iw",
    )

    // 1. Plain exact vector parity + resumable session JSON round-trip
    check(KaeruQrStream.encodeStream(vecPt, "ryu_vec.bin", 48, "0123456789abcdef") == vecPlainFrames)
    val asm = KaeruQrStream.StreamReassembler()
    asm.addFrame(vecPlainFrames[2])
    asm.addFrame(vecPlainFrames[0])
    val saved = KaeruQrStream.saveSessionJson(asm)
    val restored = KaeruQrStream.loadSessionJson(saved)
    check(restored.missingIndices == listOf(2, 4))
    restored.addFrame(vecPlainFrames[3])
    restored.addFrame(vecPlainFrames[1])
    check(restored.assemble().data.contentEquals(vecPt))

    // 2. Encrypted exact vector parity
    val enc = KaeruQrStream.encodeStream(
        data = vecPt,
        filename = "secret_note.bin",
        chunkBytes = 64,
        transferId = "fedcba9876543210",
        passphrase = "correct-horse-ryu-battery",
        salt = hexToBytes("00112233445566778899aabbccddeeff"),
        nonce = hexToBytes("0102030405060708090a0b0c"),
        iterations = 10_000,
    )
    check(enc == vecEncFrames)
    check(KaeruQrStream.decodeStream(enc.reversed(), "correct-horse-ryu-battery").data.contentEquals(vecPt))
    check(runCatching { KaeruQrStream.decodeStream(enc, "wrong") }.isFailure)

    // 3. KQA1 multi-file archive round-trip + tamper rejection
    val files = listOf(
        "alpha.txt" to "Ryū KQA1 entry 1\n".toByteArray(Charsets.UTF_8),
        "beta.bin" to byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFE.toByte(), 0xFF.toByte()),
    )
    val frames = KaeruQrStream.encodeArchiveStream(files, chunkBytes = 96, transferId = "1122334455667788")
    val unpacked = KaeruQrStream.decodeArchiveStream(frames.reversed())
    check(unpacked.size == 2 && unpacked[0].name == "alpha.txt" && unpacked[1].data.contentEquals(files[1].second))
    check(runCatching { KaeruQrStream.validateFilename("../evil") }.isFailure)

    println("ALL KaeruQrStream checks passed")
}
