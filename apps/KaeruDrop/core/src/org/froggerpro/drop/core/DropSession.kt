// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wire-compatible KDRP1 TCP sender and receiver with per-chunk AES-256-GCM and SHA-256 verification.
package org.froggerpro.drop.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

data class TransferResult(
    val file: File,
    val name: String,
    val size: Long,
    val sha256: String,
    val sasCode: String,
    val elapsedMs: Long,
)

object DropSession {
    /** What a sender wants to deliver. [sasCode] must match the code on the sender's screen. */
    data class Offer(val sasCode: String, val name: String, val size: Long)

    private const val HELLO_TIMEOUT_MS = 10_000
    private const val DATA_TIMEOUT_MS = 30_000

    /** Long enough for two people to compare the code. */
    private const val CONFIRM_TIMEOUT_MS = 120_000

    const val MSG_HELLO_SENDER: Int = 0x01
    const val MSG_HELLO_RECEIVER: Int = 0x02
    const val MSG_FILE_META: Int = 0x03
    const val MSG_DATA_CHUNK: Int = 0x04
    const val MSG_DONE_ACK: Int = 0x05
    const val MSG_ERROR: Int = 0x06
    const val MSG_COMMIT: Int = 0x07
    const val MAX_FRAME_SIZE: Int = 16 * 1024 * 1024

    private fun writeFrame(out: DataOutputStream, type: Int, payload: ByteArray) {
        if (payload.size > MAX_FRAME_SIZE) throw DropException("Frame too large: ${payload.size}")
        out.writeByte(type)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    /** A hello and a file description are tiny; do not let a stranger ask for a 16 MB buffer. */
    private const val MAX_HELLO_SIZE = 16 * 1024

    private fun readFrame(inp: DataInputStream, limit: Int = MAX_FRAME_SIZE): Pair<Int, ByteArray> {
        val type = inp.readUnsignedByte()
        val len = inp.readInt()
        if (len < 0 || len > limit) throw DropException("Invalid incoming frame size: $len")
        val buf = ByteArray(len)
        if (len > 0) inp.readFully(buf)
        return type to buf
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(131072)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun jsonEsc(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    /** A string field, with every JSON escape decoded (the Linux app sends non-ASCII as \\uXXXX). */
    internal fun jsonString(json: String, key: String): String {
        val m = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json)
            ?: throw DropException("Missing JSON field: $key")
        val raw = m.groupValues[1]
        return buildString {
            var i = 0
            while (i < raw.length) {
                val c = raw[i++]
                if (c != '\\') { append(c); continue }
                when (val e = raw[i++]) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'b' -> append('\b')
                    'f' -> append('\u000c')
                    'u' -> {
                        val code = raw.substring(i, minOf(i + 4, raw.length)).toIntOrNull(16)
                        if (code == null || i + 4 > raw.length) throw DropException("Bad JSON escape in $key")
                        append(code.toChar())
                        i += 4
                    }
                    else -> append(e)
                }
            }
        }
    }

    private fun extractJsonLong(json: String, key: String): Long {
        val m = Regex("\"$key\"\\s*:\\s*(\\d+)").find(json)
            ?: throw DropException("Missing JSON field: $key")
        return m.groupValues[1].toLongOrNull()
            ?: throw DropException("Invalid numeric JSON field: $key")
    }

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    fun sendFile(
        host: String,
        port: Int,
        file: File,
        expectedReceiverPub: ByteArray? = null,
        sessionId: String? = null,
        chunkSize: Int = DropCrypto.DEFAULT_CHUNK_SIZE,
        timeoutMs: Int = 15_000,
        onSas: ((String) -> Unit)? = null,
        /** Asked when there is no pairing key: does the receiver show the same code? Blocks the transfer. */
        confirmSas: ((String) -> Boolean)? = null,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): TransferResult {
        if (!file.isFile) throw DropException("File not found: ${file.absolutePath}")
        if (chunkSize !in 1..(MAX_FRAME_SIZE - 1024)) throw DropException("Invalid chunk size: $chunkSize")
        val t0 = System.currentTimeMillis()
        val size = file.length()
        val digest = sha256File(file)
        val sid = (sessionId ?: randomHex(6)).toByteArray(Charsets.UTF_8).let {
            if (it.size > 64) it.copyOf(64) else it
        }
        val (sPriv, sPub) = X25519.generateKeypair()
        var sessionKeys: SessionKeys? = null
        try {
            val peer = InetSocketAddress(host, port)
            val address = peer.address ?: throw DropException("Unknown host: $host")
            if (!DropCrypto.isLocalPeer(address)) {
                throw DropException("$host is not on your local network. KaeruDrop never sends over the internet.")
            }

            Socket().use { sock ->
                sock.soTimeout = timeoutMs
                sock.connect(peer, timeoutMs)
                val inp = DataInputStream(sock.getInputStream())
                val out = DataOutputStream(sock.getOutputStream())

                val hello = ByteBuffer.allocate(5 + 32 + 1 + sid.size)
                    .put(DropCrypto.PROTOCOL_MAGIC).put(sPub).put(sid.size.toByte()).put(sid).array()
                writeFrame(out, MSG_COMMIT, DropCrypto.PROTOCOL_MAGIC + DropCrypto.commitment(sPub))

                val (rType, rPayload) = readFrame(inp, MAX_HELLO_SIZE)
                if (rType == MSG_ERROR) throw DropException(rPayload.toString(Charsets.UTF_8))
                if (rType != MSG_HELLO_RECEIVER || rPayload.size != 38 + DropCrypto.SAS_NONCE_SIZE) {
                    throw DropException("Invalid HELLO_RECEIVER frame")
                }
                if (!rPayload.copyOfRange(0, 5).contentEquals(DropCrypto.PROTOCOL_MAGIC)) {
                    throw DropException("Protocol magic mismatch")
                }
                val rPub = rPayload.copyOfRange(5, 37)
                if (rPayload[37].toInt() != 1) throw DropException("Receiver rejected transfer")
                if (expectedReceiverPub != null && !MessageDigest.isEqual(rPub, expectedReceiverPub)) {
                    throw DropException("Receiver public key mismatch (possible MITM)")
                }

                writeFrame(out, MSG_HELLO_SENDER, hello)
                val sasNonce = rPayload.copyOfRange(38, rPayload.size)
                val keys = DropCrypto.deriveSessionKeys(X25519.sharedSecret(sPriv, rPub), sPub, rPub, sasNonce)
                sessionKeys = keys
                onSas?.invoke(keys.sasCode)
                if (expectedReceiverPub == null && confirmSas?.invoke(keys.sasCode) != true) {
                    throw DropException("Codes were not confirmed. Nothing was sent.")
                }

                val safeName = DropCrypto.sanitizeFilename(file.name)
                val metaJson = "{\"name\":\"${jsonEsc(safeName)}\",\"size\":$size,\"sha256\":\"$digest\",\"chunk_size\":$chunkSize}"
                val metaCt = DropCrypto.encryptChunk(keys, DropCrypto.META_NONCE_INDEX, false, metaJson.toByteArray(Charsets.UTF_8))
                writeFrame(out, MSG_FILE_META, metaCt)

                var sent = 0L
                var idx = 0L
                FileInputStream(file).use { fis ->
                    if (size == 0L) {
                        val ct = DropCrypto.encryptChunk(keys, 0L, true, ByteArray(0))
                        val frame = ByteBuffer.allocate(9 + ct.size).order(ByteOrder.BIG_ENDIAN)
                            .putLong(0L).put(1.toByte()).put(ct).array()
                        writeFrame(out, MSG_DATA_CHUNK, frame)
                    } else {
                        val buf = ByteArray(chunkSize)
                        while (sent < size) {
                            val n = fis.read(buf)
                            if (n <= 0) break
                            sent += n
                            val isFinal = sent >= size
                            val plain = if (n == buf.size) buf else buf.copyOf(n)
                            val ct = DropCrypto.encryptChunk(keys, idx, isFinal, plain)
                            val frame = ByteBuffer.allocate(9 + ct.size).order(ByteOrder.BIG_ENDIAN)
                                .putLong(idx).put(if (isFinal) 1.toByte() else 0.toByte()).put(ct).array()
                            writeFrame(out, MSG_DATA_CHUNK, frame)
                            idx++
                            onProgress?.invoke(sent, size)
                        }
                    }
                }

                // The receiver may still be looking at the offer, and hashes the file after the last chunk.
                sock.soTimeout = maxOf(timeoutMs, CONFIRM_TIMEOUT_MS)
                val (ackType, ackCt) = readFrame(inp, MAX_HELLO_SIZE)
                if (ackType == MSG_ERROR) throw DropException(ackCt.toString(Charsets.UTF_8))
                if (ackType != MSG_DONE_ACK) throw DropException("Expected DONE_ACK")
                val ackJson = DropCrypto.decryptChunk(keys, DropCrypto.ACK_NONCE_INDEX, true, ackCt).toString(Charsets.UTF_8)
                val ackSha = jsonString(ackJson, "sha256")
                val ackOk = Regex("\"ok\"\\s*:\\s*true").containsMatchIn(ackJson)
                if (!ackOk || ackSha != digest) {
                    throw DropException("Receiver reported SHA-256 mismatch")
                }
                return TransferResult(file, safeName, size, digest, keys.sasCode, System.currentTimeMillis() - t0)
            }
        } finally {
            sPriv.fill(0)
            sessionKeys?.encKey?.fill(0)
        }
    }

    fun receiveOne(
        destDir: File,
        port: Int = DropCrypto.DEFAULT_PORT,
        keypair: Pair<ByteArray, ByteArray>? = null,
        timeoutMs: Int = 120_000,
        stopFlag: AtomicBoolean? = null,
        onListening: ((Int, ByteArray) -> Unit)? = null,
        onSas: ((String) -> Unit)? = null,
        onProgress: ((Long, Long) -> Unit)? = null,
        /** Asked before anything is stored. Refusing tells the sender and ends the session. */
        accept: ((Offer) -> Boolean)? = null,
    ): TransferResult {
        destDir.mkdirs()
        val (rPriv, rPub) = keypair ?: X25519.generateKeypair()
        ServerSocket().use { srv ->
            srv.reuseAddress = true
            srv.bind(InetSocketAddress(port))
            srv.soTimeout = if (stopFlag != null) 500 else timeoutMs
            onListening?.invoke(srv.localPort, rPub)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                if (stopFlag?.get() == true) throw DropException("Cancelled")
                if (System.currentTimeMillis() > deadline) throw DropException("Timed out waiting for sender")
                val conn = try {
                    srv.accept()
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                conn.use {
                    val peerAddr = conn.inetAddress ?: return@use
                    if (!DropCrypto.isLocalPeer(peerAddr)) return@use
                    val session = try {
                        handshake(conn, rPriv, rPub, onSas)
                    } catch (_: Exception) {
                        return@use // a port scan or a broken client: keep waiting for the real sender
                    }
                    return receiveFile(session, destDir, stopFlag, onProgress, accept)
                }
            }
        }
    }

    private class Session(val conn: Socket, val inp: DataInputStream, val out: DataOutputStream, val keys: SessionKeys, val meta: String)

    /** Everything up to the encrypted file description, which only the holder of the session key can write. */
    private fun handshake(conn: Socket, rPriv: ByteArray, rPub: ByteArray, onSas: ((String) -> Unit)?): Session {
        conn.soTimeout = HELLO_TIMEOUT_MS
        val inp = DataInputStream(conn.getInputStream())
        val out = DataOutputStream(conn.getOutputStream())
        val (cType, commit) = readFrame(inp, MAX_HELLO_SIZE)
        if (cType != MSG_COMMIT || commit.size != 5 + 32 || !commit.copyOfRange(0, 5).contentEquals(DropCrypto.PROTOCOL_MAGIC)) {
            writeFrame(out, MSG_ERROR, "Update KaeruDrop on the sending device".toByteArray(Charsets.UTF_8))
            throw DropException("Invalid COMMIT frame")
        }
        val sasNonce = ByteArray(DropCrypto.SAS_NONCE_SIZE).also { SecureRandom().nextBytes(it) }
        writeFrame(
            out, MSG_HELLO_RECEIVER,
            ByteBuffer.allocate(38 + sasNonce.size).put(DropCrypto.PROTOCOL_MAGIC).put(rPub).put(1.toByte()).put(sasNonce).array(),
        )
        val (hType, hPayload) = readFrame(inp, MAX_HELLO_SIZE)
        if (hType != MSG_HELLO_SENDER || hPayload.size < 38) {
            writeFrame(out, MSG_ERROR, "Invalid HELLO_SENDER".toByteArray(Charsets.UTF_8))
            throw DropException("Invalid HELLO_SENDER frame")
        }
        if (!hPayload.copyOfRange(0, 5).contentEquals(DropCrypto.PROTOCOL_MAGIC)) {
            writeFrame(out, MSG_ERROR, "Protocol mismatch".toByteArray(Charsets.UTF_8))
            throw DropException("Protocol magic mismatch")
        }
        val sPub = hPayload.copyOfRange(5, 37)
        val sidLen = hPayload[37].toInt() and 0xFF
        if (hPayload.size != 38 + sidLen) throw DropException("Malformed HELLO_SENDER session id")
        if (!MessageDigest.isEqual(DropCrypto.commitment(sPub), commit.copyOfRange(5, 37))) {
            writeFrame(out, MSG_ERROR, "Sender key changed during the handshake".toByteArray(Charsets.UTF_8))
            throw DropException("Commitment mismatch")
        }
        val keys = DropCrypto.deriveSessionKeys(X25519.sharedSecret(rPriv, sPub), sPub, rPub, sasNonce)

        conn.soTimeout = CONFIRM_TIMEOUT_MS // the sender may be comparing the code
        val (mType, metaCt) = readFrame(inp, MAX_HELLO_SIZE)
        if (mType != MSG_FILE_META) {
            keys.encKey.fill(0)
            throw DropException("Expected FILE_META")
        }
        val meta = try {
            DropCrypto.decryptChunk(keys, DropCrypto.META_NONCE_INDEX, false, metaCt).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            keys.encKey.fill(0)
            throw e
        }
        onSas?.invoke(keys.sasCode)
        return Session(conn, inp, out, keys, meta)
    }

    private fun receiveFile(
        s: Session,
        destDir: File,
        stopFlag: AtomicBoolean?,
        onProgress: ((Long, Long) -> Unit)?,
        accept: ((Offer) -> Boolean)?,
    ): TransferResult {
        val t0 = System.currentTimeMillis()
        val keys = s.keys
        fun refuse(reason: String): Nothing {
            runCatching {
                writeFrame(s.out, MSG_ERROR, reason.toByteArray(Charsets.UTF_8))
                // Closing with unread data resets the connection, and the sender would lose the reason.
                s.conn.shutdownOutput()
                s.conn.soTimeout = 500
                val sink = ByteArray(65_536)
                val until = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < until && s.inp.read(sink) >= 0) Unit
            }
            throw DropException(reason)
        }
        val safeName = DropCrypto.sanitizeFilename(jsonString(s.meta, "name"))
        val expectedSize = extractJsonLong(s.meta, "size")
        val expectedSha = jsonString(s.meta, "sha256").lowercase()
        if (expectedSize > destDir.usableSpace) refuse("Not enough free space for $expectedSize bytes")
        if (accept != null && !accept(Offer(keys.sasCode, safeName, expectedSize))) refuse("Receiver declined the file")

        s.conn.soTimeout = DATA_TIMEOUT_MS
        val tmpFile = File(destDir, ".kaerudrop-${randomHex(8)}.part")
        val md = MessageDigest.getInstance("SHA-256")
        var received = 0L
        var expectedIdx = 0L
        try {
            FileOutputStream(tmpFile).use { fos ->
                while (true) {
                    if (stopFlag?.get() == true) refuse("Cancelled")
                    val (cType, cPayload) = readFrame(s.inp)
                    if (cType == MSG_ERROR) throw DropException(cPayload.toString(Charsets.UTF_8).take(200))
                    if (cType != MSG_DATA_CHUNK || cPayload.size < 9 + 16) throw DropException("Invalid DATA_CHUNK")
                    val bb = ByteBuffer.wrap(cPayload, 0, 9).order(ByteOrder.BIG_ENDIAN)
                    val idx = bb.long
                    val isFinal = bb.get().toInt() == 1
                    if (idx != expectedIdx) throw DropException("Out-of-order chunk: $idx != $expectedIdx")
                    val pt = DropCrypto.decryptChunk(keys, idx, isFinal, cPayload.copyOfRange(9, cPayload.size))
                    if (pt.isEmpty() && !isFinal) throw DropException("Empty chunk")
                    received += pt.size
                    if (received > expectedSize) refuse("More data than announced")
                    fos.write(pt)
                    md.update(pt)
                    expectedIdx++
                    onProgress?.invoke(received, expectedSize)
                    if (isFinal) break
                }
                fos.fd.sync()
            }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            if (received != expectedSize || actualSha != expectedSha) refuse("Integrity check failed")
            val finalFile = freeName(destDir, safeName)
            if (!tmpFile.renameTo(finalFile)) throw DropException("Could not store ${finalFile.name}")
            val ackJson = "{\"ok\":true,\"sha256\":\"$actualSha\",\"bytes\":$received}"
            writeFrame(
                s.out, MSG_DONE_ACK,
                DropCrypto.encryptChunk(keys, DropCrypto.ACK_NONCE_INDEX, true, ackJson.toByteArray(Charsets.UTF_8)),
            )
            return TransferResult(finalFile, finalFile.name, received, actualSha, keys.sasCode, System.currentTimeMillis() - t0)
        } finally {
            tmpFile.delete()
            keys.encKey.fill(0)
        }
    }

    /** Never overwrites: "a.txt", then "a (2).txt", "a (3).txt"... */
    private fun freeName(dir: File, name: String): File {
        val plain = File(dir, name)
        if (!plain.exists()) return plain
        val ext = if (plain.extension.isNotEmpty()) ".${plain.extension}" else ""
        return generateSequence(2) { it + 1 }.map { File(dir, "${plain.nameWithoutExtension} ($it)$ext") }.first { !it.exists() }
    }
}
