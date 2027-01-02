// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import kotlin.random.Random

private fun eq(want: Any?, got: Any?, what: String) = check(want == got) { "$what: expected $want, got $got" }
private fun fails(what: String, f: () -> Unit) = check(runCatching(f).isFailure) { "$what should fail" }

private class FakeDevice(private val k: ByteArray) : DeviceKey {
    override fun mix(code: ByteArray) = SealedFile.hmac(k, code)
}

private fun calc() {
    val cases = mapOf(
        "0.1+0.2" to "0.3", "2+3×4" to "14", "(2+3)×4" to "20", "200+10%" to "220", "200-10%" to "180",
        "200×10%" to "20", "50%" to "0.5", "1÷3" to "0.33333333333333", "1÷3×3" to "1", "-5+2" to "-3",
        "2×-3" to "-6", "2(3+4)" to "14", "(2+3" to "5", "12345678" to "12345678", "007" to "7", "10-10" to "0",
        "9999999999999999+1" to "10000000000000000", ".5+.5" to "1", "5−2" to "3", "8/2*3" to "12",
        "1÷0" to null, "2+" to null, ")(" to null, "" to null, "1.2.3" to null, "abc" to null, "." to null,
        "1".repeat(201) to null, "(".repeat(200) to null,
    )
    for ((e, want) in cases) eq(want, CalcEngine.evaluate(e), "'$e'")
    check(CalcEngine.evaluate("9".repeat(40) + "×" + "9".repeat(40))!!.contains("E+")) { "huge numbers" }
}

private fun gate() {
    for (s in listOf("12345678", "1234567890123456")) check(CodeGate.isCandidate(s)) { s }
    for (s in listOf("1234567", "12345678901234567", "1234+5678", "12345678.0", "1234 5678", "١٢٣٤٥٦٧٨", ""))
        check(!CodeGate.isCandidate(s)) { s }
    eq(listOf(0L, 0L, 1_000L, 2_000L, 32_000L, 60_000L, 60_000L),
        listOf(0, 4, 5, 6, 10, 11, 100_000).map(CodeGate::waitMs), "waits")
}

private fun sealed(tmp: File) {
    val key = Random(1).nextBytes(32)
    val f = File(tmp, "s")
    for (size in listOf(0, 1, 65_536, 65_537, 131_072, 200_000)) {
        val data = Random(size).nextBytes(size)
        f.outputStream().use { eq(size.toLong(), SealedFile.seal(key, ByteArrayInputStream(data), it), "sealed size") }
        val out = ByteArrayOutputStream()
        eq(size.toLong(), SealedFile.open(key, f, out), "opened size")
        check(out.toByteArray().contentEquals(data)) { "round trip $size" }
        fails("wrong key $size") { SealedFile.open(Random(2).nextBytes(32), f, ByteArrayOutputStream()) }
    }
    val data = Random(200_000).nextBytes(200_000)
    SealedFile.Reader(key, f).use { r ->
        val buf = ByteArray(1_000)
        eq(1_000, r.readAt(65_000, buf, 0, 1_000), "border read")
        check(buf.contentEquals(data.copyOfRange(65_000, 66_000))) { "border bytes" }
        eq(10, r.readAt(199_990, buf, 5, 100), "end read")
        eq(-1, r.readAt(200_000, buf, 0, 1), "past the end")
    }
    val good = f.readBytes()
    val step = 65_536 + 16
    fun damaged(what: String, b: ByteArray) {
        f.writeBytes(b)
        fails(what) { SealedFile.open(key, f, ByteArrayOutputStream()) }
    }
    damaged("cut at a chunk border", good.copyOf(20 + 2 * step))
    damaged("cut inside a chunk", good.copyOf(good.size - 1))
    damaged("header only", good.copyOf(20))
    damaged("empty file", ByteArray(0))
    damaged("extra bytes", good + ByteArray(3))
    damaged("one flipped bit", good.copyOf().also { it[100_000] = (it[100_000].toInt() xor 1).toByte() })
    damaged("swapped chunks", good.copyOfRange(0, 20) + good.copyOfRange(20 + step, 20 + 2 * step) +
        good.copyOfRange(20, 20 + step) + good.copyOfRange(20 + 2 * step, good.size))
}

private fun store(tmp: File) {
    val device = FakeDevice(Random(3).nextBytes(32))
    fun new(name: String, d: DeviceKey = device) = VaultStore(File(tmp, name), d, 1_000)
    val s = new("v")
    eq(null, s.open("12345678"), "no vault yet")
    fails("short code") { s.create("1234567", null) }
    fails("same codes") { s.create("12345678", "12345678") }
    check(!s.exists()) { "a refused setup must leave nothing" }
    s.create("12345678", "87654321")
    fails("second setup") { s.create("11111111", null) }

    val main = s.open("12345678")!!
    val decoy = s.open("87654321")!!
    check(!main.isDecoy && decoy.isDecoy) { "roles" }
    eq(null, s.open("12345679"), "wrong code")
    eq(null, new("v", FakeDevice(Random(4).nextBytes(32))).open("12345678"), "right code on another phone")

    val photo = Random(5).nextBytes(150_000)
    val item = main.add("photo.jpg", "image/jpeg", ByteArrayInputStream(photo), 42)
    eq(150_000L, item.size, "size")
    eq(0, decoy.items().size, "decoy must not see the photo")
    fails("decoy reading the photo") { decoy.read(item, ByteArrayOutputStream()) }
    decoy.add("cat.png", "image/png", ByteArrayInputStream(byteArrayOf(1, 2, 3)))

    val names = File(tmp, "v").list()!!.toSet()
    fails("a source that breaks") {
        main.add("x", "y", object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 70_000) 1 else throw IOException("gone")
        })
    }
    eq(names, File(tmp, "v").list()!!.toSet(), "files after a broken import")
    eq(listOf(item), main.items(), "list after a broken import")

    main.rename(item, "new name")
    main.lock()
    fails("reading while locked") { main.read(item, ByteArrayOutputStream()) }
    val again = s.open("12345678")!!
    eq("new name", again.items().single().name, "renamed")
    val out = ByteArrayOutputStream()
    again.read(again.items().single(), out)
    check(out.toByteArray().contentEquals(photo)) { "photo after opening again" }
    check(File(tmp, "v").listFiles()!!.none { f -> f.readBytes().toString(Charsets.ISO_8859_1).contains("photo.jpg") })

    File(tmp, "v/abc.part").writeText("half")
    s.removeUnfinished()
    eq(names, File(tmp, "v").list()!!.toSet(), "only the unfinished file goes")
    again.remove(again.items().single())
    eq(0, s.open("12345678")!!.items().size, "removed")
    eq("cat.png", s.open("87654321")!!.items().single().name, "decoy untouched")

    val plain = new("plain").also { it.create("12345678", null) }
    val both = new("both").also { it.create("12345678", "87654321") }
    check(plain.open("12345678") != null && both.open("12345678") != null)
    fun sizes(n: String) = File(tmp, n).listFiles()!!.map { it.length() }.sorted()
    eq(sizes("both"), sizes("plain"), "a decoy must not show in the files")

    s.destroy()
    check(!File(tmp, "v").exists() && s.open("12345678") == null) { "destroy" }
}

private fun backup(tmp: File) {
    fun vault(n: String): Vault {
        val s = VaultStore(File(tmp, n), FakeDevice(n.toByteArray()), 1_000)
        s.create("12345678", null)
        return s.open("12345678")!!
    }
    val from = vault("from")
    val files = mapOf("empty" to ByteArray(0), "note.txt" to "hello".toByteArray(), "video" to Random(9).nextBytes(300_000))
    for ((n, b) in files) from.add(n, "a/b", ByteArrayInputStream(b), 7)
    val pass = "a long passphrase"
    fails("short passphrase") { VaultBackup.write(from, "short", ByteArrayOutputStream()) }
    val blob = ByteArrayOutputStream().also { VaultBackup.write(from, pass, it) }.toByteArray()

    val to = vault("to")
    val dir = File(tmp, "to")
    val before = dir.list()!!.toSet()
    fun refused(what: String, p: String, b: ByteArray) {
        fails(what) { VaultBackup.restore(to, p, ByteArrayInputStream(b), dir) }
        eq(0, to.items().size, "$what: list")
        eq(before, dir.list()!!.toSet(), "$what: files")
    }
    refused("wrong passphrase", "another passphrase", blob)
    refused("cut backup", pass, blob.copyOf(blob.size - 5))
    refused("not a backup", pass, ByteArray(100))
    refused("damage in the middle", pass, blob.copyOf().also { it[200_000] = (it[200_000].toInt() xor 1).toByte() })

    fun sealPayload(payload: ByteArray): ByteArray {
        val salt = VaultStore.random(16)
        val spec = javax.crypto.spec.PBEKeySpec(pass.toCharArray(), salt, 600_000, 256)
        val k = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        val out = ByteArrayOutputStream()
        out.write("KCB1".toByteArray(Charsets.US_ASCII))
        out.write(salt)
        SealedFile.seal(k, ByteArrayInputStream(payload), out)
        k.fill(0)
        return out.toByteArray()
    }
    fun payloadBytes(write: (java.io.DataOutputStream) -> Unit) =
        ByteArrayOutputStream().also { java.io.DataOutputStream(it).use(write) }.toByteArray()
    refused("negative item count", pass, sealPayload(payloadBytes { it.writeInt(-1) }))
    refused("negative item size", pass, sealPayload(payloadBytes {
        it.writeInt(1); it.writeUTF("a"); it.writeUTF("text/plain"); it.writeLong(-5); it.writeLong(1)
    }))
    refused("trailing bytes", pass, sealPayload(payloadBytes { it.writeInt(0); it.writeByte(42) }))

    eq(3, VaultBackup.restore(to, pass, ByteArrayInputStream(blob), dir), "restored")
    for (i in to.items()) {
        val out = ByteArrayOutputStream()
        to.read(i, out)
        check(out.toByteArray().contentEquals(files[i.name]!!) && i.addedAt == 7L) { "restored ${i.name}" }
    }
}

fun main() {
    val tmp = Files.createTempDirectory("calc").toFile()
    try {
        calc(); gate(); sealed(tmp); store(tmp); backup(tmp)
    } finally {
        tmp.deleteRecursively()
    }
    println("CalculatorCoreTest OK")
}
