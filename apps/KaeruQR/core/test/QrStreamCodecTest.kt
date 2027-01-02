// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

private fun assertEq(actual: Any?, expected: Any?, msg: String) {
    if (actual != expected) throw AssertionError("$msg: expected=<$expected> actual=<$actual>")
}

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private fun hexToBytes(hex: String): ByteArray =
    ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

fun main() {
    // Shared exact cross-OS test vector with FB/nethunter-ryu/apps/tests/test_qr_stream.py
    val vecPtPrefix = "Ryū KQR1 cross-OS test vector!\u0000".toByteArray(Charsets.UTF_8)
    val vecPtHigh = ByteArray(72) { i -> (128 + i).toByte() }
    val vecPt = vecPtPrefix + vecPtHigh
    val vecPayloadSha = "e81e0e17036bbadff7a245e936b073f8264d5a3fb32a5cc82ff5338022a773ee"

    val vecPlainEnvSha = "8bf6f203c112fe8471a3e12287fbbc7448fdf5e83b6ef587a51492fee42da97a"
    val vecPlainFrames = listOf(
        "KQR1|0123456789abcdef|1/4|049a7b8a|8bf6f203c112fe84|S1FFMAALcnl1X3ZlYy5iaW4AAABo6B4OFwNrut_3okXpNrBz-CZNWj-zKlzIL_Uz",
        "KQR1|0123456789abcdef|2/4|6c864acb|8bf6f203c112fe84|gCKnc-5SecWrIEtRUjEgY3Jvc3MtT1MgdGVzdCB2ZWN0b3IhAICBgoOEhYaHiImK",
        "KQR1|0123456789abcdef|3/4|f9377143|8bf6f203c112fe84|i4yNjo-QkZKTlJWWl5iZmpucnZ6foKGio6SlpqeoqaqrrK2ur7CxsrO0tba3uLm6",
        "KQR1|0123456789abcdef|4/4|b90556a3|8bf6f203c112fe84|u7y9vr_AwcLDxMXGxw",
    )

    val vecEncEnvSha = "89dfc1750bd30635c3c0242fb6a92fd1e947eba73eb144288d31df474b0d4bc7"
    val vecEncSalt = hexToBytes("00112233445566778899aabbccddeeff")
    val vecEncNonce = hexToBytes("0102030405060708090a0b0c")
    val vecEncPass = "correct-horse-ryu-battery"
    val vecEncFrames = listOf(
        "KQR1|fedcba9876543210|1/4|ecffc433|89dfc1750bd30635|S1FFMQAAJxAAESIzRFVmd4iZqrvM3e7_AQIDBAUGBwgJCgsMAAAAsW-l5FqUhkijmt2sRiwYEBi2D2ESzXCJOA",
        "KQR1|fedcba9876543210|2/4|6f9eaf72|89dfc1750bd30635|AMsRrYjsaTbD_EWTGBlxnLwHeGU1594QSXndAgoOjZZ2HLhILWP1ybCUQ057U22uVT6pT2Eg3S2OM5faTtYrsg",
        "KQR1|fedcba9876543210|3/4|c54703ad|89dfc1750bd30635|aJy9zNfavvPKnWx0cssAVV0-pJrGw1fPZ35gGZPbElkUICb7PmHIzcossvALPTbeCahy9DF6-yZnxvySMC-e2Q",
        "KQR1|fedcba9876543210|4/4|b82b8a4d|89dfc1750bd30635|pow7AzEWu65rXD-mnw0JB2myOchiqJn9iw",
    )

    // 1. Plain cross-OS exact match (Kotlin -> Python and Python -> Kotlin)
    val encodedPlain = QrStreamCodec.encodeStream(
        data = vecPt,
        filename = "ryu_vec.bin",
        chunkBytes = 48,
        transferId = "0123456789abcdef",
    )
    assertEq(encodedPlain, vecPlainFrames, "Plain KQR1 frames mismatch Python vector")

    val asm = QrStreamCodec.StreamReassembler()
    assertEq(asm.addFrame(vecPlainFrames[2]).status, FrameAddStatus.ACCEPTED, "out-of-order add")
    assertEq(asm.addFrame(vecPlainFrames[2]).status, FrameAddStatus.DUPLICATE, "duplicate tolerance")
    assertEq(asm.addFrame(vecPlainFrames[0]).status, FrameAddStatus.ACCEPTED, "second add")
    assertEq(asm.missingIndices, listOf(2, 4), "missing indices")
    asm.addFrame(vecPlainFrames[3])
    assertTrue(asm.addFrame(vecPlainFrames[1]).complete, "should complete on last missing chunk")
    val decodedPlain = asm.assemble()
    assertEq(decodedPlain.filename, "ryu_vec.bin", "plain filename")
    assertTrue(decodedPlain.data.contentEquals(vecPt), "plain bytes")
    assertEq(decodedPlain.payloadSha256, vecPayloadSha, "plain payload sha")
    assertEq(decodedPlain.envelopeSha256, vecPlainEnvSha, "plain env sha")
    assertTrue(!decodedPlain.encrypted, "should not be encrypted")

    // 2. Encrypted cross-OS exact match (AES-256-GCM + PBKDF2-HMAC-SHA256)
    val encodedEnc = QrStreamCodec.encodeStream(
        data = vecPt,
        filename = "secret_note.bin",
        chunkBytes = 64,
        transferId = "fedcba9876543210",
        passphrase = vecEncPass,
        salt = vecEncSalt,
        nonce = vecEncNonce,
        iterations = 10_000,
    )
    assertEq(encodedEnc, vecEncFrames, "Encrypted KQR1 frames mismatch Python vector")

    val decodedEnc = QrStreamCodec.decodeStream(vecEncFrames.reversed(), passphrase = vecEncPass)
    assertEq(decodedEnc.filename, "secret_note.bin", "enc filename")
    assertTrue(decodedEnc.data.contentEquals(vecPt), "enc bytes")
    assertEq(decodedEnc.payloadSha256, vecPayloadSha, "enc payload sha")
    assertEq(decodedEnc.envelopeSha256, vecEncEnvSha, "enc env sha")
    assertTrue(decodedEnc.encrypted, "should be encrypted")

    assertTrue(runCatching { QrStreamCodec.decodeStream(vecEncFrames) }.isFailure, "missing passphrase must fail")
    assertTrue(
        runCatching { QrStreamCodec.decodeStream(vecEncFrames, passphrase = "wrong") }.isFailure,
        "wrong passphrase must fail",
    )

    // 3. CRC tamper, forged chunk SHA mismatch, duplicate conflict, transferId conflict
    val badCrc = vecPlainFrames[0].dropLast(1) + if (vecPlainFrames[0].last() == 'A') 'B' else 'A'
    assertTrue(runCatching { QrStreamCodec.parseFrame(badCrc) }.isFailure, "bad CRC must fail")

    val parsed0 = QrStreamCodec.parseFrame(vecPlainFrames[0])
    val mut = parsed0.data.copyOf()
    mut[mut.lastIndex] = (mut[mut.lastIndex].toInt() xor 1).toByte()
    val forged = "KQR1|${parsed0.transferId}|${parsed0.index}/${parsed0.total}|" +
        "${QrStreamCodec.crc32Hex(mut)}|${parsed0.sha256Prefix}|${QrStreamCodec.b64UrlEncode(mut)}"
    assertTrue(
        runCatching { QrStreamCodec.decodeStream(listOf(forged, vecPlainFrames[1], vecPlainFrames[2], vecPlainFrames[3])) }.isFailure,
        "forged payload must fail SHA-256 prefix check",
    )

    val conflictAsm = QrStreamCodec.StreamReassembler()
    conflictAsm.addFrame(vecPlainFrames[0])
    assertTrue(runCatching { conflictAsm.addFrame(forged) }.isFailure, "conflicting duplicate must fail")
    assertTrue(runCatching { conflictAsm.addFrame(vecEncFrames[0]) }.isFailure, "conflicting transferId must fail")

    // 4. Bounds & filename safety
    for (bad in listOf("../evil", "a/b", "a\\b", ".hidden", "..", "", "bad\u0000.txt", "a\u202eb.txt")) {
        assertTrue(runCatching { QrStreamCodec.validateFilename(bad) }.isFailure, "bad filename must fail: $bad")
    }
    assertEq(QrStreamCodec.sanitizeFilename("../../secret.txt"), "secret.txt", "sanitize traversal")
    assertEq(QrStreamCodec.sanitizeFilename(".bashrc"), "bashrc", "sanitize dotfile")
    assertTrue(
        runCatching { QrStreamCodec.encodeStream(ByteArray(QrStreamCodec.MAX_PAYLOAD_BYTES + 1)) }.isFailure,
        "oversized payload must fail",
    )
    assertTrue(
        runCatching { QrStreamCodec.encodeStream(ByteArray(70_000), chunkBytes = 32) }.isFailure,
        "excessive chunk count must fail",
    )
    assertTrue(
        runCatching { QrStreamCodec.parseFrame("KQR1|0123456789abcdef|01/4|049a7b8a|8bf6f203c112fe84|S1FF") }.isFailure,
        "leading zero index must fail",
    )
    assertTrue(
        runCatching { QrStreamCodec.parseFrame(vecPlainFrames[3] + "==") }.isFailure,
        "base64url padding must fail",
    )

    // 5. History / sensitive check
    assertTrue(QrStreamCodec.isQrStreamFrame(vecPlainFrames[0]), "stream frame detected")
    assertTrue(!QrStreamCodec.isQrStreamFrame("plain text payload"), "plain text not stream frame")

    // 6. KQA1 multi-file archive cross-OS vector + validation
    val kqaFiles = listOf(
        "alpha.txt" to "Ryū KQA1 entry 1\n".toByteArray(Charsets.UTF_8),
        "beta.bin" to byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFE.toByte(), 0xFF.toByte()),
    )
    val kqaBlob = QrStreamCodec.packArchive(kqaFiles)
    assertTrue(QrStreamCodec.isArchivePayload(kqaBlob), "KQA1 magic check")
    assertEq(
        QrStreamCodec.sha256Hex(kqaBlob),
        "a115e959f5f7a3f7b8b9c28219312e6c318ef8644cd5b13192cdb791e6bb53eb",
        "KQA1 archive sha256 mismatch Python vector",
    )
    val kqaExpectedFrames = listOf(
        "KQR1|1122334455667788|1/2|1981ef0d|2ce2dd0964a2f133|S1FFMAAJcGFjay5rcWExAAAAe6EV6Vn196P3uLnCghkxLmwxjvhkTNWxMZLNt5Hmu1PrS1FBMQACAAlhbHBoYS50eHQAAAAS_MGJu6GjSUxGOC-wFVBXmbeA1p-W_uf2",
        "KQR1|1122334455667788|2/2|d9b9c650|2ce2dd0964a2f133|fKi1kay8-CZSecWrIEtRQTEgZW50cnkgMQoACGJldGEuYmluAAAABqHYdI0NvgyfT2dpNG57FPjFfL1jbvQN1AohuW1-eKo5AAF_gP7_",
    )
    val kqaFrames = QrStreamCodec.encodeArchiveStream(
        files = kqaFiles,
        archiveName = "pack.kqa1",
        chunkBytes = 96,
        transferId = "1122334455667788",
    )
    assertEq(kqaFrames, kqaExpectedFrames, "KQA1 KQR1 frames mismatch Python vector")
    val unpacked = QrStreamCodec.decodeArchiveStream(kqaFrames.reversed())
    assertEq(unpacked.size, 2, "KQA1 entry count")
    assertEq(unpacked[0].name, "alpha.txt", "KQA1 entry 0 name")
    assertTrue(unpacked[0].data.contentEquals(kqaFiles[0].second), "KQA1 entry 0 bytes")
    assertEq(unpacked[0].sha256, "fcc189bba1a3494c46382fb015505799b780d69f96fee7f67ca8b591acbcf826", "KQA1 entry 0 sha")
    assertEq(unpacked[1].name, "beta.bin", "KQA1 entry 1 name")
    assertTrue(unpacked[1].data.contentEquals(kqaFiles[1].second), "KQA1 entry 1 bytes")
    assertEq(unpacked[1].sha256, "a1d8748d0dbe0c9f4f6769346e7b14f8c57cbd636ef40dd40a21b96d7e78aa39", "KQA1 entry 1 sha")

    assertTrue(runCatching { QrStreamCodec.packArchive(emptyList()) }.isFailure, "empty archive rejected")
    assertTrue(runCatching { QrStreamCodec.packArchive(listOf("a.txt" to byteArrayOf(1), "A.txt" to byteArrayOf(2))) }.isFailure, "duplicate rejected")
    assertTrue(runCatching { QrStreamCodec.packArchive(listOf("../evil" to byteArrayOf(1))) }.isFailure, "traversal rejected")
    assertTrue(runCatching { QrStreamCodec.packArchive((0..64).map { "f$it.txt" to byteArrayOf(1) }) }.isFailure, ">64 files rejected")
    assertTrue(runCatching { QrStreamCodec.packArchive(listOf("big.bin" to ByteArray(QrStreamCodec.MAX_PAYLOAD_BYTES))) }.isFailure, "oversized archive rejected")
    val badKqa = kqaBlob.copyOf()
    badKqa[badKqa.lastIndex] = (badKqa[badKqa.lastIndex].toInt() xor 1).toByte()
    assertTrue(runCatching { QrStreamCodec.unpackArchive(badKqa) }.isFailure, "tampered KQA1 rejected")
    assertTrue(runCatching { QrStreamCodec.unpackArchive(kqaBlob.copyOf(kqaBlob.size - 1)) }.isFailure, "truncated KQA1 rejected")
    assertTrue(runCatching { QrStreamCodec.unpackArchive(kqaBlob + byteArrayOf(0)) }.isFailure, "trailing KQA1 byte rejected")

    // 7. Resumable KQR1 receiver session JSON save/load + tamper rejection
    val partial = QrStreamCodec.StreamReassembler()
    partial.addFrame(vecPlainFrames[2])
    partial.addFrame(vecPlainFrames[0])
    val sessJson = QrStreamCodec.saveSessionJson(partial)
    val resumed = QrStreamCodec.loadSessionJson(sessJson)
    assertEq(resumed.transferId, "0123456789abcdef", "resumed tid")
    assertEq(resumed.total, 4, "resumed total")
    assertEq(resumed.missingIndices, listOf(2, 4), "resumed missing")
    resumed.addFrame(vecPlainFrames[1])
    assertTrue(resumed.addFrame(vecPlainFrames[3]).complete, "resumed completes")
    assertTrue(resumed.assemble().data.contentEquals(vecPt), "resumed payload verified")

    assertTrue(runCatching { QrStreamCodec.saveSessionJson(QrStreamCodec.StreamReassembler()) }.isFailure, "empty session rejected")
    assertTrue(runCatching { QrStreamCodec.loadSessionJson(sessJson.replace("049a7b8a", "deadbeef")) }.isFailure, "tampered CRC rejected")
    assertTrue(
        runCatching {
            QrStreamCodec.loadSessionJson(sessJson.replace("\"transfer_id\":\"0123456789abcdef\"", "\"transfer_id\":\"aaaaaaaaaaaaaaaa\""))
        }.isFailure,
        "mismatched header tid rejected",
    )

    println("QrStreamCodecTest: all checks passed")
}
