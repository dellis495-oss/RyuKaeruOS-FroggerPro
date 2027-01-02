// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo.core

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * One call. Tor already encrypts it and makes sure that the called phone is the right one. What is left is
 * to prove who calls: both know a secret that only these two share, and only its fingerprint over a fresh
 * random number goes over the line.
 */
object Talk {
    private val random = SecureRandom()
    fun secret() = ByteArray(32).also(random::nextBytes)
    fun id() = Id(ByteArray(16).also(random::nextBytes))

    private fun proof(key: ByteArray, what: String, host: String, number: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal("kaeru-echo 1 $what $host ".toByteArray() + number) }

    /** Takes a call to [host], our own address. Returns when the other side hangs up. */
    fun answer(input: InputStream, out: OutputStream, host: String, desk: Desk) {
        val number = secret()
        out.write(number); out.flush()
        val given = ByteArray(32).also { DataInputStream(input).readFully(it) }
        // Every secret is tried, so that the time it takes says nothing. Strangers hear nothing more.
        var who: Caller? = null
        for (c in desk.callers()) if (MessageDigest.isEqual(proof(c.key, "call", host, number), given)) who = c
        val caller = who ?: return
        out.write(proof(caller.key, "answer", host, number)); out.flush()
        listen(input, out, caller, desk, true)
    }

    /** Takes what the other side says until it hangs up. [turns]: it may hand the word to us. */
    private fun listen(input: InputStream, out: OutputStream, caller: Caller, desk: Desk, turns: Boolean) {
        while (true) {
            val said = Wire.read(input) ?: return
            val answer = if (caller.invited) {
                // Whoever was not accepted yet can do nothing but ask.
                if (said is Said.Ask && desk.asked(caller.who, said)) Said.Got(Wire.NONE) else return
            } else when (said) {
                is Said.Accept -> { desk.accepted(caller.who, said.name); Said.Got(Wire.NONE) }
                is Said.Text -> if (desk.text(caller.who, said)) Said.Got(said.id) else Said.No(said.id)
                is Said.File -> when (val have = desk.file(caller.who, said)) {
                    null -> Said.No(said.id)
                    said.size -> Said.Got(said.id)
                    else -> Said.Have(said.id, have)
                }
                is Said.Piece -> when (desk.piece(caller.who, said)) {
                    Desk.Piece.MORE -> Said.Have(said.id, said.from + said.data.size)
                    Desk.Piece.DONE -> Said.Got(said.id)
                    Desk.Piece.BAD -> Said.No(said.id)
                }
                is Said.Seen -> { desk.seen(caller.who, said.ids); Said.Got(Wire.NONE) }
                // A repeated question from someone who is a contact by now.
                is Said.Ask -> Said.Got(Wire.NONE)
                Said.Turn -> {
                    if (!turns) throw IOException("unexpected turn")
                    Wire.write(out, Said.Got(Wire.NONE))
                    desk.turn(caller.who, Line(input, out))
                    return
                }
                is Said.Got, is Said.Have, is Said.No -> throw IOException("unexpected answer")
            }
            Wire.write(out, answer)
        }
    }

    /** Our side of a call to [host]. */
    class Call(input: InputStream, out: OutputStream, host: String, private val key: ByteArray) : Line(input, out) {
        init {
            val d = DataInputStream(input)
            val number = ByteArray(32).also { d.readFully(it) }
            out.write(proof(key, "call", host, number)); out.flush()
            val given = ByteArray(32).also { d.readFully(it) }
            if (!MessageDigest.isEqual(given, proof(key, "answer", host, number))) throw IOException("wrong phone")
        }

        /** Hands the word to the other phone and takes what waited there. */
        fun listen(who: String, desk: Desk) { tell(Said.Turn); listen(input, out, Caller(who, key, false), desk, false) }
    }

    /** The side that brings something. Who is at the other end is proven already. */
    open class Line internal constructor(protected val input: InputStream, protected val out: OutputStream) {
        private fun say(said: Said): Said { Wire.write(out, said); return Wire.read(input) ?: throw IOException("hung up") }

        /** For [Said.Ask], [Said.Accept], [Said.Seen] and [Said.Turn]. Returning means that the other phone has it. */
        fun tell(said: Said) { if ((say(said) as? Said.Got)?.id != Wire.NONE) throw IOException("unexpected answer") }

        /** True: stored on the other phone. False: refused for good. */
        fun text(text: Said.Text) = end(say(text), text.id) ?: throw IOException("unexpected answer")

        /** Like [text]. [read] gives up to [Wire.PIECE] bytes from a place in the file. */
        fun file(file: Said.File, read: (Long) -> ByteArray): Boolean {
            var answer = say(file)
            var last = -1L
            while (true) {
                end(answer, file.id)?.let { return it }
                val from = (answer as? Said.Have)?.takeIf { it.id == file.id }?.bytes ?: throw IOException("unexpected answer")
                // It has to move on, or a broken phone could keep us here forever.
                if (from <= last || from >= file.size) throw IOException("unexpected answer")
                last = from
                val data = read(from)
                if (data.isEmpty() || from + data.size > file.size) throw IOException("the file changed")
                answer = say(Said.Piece(file.id, from, data))
            }
        }

        private fun end(answer: Said, id: Id) = when {
            answer is Said.Got && answer.id == id -> true
            answer is Said.No && answer.id == id -> false
            else -> null
        }
    }
}

class Caller(val who: String, val key: ByteArray, val invited: Boolean)

/** What the phone does with a call. Everything has to be stored for good before it returns. */
interface Desk {
    enum class Piece { MORE, DONE, BAD }

    fun callers(): List<Caller>
    /** False when this invite was already used by someone else. */
    fun asked(who: String, ask: Said.Ask): Boolean
    fun accepted(who: String, name: String)
    /** True also when it is here already. False: not wanted. */
    fun text(who: String, text: Said.Text): Boolean
    /** How much is here already, all of it included. Null: not wanted. */
    fun file(who: String, file: Said.File): Long?
    fun piece(who: String, piece: Said.Piece): Piece
    fun seen(who: String, ids: List<Id>)
    /** The time to bring them what waits here. */
    fun turn(who: String, line: Talk.Line)
}
