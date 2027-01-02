// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.froggerpro.common.KaeruDuressEnvelope

/** A key that never leaves the phone's security chip. Without it a copied vault cannot be guessed. */
interface DeviceKey {
    fun mix(code: ByteArray): ByteArray
}

/**
 * The vaults in [dir]. "k" holds two key slots of the same size, one of them random bytes when there
 * is no decoy. Everything else has a random name: the encrypted files and one list per vault.
 */
class VaultStore(
    private val dir: File,
    private val device: DeviceKey,
    private val iterations: Int = KaeruDuressEnvelope.DEFAULT_ITERATIONS,
) {
    private val keyFile = File(dir, "k")

    fun exists(): Boolean = keyFile.isFile

    fun create(code: String, decoy: String?) {
        check(!exists()) { "There is already a vault" }
        require(CodeGate.isCandidate(code)) { "The code needs 8 to 16 digits" }
        require(decoy == null || CodeGate.isCandidate(decoy)) { "The second code needs 8 to 16 digits" }
        require(code != decoy) { "The two codes must differ" }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot make the vault folder")
        val main = random(32)
        // Without a decoy these bytes only name and fill a list that nobody can open.
        val other = random(32)
        try {
            Vault(dir, main, false).save(emptyList())
            Vault(dir, other, true).save(emptyList())
            val blob = if (decoy != null) {
                KaeruDuressEnvelope.sealDualSlot(MAGIC, main, secret(code), other, secret(decoy), iterations)
            } else {
                KaeruDuressEnvelope.sealChaffSlot(MAGIC, main, secret(code), iterations)
            }
            replace(keyFile) { it.write(blob) }
        } finally {
            main.fill(0)
            other.fill(0)
        }
    }

    /** The vault that belongs to [code], or null. A wrong code and no vault look the same. */
    fun open(code: String): Vault? {
        if (!CodeGate.isCandidate(code) || !exists()) return null
        val found = try {
            KaeruDuressEnvelope.openDualSlot(keyFile.readBytes(), MAGIC, secret(code))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return try {
            Vault(dir, found.payload, found.isDuress).also { it.load() }
        } finally {
            found.payload.fill(0)
        }
    }

    /** Leftovers of an import that was stopped halfway. Call only when no import is running. */
    fun removeUnfinished() {
        dir.listFiles { f -> f.name.endsWith(PART) }?.forEach { it.delete() }
    }

    /** The key file goes first: without it the rest is noise, even if deleting stops halfway. */
    fun destroy() {
        if (keyFile.isFile) {
            runCatching {
                java.io.RandomAccessFile(keyFile, "rw").use { f ->
                    val len = minOf(f.length(), 1_048_576L).toInt()
                    f.write(random(len))
                    f.fd.sync()
                }
            }
        }
        keyFile.delete()
        dir.deleteRecursively()
    }

    private fun secret(code: String): String {
        val codeBytes = code.toByteArray(Charsets.US_ASCII)
        val mixed = device.mix(codeBytes)
        return try {
            Base64.getEncoder().encodeToString(mixed)
        } finally {
            codeBytes.fill(0)
            mixed.fill(0)
        }
    }

    internal companion object {
        val MAGIC = "KCA1".toByteArray(Charsets.US_ASCII)
        const val PART = ".part"
        private val rng = SecureRandom()

        fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        /** The old file stays complete until the new one is on the disk. */
        fun replace(target: File, write: (OutputStream) -> Unit) {
            val part = File(target.path + PART)
            try {
                FileOutputStream(part).use { out ->
                    write(out)
                    out.fd.sync()
                }
                if (!part.renameTo(target)) throw IOException("Cannot save the vault")
            } finally {
                part.delete()
            }
        }
    }
}

data class Item(val id: String, val name: String, val mime: String, val size: Long, val addedAt: Long)

private object Nowhere : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

/** An open vault. Call from one thread at a time. */
class Vault internal constructor(private val dir: File, key: ByteArray, val isDecoy: Boolean) {
    private val key = key.copyOf()
    private var locked = false
    private var list: List<Item> = emptyList()
    private val listKey = SealedFile.hmac(this.key, "list".toByteArray())
    private val listFile =
        File(dir, VaultStore.hex(SealedFile.hmac(this.key, "list name".toByteArray())).take(NAME_LENGTH))

    fun items(): List<Item> = list

    /** Copies [input] in, reads it back and compares. On any failure the vault is unchanged. */
    fun add(name: String, mime: String, input: InputStream, now: Long = System.currentTimeMillis()): Item {
        open()
        val id = VaultStore.hex(VaultStore.random(NAME_LENGTH / 2))
        val file = File(dir, id)
        val before = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var kept = false
        try {
            VaultStore.replace(file) { size = SealedFile.seal(key, DigestInputStream(input, before), it) }
            val after = MessageDigest.getInstance("SHA-256")
            SealedFile.open(key, file, DigestOutputStream(Nowhere, after))
            if (!MessageDigest.isEqual(before.digest(), after.digest())) throw IOException("The copy is not the same")
            val item = Item(id, name.take(MAX_NAME), mime.take(MAX_NAME), size, now)
            save(list + item)
            kept = true
            return item
        } finally {
            if (!kept) file.delete()
        }
    }

    /** When this throws, [output] holds an incomplete file that must be thrown away. */
    fun read(item: Item, output: OutputStream): Long {
        open()
        return SealedFile.open(key, File(dir, item.id), output)
    }

    fun reader(item: Item): SealedFile.Reader {
        open()
        return SealedFile.Reader(key, File(dir, item.id))
    }

    fun rename(item: Item, name: String) {
        open()
        save(list.map { if (it.id == item.id) it.copy(name = name.take(MAX_NAME)) else it })
    }

    /** The list is saved first, so a crash can leave an unused file but never a broken entry. */
    fun remove(item: Item) {
        open()
        save(list.filterNot { it.id == item.id })
        File(dir, item.id).delete()
    }

    fun lock() {
        locked = true
        key.fill(0)
        listKey.fill(0)
        list = emptyList()
    }

    private fun open() = check(!locked) { "The vault is locked" }

    internal fun save(items: List<Item>) {
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { d ->
            d.writeInt(items.size)
            for (i in items) {
                d.writeUTF(i.id); d.writeUTF(i.name); d.writeUTF(i.mime); d.writeLong(i.size); d.writeLong(i.addedAt)
            }
        }
        // Padded, so the size says little about how much is inside.
        val rawBytes = raw.toByteArray()
        val padded = rawBytes.copyOf((rawBytes.size / LIST_STEP + 1) * LIST_STEP)
        rawBytes.fill(0)
        try {
            VaultStore.replace(listFile) { SealedFile.seal(listKey, ByteArrayInputStream(padded), it) }
        } finally {
            padded.fill(0)
        }
        list = items
    }

    internal fun load() {
        val raw = ByteArrayOutputStream()
        SealedFile.open(listKey, listFile, raw)
        val bytes = raw.toByteArray()
        list = try {
            DataInputStream(ByteArrayInputStream(bytes)).use { d ->
                val count = d.readInt()
                if (count !in 0..100_000) throw IOException("The vault list is damaged")
                List(count) { Item(d.readUTF(), d.readUTF(), d.readUTF(), d.readLong(), d.readLong()) }
            }
        } finally {
            bytes.fill(0)
        }
    }

    private companion object {
        const val NAME_LENGTH = 32
        const val MAX_NAME = 255
        const val LIST_STEP = 16_384
    }
}
