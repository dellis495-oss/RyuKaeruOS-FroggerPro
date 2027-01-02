// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages.core

import java.net.IDN

/** A web address inside a message, and where it really leads. */
class Link(val start: Int, val end: Int, val address: String, val host: String, val warning: String?)

object Texts {
    private val codeWords = Regex(
        "(?i)(?<![\\p{L}])(codes?|otp|passcode|pin|tan|token|2fa|verif\\w*|verify|password|passwort|einmal\\w*|bestätigung\\w*|código|codigo|contraseña|codice|kod|код|código de)(?![\\p{L}])|验证码|驗證碼|認証|인증",
    )
    private val candidates = Regex("(?<![\\p{L}\\d.,:/$€£+#@*-])(?:[A-Z]{1,3}-)?(\\d{3}[- ]\\d{3}|\\d{4,8})(?![\\d\\p{L}/@%€£*]|[.,:-]\\d|-\\p{L})")

    /** The one-time code in a message, or null. Amounts, dates and phone numbers are not codes. */
    fun code(text: String): String? {
        val words = codeWords.findAll(text).map { it.range }.toList()
        if (words.isEmpty()) return null
        return candidates.findAll(text)
            .filter { m ->
                val digits = m.groupValues[1]
                val before = text.substring(maxOf(0, m.range.first - 12), m.range.first).lowercase()
                !Regex("(ending|ends|endet|x+|usd|eur|call|text|to|tel)( in| at| auf)?[ .:]*$").containsMatchIn(before) &&
                    !(digits.length == 4 && digits.toInt() in 1990..2099 && Regex("(19|20)\\d\\d$").containsMatchIn(digits) && words.none { near(it, m.range) < 6 })
            }
            .minByOrNull { m -> words.minOf { near(it, m.range) } }
            ?.groupValues?.get(1)?.filter { it.isDigit() }
    }

    private fun near(a: IntRange, b: IntRange) = if (a.last < b.first) b.first - a.last else maxOf(0, a.first - b.last)

    /** Endings that make a name without https:// in front a web address. */
    private val endings = ("com net org info biz io co me app dev xyz top site online shop link live club gov edu us uk de fr es it nl eu ca au in ru cn " +
        "ly gl gy gd at to cc tv vip icu").split(' ').toSet()
    private val shorteners = setOf("bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly", "shorturl.at", "rb.gy", "t.ly", "tiny.cc", "s.id")

    /** Plain steps through the text, because a pattern could be kept busy or crashed by a hostile message. */
    fun links(text: String): List<Link> {
        val found = ArrayList<Link>()
        var at = 0
        while (at < text.length) {
            if (text[at].isWhitespace() || text[at] in "<>\"") { at++; continue }
            var end = at
            while (end < text.length && !text[end].isWhitespace() && text[end] !in "<>\"") end++
            val word = text.substring(at, end)
            var start = word.indexOf("http://", ignoreCase = true).let { a -> word.indexOf("https://", ignoreCase = true).let { b -> if (a < 0) b else if (b < 0) a else minOf(a, b) } }
            if (start < 0) start = word.indexOfFirst { it.isLetterOrDigit() }.takeIf { it >= 0 && named(word.substring(it)) } ?: -1
            if (start >= 0) link(at + start, word.substring(start))?.let { found += it }
            at = end
        }
        return found
    }

    private fun named(word: String): Boolean {
        val host = word.takeWhile { it !in "/?#:" }.trimEnd('.', ',', ';', '!', ')', '\'', '…', '’', '”', '*')
        if (host.length > 253) return false
        val labels = host.split('.')
        return labels.size >= 2 && labels.last().lowercase() in endings &&
            labels.all { l -> l.length in 1..63 && l.first() != '-' && l.last() != '-' && l.all { it.isLetterOrDigit() || it == '-' } }
    }

    private fun link(start: Int, word: String): Link? {
        var s = word.trimEnd('.', ',', ';', ':', '!', '?', '\'', '*', '…', '’', '”')
        var open = s.count { it == ')' } - s.count { it == '(' }
        while (open > 0 && s.endsWith(')')) { s = s.dropLast(1); open-- }
        val spelled = s.startsWith("http://", true) || s.startsWith("https://", true)
        val address = if (spelled) s else "https://$s"
        // Browsers treat a backslash like a slash, so it ends the host here too.
        val authority = address.substringAfter("://").takeWhile { it !in "/?#\\" }
        val shown = authority.substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }.lowercase().trimEnd('.')
        if (shown.isEmpty()) return null
        val host = runCatching { IDN.toASCII(shown, IDN.ALLOW_UNASSIGNED).lowercase() }.getOrDefault(shown)
        val warning = when {
            '@' in authority -> "The part before the @ is only there to look familiar."
            '\\' in address -> "This address is written in a misleading way."
            host.split('.').any { it.startsWith("xn--") } -> "This name uses letters that can imitate other letters."
            host.matches(Regex("[\\d.]+")) || host.startsWith("[") -> "This is a bare number instead of a name."
            host in shorteners -> "This is a short link. It hides where it really leads."
            address.startsWith("http://", true) -> "This connection is not encrypted."
            else -> null
        }
        return Link(start, start + s.length, address, host, warning)
    }

    /** What was typed into "To": a phone number, a short code or an e-mail address. Null when it is none of them. */
    fun recipient(typed: String): String? {
        val t = typed.trim()
        if (Regex("[^\\s@/,;]+@[^\\s@/,;]+\\.[^\\s@/,;]+").matches(t)) return t
        if (!Regex("\\+?[\\d\\s().*#/-]+").matches(t)) return null
        val n = t.filter { it.isDigit() || it in "+*#" }
        return n.takeIf { it.count(Char::isDigit) in 2..15 }
    }

    /** The numbers in an sms: or smsto: address, and the text that came with it. */
    fun smsAddress(uri: String): Pair<List<String>, String> {
        val rest = uri.substringAfter(':', "").removePrefix("//")
        val (who, query) = rest.substringBefore('?') to rest.substringAfter('?', "")
        val body = query.split('&').firstOrNull { it.startsWith("body=", true) }?.substringAfter('=').orEmpty()
        return percent(who).split(',', ';').mapNotNull(::recipient).distinct() to percent(body)
    }

    private fun percent(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val v = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).takeIf { h -> h.all { it in "0123456789abcdefABCDEF" } }?.toInt(16) else null
            if (v != null) { out.write(v); i += 3 } else { out.write(String(Character.toChars(s.codePointAt(i))).toByteArray()); i += Character.charCount(s.codePointAt(i)) }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** Same phone, whether it is written with the country code or without. */
    fun sameNumber(a: String, b: String): Boolean {
        if (a.equals(b, true)) return true
        if ('@' in a || '@' in b) return false
        val x = a.filter(Char::isDigit); val y = b.filter(Char::isDigit)
        if (x == y) return x.isNotEmpty()
        if (a.startsWith("+") && b.startsWith("+")) return false
        val n = 9
        return x.length >= n && y.length >= n && x.takeLast(n) == y.takeLast(n)
    }
}
