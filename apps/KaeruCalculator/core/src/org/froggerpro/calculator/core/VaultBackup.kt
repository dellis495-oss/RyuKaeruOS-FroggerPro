// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * One encrypted file with everything in a vault: "KCB1", a salt, then a [SealedFile]. It does not
 * depend on the phone's security chip, so it needs a real passphrase and not the calculator code.
 */
object VaultBackup {
    const val MIN_PASSPHRASE = 12
    private const val ROUNDS = 600_000
    private const val SALT = 16
    private const val MAX_ITEMS = 100_000
    private val MAGIC = "KCB1".toByteArray(Charsets.US_ASCII)

    private fun key(passphrase: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ROUNDS, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun write(vault: Vault, passphrase: String, output: OutputStream) {
        require(passphrase.length >= MIN_PASSPHRASE) { "The passphrase needs at least $MIN_PASSPHRASE characters" }
        val salt = VaultStore.random(SALT)
        val key = key(passphrase, salt)
        val items = vault.items()
        // Files are opened one by one while the backup is written, so large vaults do not fill the memory.
        val parts = sequence<InputStream> {
            yield(bytes { it.writeInt(items.size) })
            for (i in items) {
                yield(bytes { it.writeUTF(i.name); it.writeUTF(i.mime); it.writeLong(i.size); it.writeLong(i.addedAt) })
                yield(ReaderStream(vault.reader(i)))
            }
        }
        try {
            output.write(MAGIC)
            output.write(salt)
            SequenceInputStream(object : java.util.Enumeration<InputStream> {
                private val it = parts.iterator()
                override fun hasMoreElements() = it.hasNext()
                override fun nextElement() = it.next()
            }).use { SealedFile.seal(key, it, output) }
        } finally {
            key.fill(0)
        }
    }

    /** Adds everything from the backup and returns how many. When it throws, nothing was added. */
    fun restore(vault: Vault, passphrase: String, input: InputStream, workDir: File): Int {
        val d = DataInputStream(input)
        val head = ByteArray(MAGIC.size + SALT)
        d.readFully(head)
        if (!head.copyOf(MAGIC.size).contentEquals(MAGIC)) throw IOException("This is not a vault backup")
        workDir.listFiles { f -> f.name.startsWith("restore") && f.name.endsWith(VaultStore.PART) }?.forEach { it.delete() }
        val copy = File.createTempFile("restore", VaultStore.PART, workDir)
        val key = key(passphrase, head.copyOfRange(MAGIC.size, head.size))
        val added = ArrayList<Item>()
        try {
            copy.outputStream().use { d.copyTo(it) }
            DataInputStream(ReaderStream(SealedFile.Reader(key, copy))).use { s ->
                val count = s.readInt()
                if (count !in 0..MAX_ITEMS) throw IOException("The backup is damaged")
                repeat(count) {
                    val name = s.readUTF()
                    val mime = s.readUTF()
                    val size = s.readLong()
                    if (size < 0) throw IOException("The backup is damaged")
                    val at = s.readLong()
                    val item = vault.add(name, mime, Limited(s, size), at)
                    added += item
                    if (item.size != size) throw IOException("The backup is damaged")
                }
                if (s.read() != -1) throw IOException("The backup is damaged")
            }
            return added.size
        } catch (e: Exception) {
            added.forEach { runCatching { vault.remove(it) } }
            throw e
        } finally {
            key.fill(0)
            copy.delete()
        }
    }

    private fun bytes(write: (DataOutputStream) -> Unit): InputStream =
        ByteArrayInputStream(ByteArrayOutputStream().also { DataOutputStream(it).use(write) }.toByteArray())

    private class Limited(private val from: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            return from.read().also { if (it >= 0) left-- }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            return from.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }
}

/** Reads a decrypted file as a stream. */
class ReaderStream(private val reader: SealedFile.Reader) : InputStream() {
    private var pos = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        reader.readAt(pos, b, off, len).also { if (it > 0) pos += it }

    override fun close() = reader.close()
}
