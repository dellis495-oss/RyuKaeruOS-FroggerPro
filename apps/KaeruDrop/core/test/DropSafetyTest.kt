// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.drop.core

import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private fun must(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private class Receiver(dir: File, accept: (DropSession.Offer) -> Boolean) {
    val port = AtomicReference(0)
    val pub = AtomicReference<ByteArray>()
    val result = AtomicReference<TransferResult>()
    val error = AtomicReference<Throwable>()
    private val ready = CountDownLatch(1)
    private val thread = Thread {
        try {
            result.set(
                DropSession.receiveOne(
                    destDir = dir, port = 0, timeoutMs = 10_000,
                    onListening = { p, k -> port.set(p); pub.set(k); ready.countDown() },
                    accept = accept,
                ),
            )
        } catch (e: Throwable) {
            error.set(e)
        }
    }

    init {
        thread.start()
        must(ready.await(5, TimeUnit.SECONDS), "receiver did not listen")
    }

    fun join() = thread.join(12_000)
}

fun main() {
    val tmp = Files.createTempDirectory("kaerudrop-safety").toFile()
    try {
        val src = File(tmp, "Ryū \"note\".txt").apply { writeText("hello") }

        // Names from the Linux app arrive as JSON \u escapes; they must not turn into a path.
        must(DropSession.jsonString("{\"name\": \"Ry\\u016b \\\"note\\\".txt\"}", "name") == "Ryū \"note\".txt", "unicode escape")
        must(DropSession.jsonString("{\"name\": \"a\\\\nb\"}", "name") == "a\\nb", "escaped backslash before n")

        // File names: no control characters, no hidden files, short enough for the file system.
        must(DropCrypto.sanitizeFilename("../../etc/passwd") == "passwd", "path stripped")
        must(DropCrypto.sanitizeFilename("a\nb\u0000.txt") == "ab.txt", "control characters")
        must(DropCrypto.sanitizeFilename(".bashrc") == "bashrc", "hidden file")
        val long = DropCrypto.sanitizeFilename("ū".repeat(300) + ".txt")
        must(long.toByteArray().size <= 200 && long.endsWith(".txt"), "long name ${long.length}")

        // Only this network: a link in a web page must not send a file to the internet.
        for (ip in listOf("192.168.1.4", "10.0.0.9", "172.20.1.1", "169.254.3.4", "100.80.1.2", "127.0.0.1", "fe80::1", "fd00::1")) {
            must(DropCrypto.isLocalPeer(InetAddress.getByName(ip)), "$ip is local")
        }
        for (ip in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "2001:4860:4860::8888")) {
            must(!DropCrypto.isLocalPeer(InetAddress.getByName(ip)), "$ip is not local")
        }
        val far = runCatching { DropSession.sendFile("8.8.8.8", 47821, src, timeoutMs = 500) }.exceptionOrNull()
        must(far is DropException && "local network" in far.message.orEmpty(), "internet peer refused: $far")

        // Pairing address: Wi-Fi or USB before VPN, never the mobile network.
        must(DropCrypto.pickLanAddress(listOf("rmnet_data1" to "10.44.1.2", "tun0" to "10.8.0.2", "wlan0" to "192.168.1.5")) == "192.168.1.5", "wifi first")
        must(DropCrypto.pickLanAddress(listOf("rmnet_data1" to "10.44.1.2")) == null, "mobile data is not offered")

        // The receiver sees who sends what and can refuse; nothing is written then.
        val refusedDir = File(tmp, "refused")
        val seen = AtomicReference<DropSession.Offer>()
        val r1 = Receiver(refusedDir) { seen.set(it); false }
        val refused = runCatching { DropSession.sendFile("127.0.0.1", r1.port.get(), src, r1.pub.get()) }.exceptionOrNull()
        r1.join()
        must(refused is DropException, "sender must learn of the refusal")
        must(seen.get().name == src.name && seen.get().size == 5L && seen.get().sasCode.length == 6, "offer: ${seen.get()}")
        must(refusedDir.listFiles().orEmpty().isEmpty(), "refused file must not be stored")

        // Without a pairing link the sender compares the code first; no file data before that.
        val r2 = Receiver(File(tmp, "nosas")) { true }
        val noSas = runCatching { DropSession.sendFile("127.0.0.1", r2.port.get(), src, confirmSas = { false }) }.exceptionOrNull()
        must(noSas is DropException, "unconfirmed code must stop the transfer")

        // The key must be fixed before the receiver answers, or the code could be forged by trial.
        Socket("127.0.0.1", r2.port.get()).use { s ->
            s.soTimeout = 3000
            val o = java.io.DataOutputStream(s.getOutputStream()); val i = java.io.DataInputStream(s.getInputStream())
            fun frame(type: Int, body: ByteArray) { o.writeByte(type); o.writeInt(body.size); o.write(body); o.flush() }
            fun answer(): Pair<Int, ByteArray> { val t = i.readUnsignedByte(); return t to ByteArray(i.readInt()).also { i.readFully(it) } }
            val first = X25519.generateKeypair().second; val second = X25519.generateKeypair().second
            frame(0x07, DropCrypto.PROTOCOL_MAGIC + DropCrypto.commitment(first))
            must(answer().first == 0x02, "receiver answers the commitment")
            frame(0x01, DropCrypto.PROTOCOL_MAGIC + second + byteArrayOf(0))
            must(answer().first == 0x06, "a swapped key must be refused")
        }

        // A stray connection does not end the receiver; the real sender still gets through.
        Socket("127.0.0.1", r2.port.get()).use { it.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray()) }
        val ok = DropSession.sendFile("127.0.0.1", r2.port.get(), src, r2.pub.get(), confirmSas = { error("not asked with a pairing key") })
        r2.join()
        must(r2.error.get() == null, "receiver error: ${r2.error.get()}")
        must(r2.result.get().file.name == src.name && r2.result.get().sha256 == ok.sha256, "name kept: ${r2.result.get()}")

        // Invalid chunkSize is rejected before connecting.
        val badChunk = runCatching { DropSession.sendFile("127.0.0.1", 47821, src, chunkSize = 0) }.exceptionOrNull()
        must(badChunk is DropException, "zero chunk size must fail: $badChunk")
        val hugeChunk = runCatching { DropSession.sendFile("127.0.0.1", 47821, src, chunkSize = DropSession.MAX_FRAME_SIZE) }.exceptionOrNull()
        must(hugeChunk is DropException, "oversized chunk size must fail: $hugeChunk")

        // Server replying with an oversized HELLO_RECEIVER frame length is rejected by client limit.
        java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { srv ->
            val t = Thread {
                runCatching {
                    srv.accept().use { c ->
                        val inp = java.io.DataInputStream(c.getInputStream())
                        val out = java.io.DataOutputStream(c.getOutputStream())
                        inp.readUnsignedByte()
                        val n = inp.readInt()
                        inp.readFully(ByteArray(n))
                        out.writeByte(DropSession.MSG_HELLO_RECEIVER)
                        out.writeInt(DropSession.MAX_FRAME_SIZE)
                        out.flush()
                    }
                }
            }.apply { isDaemon = true; start() }
            val giant = runCatching { DropSession.sendFile("127.0.0.1", srv.localPort, src, timeoutMs = 2000) }.exceptionOrNull()
            t.join(2000)
            must(giant is DropException && "Invalid incoming frame size" in giant.message.orEmpty(), "giant hello rejected: $giant")
        }
    } finally {
        tmp.deleteRecursively()
    }
    println("DropSafetyTest: all checks passed")
}
