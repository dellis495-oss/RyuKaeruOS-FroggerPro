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
    const val MSG_HELLO_SENDER: Int = 0x01
    const val MSG_HELLO_RECEIVER: Int = 0x02
    const val MSG_FILE_META: Int = 0x03
    const val MSG_DATA_CHUNK: Int = 0x04
    const val MSG_DONE_ACK: Int = 0x05
    const val MSG_ERROR: Int = 0x06
    const val MAX_FRAME_SIZE: Int = 16 * 1024 * 1024

    private fun writeFrame(out: DataOutputStream, type: Int, payload: ByteArray) {
        if (payload.size > MAX_FRAME_SIZE) throw DropException("Frame too large: ${payload.size}")
        out.writeByte(type)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    private fun readFrame(inp: DataInputStream): Pair<Int, ByteArray> {
        val type = inp.readUnsignedByte()
        val len = inp.readInt()
        if (len < 0 || len > MAX_FRAME_SIZE) throw DropException("Invalid incoming frame size: $len")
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
            else -> append(c)
        }
    }

    private fun extractJsonString(json: String, key: String): String {
        val m = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(json)
            ?: throw DropException("Missing JSON field: $key")
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private fun extractJsonLong(json: String, key: String): Long {
        val m = Regex("\"$key\"\\s*:\\s*(\\d+)").find(json)
            ?: throw DropException("Missing JSON field: $key")
        return m.groupValues[1].toLong()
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
        onProgress: ((Long, Long) -> Unit)? = null,
    ): TransferResult {
        if (!file.isFile) throw DropException("File not found: ${file.absolutePath}")
        val t0 = System.currentTimeMillis()
        val size = file.length()
        val digest = sha256File(file)
        val sid = (sessionId ?: randomHex(6)).toByteArray(Charsets.UTF_8).let {
            if (it.size > 64) it.copyOf(64) else it
        }
        val (sPriv, sPub) = X25519.generateKeypair()

        Socket().use { sock ->
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress(host, port), timeoutMs)
            val inp = DataInputStream(sock.getInputStream())
            val out = DataOutputStream(sock.getOutputStream())

            val hello = ByteBuffer.allocate(5 + 32 + 1 + sid.size)
                .put(DropCrypto.PROTOCOL_MAGIC).put(sPub).put(sid.size.toByte()).put(sid).array()
            writeFrame(out, MSG_HELLO_SENDER, hello)

            val (rType, rPayload) = readFrame(inp)
            if (rType == MSG_ERROR) throw DropException(rPayload.toString(Charsets.UTF_8))
            if (rType != MSG_HELLO_RECEIVER || rPayload.size != 38) {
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

            val keys = DropCrypto.deriveSessionKeys(X25519.sharedSecret(sPriv, rPub), sPub, rPub)
            onSas?.invoke(keys.sasCode)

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

            val (ackType, ackCt) = readFrame(inp)
            if (ackType == MSG_ERROR) throw DropException(ackCt.toString(Charsets.UTF_8))
            if (ackType != MSG_DONE_ACK) throw DropException("Expected DONE_ACK")
            val ackJson = DropCrypto.decryptChunk(keys, DropCrypto.ACK_NONCE_INDEX, true, ackCt).toString(Charsets.UTF_8)
            val ackSha = extractJsonString(ackJson, "sha256")
            if (!ackJson.contains("\"ok\":true") && !ackJson.contains("\"ok\": true") || ackSha != digest) {
                throw DropException("Receiver reported SHA-256 mismatch")
            }
            return TransferResult(file, safeName, size, digest, keys.sasCode, System.currentTimeMillis() - t0)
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
    ): TransferResult {
        destDir.mkdirs()
        val (rPriv, rPub) = keypair ?: X25519.generateKeypair()
        val srv = ServerSocket()
        srv.reuseAddress = true
        srv.bind(InetSocketAddress(port))
        srv.soTimeout = if (stopFlag != null) 500 else timeoutMs
        try {
            onListening?.invoke(srv.localPort, rPub)
            val deadline = System.currentTimeMillis() + timeoutMs
            var accepted: Socket? = null
            while (accepted == null) {
                if (stopFlag?.get() == true) throw DropException("Cancelled")
                if (System.currentTimeMillis() > deadline) throw DropException("Timed out waiting for sender")
                try {
                    accepted = srv.accept()
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
            }
            accepted.use { conn ->
                val t0 = System.currentTimeMillis()
                conn.soTimeout = timeoutMs
                val inp = DataInputStream(conn.getInputStream())
                val out = DataOutputStream(conn.getOutputStream())

                val (hType, hPayload) = readFrame(inp)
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

                val reply = ByteBuffer.allocate(38).put(DropCrypto.PROTOCOL_MAGIC).put(rPub).put(1.toByte()).array()
                writeFrame(out, MSG_HELLO_RECEIVER, reply)

                val keys = DropCrypto.deriveSessionKeys(X25519.sharedSecret(rPriv, sPub), sPub, rPub)
                onSas?.invoke(keys.sasCode)

                val (mType, metaCt) = readFrame(inp)
                if (mType != MSG_FILE_META) throw DropException("Expected FILE_META")
                val metaJson = DropCrypto.decryptChunk(keys, DropCrypto.META_NONCE_INDEX, false, metaCt).toString(Charsets.UTF_8)
                val safeName = DropCrypto.sanitizeFilename(extractJsonString(metaJson, "name"))
                val expectedSize = extractJsonLong(metaJson, "size")
                val expectedSha = extractJsonString(metaJson, "sha256").lowercase()

                val tmpFile = File(destDir, ".$safeName.${randomHex(4)}.part")
                val md = MessageDigest.getInstance("SHA-256")
                var received = 0L
                var expectedIdx = 0L
                try {
                    FileOutputStream(tmpFile).use { fos ->
                        while (true) {
                            val (cType, cPayload) = readFrame(inp)
                            if (cType == MSG_ERROR) throw DropException(cPayload.toString(Charsets.UTF_8))
                            if (cType != MSG_DATA_CHUNK || cPayload.size < 9 + 16) {
                                throw DropException("Invalid DATA_CHUNK")
                            }
                            val bb = ByteBuffer.wrap(cPayload, 0, 9).order(ByteOrder.BIG_ENDIAN)
                            val idx = bb.long
                            val isFinal = bb.get().toInt() == 1
                            if (idx != expectedIdx) throw DropException("Out-of-order chunk: $idx != $expectedIdx")
                            val pt = DropCrypto.decryptChunk(keys, idx, isFinal, cPayload.copyOfRange(9, cPayload.size))
                            fos.write(pt)
                            md.update(pt)
                            received += pt.size
                            expectedIdx++
                            onProgress?.invoke(received, expectedSize)
                            if (isFinal) break
                        }
                    }
                    val actualSha = md.digest().joinToString("") { "%02x".format(it) }
                    if (received != expectedSize || actualSha != expectedSha) {
                        writeFrame(out, MSG_ERROR, "Integrity check failed".toByteArray(Charsets.UTF_8))
                        throw DropException("SHA-256 or byte count mismatch")
                    }
                    var finalFile = File(destDir, safeName)
                    if (finalFile.exists()) {
                        val stem = finalFile.nameWithoutExtension
                        val ext = finalFile.extension
                        val suff = if (ext.isNotEmpty()) ".$ext" else ""
                        finalFile = File(destDir, "$stem-${System.currentTimeMillis() / 1000L}$suff")
                    }
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }
                    val ackJson = "{\"ok\":true,\"sha256\":\"$actualSha\",\"bytes\":$received}"
                    writeFrame(out, MSG_DONE_ACK, DropCrypto.encryptChunk(keys, DropCrypto.ACK_NONCE_INDEX, true, ackJson.toByteArray(Charsets.UTF_8)))
                    return TransferResult(finalFile, finalFile.name, received, actualSha, keys.sasCode, System.currentTimeMillis() - t0)
                } catch (e: Exception) {
                    tmpFile.delete()
                    throw e
                }
            }
        } finally {
            srv.close()
        }
    }
}
