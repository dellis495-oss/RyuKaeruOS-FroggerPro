// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64

/** One piece of a picture message: a text, a photo, a contact card. */
class MmsPart(val type: String, val data: ByteArray, val name: String = "", val charset: Int = Mms.UTF8, val id: String = "") {
    val text: String get() = Mms.decode(data, charset)
    val isText get() = type == "text/plain"
}

class MmsMessage(
    val kind: Int,
    val transaction: String = "",
    val from: String = "",
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val subject: String = "",
    /** Seconds since 1970, 0 when the sender gave none. */
    val date: Long = 0,
    val messageId: String = "",
    /** Where a waiting message can be fetched, its size, and until when (seconds since 1970). */
    val location: String = "",
    val size: Long = 0,
    val expires: Long = 0,
    /** Response status after sending, or retrieve status after fetching. 0 when there is none. */
    val status: Int = 0,
    val parts: List<MmsPart> = emptyList(),
)

/**
 * Reads and writes picture messages as the network sends them (OMA MMS encapsulation over WSP).
 * Everything read here comes from strangers: every length is checked against what is really there.
 */
object Mms {
    const val SEND_REQ = 128
    const val SEND_CONF = 129
    const val NOTIFICATION = 130
    const val NOTIFY_RESP = 131
    const val RETRIEVE_CONF = 132

    const val STATUS_OK = 128
    const val RETRIEVED = 129
    const val DEFERRED = 131

    const val UTF8 = 106
    private const val MAX_PARTS = 200
    private const val MAX_DEPTH = 4

    /** WSP's numbers for content types. Only kinds that can matter in a message are named. */
    private val types = mapOf(
        0x00 to "*/*", 0x01 to "text/*", 0x02 to "text/html", 0x03 to "text/plain", 0x06 to "text/x-vCalendar", 0x07 to "text/x-vCard",
        0x0B to "multipart/*", 0x0C to "multipart/mixed", 0x0F to "multipart/alternative", 0x10 to "application/*",
        0x1C to "image/*", 0x1D to "image/gif", 0x1E to "image/jpeg", 0x1F to "image/tiff", 0x20 to "image/png", 0x21 to "image/vnd.wap.wbmp",
        0x22 to "application/vnd.wap.multipart.*", 0x23 to "application/vnd.wap.multipart.mixed",
        0x26 to "application/vnd.wap.multipart.alternative", 0x27 to "application/xml", 0x28 to "text/xml",
        0x33 to "application/vnd.wap.multipart.related", 0x3B to "application/xhtml+xml", 0x3D to "text/css", 0x4F to "audio/*", 0x50 to "video/*",
    )
    private const val RELATED = 0x33

    private val charsets = mapOf(
        3 to "US-ASCII", 4 to "ISO-8859-1", 5 to "ISO-8859-2", 6 to "ISO-8859-3", 7 to "ISO-8859-4", 8 to "ISO-8859-5", 9 to "ISO-8859-6",
        10 to "ISO-8859-7", 11 to "ISO-8859-8", 12 to "ISO-8859-9", 17 to "Shift_JIS", 18 to "EUC-JP", 36 to "EUC-KR", UTF8 to "UTF-8",
        113 to "GBK", 114 to "GB18030", 1000 to "UTF-16BE", 1013 to "UTF-16BE", 1014 to "UTF-16LE", 1015 to "UTF-16", 2025 to "GB2312",
        2026 to "Big5", 2084 to "KOI8-R", 2251 to "windows-1251", 2252 to "windows-1252",
    )

    fun decode(data: ByteArray, charset: Int): String {
        val name = charsets[charset] ?: "UTF-8"
        val set = runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
        return String(data, set).removePrefix("\uFEFF").trimEnd('\u0000')
    }

    // ---- reading ----

    private class Bad(why: String) : Exception(why)

    private class Reader(val b: ByteArray, var at: Int = 0, val end: Int = b.size) {
        val left get() = end - at
        fun peek(): Int = if (at < end) b[at].toInt() and 0xFF else throw Bad("ends early")
        fun byte(): Int = peek().also { at++ }

        fun number(): Int {
            var v = 0L
            repeat(5) {
                val x = byte()
                v = (v shl 7) or (x and 0x7F).toLong()
                if (x and 0x80 == 0) return if (v <= Int.MAX_VALUE) v.toInt() else throw Bad("number too large")
            }
            throw Bad("number too long")
        }

        /** A reader for the next [n] bytes, which are skipped here. */
        fun cut(n: Int): Reader {
            if (n < 0 || n > left) throw Bad("longer than the message")
            return Reader(b, at, at + n).also { at += n }
        }

        fun lengthPrefixed(): Reader {
            val n = byte()
            return cut(if (n == 31) number() else if (n < 31) n else throw Bad("no length"))
        }

        fun rest(): ByteArray = b.copyOfRange(at, end).also { at = end }

        /** Bytes up to the closing zero. The quote that protects special first letters is dropped. */
        fun string(): ByteArray {
            if (left > 0 && (peek() == 0x7F || peek() == 0x22)) at++
            val start = at
            while (at < end && b[at].toInt() != 0) at++
            return b.copyOfRange(start, at).also { if (at < end) at++ }
        }

        fun text() = String(string(), Charsets.UTF_8)

        /** WSP's rule that lets every value be stepped over, also of headers we do not know. */
        fun value(): Reader {
            val first = peek()
            if (first <= 31) return lengthPrefixed()
            val start = at
            if (first >= 0x80) at++ else string()
            return Reader(b, start, at)
        }

        fun integer(): Long {
            val first = byte()
            if (first >= 0x80) return (first and 0x7F).toLong()
            if (first > 8) throw Bad("integer too long")
            var v = 0L
            repeat(first) { v = (v shl 8) or byte().toLong() }
            return v
        }
    }

    /** Text with an optional charset in front of it. [r] holds exactly this value. */
    private fun encoded(raw: Reader): String {
        // value() already removed the length of the long form, so look at what is left.
        if (raw.left == 0) return ""
        val first = raw.peek()
        if (first in 32..127) return raw.text()
        val charset = raw.integer().toInt()
        return decode(raw.string(), charset)
    }

    private fun address(s: String) = s.substringBefore("/TYPE=").trim()

    private class Type(val type: String, val charset: Int, val name: String)

    private fun contentType(r: Reader): Type {
        val first = r.peek()
        if (first >= 0x80) return Type(types[r.byte() and 0x7F] ?: "application/octet-stream", 0, "")
        if (first > 31) return Type(clean(r.text()), 0, "")
        val v = r.lengthPrefixed()
        if (v.left == 0) return Type("application/octet-stream", 0, "")
        val type = if (v.peek() in 32..127) clean(v.text()) else types[v.integer().toInt()] ?: "application/octet-stream"
        var charset = 0
        var name = ""
        runCatching {
            while (v.left > 0) {
                if (v.peek() in 32..127) { v.string(); v.value(); continue }
                when (v.byte()) {
                    0x81 -> charset = if (v.peek() in 32..127) charsetNamed(v.text()) else v.integer().toInt()
                    0x85, 0x97 -> name = v.text()
                    else -> v.value()
                }
            }
        }
        return Type(type, charset, name)
    }

    private fun clean(type: String) = type.substringBefore(';').trim().lowercase().ifEmpty { "application/octet-stream" }
        .let { if (it == "text/x-vcard") "text/x-vCard" else if (it == "image/jpg") "image/jpeg" else it }

    private fun charsetNamed(name: String) = charsets.entries.firstOrNull { it.value.equals(name, true) }?.key ?: 0

    private fun isMultipart(type: String) = type.startsWith("multipart/") || type.startsWith("application/vnd.wap.multipart.")

    private fun parts(r: Reader, depth: Int, out: MutableList<MmsPart>, alternative: Boolean) {
        if (depth > MAX_DEPTH) return
        val count = r.number()
        for (i in 0 until count) {
            if (r.left == 0 || out.size >= MAX_PARTS) return
            val headerSize = r.number()
            val dataSize = r.number()
            val head = r.cut(headerSize)
            val body = r.cut(minOf(dataSize, r.left)) // the last part is often cut short by a byte or two
            val type = contentType(head)
            var name = type.name
            var location = ""
            var id = ""
            var coding = ""
            runCatching {
                while (head.left > 0) {
                    if (head.peek() in 32..127) {
                        val key = head.text()
                        val v = head.value()
                        if (key.equals("Content-Transfer-Encoding", true)) coding = v.text().lowercase()
                        if (key.equals("Content-Location", true)) location = v.text()
                        continue
                    }
                    val key = head.byte()
                    val v = head.value()
                    when (key) {
                        0x8E -> location = v.text()
                        0xC0 -> id = v.text().trim('<', '>')
                        0xC8 -> coding = v.text().lowercase()
                        0xAE, 0xC5 -> if (name.isEmpty()) name = fileName(v)
                    }
                }
            }
            if (isMultipart(type.type)) {
                parts(body, depth + 1, out, type.type.endsWith("alternative"))
            } else {
                val data = when (coding) {
                    "base64" -> runCatching { Base64.getMimeDecoder().decode(body.rest()) }.getOrDefault(ByteArray(0))
                    "quoted-printable" -> quotedPrintable(body.rest())
                    else -> body.rest()
                }
                val charset = if (type.charset != 0) type.charset else UTF8
                out += MmsPart(type.type, data, name.ifEmpty { location }.ifEmpty { id }, charset, id)
            }
            if (alternative) return // the same content in several forms: one is enough
        }
    }

    private fun fileName(v: Reader): String {
        if (v.left == 0) return ""
        if (v.peek() in 32..127) v.string() else v.byte()
        while (v.left > 0) {
            val key = if (v.peek() in 32..127) { v.string(); 0 } else v.byte()
            if (key == 0x86 || key == 0x98) return v.text()
            v.value()
        }
        return ""
    }

    private fun quotedPrintable(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt()
            if (c != '='.code) { out.write(c); i++; continue }
            val hex = if (i + 2 < b.size) String(b, i + 1, 2, Charsets.ISO_8859_1) else ""
            val value = if (hex.all { it.isLetterOrDigit() }) hex.toIntOrNull(16) else null
            when {
                value != null -> { out.write(value); i += 3 }
                hex == "\r\n" -> i += 3
                hex.startsWith("\n") -> i += 2
                else -> { out.write(c); i++ }
            }
        }
        return out.toByteArray()
    }

    /** Null when this is not a message we can use. [now] is in seconds and turns "in 3 days" into a date. */
    fun parse(data: ByteArray, now: Long): MmsMessage? = runCatching {
        val r = Reader(data)
        var kind = 0; var transaction = ""; var from = ""; var subject = ""; var date = 0L; var messageId = ""
        var location = ""; var size = 0L; var expires = 0L; var status = 0
        val to = ArrayList<String>(); val cc = ArrayList<String>(); val parts = ArrayList<MmsPart>()
        while (r.left > 0) {
            if (r.peek() < 0x80) { r.string(); r.value(); continue } // a header spelled out as text
            val key = r.byte()
            if (key == 0x84) {
                val type = contentType(r)
                if (isMultipart(type.type)) parts(r, 0, parts, type.type.endsWith("alternative"))
                else if (r.left > 0) parts += MmsPart(type.type, r.rest(), type.name, if (type.charset != 0) type.charset else UTF8)
                break // the content type is always the last header
            }
            val v = r.value()
            runCatching {
                when (key) {
                    0x8C -> kind = v.byte()
                    0x98 -> transaction = v.text()
                    0x83 -> location = v.text()
                    0x8B -> messageId = v.text()
                    0x85 -> date = longIn(v)
                    0x8E -> size = longIn(v)
                    0x96 -> subject = encoded(v)
                    0x97 -> to += address(encoded(v))
                    0x82 -> cc += address(encoded(v))
                    0x89 -> if (v.byte() == 0x80) from = address(encoded(if (v.left > 0 && v.peek() <= 31) v.lengthPrefixed() else v))
                    0x88 -> { val relative = v.byte() == 0x81; expires = v.integer() + if (relative) now else 0 }
                    0x92, 0x99 -> status = v.byte()
                }
            }
        }
        if (kind == 0) null
        else MmsMessage(kind, transaction, from, to.filter { it.isNotEmpty() }, cc.filter { it.isNotEmpty() }, subject, date, messageId, location, size, expires, status, parts)
    }.getOrNull()

    /** value() gives long numbers without their length, so they are simply all the bytes. */
    private fun longIn(v: Reader): Long {
        if (v.left == 1 && v.peek() >= 0x80) return (v.byte() and 0x7F).toLong()
        if (v.left > 8) throw Bad("integer too long")
        var n = 0L
        while (v.left > 0) n = (n shl 8) or v.byte().toLong()
        return n
    }

    // ---- writing ----

    private class Writer {
        val out = ByteArrayOutputStream()
        fun byte(v: Int) = apply { out.write(v) }
        fun bytes(b: ByteArray) = apply { out.write(b) }

        fun number(v: Int) = apply {
            var shift = 28
            while (shift > 0 && (v ushr shift) == 0) shift -= 7
            while (shift > 0) { byte(((v ushr shift) and 0x7F) or 0x80); shift -= 7 }
            byte(v and 0x7F)
        }

        fun text(s: String) = apply {
            val b = s.replace("\u0000", "").toByteArray()
            if (b.isNotEmpty() && b[0] < 0) byte(0x7F)
            bytes(b).byte(0)
        }

        fun sized(body: Writer) = apply {
            val b = body.out.toByteArray()
            if (b.size < 31) byte(b.size) else byte(31).number(b.size)
            bytes(b)
        }

        fun encodedText(s: String) = sized(Writer().byte(UTF8 or 0x80).text(s))

        fun long(v: Long) = apply {
            val b = generateSequence(v) { it ushr 8 }.takeWhile { it != 0L }.map { it.toByte() }.toList().asReversed().ifEmpty { listOf(0.toByte()) }
            byte(b.size).bytes(b.toByteArray())
        }
    }

    private fun token(text: String) = text.filter { it.isLetterOrDigit() && it.code < 128 || it in "._-" }

    /** A complete message, ready to be sent. Photos must already be free of location and camera details. */
    fun compose(transaction: String, to: List<String>, subject: String, parts: List<MmsPart>, now: Long): ByteArray {
        require(to.isNotEmpty() && parts.isNotEmpty())
        val w = Writer().byte(0x8C).byte(SEND_REQ).byte(0x98).text(transaction).byte(0x8D).byte(0x92)
        w.byte(0x85).long(now)
        w.byte(0x89).byte(1).byte(0x81) // "insert my number"
        for (a in to) w.byte(0x97).text(if ('@' in a) a else "$a/TYPE=PLMN")
        if (subject.isNotEmpty()) w.byte(0x96).encodedText(subject)
        w.byte(0x8A).byte(0x80) // personal
        w.byte(0x88).sized(Writer().byte(0x81).long(7 * 24 * 3600L))
        w.byte(0x8F).byte(0x81).byte(0x86).byte(0x81).byte(0x90).byte(0x81) // normal priority, no reports asked for

        val named = parts.mapIndexed { i, p -> p to "part$i" + extension(p.type) }
        val all = listOf(MmsPart("application/smil", smil(named).toByteArray(), "smil.xml", id = "smil") to "smil.xml") + named
        w.byte(0x84).sized(Writer().byte(RELATED or 0x80).byte(0x8A).text("<smil>").byte(0x89).text("application/smil"))
        w.number(all.size)
        for ((p, name) in all) {
            val code = types.entries.firstOrNull { it.value.equals(p.type, true) }?.key
            val type = Writer()
            if (code != null) type.byte(code or 0x80) else type.text(p.type)
            if (p.isText) type.byte(0x81).byte(UTF8 or 0x80)
            type.byte(0x85).text(name)
            val head = Writer().sized(type).byte(0xC0).byte(0x22).text("<${p.id.ifEmpty { token(name) }}>").byte(0x8E).text(name)
            w.number(head.out.size()).number(p.data.size).bytes(head.out.toByteArray()).bytes(p.data)
        }
        return w.out.toByteArray()
    }

    private fun extension(type: String) = when {
        type == "text/plain" -> ".txt"
        type == "image/jpeg" -> ".jpg"
        type.equals("text/x-vCard", true) -> ".vcf"
        else -> token(type.substringAfter('/')).takeLast(5).let { if (it.isEmpty()) "" else ".$it" }
    }

    private fun smil(parts: List<Pair<MmsPart, String>>): String = buildString {
        append("<smil><head><layout><root-layout/><region id=\"Image\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\" fit=\"meet\"/>")
        append("<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/></layout></head><body>")
        for ((p, name) in parts) {
            val tag = when (p.type.substringBefore('/')) { "image" -> "img"; "video" -> "video"; "audio" -> "audio"; else -> if (p.isText) "text" else "ref" }
            append("<par dur=\"5000ms\"><$tag src=\"$name\"")
            if (tag == "img" || tag == "video") append(" region=\"Image\"") else if (tag == "text") append(" region=\"Text\"")
            append("/></par>")
        }
        append("</body></smil>")
    }

    /** Tells the network that a message arrived, or that it waits until the owner fetches it. No read report is ever allowed. */
    fun notifyResponse(transaction: String, status: Int): ByteArray =
        Writer().byte(0x8C).byte(NOTIFY_RESP).byte(0x98).text(transaction).byte(0x8D).byte(0x92).byte(0x95).byte(status).byte(0x91).byte(0x81).out.toByteArray()
}
