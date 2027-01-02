// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Reads what other password managers write: KeePass databases (.kdbx 3 and 4) and XML, Aegis
// (encrypted or not) and CSV.
package org.froggerpro.pass.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** [notes] tells the owner what could not be taken over. */
data class ImportResult(val entries: List<PassEntry>, val notes: List<String> = emptyList())

class WrongImportPassword : Exception("Wrong password for this file, or the file is damaged")

object ImportFile {
    /** True when the file can only be read with the password it was made with. */
    fun needsPassword(bytes: ByteArray): Boolean = Kdbx.looksLike(bytes) || Aegis.parse(bytes)?.let { Aegis.encrypted(it) } == true

    fun read(bytes: ByteArray, password: String = ""): ImportResult {
        val result = when {
            Kdbx.looksLike(bytes) -> Kdbx.read(bytes, password)
            Kdbx.looksOld(bytes) -> throw IllegalArgumentException("This is a KeePass 1 file (.kdb). Save it as .kdbx first.")
            else -> {
                val aegis = Aegis.parse(bytes)
                val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                when {
                    aegis != null -> Aegis.read(aegis, password)
                    text.trimStart().startsWith("<") -> PassVaultCodec.importKeePass(text)
                    text.trimStart().startsWith("{") -> throw IllegalArgumentException("This kind of file is not supported")
                    else -> ImportResult(PassVaultCodec.importCsv(text))
                }
            }
        }
        require(result.entries.isNotEmpty()) { (listOf("No entries found in this file") + result.notes).joinToString(". ") }
        return result
    }

    /** Leaves out what the vault already has, so the same file can be imported twice. */
    fun missing(vault: PassVault, found: List<PassEntry>): List<PassEntry> {
        fun same(e: PassEntry) = listOf(e.title, e.username, e.password, e.url, e.totpUri, e.sshKey, e.notes)
        val have = vault.entries.mapTo(HashSet()) { same(it) }
        return found.filter { have.add(same(it)) }
    }
}

internal object Aegis {
    fun parse(bytes: ByteArray): Map<*, *>? {
        if (bytes.firstOrNull { it > 32 } != '{'.code.toByte()) return null
        val root = runCatching { MiniJson.parse(String(bytes, Charsets.UTF_8)) }.getOrNull() as? Map<*, *> ?: return null
        return root.takeIf { it["header"] is Map<*, *> && it["db"] != null }
    }

    fun encrypted(root: Map<*, *>) = root["db"] is String

    fun read(root: Map<*, *>, password: String): ImportResult {
        val db = (if (encrypted(root)) MiniJson.parse(decrypt(root, password)) else root["db"]) as? Map<*, *>
            ?: throw IllegalArgumentException("This Aegis file is damaged")
        val groups = (db["groups"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.associate { it["uuid"] to (it["name"] as? String).orEmpty() }
        val entries = ArrayList<PassEntry>()
        val skipped = ArrayList<String>()
        for (e in (db["entries"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }) {
            val name = (e["name"] as? String).orEmpty()
            val issuer = (e["issuer"] as? String).orEmpty()
            val info = e["info"] as? Map<*, *>
            val uri = runCatching {
                require(e["type"] == "totp")
                TotpSpec(info!!["secret"] as String, issuer, name, info["algo"] as? String ?: "SHA1",
                    (info["digits"] as Number).toInt(), (info["period"] as Number).toInt()).toUri().also { Totp.parseOtpAuth(it) }
            }.getOrNull()
            if (uri == null) { skipped += issuer.ifBlank { name.ifBlank { "unnamed" } }; continue }
            val group = (e["groups"] as? List<*>)?.firstNotNullOfOrNull { groups[it] } ?: e["group"] as? String
            entries += PassEntry(title = issuer.ifBlank { name.ifBlank { "Imported 2FA" } }, username = name, totpUri = uri,
                notes = (e["note"] as? String).orEmpty(), group = group?.ifBlank { null } ?: "2FA")
        }
        return ImportResult(entries, if (skipped.isEmpty()) emptyList() else listOf("Not taken over, because Pass only makes time-based codes: ${skipped.joinToString(", ")}"))
    }

    private fun decrypt(root: Map<*, *>, password: String): String {
        val header = root["header"] as Map<*, *>
        val slots = (header["slots"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.filter { (it["type"] as? Number)?.toInt() == 1 }
        require(slots.isNotEmpty()) { "This Aegis file has no password. Export it again with one." }
        if (password.isEmpty()) throw WrongImportPassword()
        val master = slots.firstNotNullOfOrNull { s ->
            val key = Scrypt.derive(password.toByteArray(Charsets.UTF_8), hex(s["salt"]), int(s["n"]), int(s["r"]), int(s["p"]), 32)
            gcm(key, s["key_params"], hex(s["key"]))
        } ?: throw WrongImportPassword()
        val plain = gcm(master, header["params"], Base64.getDecoder().decode(root["db"] as String)) ?: throw WrongImportPassword()
        return String(plain, Charsets.UTF_8)
    }

    private fun gcm(key: ByteArray, params: Any?, data: ByteArray): ByteArray? {
        val p = params as? Map<*, *> ?: return null
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, hex(p["nonce"])))
                doFinal(data + hex(p["tag"]))
            }
        } catch (_: GeneralSecurityException) { null }
    }

    private fun int(v: Any?) = (v as? Number)?.toInt() ?: throw IllegalArgumentException("This Aegis file is damaged")
    private fun hex(v: Any?): ByteArray {
        val s = v as? String
        require(s != null && s.length % 2 == 0) { "This Aegis file is damaged" }
        return ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}

internal object Kdbx {
    private const val SIG1 = 0x9AA2D903.toInt()
    private const val SIG2 = 0xB54BFB67.toInt()
    private const val MAX_XML = 64 * 1024 * 1024
    private const val AES = "31c1f2e6bf714350be5805216afc5aff"
    private const val CHACHA = "d6038a2b8b6f4cb5a524339a31dbb59a"
    private const val TWOFISH = "ad68f29f576f4bb9a36ad47af965346c"

    fun looksLike(b: ByteArray) = b.size > 12 && int32(b, 0) == SIG1 && int32(b, 4) == SIG2
    fun looksOld(b: ByteArray) = b.size > 12 && int32(b, 0) == SIG1 && int32(b, 4) == 0xB54BFB65.toInt()

    private class Reader(val b: ByteArray, var at: Int = 0) {
        fun take(n: Int): ByteArray {
            require(n >= 0 && n <= b.size - at) { "This KeePass file is cut off or damaged" }
            return b.copyOfRange(at, at + n).also { at += n }
        }
        fun byte() = take(1)[0].toInt() and 255
        fun int() = int32(take(4), 0)
        fun short() = take(2).let { (it[0].toInt() and 255) or ((it[1].toInt() and 255) shl 8) }
    }

    fun read(file: ByteArray, password: String): ImportResult {
        val r = Reader(file, 10)
        val major = r.short()
        require(major == 3 || major == 4) { "KeePass file version $major is not supported" }
        val head = HashMap<Int, ByteArray>()
        while (true) {
            val id = r.byte()
            val data = r.take(if (major == 4) r.int() else r.short())
            if (id == 0) break
            head[id] = data
        }
        fun field(id: Int) = head[id] ?: throw IllegalArgumentException("This KeePass file is damaged")
        val header = file.copyOf(r.at)
        val cipher = hex(field(2))
        require(cipher != TWOFISH) { "This file uses Twofish, which Pass can't read. Choose AES or ChaCha20 in KeePass and save it again." }
        require(cipher == AES || cipher == CHACHA) { "This file uses an unknown encryption" }

        val composite = sha256(sha256(password.toByteArray(Charsets.UTF_8)))
        val transformed = if (major == 4) kdf(dictionary(field(11)), composite) else aesKdf(composite, field(5), int64(field(6), 0))
        val key = sha256(field(4) + transformed)

        var stream = 0
        var streamKey = ByteArray(0)
        val xml: ByteArray
        if (major == 4) {
            val storedHash = r.take(32)
            val storedMac = r.take(32)
            require(storedHash.contentEquals(sha256(header))) { "This KeePass file is damaged" }
            val base = sha512(field(4) + transformed + byteArrayOf(1))
            if (!MessageDigest.isEqual(storedMac, hmac(sha512(le64(-1) + base), header))) throw WrongImportPassword()
            val body = ByteArrayOutputStream()
            var i = 0L
            while (true) {
                val mac = r.take(32)
                val size = r.take(4)
                val data = r.take(int32(size, 0))
                require(MessageDigest.isEqual(mac, hmac(sha512(le64(i) + base), le64(i) + size + data))) { "This KeePass file is damaged" }
                if (data.isEmpty()) break
                body.write(data)
                i++
            }
            val inner = Reader(unpack(head, decrypt(cipher, key, field(7), body.toByteArray())))
            while (true) {
                val id = inner.byte()
                val data = inner.take(inner.int())
                if (id == 0) break
                if (id == 1) stream = int32(data, 0)
                if (id == 2) streamKey = data
            }
            xml = inner.b.copyOfRange(inner.at, inner.b.size)
        } else {
            val plain = Reader(decrypt(cipher, key, field(7), file.copyOfRange(r.at, file.size)))
            if (plain.b.size < 32 || !MessageDigest.isEqual(plain.take(32), field(9))) throw WrongImportPassword()
            val body = ByteArrayOutputStream()
            while (true) {
                plain.int()
                val hash = plain.take(32)
                val data = plain.take(plain.int())
                if (data.isEmpty()) break
                require(hash.contentEquals(sha256(data))) { "This KeePass file is damaged" }
                body.write(data)
            }
            stream = int32(field(10), 0)
            streamKey = field(8)
            xml = unpack(head, body.toByteArray())
        }
        val secrets = when (stream) {
            0 -> null
            2 -> KeyStream.salsa20(sha256(streamKey), byteArrayOf(0xE8.toByte(), 0x30, 0x09, 0x4B, 0x97.toByte(), 0x20, 0x5D, 0x2A))
            3 -> sha512(streamKey).let { KeyStream.chacha20(it.copyOf(32), it.copyOfRange(32, 44)) }
            else -> throw IllegalArgumentException("This file hides its passwords in an unknown way")
        }
        return PassVaultCodec.importKeePass(String(xml, Charsets.UTF_8).removePrefix("\uFEFF"), secrets)
    }

    private fun decrypt(cipher: String, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
        if (cipher == CHACHA) KeyStream.chacha20(key, iv).apply(data)
        else try {
            Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                doFinal(data)
            }
        } catch (_: GeneralSecurityException) { throw WrongImportPassword() }

    private fun unpack(head: Map<Int, ByteArray>, data: ByteArray): ByteArray {
        if (head[3]?.let { int32(it, 0) } != 1) return data
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(data)).use { z ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = z.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                require(out.size() <= MAX_XML) { "The file is too large" }
            }
        }
        return out.toByteArray()
    }

    private fun dictionary(b: ByteArray): Map<String, ByteArray> {
        val r = Reader(b)
        r.short()
        val out = HashMap<String, ByteArray>()
        while (r.byte() != 0) {
            val name = String(r.take(r.int()), Charsets.UTF_8)
            out[name] = r.take(r.int())
        }
        return out
    }

    private fun kdf(p: Map<String, ByteArray>, key: ByteArray): ByteArray {
        fun get(k: String) = p[k] ?: throw IllegalArgumentException("This KeePass file is damaged")
        return when (val id = hex(get("\$UUID"))) {
            "c9d9f39a628a4460bf740d08c18a4fea", "7c02bb8279a74ac0927d114a00648238" -> aesKdf(key, get("S"), int64(get("R"), 0))
            "ef636ddf8c29444b91f7a9a403e30a0c", "9e298b1956db4773b23dfc3ec6f0a1e6" -> Argon2.derive(
                if (id.startsWith("ef")) Argon2.D else Argon2.ID, key, get("S"), int64(get("I"), 0), int64(get("M"), 0) / 1024,
                int32(get("P"), 0), int32(get("V"), 0), p["K"] ?: ByteArray(0), p["A"] ?: ByteArray(0))
            else -> throw IllegalArgumentException("This file uses an unknown key method")
        }
    }

    /** CBC over zeros encrypts the previous result again each block, which is this key method at full speed. */
    private fun aesKdf(key: ByteArray, seed: ByteArray, rounds: Long): ByteArray {
        require(seed.size == 32 && rounds in 0..1_000_000_000L) { "Unusual key settings in this file" }
        val zeros = ByteArray(64 * 1024)
        fun half(start: ByteArray): ByteArray {
            var block = start
            val c = Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(seed, "AES"), IvParameterSpec(start)) }
            var left = rounds * 16
            val out = ByteArray(zeros.size + 16)
            while (left > 0) {
                val n = c.update(zeros, 0, minOf(left, zeros.size.toLong()).toInt(), out)
                block = out.copyOfRange(n - 16, n)
                left -= n
            }
            return block
        }
        return sha256(half(key.copyOf(16)) + half(key.copyOfRange(16, 32)))
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun sha512(b: ByteArray) = MessageDigest.getInstance("SHA-512").digest(b)
    private fun hmac(key: ByteArray, b: ByteArray) =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(b) }
}
