// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The databases in data/ were written by pykeepass and Aegis, so this does not test the reader against itself.
package org.froggerpro.pass.core

import java.io.File

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun data(name: String) = File(System.getProperty("pass.data")!!, name).readBytes()
private inline fun <reified T : Throwable> fails(what: String, block: () -> Unit) {
    val e = runCatching(block).exceptionOrNull()
    check(e is T) { "$what: expected ${T::class.java.simpleName}, got $e" }
}

private val REF_ARGON = mapOf(
    intArrayOf(Argon2.ID, 1, 1, 64) to "2a8bf2c64a9623c36221b9d54ec1c91ad59d6b4edac54aa825522e3e8b6a2027",
    intArrayOf(Argon2.ID, 3, 4, 1024) to "b9c3d35cf58155992688ca79cb839bc467a84fc676969b7b92772163a7ba3355",
    intArrayOf(Argon2.ID, 2, 2, 4096) to "21229564c1ba0e65a2eead2914caf1277853aacb7a3379ea4dbfdb7143f4eb8f",
    intArrayOf(Argon2.D, 1, 1, 8) to "77537cc7d927c9b2b1925c5469f52eb10106eb7d88585f1e0f53f46f36856976",
    intArrayOf(Argon2.D, 3, 4, 1024) to "ad0ea8222efac02bd12b8f0fd939b01979442d941a991b1186d517992d8390ed",
    intArrayOf(Argon2.D, 2, 3, 2500) to "23d830e0b590de21bfeccaef864a31024605cd4e6efe7a44dcf2e9541fc1216b",
)
private const val REF_SCRYPT = "4f2c2a6104b12e0c6e8c68f18654c503092d880124c2c3430a48c183e0b52abc748f26e1ba03c1e0dced2bb4d77a4dd54019c106508a8ee049491e20be292861973df0d6968f"
private const val REF_BLAKE = "d09af16bfe6782ea2b874e68870643631c859f61f54fb51f15fb1d6f9098fb03d424bb362a34d2db0d600634ead81715"

fun main() {
    // Argon2, scrypt and Blake2b against Python's cryptography and hashlib and the argon2 program.
    fun argon(type: Int, t: Long, lanes: Int, m: Long, v: Int = 0x13) =
        hex(Argon2.derive(type, "password".toByteArray(), "somesalt12345678".toByteArray(), t, m, lanes, v))
    REF_ARGON.forEach { (c, want) -> check(argon(c[0], c[1].toLong(), c[2], c[3].toLong()) == want) { "argon2 ${c.toList()}" } }
    check(argon(Argon2.D, 2, 2, 256, 0x10) == "60a488211816b03524dbd078f076616b276d0fc2aa330b48df2e792dc2273e52") { "argon2d version 1.0" }
    check(hex(Scrypt.derive("pw".toByteArray(), "salt".toByteArray(), 1024, 8, 2, 70)) == REF_SCRYPT) { "scrypt" }
    check(hex(Blake2b.hash(ByteArray(200) { 'x'.code.toByte() }, 48)) == REF_BLAKE) { "blake2b" }

    for (name in listOf("test3", "test4_aes", "test4_aeskdf", "test4_chacha20", "test4_argon2id")) {
        val file = data("$name.kdbx")
        check(ImportFile.needsPassword(file)) { name }
        val got = ImportFile.read(file, "schlüssel")
        check(got.entries.map { it.title }.toSet() == setOf("Shop & Co", "Second")) { "$name: ${got.entries.map { it.title }}" } // not the deleted one
        val shop = got.entries.first { it.title == "Shop & Co" }
        check(shop.username == "anna" && shop.password == "p@ss <ü> 1" && shop.url == "https://shop.example.com") { "$name: $shop" }
        check(shop.group == "Bänk" && "app:com.example.shop" in shop.tags && "a" in shop.tags) { "$name: ${shop.group} ${shop.tags}" }
        check(shop.notes == "line1\nPIN: 1234") { "$name: ${shop.notes}" }
        check(Totp.parseOtpAuth(shop.totpUri).secret == "JBSWY3DPEHPK3PXP")
        val second = got.entries.first { it.title == "Second" }
        check(second.password == "second-pw")
        check(Totp.parseOtpAuth(second.totpUri).run { digits == 8 && period == 60 }) { "$name: ${second.totpUri}" }
        fails<WrongImportPassword>("$name wrong password") { ImportFile.read(file, "nope") }
        fails<Exception>("$name cut off") { ImportFile.read(file.copyOf(file.size / 2), "schlüssel") }
        val bent = file.copyOf().also { it[it.size * 3 / 4] = (it[it.size * 3 / 4].toInt() xor 1).toByte() }
        fails<Exception>("$name damaged") { ImportFile.read(bent, "schlüssel") }
    }
    fails<IllegalArgumentException>("twofish") { ImportFile.read(data("test4_twofish.kdbx"), "schlüssel") }

    val plain = data("aegis_plain.json")
    val secret = data("aegis_encrypted.json")
    check(!ImportFile.needsPassword(plain) && ImportFile.needsPassword(secret))
    val a = ImportFile.read(plain)
    check(a.entries.map { it.title } == listOf("Deno", "SPDX", "Airbnb")) { a.entries.toString() }
    check(a.notes.single().let { "Issuu" in it && "Boeing" in it }) { a.notes.toString() }
    check(Totp.parseOtpAuth(a.entries[1].totpUri).run { algorithm == "SHA256" && account == "James" })
    val b = ImportFile.read(secret, "test")
    check(b.entries.map { it.title to it.totpUri } == a.entries.map { it.title to it.totpUri }) { b.entries.toString() }
    fails<WrongImportPassword>("aegis wrong password") { ImportFile.read(secret, "nope") }

    val csv = "title,username,password\nMail,me,pw\n".toByteArray()
    val vault = ImportFile.read(csv).entries.fold(PassVault()) { v, e -> v.upsert(e) }
    check(ImportFile.missing(vault, ImportFile.read(csv).entries).isEmpty()) { "importing twice" }
    fails<IllegalArgumentException>("other json") { ImportFile.read("{\"a\":1}".toByteArray()) }
    println("import files: ok")
}
