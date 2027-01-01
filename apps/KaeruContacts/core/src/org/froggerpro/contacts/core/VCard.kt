// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64

/** A number, an e-mail address or a postal address. [kind] is home, work, mobile, other..., [label] a name of the owner's own. */
data class Entry(val value: String, val kind: String = "", val label: String = "")

class Card(
    val name: String,
    val phones: List<Entry> = emptyList(),
    val emails: List<Entry> = emptyList(),
    val addresses: List<Entry> = emptyList(),
    val websites: List<String> = emptyList(),
    val company: String = "",
    val title: String = "",
    val nickname: String = "",
    val birthday: String = "",
    val note: String = "",
    val photo: ByteArray? = null,
) {
    /** Cards without a name still need something to be found by. */
    val shownName get() = name.ifEmpty { company.ifEmpty { phones.firstOrNull()?.value ?: emails.firstOrNull()?.value ?: "" } }
    val isEmpty get() = shownName.isEmpty()
}

/** Reads contact cards (vCard 2.1, 3.0 and 4.0). They come from strangers, so nothing in them is trusted. */
object VCard {
    private const val MAX_CARDS = 20_000
    private const val MAX_PHOTO = 8_000_000
    private const val MAX_TEXT = 20_000
    private const val MAX_ENTRIES = 100

    private class Line(val group: String, val name: String, val types: List<String>, val params: Map<String, String>, val raw: String) {
        val quoted get() = params["ENCODING"].equals("QUOTED-PRINTABLE", true) || "QUOTED-PRINTABLE" in types
        val base64 get() = params["ENCODING"]?.uppercase() in setOf("B", "BASE64") || "BASE64" in types
    }

    /** Letters stay single bytes until the charset of each value is known. */
    fun parse(data: ByteArray): List<Card> {
        val cards = ArrayList<Card>()
        var open: ArrayList<Line>? = null
        var depth = 0
        for (text in lines(recode(data))) {
            val line = split(text) ?: continue
            when {
                line.name == "BEGIN" && line.raw.trim().equals("VCARD", true) -> { depth++; if (depth == 1) open = ArrayList() }
                line.name == "END" && line.raw.trim().equals("VCARD", true) -> {
                    if (depth == 1) open?.let { l -> card(l).takeIf { !it.isEmpty }?.let(cards::add) }
                    if (depth > 0) depth--
                    if (depth == 0) open = null
                    if (cards.size >= MAX_CARDS) return cards
                }
                depth == 1 -> open?.add(line) // a card inside a card is somebody else, for example an assistant
            }
        }
        // A file cut off in the middle: keep what was there.
        if (depth == 1) open?.let { l -> card(l).takeIf { !it.isEmpty }?.let(cards::add) }
        return cards
    }

    private fun recode(d: ByteArray): String = when {
        d.size >= 2 && d[0] == 0xFF.toByte() && d[1] == 0xFE.toByte() -> String(String(d, 2, d.size - 2, Charsets.UTF_16LE).toByteArray(), Charsets.ISO_8859_1)
        d.size >= 2 && d[0] == 0xFE.toByte() && d[1] == 0xFF.toByte() -> String(String(d, 2, d.size - 2, Charsets.UTF_16BE).toByteArray(), Charsets.ISO_8859_1)
        d.size >= 3 && d[0] == 0xEF.toByte() && d[1] == 0xBB.toByte() && d[2] == 0xBF.toByte() -> String(d, 3, d.size - 3, Charsets.ISO_8859_1)
        else -> String(d, Charsets.ISO_8859_1)
    }

    /** Puts lines back together that were broken for length. */
    private fun lines(all: String): Sequence<String> = sequence {
        val now = StringBuilder()
        var quoted = false
        var started = false
        for (piece in all.lineSequence()) {
            val goesOn = started && ((quoted && now.endsWith("=")) || piece.startsWith(" ") || piece.startsWith("\t"))
            if (goesOn) {
                if (quoted && now.endsWith("=")) { now.setLength(now.length - 1); now.append(piece) } else now.append(piece, 1, piece.length)
            } else {
                if (started && now.isNotBlank()) yield(now.toString())
                now.setLength(0)
                now.append(piece)
                started = true
                quoted = piece.substringBefore(':').contains("QUOTED-PRINTABLE", true)
            }
        }
        if (now.isNotBlank()) yield(now.toString())
    }

    private fun split(text: String): Line? {
        // The value starts at the first colon that is not inside quotes.
        var inQuotes = false
        var colon = -1
        val cuts = ArrayList<Int>()
        for (i in text.indices) when (text[i]) {
            '"' -> inQuotes = !inQuotes
            ';' -> if (!inQuotes) cuts += i
            ':' -> if (!inQuotes) { colon = i; break }
        }
        if (colon < 0) colon = text.indexOf(':')
        if (colon <= 0) return null
        val ends = cuts.filter { it < colon } + colon
        val full = text.substring(0, ends[0]).trim()
        val types = ArrayList<String>()
        val params = HashMap<String, String>()
        for (i in 0 until ends.size - 1) {
            val p = text.substring(ends[i] + 1, ends[i + 1])
            val key = p.substringBefore('=', "").trim().uppercase()
            val value = p.substringAfter('=').trim().trim('"')
            if (key.isEmpty() || key == "TYPE") types += value.split(',').map { it.trim().uppercase() } else params[key] = value
        }
        return Line(full.substringBeforeLast('.', ""), full.substringAfterLast('.').uppercase(), types, params, text.substring(colon + 1))
    }

    private fun charset(line: Line): Charset = line.params["CHARSET"]?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8

    private fun bytes(line: Line): ByteArray = if (!line.quoted) line.raw.toByteArray(Charsets.ISO_8859_1) else ByteArrayOutputStream().also { out ->
        var i = 0
        while (i < line.raw.length) {
            val hex = if (line.raw[i] == '=' && i + 2 < line.raw.length) line.raw.substring(i + 1, i + 3) else ""
            if (hex.length == 2 && hex.all { it in "0123456789abcdefABCDEF" }) { out.write(hex.toInt(16)); i += 3 } else { out.write(line.raw[i].code); i++ }
        }
    }.toByteArray()

    private fun text(line: Line) = String(bytes(line), charset(line)).take(MAX_TEXT)

    private fun plain(s: String): String {
        if ('\\' !in s) return s.trim()
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val next = s.getOrNull(i + 1)
            if (c == '\\' && next != null && next in "nN,;:\\") { out.append(if (next == 'n' || next == 'N') '\n' else next); i += 2 } else { out.append(c); i++ }
        }
        return out.toString().trim()
    }

    /** Cuts at semicolons that are not written as "\;". */
    private fun fields(s: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\') i++ else if (s[i] == ';') { out += plain(s.substring(start, i)); start = i + 1 }
            i++
        }
        out += plain(s.substring(minOf(start, s.length)))
        return out
    }

    private fun card(lines: List<Line>): Card {
        val labels = lines.filter { it.name == "X-ABLABEL" && it.group.isNotEmpty() }.associate { it.group to plain(text(it)).removePrefix("_\$!<").removeSuffix(">!\$_") }
        fun one(name: String) = lines.firstOrNull { it.name == name && it.raw.isNotBlank() }?.let { plain(text(it)) }.orEmpty()
        fun entries(name: String, value: (Line) -> String): List<Entry> = lines.filter { it.name == name }.sortedByDescending { "PREF" in it.types || "PREF" in it.params }
            .mapNotNull { l -> value(l).takeIf { it.isNotEmpty() }?.let { v -> named(l, labels[l.group].orEmpty(), name == "TEL", v) } }.distinctBy { it.value }.take(MAX_ENTRIES)
        val n = lines.firstOrNull { it.name == "N" }?.let { fields(text(it)) }.orEmpty()
        val spoken = listOf(3, 1, 2, 0).mapNotNull { n.getOrNull(it)?.takeIf(String::isNotEmpty) }.joinToString(" ").let { s -> n.getOrNull(4)?.takeIf(String::isNotEmpty)?.let { "$s, $it".removePrefix(", ") } ?: s }
        return Card(
            name = one("FN").ifEmpty { spoken }.replace('\n', ' ').take(500),
            phones = entries("TEL") { l -> phone(plain(text(l))) },
            emails = entries("EMAIL") { l -> plain(text(l)).take(300) },
            addresses = entries("ADR") { l -> address(fields(text(l))) },
            websites = lines.filter { it.name == "URL" }.map { plain(text(it)) }.filter { it.isNotEmpty() }.distinct().take(MAX_ENTRIES),
            company = lines.firstOrNull { it.name == "ORG" }?.let { l -> fields(text(l)).filter { it.isNotEmpty() }.joinToString(", ") }.orEmpty(),
            title = one("TITLE"),
            nickname = one("NICKNAME"),
            birthday = birthday(one("BDAY")),
            note = lines.filter { it.name == "NOTE" }.map { plain(text(it)) }.filter { it.isNotEmpty() }.distinct().joinToString("\n").take(MAX_TEXT),
            photo = lines.firstNotNullOfOrNull { if (it.name == "PHOTO") photo(it) else null },
        )
    }

    private fun named(l: Line, label: String, phone: Boolean, value: String): Entry {
        val t = l.types
        val kind = when {
            phone && "FAX" in t -> if ("WORK" in t) "fax-work" else "fax-home"
            phone && "PAGER" in t -> "pager"
            phone && ("CELL" in t || "MOBILE" in t || "IPHONE" in t) -> "mobile"
            phone && "MAIN" in t -> "main"
            "WORK" in t -> "work"
            "HOME" in t -> "home"
            else -> ""
        }
        if (label.isNotEmpty()) when (label.lowercase()) {
            "home", "work", "mobile", "main", "other" -> return Entry(value, label.lowercase())
            else -> return Entry(value, "", label.take(100))
        }
        return Entry(value, kind, if (kind.isEmpty()) t.firstOrNull { it.startsWith("X-") }?.drop(2).orEmpty() else "")
    }

    private fun phone(s: String): String {
        val t = (if (s.startsWith("tel:", true)) s.drop(4).let { it.substringBefore(";ext=") + (if (";ext=" in it) "," + it.substringAfter(";ext=").substringBefore(';') else "") } else s).trim()
        // "p" and "w" are pauses. Everything a phone can't dial, such as letters that would hide a command, stays out.
        return t.map { if (it == 'p' || it == 'P') ',' else if (it == 'w' || it == 'W') ';' else it }.filter { it.isDigit() || it in "+*#,; -()./" }.joinToString("").trim().take(100)
            .takeIf { it.any(Char::isDigit) }.orEmpty()
    }

    private fun address(f: List<String>): String {
        fun at(i: Int) = f.getOrElse(i) { "" }
        val city = listOf(at(3), listOf(at(4), at(5)).filter { it.isNotEmpty() }.joinToString(" ")).filter { it.isNotEmpty() }.joinToString(", ")
        return listOf(at(0), at(1), at(2), city, at(6)).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Android's own way to write it: 1990-01-31, or --01-31 without a year. */
    fun birthday(s: String): String {
        val t = s.trim()
        Regex("(\\d{4})-?(\\d{2})-?(\\d{2})(?:[T ].*)?").matchEntire(t)?.destructured?.let { (y, m, d) -> return valid(y, m, d)?.let { if (y == "1604") "--$m-$d" else it }.orEmpty() } // 1604: Apple's "no year"
        Regex("--(\\d{2})-?(\\d{2})").matchEntire(t)?.destructured?.let { (m, d) -> return if (valid("2000", m, d) != null) "--$m-$d" else "" }
        return ""
    }

    private fun valid(y: String, m: String, d: String) = runCatching { java.time.LocalDate.of(y.toInt(), m.toInt(), d.toInt()).toString() }.getOrNull()

    private fun photo(l: Line): ByteArray? {
        val at = l.raw.indexOf("base64,", ignoreCase = true)
        val code = if (l.raw.trimStart().startsWith("data:", true) && at > 0) l.raw.substring(at + 7) else if (l.base64) l.raw else return null // never fetched from the internet
        if (code.length > MAX_PHOTO * 4L / 3) return null
        return runCatching { Base64.getMimeDecoder().decode(code.trim().toByteArray(Charsets.ISO_8859_1)) }.getOrNull()?.takeIf { it.size > 16 }
    }
}
