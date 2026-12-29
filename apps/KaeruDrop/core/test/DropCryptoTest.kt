// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.drop.core

import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
    s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
}

private fun toHex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

fun main() {
    // Exact KDRP1 cross-OS test vector matching Python test_drop_core.py & RFC 7748 §6.1
    val sPriv = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
    val rPriv = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
    val sPubExp = hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
    val rPubExp = hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
    val ssExp = hex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")
    val keyExp = hex("a8d68e530564c2c54b947cb9fc8270d317b0038db70e16d328821d772c8b5032")
    val noncePfxExp = hex("d63f8ed5")
    val sasExp = "438587"
    val pt = "Ryū KaeruDrop KDRP1 cross-OS test vector!".toByteArray(Charsets.UTF_8)
    val ctExp = hex(
        "e825adfee1f77582843341ecd44e6898c6d1173b6ef32c30705576933db6f128" +
            "ea3ad4e2071024088024c9cef930f271460bf2df31a23862c166",
    )

    val sPub = X25519.publicFromPrivate(sPriv)
    val rPub = X25519.publicFromPrivate(rPriv)
    check(sPub.contentEquals(sPubExp), "sPub mismatch: ${toHex(sPub)}")
    check(rPub.contentEquals(rPubExp), "rPub mismatch: ${toHex(rPub)}")
    val ssA = X25519.sharedSecret(sPriv, rPub)
    val ssB = X25519.sharedSecret(rPriv, sPub)
    check(ssA.contentEquals(ssExp) && ssB.contentEquals(ssExp), "shared secret mismatch")

    val keys = DropCrypto.deriveSessionKeys(ssA, sPub, rPub)
    check(keys.encKey.contentEquals(keyExp), "encKey mismatch: ${toHex(keys.encKey)}")
    check(keys.noncePrefix.contentEquals(noncePfxExp), "noncePrefix mismatch: ${toHex(keys.noncePrefix)}")
    check(keys.sasCode == sasExp, "SAS mismatch: ${keys.sasCode}")

    val ct = DropCrypto.encryptChunk(keys, 0L, true, pt)
    check(ct.contentEquals(ctExp), "ciphertext mismatch:\n  got=${toHex(ct)}\n  exp=${toHex(ctExp)}")
    val dec = DropCrypto.decryptChunk(keys, 0L, true, ctExp)
    check(dec.contentEquals(pt), "decrypted plaintext mismatch")

    // Tamper check
    val bad = ctExp.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
    var failed = false
    try {
        DropCrypto.decryptChunk(keys, 0L, true, bad)
    } catch (_: DropException) {
        failed = true
    }
    check(failed, "tampered GCM tag must fail")

    // URI roundtrip
    val uri = DropCrypto.formatDropUri("192.168.42.7", 47821, rPub, "sess42", "notes.md", 512L)
    val parsed = DropCrypto.parseDropUri(uri)
    check(parsed.host == "192.168.42.7" && parsed.port == 47821 && parsed.pubRaw.contentEquals(rPub), "URI mismatch")
    check(parsed.name == "notes.md" && parsed.size == 512L, "URI meta mismatch")

    // Loopback multi-chunk transfer
    val tmpDir = Files.createTempDirectory("kaerudrop-test").toFile()
    try {
        val src = File(tmpDir, "payload.bin")
        val payload = ByteArray(150_000).also { SecureRandom().nextBytes(it) }
        src.writeBytes(payload)
        val recvDir = File(tmpDir, "recv")
        val ready = CountDownLatch(1)
        val portRef = AtomicReference(0)
        val pubRef = AtomicReference<ByteArray>()
        val resRef = AtomicReference<TransferResult>()
        val errRef = AtomicReference<Throwable>()

        val t = Thread {
            try {
                resRef.set(
                    DropSession.receiveOne(
                        destDir = recvDir,
                        port = 0,
                        timeoutMs = 10_000,
                        onListening = { p, pub ->
                            portRef.set(p)
                            pubRef.set(pub)
                            ready.countDown()
                        },
                    ),
                )
            } catch (e: Throwable) {
                errRef.set(e)
            }
        }
        t.start()
        check(ready.await(5, TimeUnit.SECONDS), "receiver did not listen")

        val sent = DropSession.sendFile(
            host = "127.0.0.1",
            port = portRef.get(),
            file = src,
            expectedReceiverPub = pubRef.get(),
            chunkSize = 40_000,
        )
        t.join(5000)
        check(errRef.get() == null, "receiver error: ${errRef.get()}")
        val rec = resRef.get()
        check(rec.sasCode == sent.sasCode, "SAS mismatch across loopback")
        check(rec.sha256 == sent.sha256, "SHA-256 mismatch across loopback")
        check(rec.file.readBytes().contentEquals(payload), "payload byte mismatch")

        // Empty file loopback
        val emptySrc = File(tmpDir, "empty.txt").apply { writeBytes(ByteArray(0)) }
        val r2Ready = CountDownLatch(1)
        val r2Res = AtomicReference<TransferResult>()
        val t2 = Thread {
            r2Res.set(
                DropSession.receiveOne(
                    destDir = File(tmpDir, "recv-empty"),
                    port = 0,
                    timeoutMs = 10_000,
                    onListening = { p, pub ->
                        portRef.set(p); pubRef.set(pub); r2Ready.countDown()
                    },
                ),
            )
        }
        t2.start()
        check(r2Ready.await(5, TimeUnit.SECONDS), "empty receiver did not listen")
        val s2 = DropSession.sendFile("127.0.0.1", portRef.get(), emptySrc, pubRef.get())
        t2.join(5000)
        check(r2Res.get().size == 0L && r2Res.get().sha256 == s2.sha256, "empty transfer mismatch")
    } finally {
        tmpDir.deleteRecursively()
    }

    println("DropCryptoTest: all KDRP1 vectors + loopback transfers passed")
}
