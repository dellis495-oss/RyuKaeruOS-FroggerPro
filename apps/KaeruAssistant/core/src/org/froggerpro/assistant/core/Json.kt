// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

class JsonException(message: String) : Exception(message)

/** A parsed JSON number that keeps its exact source token so [Json.stringify] reproduces it. */
class JsonNumber(val raw: String) : Number() {
    override fun toDouble(): Double = raw.toDouble()
    override fun toFloat(): Float = raw.toFloat()
    override fun toLong(): Long = raw.toLongOrNull() ?: toDouble().toLong()
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toLong().toShort()
    override fun toByte(): Byte = toLong().toByte()
    override fun toString(): String = raw
    override fun equals(other: Any?): Boolean = other is JsonNumber && other.raw == raw
    override fun hashCode(): Int = raw.hashCode()
}

/**
 * Minimal JSON for the Android-free core (org.json is not on the host test classpath).
 * Parses to `Map<String, Any?>` (insertion-ordered), `List<Any?>`, `String`, [JsonNumber],
 * `Boolean` and null.
 */
object Json {
    private const val MAX_DEPTH = 100

    /** Parses one JSON value; trailing non-whitespace is an error. Throws [JsonException]. */
    fun parse(text: String): Any? = Parser(text).parseDocument()

    /** Like [parse] but returns null on malformed input (also null for the JSON literal null). */
    fun parseOrNull(text: String): Any? = try { parse(text) } catch (e: JsonException) { null }

    /** [s] as a double-quoted JSON string; control characters below 0x20 are escaped. */
    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for ((idx, c) in s.withIndex()) {
            when {
                c.isSurrogate() && !pairedSurrogate(s, idx) -> sb.append("\\u").append(String.format("%04x", c.code))
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private fun pairedSurrogate(s: String, i: Int): Boolean {
        val c = s[i]
        return if (c.isHighSurrogate()) i + 1 < s.length && s[i + 1].isLowSurrogate()
        else i > 0 && s[i - 1].isHighSurrogate()
    }

    /** True when [s] has a high or low surrogate that is not part of a valid pair. */
    fun hasUnpairedSurrogate(s: String): Boolean = s.indices.any { s[it].isSurrogate() && !pairedSurrogate(s, it) }

    /** Compact JSON for a parsed value; map key order is kept. Unknown types are stringified. */
    fun stringify(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> sb.append(quote(v))
            is Boolean -> sb.append(v)
            is JsonNumber -> sb.append(v.raw)
            is Number -> sb.append(number(v))
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(quote(k.toString())).append(':')
                    write(sb, x)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                v.forEachIndexed { i, x ->
                    if (i > 0) sb.append(',')
                    write(sb, x)
                }
                sb.append(']')
            }
            else -> sb.append(quote(v.toString()))
        }
    }

    private fun number(n: Number): String {
        val d = n.toDouble()
        if (d.isNaN() || d.isInfinite()) return "null"
        if (n is Double || n is Float) {
            if (d == Math.floor(d) && Math.abs(d) < 1e15) return d.toLong().toString()
            return d.toString()
        }
        return n.toString()
    }

    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    private class Parser(private val s: String) {
        private var i = 0

        fun parseDocument(): Any? {
            val v = value(0)
            ws()
            if (i != s.length) fail("trailing data")
            return v
        }

        private fun fail(msg: String): Nothing = throw JsonException("$msg at $i")

        private fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        private fun value(depth: Int): Any? {
            ws()
            if (i >= s.length) fail("unexpected end")
            return when (val c = s[i]) {
                '{', '[' -> {
                    if (depth >= MAX_DEPTH) fail("too deep")
                    if (c == '{') obj(depth) else arr(depth)
                }
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else fail("unexpected '$c'")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) fail("bad literal")
            i += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++ // {
            ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') fail("expected key")
                val k = str()
                ws()
                if (i >= s.length || s[i] != ':') fail("expected ':'")
                i++
                m[k] = value(depth + 1)
                ws()
                if (i >= s.length) fail("unterminated object")
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return m
                    else -> fail("expected ',' or '}'")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val l = ArrayList<Any?>()
            i++ // [
            ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l.add(value(depth + 1))
                ws()
                if (i >= s.length) fail("unterminated array")
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return l
                    else -> fail("expected ',' or ']'")
                }
            }
        }

        private fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) fail("bad escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("bad \\u escape")
                                var n = 0
                                for (k in i until i + 4) {
                                    val d = Character.digit(s[k], 16)
                                    if (d < 0 || s[k].code > 127) fail("bad \\u escape")
                                    n = n * 16 + d
                                }
                                sb.append(n.toChar())
                                i += 4
                            }
                            else -> fail("bad escape")
                        }
                    }
                    c < ' ' -> fail("control character in string")
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): JsonNumber {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '.' || s[i] == 'e' ||
                    s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            val raw = s.substring(start, i)
            if (!NUMBER.matches(raw)) fail("bad number")
            return JsonNumber(raw)
        }
    }
}
