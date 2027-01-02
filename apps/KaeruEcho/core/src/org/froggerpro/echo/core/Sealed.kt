// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo.core

import java.io.File
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Locks what is stored on the phone (AES-256-GCM). [what] ties a piece to its place, so none can be swapped for another. */
class Sealed(key: ByteArray) {
    private val key = SecretKeySpec(key.also { require(it.size == 32) }, "AES")
    private val random = SecureRandom()

    private fun cipher(mode: Int, nonce: ByteArray, what: String) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, nonce)); updateAAD(what.toByteArray()) }

    fun close(what: String, data: ByteArray): ByteArray = ByteArray(NONCE).also(random::nextBytes).let { it + cipher(Cipher.ENCRYPT_MODE, it, what).doFinal(data) }

    fun open(what: String, data: ByteArray): ByteArray {
        require(data.size >= MORE) { "too short" }
        return cipher(Cipher.DECRYPT_MODE, data.copyOf(NONCE), what).doFinal(data, NONCE, data.size - NONCE)
    }

    companion object {
        private const val NONCE = 12
        /** How much longer a locked piece is. */
        const val MORE = NONCE + 16
    }
}

/** A locked file in pieces of [Wire.PIECE]. Only the last piece may be shorter. */
class SealedFile(private val sealed: Sealed, private val file: File, private val name: String) {
    val size: Long get() = file.length().let { it / FULL * Wire.PIECE + (it % FULL - Sealed.MORE).coerceAtLeast(0) }

    /** After a crash half a piece may be left at the end. */
    fun dropRest() { if (file.length() % FULL != 0L) RandomAccessFile(file, "rwd").use { it.setLength(file.length() / FULL * FULL) } }

    fun append(data: ByteArray) {
        require(data.size in 1..Wire.PIECE && file.length() % FULL == 0L) { "not at the end of a piece" }
        RandomAccessFile(file, "rw").use { f ->
            val at = f.length()
            f.seek(at)
            f.write(sealed.close("$name ${at / FULL}", data))
            f.fd.sync()
        }
    }

    fun read(from: Long): ByteArray {
        require(from % Wire.PIECE == 0L)
        val n = from / Wire.PIECE
        RandomAccessFile(file, "r").use { f ->
            val b = ByteArray((f.length() - n * FULL).coerceIn(0, FULL.toLong()).toInt())
            f.seek(n * FULL)
            f.readFully(b)
            return sealed.open("$name $n", b)
        }
    }

    fun each(use: (ByteArray) -> Unit) { var at = 0L; val end = size; while (at < end) { use(read(at)); at += Wire.PIECE } }
    fun all(): ByteArray = java.io.ByteArrayOutputStream(size.toInt()).also { o -> each(o::write) }.toByteArray()
    fun sha256(): ByteArray = java.security.MessageDigest.getInstance("SHA-256").run { each(::update); digest() }

    private companion object { const val FULL = Wire.PIECE + Sealed.MORE }
}
