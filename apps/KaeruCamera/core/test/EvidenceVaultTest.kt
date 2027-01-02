// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

fun main() {
    val key = EvidenceVault.generateKey()
    val otherKey = EvidenceVault.generateKey()
    val sample = "JPEG-BYTES-DIRECT-TO-VAULT-TEST-0123456789".toByteArray(Charsets.UTF_8)

    // Seal & open round-trip
    val sealed = EvidenceVault.seal(
        plaintext = sample,
        key = key,
        mimeType = "image/jpeg",
        exifStripped = true,
        capturedUtc = "2026-12-29T22:00:00Z",
        id = "ev-test001",
    )
    val opened = EvidenceVault.open(sealed.envelope, key)
    check(opened.contentEquals(sample)) { "decrypted bytes must match plaintext" }

    // Envelope header magic check
    check(sealed.envelope.copyOfRange(0, 4).contentEquals(EvidenceVault.MAGIC)) { "KEV1 magic missing" }
    check(!sealed.envelope.contentEquals(sample)) { "envelope must not be plaintext" }

    // Receipt hashes and signature verification
    val r = sealed.receipt
    check(r.id == "ev-test001")
    check(r.plaintextBytes == sample.size)
    check(r.ciphertextBytes == sealed.envelope.size)
    check(r.plaintextSha256 == EvidenceVault.sha256Hex(sample))
    check(r.ciphertextSha256 == EvidenceVault.sha256Hex(sealed.envelope))
    check(r.exifStripped)
    check(EvidenceVault.verifyReceipt(key, r)) { "valid receipt must verify" }
    check(!EvidenceVault.verifyReceipt(otherKey, r)) { "wrong key must fail receipt verify" }
    check(!EvidenceVault.verifyReceipt(key, r.copy(exifStripped = false))) { "tampered receipt must fail verify" }

    // JSON serialization contains canonical fields
    val json = r.toJson()
    check(json.contains("\"version\": 1"))
    check(json.contains("\"id\": \"ev-test001\""))
    check(json.contains("\"plaintext_sha256\": \"${r.plaintextSha256}\""))
    check(json.contains("\"signature_hmac_sha256\": \"${r.signatureHmacSha256}\""))
    val ctrlJson = r.copy(id = "ev\u0000\u0008\u000c").toJson()
    check(ctrlJson.contains("\\u0000") && ctrlJson.contains("\\b") && ctrlJson.contains("\\f")) { "control chars must be escaped: $ctrlJson" }

    // Wrong key must fail decryption (AEAD tag mismatch)
    var wrongKeyFailed = false
    try {
        EvidenceVault.open(sealed.envelope, otherKey)
    } catch (_: Exception) {
        wrongKeyFailed = true
    }
    check(wrongKeyFailed) { "opening with wrong key must throw" }

    // Tampered ciphertext must fail decryption
    val tampered = sealed.envelope.copyOf()
    tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
    var tamperFailed = false
    try {
        EvidenceVault.open(tampered, key)
    } catch (_: Exception) {
        tamperFailed = true
    }
    check(tamperFailed) { "tampered envelope must throw" }

    // PBKDF2 deterministic key derivation (fast iterations for host test)
    val salt = ByteArray(16) { it.toByte() }
    val k1 = EvidenceVault.deriveKey("ronin-pass".toCharArray(), salt, iterations = 1_000)
    val k2 = EvidenceVault.deriveKey("ronin-pass".toCharArray(), salt, iterations = 1_000)
    check(k1.encoded.contentEquals(k2.encoded)) { "PBKDF2 must be deterministic" }
}
