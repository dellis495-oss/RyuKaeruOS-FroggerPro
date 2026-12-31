// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.drop.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32

private fun assertEq(actual: Any?, expected: Any?, msg: String) {
    if (actual != expected) throw AssertionError("$msg: expected=$expected actual=$actual")
}

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private fun assertFails(msg: String, block: () -> Unit) {
    val failed = try {
        block()
        false
    } catch (_: CoverCarrierException) {
        true
    }
    if (!failed) throw AssertionError("Expected CoverCarrierException: $msg")
}

private fun hexToBytes(hex: String): ByteArray =
    ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

private fun makeChunk(type: String, data: ByteArray): ByteArray {
    val t = type.toByteArray(Charsets.US_ASCII)
    val crc = CRC32().apply { update(t); update(data) }.value.toInt()
    return ByteBuffer.allocate(12 + data.size).order(ByteOrder.BIG_ENDIAN)
        .putInt(data.size).put(t).put(data).putInt(crc).array()
}

fun main() {
    // Shared Python <-> Kotlin KCV1 test vector (pinned verbatim with test_drop_core.py)
    val coverB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQ21EAAAImAT/Khul4AAAAAElFTkSuQmCC"
    val carrierB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQ21EAAAImAT/Khul4AAAAkGthRXJLQ1YxAAAnEAARIjNEVWZ3iJmqu8zd7v8QIDBAUGBwgJCgsMCgvYqHkQLkG35zyopV4qVJOQLsJXbNtlDnQrC9aLKXkO3IKrzT16VNRt4drn4jouKXdV7qshjL2w87fLSxNLcfhY0uZRDb5C1dx4VZRpO94LfYtmSbyAEi+Ox+2GPS9YWosPzSZcma0o1jO3m8JGLhAAAAAElFTkSuQmCC"
    val expectedPayloadSha = "acc812d8b7d5effe18a18d547417aaefbeae825dba9ba739bb1bb9cd07211391"
    val expectedCarrierSha = "6509dde388acd097cb3b31cbed67abbd9bbf0a9d496a1cce992500f2c85e4cee"

    val cover = Base64.getDecoder().decode(coverB64)
    val expectedCarrier = Base64.getDecoder().decode(carrierB64)
    val payload = "Ryu KaeruDrop KCV1 PNG cover carrier vector!".toByteArray(Charsets.UTF_8)
    val salt = hexToBytes("00112233445566778899aabbccddeeff")
    val nonce = hexToBytes("102030405060708090a0b0c0")

    val packed = CoverCarrier.pack(
        coverPng = cover,
        payload = payload,
        passphrase = "kcv1-test-pass",
        filename = "secret.txt",
        salt = salt,
        nonce = nonce,
        iterations = 10_000,
    )
    assertTrue(packed.contentEquals(expectedCarrier), "KCV1 carrier PNG must match Python byte-for-byte")

    val unpacked = CoverCarrier.unpack(expectedCarrier, "kcv1-test-pass")
    assertEq(unpacked.filename, "secret.txt", "filename mismatch")
    assertTrue(unpacked.data.contentEquals(payload), "payload mismatch")
    assertEq(unpacked.payloadSha256, expectedPayloadSha, "payload sha256 mismatch")
    assertEq(unpacked.coverSha256, expectedCarrierSha, "cover sha256 mismatch")
    assertEq(unpacked.iterations, 10_000, "iterations mismatch")

    // CharArray API zeroization check
    val pwChars = "kcv1-test-pass".toCharArray()
    val packed2 = CoverCarrier.pack(cover, payload, pwChars, filename = "a.bin", iterations = 10_000)
    pwChars.fill('\u0000')
    val unpacked2 = CoverCarrier.unpack(packed2, "kcv1-test-pass")
    assertEq(unpacked2.filename, "a.bin", "chararray pack filename")
    unpacked2.zeroize()
    assertTrue(unpacked2.data.all { it == 0.toByte() }, "zeroize clears payload buffer")

    // Fail-closed rejections
    assertFails("wrong passphrase") { CoverCarrier.unpack(expectedCarrier, "wrong-pass") }
    assertFails("empty passphrase") { CoverCarrier.unpack(expectedCarrier, "") }
    assertFails("plain PNG without kaEr") { CoverCarrier.unpack(cover, "kcv1-test-pass") }
    assertFails("trailing garbage after IEND") { CoverCarrier.unpack(expectedCarrier + byteArrayOf(0), "kcv1-test-pass") }
    assertFails("double pack existing kaEr") { CoverCarrier.pack(expectedCarrier, payload, "p", iterations = 10_000) }
    assertFails("traversal filename") { CoverCarrier.pack(cover, payload, "p", filename = "../evil.txt", iterations = 10_000) }
    assertFails("invalid PNG signature") { CoverCarrier.unpack(byteArrayOf(1, 2, 3, 4), "p") }
    assertFails("oversized payload") { CoverCarrier.pack(cover, ByteArray(CoverCarrier.MAX_PAYLOAD_BYTES + 1), "p", iterations = 10_000) }

    // Tampered CRC-32 rejected
    val badCrc = expectedCarrier.copyOf()
    badCrc[badCrc.size - 16] = (badCrc[badCrc.size - 16].toInt() xor 0x01).toByte()
    assertFails("corrupted chunk CRC") { CoverCarrier.unpack(badCrc, "kcv1-test-pass") }

    // Duplicate kaEr chunk rejected
    val iendOffset = expectedCarrier.size - 12
    val extraKaer = makeChunk("kaEr", ByteArray(40))
    val dupPng = expectedCarrier.copyOfRange(0, iendOffset) + extraKaer + expectedCarrier.copyOfRange(iendOffset, expectedCarrier.size)
    assertFails("duplicate kaEr chunk") { CoverCarrier.unpack(dupPng, "kcv1-test-pass") }

    println("CoverCarrierTest: all checks passed")
}
