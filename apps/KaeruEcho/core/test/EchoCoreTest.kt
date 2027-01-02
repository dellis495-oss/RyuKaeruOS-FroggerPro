// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.random.Random

private val HOST = Base32.encode(Random(1).nextBytes(34) + 3)
private val OTHER = Base32.encode(Random(2).nextBytes(34) + 3)

private class Memory(var list: List<Caller>) : Desk {
    val texts = mutableListOf<String>(); val known = mutableSetOf<Id>(); val seen = mutableListOf<Id>()
    val files = mutableMapOf<Id, ByteArrayOutputStream>(); val about = mutableMapOf<Id, Said.File>()
    var ask: Said.Ask? = null; var accepted: String? = null; var pieces = 0; var breakAfter = -1
    override fun callers() = list
    override fun asked(who: String, ask: Said.Ask): Boolean {
        this.ask?.let { return it.host == ask.host && it.key.contentEquals(ask.key) }
        this.ask = ask; return true
    }
    override fun accepted(who: String, name: String) { accepted = name }
    override fun text(who: String, text: Said.Text): Boolean { if (text.text == "unwanted") return false; if (known.add(text.id)) texts += text.text; return true }
    override fun file(who: String, file: Said.File): Long? { about[file.id] = file; return files.getOrPut(file.id) { ByteArrayOutputStream() }.size().toLong() }
    override fun piece(who: String, piece: Said.Piece): Desk.Piece {
        if (pieces++ == breakAfter) throw IOException("line broke")
        val f = about[piece.id] ?: return Desk.Piece.BAD; val b = files.getValue(piece.id)
        if (piece.from != b.size().toLong() || b.size() + piece.data.size > f.size) return Desk.Piece.BAD
        b.write(piece.data)
        if (b.size() < f.size) return Desk.Piece.MORE
        return if (sha(b.toByteArray()).contentEquals(f.sha256)) Desk.Piece.DONE else Desk.Piece.BAD
    }
    override fun seen(who: String, ids: List<Id>) { seen += ids }
    var onTurn: Talk.Line.() -> Unit = {}
    override fun turn(who: String, line: Talk.Line) { check(who == "f"); line.onTurn() }
}

private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

/** A real connection on this computer; [answering] runs on the called side. */
private fun call(answering: (InputStream, OutputStream) -> Unit, calling: (InputStream, OutputStream) -> Unit) {
    ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        val t = thread { server.accept().use { s -> s.soTimeout = 5000; try { answering(s.inputStream, s.outputStream) } catch (_: IOException) {} } }
        Socket(server.inetAddress, server.localPort).use { s -> s.soTimeout = 5000; calling(s.inputStream, s.outputStream) }
        t.join(6000); check(!t.isAlive) { "the called side hangs" }
    }
}
private fun call(desk: Desk, key: ByteArray, host: String = HOST, run: Talk.Call.() -> Unit) =
    call({ i, o -> Talk.answer(i, o, HOST, desk) }) { i, o -> Talk.Call(i, o, host, key).run() }
private fun fails(what: String, run: () -> Unit) { try { run() } catch (_: IOException) { return } catch (_: IllegalArgumentException) { return }; error("should fail: $what") }

private fun frame(type: Int, body: ByteArray, size: Int = body.size) =
    ByteArrayOutputStream().also { o -> DataOutputStream(o).run { writeInt(size); writeByte(type); write(body) } }.toByteArray()

fun main() {
    // Invites
    val invite = Invite(HOST, Talk.secret(), Talk.secret())
    val back = Invite.parse(" ${invite.text()}\n")!!
    check(back.host == HOST && back.key.contentEquals(invite.key) && back.door.contentEquals(invite.door))
    for (bad in listOf("", "kaeruecho:", "https://a.b", invite.text().dropLast(2), invite.text() + "AAAA", invite.text().replace("kaeruecho:A", "kaeruecho:B"), "kaeruecho:" + "A".repeat(134), "kaeruecho:" + "!".repeat(134)))
        check(Invite.parse(bad) == null) { bad }
    check(!Invite.isHost(HOST.uppercase()) && !Invite.isHost(HOST.dropLast(1)) && !Invite.isHost(Base32.encode(ByteArray(35))))
    for (n in 0..40) Random(n).nextBytes(n).let { b -> check(Base32.decode(Base32.encode(b)).contentEquals(b)) { "base32 $n" } }

    // Every message survives the way through the wire
    val id = Talk.id()
    val all = listOf(Said.Ask("Ä 🐸", HOST, Talk.secret(), Talk.secret()), Said.Accept(""), Said.Text(id, 5, 60, "hé\u0000\n"), Said.File(id, 6, 0, Kind.VOICE, 7, sha(byteArrayOf())),
        Said.Piece(id, 9, ByteArray(Wire.PIECE) { it.toByte() }), Said.Seen(listOf(id, Talk.id())), Said.Got(id), Said.Have(id, 3), Said.No(id), Said.Turn)
    val line = ByteArrayOutputStream().also { o -> all.forEach { Wire.write(o, it) } }.toByteArray()
    ByteArrayInputStream(line).let { i ->
        for (want in all) { val got = Wire.read(i)!!; val a = ByteArrayOutputStream(); val b = ByteArrayOutputStream(); Wire.write(a, want); Wire.write(b, got); check(a.toByteArray().contentEquals(b.toByteArray())) }
        check(Wire.read(i) == null)
    }
    check(Id.of(id.toString()) == id)

    // Cut off, oversized, broken
    for (cut in 1 until 60) fails("cut at $cut") { Wire.read(ByteArrayInputStream(line.copyOf(cut))) }
    for ((what, b) in mapOf("huge" to frame(3, ByteArray(0), Int.MAX_VALUE), "negative" to frame(3, ByteArray(0), -1), "unknown type" to frame(99, ByteArray(0)), "rest" to frame(7, ByteArray(17)),
        "short" to frame(7, ByteArray(15)), "not text" to frame(2, byteArrayOf(0, 0, 0, 1, -1)), "long name" to frame(2, byteArrayOf(0, 0, 1, 0) + ByteArray(256)), "no ids" to frame(6, ByteArray(4)),
        "many ids" to frame(6, byteArrayOf(127, -1, -1, -1)), "zero file" to frame(4, ByteArray(16 + 8 + 4 + 1 + 8 + 32)), "text size" to frame(3, ByteArray(28) + byteArrayOf(-1, -1, -1, -1))))
        fails(what) { Wire.read(ByteArrayInputStream(b)) }
    val r = Random(7)
    repeat(20_000) { val b = line.clone(); repeat(1 + r.nextInt(4)) { b[r.nextInt(300)] = r.nextInt().toByte() }; val i = ByteArrayInputStream(b); try { while (Wire.read(i) != null) Unit } catch (_: IOException) {} }
    fails("long text") { Wire.write(ByteArrayOutputStream(), Said.Text(id, 0, 0, "x".repeat(Wire.MAX_TEXT + 1))) }

    // A friend writes; a repeated message is confirmed again and shown once
    val key = Talk.secret(); val guest = Talk.secret()
    val desk = Memory(listOf(Caller("g", guest, true), Caller("f", key, false)))
    val text = Said.Text(Talk.id(), 1, 0, "hello")
    call(desk, key) { check(text(text)); check(text(text)); check(!text(Said.Text(Talk.id(), 1, 0, "unwanted"))); tell(Said.Seen(listOf(text.id))); tell(Said.Accept("Frog")) }
    call(desk, key) { check(text(text)) }
    check(desk.texts == listOf("hello") && desk.seen == listOf(text.id) && desk.accepted == "Frog")

    // What waited at the called phone comes back on the same line
    val home = Memory(emptyList())
    desk.onTurn = { check(text(Said.Text(Talk.id(), 1, 0, "waited"))); check(!text(Said.Text(Talk.id(), 1, 0, "unwanted"))); tell(Said.Seen(listOf(text.id))) }
    call(desk, key) { check(text(text)); listen("g", home) }
    check(home.texts == listOf("waited") && home.seen == listOf(text.id))
    // Nobody hands the word back and forth, and a guest never gets it
    desk.onTurn = { tell(Said.Turn) }
    fails("turn of a turn") { call(desk, key) { listen("g", home) } }
    desk.onTurn = { error("guest got the word") }
    fails("guest turn") { call(desk, guest) { listen("g", home) } }

    // A stranger hears the random number and nothing else
    for (k in listOf(Talk.secret(), ByteArray(32))) fails("stranger") { call(desk, k) { text(Said.Text(Talk.id(), 1, 0, "stranger")) } }
    call({ i, o -> Talk.answer(i, o, HOST, desk) }) { i, o -> i.readNBytes(32); o.write(Random.nextBytes(32)); check(i.read() < 0) { "a stranger got an answer" } }
    // What was said to one phone is worth nothing at another, and not a second time either
    fails("for another phone") { call(desk, key, OTHER) { } }
    var old = ByteArray(0)
    call({ i, o -> o.write(ByteArray(32)); old = i.readNBytes(32) }) { i, o -> fails("no proof") { Talk.Call(i, o, HOST, key) } }
    call({ i, o -> Talk.answer(i, o, HOST, desk) }) { i, o -> i.readNBytes(32); o.write(old); check(i.read() < 0) { "an old proof was taken" } }
    // A wrong phone that only repeats our own proof
    fails("mirror") { call({ i, o -> o.write(ByteArray(32)); o.write(i.readNBytes(32)) }) { i, o -> Talk.Call(i, o, HOST, key) } }

    // With an invite one can only ask, and only one person can
    fails("guest writes") { call(desk, guest) { text(Said.Text(Talk.id(), 1, 0, "guest")) } }
    val ask = Said.Ask("Toad", OTHER, Talk.secret(), Talk.secret())
    call(desk, guest) { tell(ask); tell(ask) }
    fails("second guest") { call(desk, guest) { tell(Said.Ask("Newt", HOST, Talk.secret(), Talk.secret())) } }
    check(desk.ask!!.name == "Toad" && desk.texts == listOf("hello"))

    // A file, broken in the middle, goes on where it stopped
    val data = Random(3).nextBytes(5 * Wire.PIECE + 11)
    val file = Said.File(Talk.id(), 1, 0, Kind.PHOTO, data.size.toLong(), sha(data))
    fun part(from: Long) = data.copyOfRange(from.toInt(), minOf(data.size, from.toInt() + Wire.PIECE))
    desk.breakAfter = 3
    fails("line broke") { call(desk, key) { file(file, ::part) } }
    val before = desk.files.getValue(file.id).size(); check(before == 3 * Wire.PIECE)
    var first = -1L
    call(desk, key) { check(file(file) { if (first < 0) first = it; part(it) }) }
    check(first == before.toLong() && desk.files.getValue(file.id).toByteArray().contentEquals(data))
    call(desk, key) { check(file(file) { error("sent again") }) }
    val wrong = Said.File(Talk.id(), 1, 0, Kind.PHOTO, 10, ByteArray(32))
    call(desk, key) { check(!file(wrong) { ByteArray(10) }) }
    fails("file grew") { call(desk, key) { file(Said.File(Talk.id(), 1, 0, Kind.PHOTO, 10, ByteArray(32))) { ByteArray(11) } } }
    // A phone that never moves on
    fails("endless") { call({ i, o -> o.write(ByteArray(32)); val p = i.readNBytes(32); check(p.size == 32)
        val m = javax.crypto.Mac.getInstance("HmacSHA256"); m.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256")); o.write(m.doFinal("kaeru-echo 1 answer $HOST ".toByteArray() + ByteArray(32)))
        while (Wire.read(i) != null) Wire.write(o, Said.Have(file.id, 0)) }) { i, o -> Talk.Call(i, o, HOST, key).file(file, ::part) } }
    // Hanging up instead of an answer is never "delivered"
    fails("no answer") { call({ i, o -> Talk.answer(i, o, HOST, object : Desk by desk { override fun text(who: String, text: Said.Text): Boolean = throw EOFException() }) }) { i, o -> Talk.Call(i, o, HOST, key).text(text) } }

    // Stored things are locked, can't be swapped, and survive a crash in the middle of writing
    val sealed = Sealed(Talk.secret())
    check(sealed.open("a", sealed.close("a", byteArrayOf(1, 2))).contentEquals(byteArrayOf(1, 2)) && sealed.open("a", sealed.close("a", ByteArray(0))).isEmpty())
    fun locked(run: () -> Unit) { try { run() } catch (_: java.security.GeneralSecurityException) { return }; error("opened") }
    locked { sealed.open("b", sealed.close("a", byteArrayOf(1))) }
    locked { Sealed(Talk.secret()).open("a", sealed.close("a", byteArrayOf(1))) }
    val place = java.io.File.createTempFile("echo", null)
    try {
        val stored = SealedFile(sealed, place, "n")
        check(stored.size == 0L)
        for (at in 0 until data.size step Wire.PIECE) stored.append(part(at.toLong()))
        check(stored.size == data.size.toLong() && stored.all().contentEquals(data) && stored.sha256().contentEquals(file.sha256))
        check(stored.read(2L * Wire.PIECE).contentEquals(part(2L * Wire.PIECE)))
        check(!place.readBytes().let { b -> (0 until b.size - 16).any { i -> (0 until 16).all { b[i + it] == data[it] } } }) { "readable" }
        fails("after the end") { stored.append(ByteArray(1)) }
        locked { SealedFile(sealed, place, "other").read(0) }
        stored.dropRest(); check(stored.size == 5L * Wire.PIECE)
        java.io.RandomAccessFile(place, "rw").use { it.setLength(it.length() - 7) }
        stored.dropRest(); check(stored.size == 4L * Wire.PIECE)
        stored.append(part(4L * Wire.PIECE)); stored.append(part(5L * Wire.PIECE)); check(stored.all().contentEquals(data))
    } finally { place.delete() }
    println("EchoCoreTest OK")
}
