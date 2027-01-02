// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TextTransform(val label: String, val group: String) {
    BASE64_ENCODE("Base64 Enc", "CODEC"),
    BASE64_DECODE("Base64 Dec", "CODEC"),
    URL_ENCODE("URL Enc", "CODEC"),
    URL_DECODE("URL Dec", "CODEC"),
    HEX_ENCODE("Hex Enc", "CODEC"),
    HEX_DECODE("Hex Dec", "CODEC"),
    SHA256("SHA-256", "CODEC"),
    JWT_DECODE("JWT Dec", "CODEC"),
    STRIP_TRACKERS("Strip Trackers", "PRIVACY"),
    DEFANG("Defang", "PRIVACY"),
    REFANG("Refang", "PRIVACY"),
    JSON_PRETTY("JSON Pretty", "FORMAT"),
    JSON_MINIFY("JSON Minify", "FORMAT"),
    UPPER("UPPER", "FORMAT"),
    LOWER("lower", "FORMAT"),
    TRIM_LINES("Trim Lines", "FORMAT"),
    UNIX_TIME("Unix Time", "FORMAT"),
}

sealed class TransformResult {
    data class Ok(val output: String) : TransformResult()
    data class Err(val message: String) : TransformResult()
}

/** 100% offline, Android-free text, codec, hash, privacy, and JSON transforms. */
object TextTools {
    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val HEX_DIGITS = "0123456789abcdef"

    private val TRACKER_EXACT = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
        "twclid", "ttclid", "li_fat_id", "si", "igsh", "igshid",
        "mkt_tok", "vero_id", "oly_enc_id", "oly_anon_id",
        "_hsenc", "_hsmi", "hsctatracking", "scid", "s_cid", "icid",
        "zanpid", "epik", "guccounter", "guce_referrer", "guce_referrer_sig",
        "spm", "ref_src", "ref_url", "fb_action_ids", "fb_action_types",
        "fb_source", "fb_ref", "igshid", "yclid", "wickedid",
    )

    private val TRACKER_PREFIXES = listOf("utm_", "mc_", "hsa_", "ga_", "pk_", "mtm_")

    private val URL_IN_TEXT_REGEX = Regex("""(?i)\bhttps?://[^\s<>"']+""")

    fun apply(transform: TextTransform, input: String): TransformResult {
        if (input.isEmpty()) return TransformResult.Err("Input is empty")
        return when (transform) {
            TextTransform.BASE64_ENCODE -> TransformResult.Ok(base64Encode(input.toByteArray(Charsets.UTF_8)))
            TextTransform.BASE64_DECODE -> base64Decode(input)
            TextTransform.URL_ENCODE -> TransformResult.Ok(urlEncode(input))
            TextTransform.URL_DECODE -> urlDecode(input)
            TextTransform.HEX_ENCODE -> TransformResult.Ok(hexEncode(input.toByteArray(Charsets.UTF_8)))
            TextTransform.HEX_DECODE -> hexDecode(input)
            TextTransform.SHA256 -> TransformResult.Ok(sha256(input))
            TextTransform.STRIP_TRACKERS -> TransformResult.Ok(stripUrlTrackers(input))
            TextTransform.DEFANG -> TransformResult.Ok(defang(input))
            TextTransform.REFANG -> TransformResult.Ok(refang(input))
            TextTransform.JSON_PRETTY -> formatJson(input, pretty = true)
            TextTransform.JSON_MINIFY -> formatJson(input, pretty = false)
            TextTransform.UPPER -> TransformResult.Ok(input.uppercase(Locale.ROOT))
            TextTransform.LOWER -> TransformResult.Ok(input.lowercase(Locale.ROOT))
            TextTransform.TRIM_LINES -> TransformResult.Ok(trimLines(input))
            TextTransform.JWT_DECODE -> decodeJwt(input)
            TextTransform.UNIX_TIME -> unixTime(input)
        }
    }

    private val UTC_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC)
    private const val LAST_SECOND = 253_402_300_799L // 9999-12-31 23:59:59
    private const val MILLIS_FROM = 100_000_000_000L // larger numbers are milliseconds
    private val JWT_TIME = Regex("\"(iat|nbf|exp|auth_time)\": (\\d{1,12})(?![\\d.eE])")

    /** Seconds or milliseconds since 1970 as a UTC date. */
    fun unixTime(input: String): TransformResult {
        val n = input.trim().toLongOrNull() ?: return TransformResult.Err("Not a Unix time")
        val seconds = if (n >= MILLIS_FROM || n <= -MILLIS_FROM) Math.floorDiv(n, 1000L) else n
        if (seconds !in -LAST_SECOND..LAST_SECOND) return TransformResult.Err("Out of range")
        return TransformResult.Ok(UTC_FORMAT.format(Instant.ofEpochSecond(seconds)))
    }

    /** Header and payload of a signed web token as readable JSON, with its times as dates. Never checks the signature. */
    fun decodeJwt(input: String): TransformResult {
        val token = input.trim().substringAfterLast(' ')
        val parts = token.split('.')
        if (parts.size != 3) return TransformResult.Err("Not a JWT")
        val shown = parts.take(2).map { part ->
            val raw = base64Decode(part.replace('-', '+').replace('_', '/'))
            if (raw !is TransformResult.Ok || !raw.output.trimStart().startsWith("{")) return TransformResult.Err("Not a JWT")
            when (val json = formatJson(raw.output, pretty = true)) {
                is TransformResult.Ok -> json.output
                is TransformResult.Err -> return TransformResult.Err("Not a JWT")
            }
        }
        val times = JWT_TIME.findAll(shown[1]).mapNotNull { m ->
            (unixTime(m.groupValues[2]) as? TransformResult.Ok)?.let { "${m.groupValues[1]} = ${it.output}" }
        }
        return TransformResult.Ok((shown + times + "(signature not checked)").joinToString("\n"))
    }

    fun base64Encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(B64_ALPHABET[(triple ushr 18) and 0x3F])
            out.append(B64_ALPHABET[(triple ushr 12) and 0x3F])
            out.append(if (has1) B64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
            out.append(if (has2) B64_ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun base64Decode(input: String): TransformResult {
        val clean = buildString(input.length) {
            for (ch in input) {
                if (!ch.isWhitespace()) append(ch)
            }
        }
        if (clean.isEmpty()) return TransformResult.Err("Empty Base64 input")
        val padded = when (clean.length % 4) {
            0 -> clean
            2 -> "$clean=="
            3 -> "$clean="
            else -> return TransformResult.Err("Invalid Base64 length")
        }
        val out = ByteArray((padded.length / 4) * 3)
        var outLen = 0
        var i = 0
        while (i < padded.length) {
            val c0 = b64Val(padded[i])
            val c1 = b64Val(padded[i + 1])
            val p2 = padded[i + 2] == '='
            val p3 = padded[i + 3] == '='
            val c2 = if (p2) 0 else b64Val(padded[i + 2])
            val c3 = if (p3) 0 else b64Val(padded[i + 3])
            if (c0 < 0 || c1 < 0 || (!p2 && c2 < 0) || (!p3 && c3 < 0)) {
                return TransformResult.Err("Invalid Base64 character")
            }
            if (p2 && !p3) return TransformResult.Err("Malformed Base64 padding")
            if ((p2 || p3) && i + 4 < padded.length) {
                return TransformResult.Err("Unexpected Base64 padding before end")
            }
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out[outLen++] = ((triple ushr 16) and 0xFF).toByte()
            if (!p2) out[outLen++] = ((triple ushr 8) and 0xFF).toByte()
            if (!p3) out[outLen++] = (triple and 0xFF).toByte()
            i += 4
        }
        return TransformResult.Ok(String(out, 0, outLen, Charsets.UTF_8))
    }

    private fun b64Val(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '+', '-' -> 62
        '/', '_' -> 63
        else -> -1
    }

    fun urlEncode(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val isUnreserved = (v in 'A'.code..'Z'.code) ||
                (v in 'a'.code..'z'.code) ||
                (v in '0'.code..'9'.code) ||
                v == '-'.code || v == '_'.code || v == '.'.code || v == '~'.code
            if (isUnreserved) {
                out.append(v.toChar())
            } else {
                out.append('%')
                out.append(HEX_DIGITS[(v ushr 4) and 0x0F].uppercaseChar())
                out.append(HEX_DIGITS[v and 0x0F].uppercaseChar())
            }
        }
        return out.toString()
    }

    fun urlDecode(input: String): TransformResult {
        val buf = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            when (val ch = input[i]) {
                '+' -> {
                    buf.add(' '.code.toByte())
                    i++
                }
                '%' -> {
                    if (i + 2 >= input.length) return TransformResult.Err("Truncated % escape")
                    val hi = hexVal(input[i + 1])
                    val lo = hexVal(input[i + 2])
                    if (hi < 0 || lo < 0) return TransformResult.Err("Invalid % escape: ${input.substring(i, i + 3)}")
                    buf.add(((hi shl 4) or lo).toByte())
                    i += 3
                }
                else -> {
                    val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                    for (b in bytes) buf.add(b)
                    i++
                }
            }
        }
        val arr = ByteArray(buf.size) { buf[it] }
        return TransformResult.Ok(String(arr, Charsets.UTF_8))
    }

    fun hexEncode(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX_DIGITS[(v ushr 4) and 0x0F])
            out.append(HEX_DIGITS[v and 0x0F])
        }
        return out.toString()
    }

    fun hexDecode(input: String): TransformResult {
        var trimmed = input.trim()
        if (trimmed.startsWith("0x", ignoreCase = true)) {
            trimmed = trimmed.substring(2)
        }
        val clean = buildString(trimmed.length) {
            for (ch in trimmed) {
                if (!ch.isWhitespace() && ch != ':' && ch != '-') append(ch)
            }
        }
        if (clean.isEmpty()) return TransformResult.Err("Empty hex input")
        if (clean.length % 2 != 0) return TransformResult.Err("Hex string must have even length")
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = hexVal(clean[i * 2])
            val lo = hexVal(clean[i * 2 + 1])
            if (hi < 0 || lo < 0) return TransformResult.Err("Invalid hex character")
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return TransformResult.Ok(String(out, Charsets.UTF_8))
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return hexEncode(digest)
    }

    fun stripUrlTrackers(input: String): String {
        if (!URL_IN_TEXT_REGEX.containsMatchIn(input)) {
            // Also support bare query strings or host/path?utm_source=...
            return if ('?' in input) stripSingleUrl(input) else input
        }
        return URL_IN_TEXT_REGEX.replace(input) { match ->
            val raw = match.value
            val trimmedEnd = raw.trimEnd('.', ',', ';', ')', ']')
            val suffix = raw.substring(trimmedEnd.length)
            stripSingleUrl(trimmedEnd) + suffix
        }
    }

    private fun stripSingleUrl(url: String): String {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url
        val hashIdx = url.indexOf('#', qIdx)
        val base = url.substring(0, qIdx)
        val query = if (hashIdx >= 0) url.substring(qIdx + 1, hashIdx) else url.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        if (query.isEmpty()) return base + fragment

        val kept = query.split('&').filter { part ->
            if (part.isEmpty()) return@filter false
            val eqIdx = part.indexOf('=')
            val key = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase(Locale.ROOT)
            !isTrackerParam(key)
        }
        return if (kept.isEmpty()) {
            base + fragment
        } else {
            "$base?${kept.joinToString("&")}$fragment"
        }
    }

    private fun isTrackerParam(key: String): Boolean {
        if (key in TRACKER_EXACT) return true
        return TRACKER_PREFIXES.any { key.startsWith(it) }
    }

    fun defang(input: String): String {
        var s = input
        s = s.replace(Regex("""(?i)https://"""), "hxxps[://]")
        s = s.replace(Regex("""(?i)http://"""), "hxxp[://]")
        s = s.replace(Regex("""(?i)ftp://"""), "fxp[://]")
        // Replace bare dots not already wrapped in [.]
        s = s.replace(Regex("""(?<!\[)\.(?!\])"""), "[.]")
        // Replace bare @ not already wrapped in [@]
        s = s.replace(Regex("""(?<!\[)@(?!\])"""), "[@]")
        return s
    }

    fun refang(input: String): String {
        var s = input
        s = s.replace(Regex("""(?i)hxxps\[://\]"""), "https://")
        s = s.replace(Regex("""(?i)hxxps://"""), "https://")
        s = s.replace(Regex("""(?i)hxxp\[://\]"""), "http://")
        s = s.replace(Regex("""(?i)hxxp://"""), "http://")
        s = s.replace(Regex("""(?i)fxp\[://\]"""), "ftp://")
        s = s.replace(Regex("""(?i)fxp://"""), "ftp://")
        s = s.replace("[://]", "://")
        s = s.replace("[.]", ".")
        s = s.replace("(.)", ".")
        s = s.replace("[@]", "@")
        s = s.replace("(@)", "@")
        return s
    }

    fun trimLines(input: String): String =
        input.split(Regex("""\r?\n"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    fun formatJson(input: String, pretty: Boolean): TransformResult {
        return try {
            val parser = JsonParser(input)
            val node = parser.parseRoot()
            val out = StringBuilder(input.length + 32)
            renderJson(node, out, pretty = pretty, indent = 0)
            TransformResult.Ok(out.toString())
        } catch (e: IllegalArgumentException) {
            TransformResult.Err(e.message ?: "Invalid JSON")
        }
    }

    private sealed class JsonNode {
        data class Obj(val entries: List<Pair<String, JsonNode>>) : JsonNode()
        data class Arr(val items: List<JsonNode>) : JsonNode()
        data class Str(val value: String) : JsonNode()
        data class Num(val raw: String) : JsonNode()
        data class Bool(val value: Boolean) : JsonNode()
        object Null : JsonNode()
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): JsonNode {
            skipWs()
            if (pos >= src.length) fail("Empty JSON input")
            val v = parseValue()
            skipWs()
            if (pos != src.length) fail("Trailing characters at pos $pos")
            return v
        }

        private fun parseValue(): JsonNode {
            skipWs()
            if (pos >= src.length) fail("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonNode.Str(parseString())
                't' -> parseLiteral("true", JsonNode.Bool(true))
                'f' -> parseLiteral("false", JsonNode.Bool(false))
                'n' -> parseLiteral("null", JsonNode.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Unexpected '${src[pos]}' at pos $pos")
            }
        }

        private fun parseObject(): JsonNode.Obj {
            pos++ // '{'
            skipWs()
            val entries = ArrayList<Pair<String, JsonNode>>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return JsonNode.Obj(entries)
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') fail("Expected object key string at pos $pos")
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') fail("Expected ':' at pos $pos")
                pos++
                val value = parseValue()
                entries.add(key to value)
                skipWs()
                if (pos >= src.length) fail("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonNode.Obj(entries)
                    }
                    else -> fail("Expected ',' or '}' at pos $pos")
                }
            }
        }

        private fun parseArray(): JsonNode.Arr {
            pos++ // '['
            skipWs()
            val items = ArrayList<JsonNode>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return JsonNode.Arr(items)
            }
            while (true) {
                items.add(parseValue())
                skipWs()
                if (pos >= src.length) fail("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonNode.Arr(items)
                    }
                    else -> fail("Expected ',' or ']' at pos $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= src.length) fail("Unterminated escape in string")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) fail("Truncated \\u escape")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: fail("Invalid \\u$hex escape")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> fail("Invalid escape '\\$esc'")
                        }
                    }
                    c.code < 0x20 -> fail("Unescaped control char in string at pos ${pos - 1}")
                    else -> sb.append(c)
                }
            }
            fail("Unterminated string")
        }

        private fun parseNumber(): JsonNode.Num {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) fail("Invalid number at pos $start")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                fail("Invalid number at pos $start")
            }
            if (pos < src.length && src[pos] == '.') {
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') fail("Invalid fraction at pos $pos")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') fail("Invalid exponent at pos $pos")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            return JsonNode.Num(src.substring(start, pos))
        }

        private fun parseLiteral(lit: String, node: JsonNode): JsonNode {
            if (!src.startsWith(lit, pos)) fail("Expected '$lit' at pos $pos")
            pos += lit.length
            return node
        }

        private fun skipWs() {
            while (pos < src.length && (src[pos] == ' ' || src[pos] == '\t' || src[pos] == '\n' || src[pos] == '\r')) {
                pos++
            }
        }

        private fun fail(msg: String): Nothing = throw IllegalArgumentException(msg)
    }

    private fun renderJson(node: JsonNode, out: StringBuilder, pretty: Boolean, indent: Int) {
        when (node) {
            is JsonNode.Null -> out.append("null")
            is JsonNode.Bool -> out.append(if (node.value) "true" else "false")
            is JsonNode.Num -> out.append(node.raw)
            is JsonNode.Str -> appendJsonString(node.value, out)
            is JsonNode.Arr -> {
                if (node.items.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                for ((i, item) in node.items.withIndex()) {
                    if (i > 0) out.append(',')
                    if (pretty) {
                        out.append('\n')
                        appendIndent(out, indent + 2)
                    }
                    renderJson(item, out, pretty, indent + 2)
                }
                if (pretty) {
                    out.append('\n')
                    appendIndent(out, indent)
                }
                out.append(']')
            }
            is JsonNode.Obj -> {
                if (node.entries.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                for ((i, entry) in node.entries.withIndex()) {
                    if (i > 0) out.append(',')
                    if (pretty) {
                        out.append('\n')
                        appendIndent(out, indent + 2)
                    }
                    appendJsonString(entry.first, out)
                    out.append(if (pretty) ": " else ":")
                    renderJson(entry.second, out, pretty, indent + 2)
                }
                if (pretty) {
                    out.append('\n')
                    appendIndent(out, indent)
                }
                out.append('}')
            }
        }
    }

    private fun appendIndent(out: StringBuilder, spaces: Int) {
        repeat(spaces) { out.append(' ') }
    }

    private fun appendJsonString(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        out.append("\\u")
                        out.append(c.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(c)
                    }
                }
            }
        }
        out.append('"')
    }
}
