// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * An encrypted file of any size: "KSF1", a 16 byte salt, then chunks of 64 KiB with their own
 * AES-256-GCM tag. Every file has its own key (HMAC of the vault key and the salt), so the chunk
 * number can be the nonce. The last chunk is marked, so a file that was cut short never opens.
 */
object SealedFile {
    const val CHUNK = 65_536
    private const val TAG = 16
    private const val SALT = 16
    private const val HEADER = 4 + SALT
    private val MAGIC = "KSF1".toByteArray(Charsets.US_ASCII)
    private val rng = SecureRandom()

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private fun fileKey(key: ByteArray, header: ByteArray): SecretKeySpec {
        val raw = hmac(key, "file".toByteArray() + header)
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, index: Long, last: Boolean): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putInt(0).putLong(index).array()))
            updateAAD(header)
            updateAAD(ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array())
        }

    /** Reads until [buf] is full or the stream ends. */
    private fun fill(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** Encrypts [input] and returns the number of plain bytes. Closes neither stream. */
    fun seal(key: ByteArray, input: InputStream, output: OutputStream): Long {
        val header = MAGIC + ByteArray(SALT).also { rng.nextBytes(it) }
        val fk = fileKey(key, header)
        output.write(header)
        var now = ByteArray(CHUNK)
        var next = ByteArray(CHUNK)
        var have = fill(input, now)
        var index = 0L
        var total = 0L
        try {
            while (true) {
                val following = if (have == CHUNK) fill(input, next) else 0
                val last = following == 0
                output.write(cipher(Cipher.ENCRYPT_MODE, fk, header, index, last).doFinal(now, 0, have))
                total += have
                if (last) return total
                val t = now; now = next; next = t
                have = following
                index++
            }
        } finally {
            now.fill(0)
            next.fill(0)
        }
    }

    /**
     * Decrypts [file] to [output] and returns the number of plain bytes. Throws IOException when
     * anything is wrong; what was written before that must then be thrown away.
     */
    fun open(key: ByteArray, file: File, output: OutputStream): Long = Reader(key, file).use { r ->
        val buf = ByteArray(CHUNK)
        try {
            var pos = 0L
            while (pos < r.size) {
                val n = r.readAt(pos, buf, 0, buf.size)
                output.write(buf, 0, n)
                pos += n
            }
            pos
        } finally {
            buf.fill(0)
        }
    }

    /** Random access for the video player. Not thread safe. */
    class Reader(key: ByteArray, file: File) : AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        private val header = ByteArray(HEADER)
        private val fk: SecretKeySpec
        private val chunks: Long
        private var cachedIndex = -1L
        private var cached = ByteArray(0)

        /** Plain size. Already checked: the constructor opens the last chunk. */
        val size: Long

        init {
            try {
                val body = raf.length() - HEADER
                if (body < TAG) throw IOException("File is damaged")
                raf.readFully(header)
                if (!header.copyOf(4).contentEquals(MAGIC)) throw IOException("Not a vault file")
                fk = fileKey(key, header)
                chunks = (body + CHUNK + TAG - 1) / (CHUNK + TAG)
                if (body - (chunks - 1) * (CHUNK + TAG) < TAG) throw IOException("File is damaged")
                size = body - chunks * TAG
                load(chunks - 1)
            } catch (e: Exception) {
                raf.close()
                throw e
            }
        }

        private fun load(index: Long) {
            if (index == cachedIndex) return
            val start = HEADER + index * (CHUNK + TAG)
            val sealed = ByteArray(minOf((CHUNK + TAG).toLong(), raf.length() - start).toInt())
            raf.seek(start)
            raf.readFully(sealed)
            cached.fill(0)
            cachedIndex = -1
            cached = try {
                cipher(Cipher.DECRYPT_MODE, fk, header, index, index == chunks - 1).doFinal(sealed)
            } catch (e: GeneralSecurityException) {
                throw IOException("File is damaged or the key is wrong", e)
            }
            cachedIndex = index
        }

        /** Returns the bytes read, or -1 at the end. */
        fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
            require(pos >= 0 && off >= 0 && len >= 0 && len <= buf.size - off) { "range" }
            if (len == 0) return 0
            if (pos >= size) return -1
            var done = 0
            while (done < len && pos + done < size) {
                val at = pos + done
                load(at / CHUNK)
                val from = (at % CHUNK).toInt()
                val n = minOf(len - done, cached.size - from)
                cached.copyInto(buf, off + done, from, from + n)
                done += n
            }
            return done
        }

        override fun close() {
            cached.fill(0)
            cachedIndex = -1
            raf.close()
        }
    }
}
