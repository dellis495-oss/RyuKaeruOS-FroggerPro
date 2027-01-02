// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A number that is never used twice. */
class Id(val bytes: ByteArray) {
    init { require(bytes.size == 16) }
    override fun equals(other: Any?) = other is Id && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = bytes.joinToString("") { "%02x".format(it) }
    companion object {
        fun of(hex: String) = Id(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }
}

enum class Kind { PHOTO, VOICE }

/** Everything two phones say to each other. [seconds]: erased this long after it was read, 0 for never. */
sealed class Said {
    class Ask(val name: String, val host: String, val key: ByteArray, val door: ByteArray) : Said()
    class Accept(val name: String) : Said()
    class Text(val id: Id, val at: Long, val seconds: Int, val text: String) : Said()
    class File(val id: Id, val at: Long, val seconds: Int, val kind: Kind, val size: Long, val sha256: ByteArray) : Said()
    class Piece(val id: Id, val from: Long, val data: ByteArray) : Said()
    class Seen(val ids: List<Id>) : Said()
    /** That was all from me. Now you: bring what waits for me, on this same line. */
    object Turn : Said()
    /** Answer: stored for good. */
    class Got(val id: Id) : Said()
    /** Answer: this much of the file is already here. */
    class Have(val id: Id, val bytes: Long) : Said()
    /** Answer: will not be taken, asking again is pointless. */
    class No(val id: Id) : Said()
}

object Wire {
    const val PIECE = 32 * 1024
    const val MAX_TEXT = 16 * 1024
    const val MAX_FILE = 20L * 1024 * 1024
    private const val MAX_NAME = 160
    private const val MAX_FRAME = PIECE + 64
    val NONE = Id(ByteArray(16))

    fun write(out: OutputStream, said: Said) {
        val body = ByteArrayOutputStream()
        val type = DataOutputStream(body).put(said)
        require(body.size() <= MAX_FRAME) { "too big" }
        DataOutputStream(out).run { writeInt(body.size()); writeByte(type); write(body.toByteArray()); flush() }
    }

    /** Null when the other side hung up between two messages. */
    fun read(input: InputStream): Said? {
        val first = input.read()
        if (first < 0) return null
        val d = DataInputStream(input)
        val size = (first shl 24) or (d.readUnsignedByte() shl 16) or (d.readUnsignedByte() shl 8) or d.readUnsignedByte()
        if (size !in 0..MAX_FRAME) throw IOException("bad size")
        val type = d.readUnsignedByte()
        val body = DataInputStream(ByteArrayInputStream(ByteArray(size).also { d.readFully(it) }))
        val said = try { body.take(type) } catch (e: IllegalArgumentException) { throw IOException("bad message", e) }
        if (body.read() >= 0) throw IOException("bad message")
        return said
    }

    private fun DataOutputStream.text(s: String, max: Int) { val b = s.toByteArray(); require(b.size <= max) { "too long" }; writeInt(b.size); write(b) }
    private fun DataOutputStream.put(s: Said): Int = when (s) {
        is Said.Ask -> { text(s.name, MAX_NAME); write(Base32.decode(s.host)!!); write(s.key); write(s.door); 1 }
        is Said.Accept -> { text(s.name, MAX_NAME); 2 }
        is Said.Text -> { write(s.id.bytes); writeLong(s.at); writeInt(s.seconds); text(s.text, MAX_TEXT); 3 }
        is Said.File -> { write(s.id.bytes); writeLong(s.at); writeInt(s.seconds); writeByte(s.kind.ordinal); writeLong(s.size); write(s.sha256); 4 }
        is Said.Piece -> { write(s.id.bytes); writeLong(s.from); writeInt(s.data.size); write(s.data); 5 }
        is Said.Seen -> { require(s.ids.size in 1..1000); writeInt(s.ids.size); s.ids.forEach { write(it.bytes) }; 6 }
        is Said.Got -> { write(s.id.bytes); 7 }
        is Said.Have -> { write(s.id.bytes); writeLong(s.bytes); 8 }
        is Said.No -> { write(s.id.bytes); 9 }
        Said.Turn -> 10
    }

    private fun DataInputStream.bytes(n: Int, max: Int = n): ByteArray { require(n in 0..max); return ByteArray(n).also { readFully(it) } }
    private fun DataInputStream.text(max: Int): String =
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes(readInt(), max))).toString()
    private fun DataInputStream.id() = Id(bytes(16))
    private fun DataInputStream.seconds() = readInt().also { require(it in 0..366 * 86_400) }
    private fun DataInputStream.take(type: Int): Said = when (type) {
        1 -> Said.Ask(text(MAX_NAME), Base32.encode(bytes(35)).also { require(Invite.isHost(it)) }, bytes(32), bytes(32))
        2 -> Said.Accept(text(MAX_NAME))
        3 -> Said.Text(id(), readLong(), seconds(), text(MAX_TEXT))
        4 -> Said.File(id(), readLong(), seconds(), Kind.entries.getOrNull(readUnsignedByte()) ?: throw IOException("bad kind"),
            readLong().also { require(it in 1..MAX_FILE) }, bytes(32))
        5 -> Said.Piece(id(), readLong().also { require(it in 0..MAX_FILE) }, bytes(readInt(), PIECE))
        6 -> Said.Seen(List(readInt().also { require(it in 1..1000) }) { id() })
        7 -> Said.Got(id())
        8 -> Said.Have(id(), readLong().also { require(it in 0..MAX_FILE) })
        9 -> Said.No(id())
        10 -> Said.Turn
        else -> throw IOException("unknown message")
    }
}
