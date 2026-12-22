// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import java.math.BigDecimal
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-Kotlin, Android-free offline CLI tools used by the KaeruLauncher T-UI command engine.
 * Every function is deterministic (except [uuid] and [password]) and host-unit-tested.
 */
object CliTools {
    private val rng = SecureRandom()

    data class CalcResult(
        val value: Double,
        val intValue: Long?,
        val dec: String,
        val hex: String?,
        val bin: String?,
    ) {
        fun format(): String = if (hex != null && bin != null) {
            "$dec  |  hex: $hex  |  bin: $bin"
        } else {
            dec
        }
    }

    data class CidrInfo(
        val input: String,
        val ip: String,
        val prefix: Int,
        val network: String,
        val broadcast: String,
        val netmask: String,
        val wildcard: String,
        val firstUsable: String,
        val lastUsable: String,
        val usableHosts: Long,
        val totalAddresses: Long,
    ) {
        fun formatLines(): List<String> = listOf(
            "cidr       $network/$prefix",
            "network    $network",
            "broadcast  $broadcast",
            "netmask    $netmask  (wildcard $wildcard)",
            "usable     $firstUsable – $lastUsable",
            "hosts      $usableHosts usable  ($totalAddresses total)",
        )
    }

    /** Evaluates an arithmetic / programmer expression (+, -, *, /, %, ^, &, |, <<, >>, ~, (), 0x, 0b). */
    fun calc(expr: String): Result<CalcResult> = runCatching {
        val trimmed = expr.trim()
        require(trimmed.isNotEmpty()) { "empty expression" }
        val parser = ExprParser(trimmed)
        val v = parser.parseExpression()
        parser.expectEnd()
        require(v.isFinite()) { "result is not finite" }
        val exactInt = if (v == floor(v) && abs(v) <= MAX_EXACT_INT) v.toLong() else null
        if (exactInt != null) {
            val hex = formatSignedRadix(exactInt, 16, "0x")
            val bin = formatSignedRadix(exactInt, 2, "0b")
            CalcResult(v, exactInt, exactInt.toString(), hex, bin)
        } else {
            val dec = formatDecimal(v)
            CalcResult(v, null, dec, null, null)
        }
    }

    private const val MAX_EXACT_INT = 9_007_199_254_740_992.0 // 2^53

    private fun formatSignedRadix(v: Long, radix: Int, prefix: String): String {
        return if (v < 0) {
            // Handle Long.MIN_VALUE safely via unsigned conversion if ever needed
            "-" + prefix + java.lang.Long.toUnsignedString(-v, radix).uppercase(Locale.ROOT)
        } else {
            prefix + v.toString(radix).uppercase(Locale.ROOT)
        }
    }

    private fun formatDecimal(v: Double): String {
        val bd = BigDecimal.valueOf(v).stripTrailingZeros()
        return if (bd.scale() <= 0) bd.toPlainString() else bd.toPlainString()
    }

    fun base64Encode(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    fun base64Decode(text: String): Result<String> = runCatching {
        val cleaned = text.filterNot { it.isWhitespace() }
            .replace('-', '+')
            .replace('_', '/')
        require(cleaned.isNotEmpty()) { "empty base64 input" }
        val rem = cleaned.length % 4
        require(rem != 1) { "invalid base64 length" }
        val padded = if (rem == 0) cleaned else cleaned + "=".repeat(4 - rem)
        String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8)
    }

    fun urlEncode(text: String): String =
        URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun urlDecode(text: String): Result<String> = runCatching {
        URLDecoder.decode(text, "UTF-8")
    }

    fun hexEncode(text: String): String {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX_CHARS[v ushr 4])
            out.append(HEX_CHARS[v and 0x0F])
        }
        return out.toString()
    }

    fun hexDecode(text: String): Result<String> = runCatching {
        val cleaned = text.trim()
            .replace("0x", "", ignoreCase = true)
            .filterNot { it.isWhitespace() || it == ':' || it == '-' }
        require(cleaned.isNotEmpty() && cleaned.length % 2 == 0) { "hex must have even length" }
        val out = ByteArray(cleaned.length / 2)
        var i = 0
        while (i < cleaned.length) {
            val hi = Character.digit(cleaned[i], 16)
            val lo = Character.digit(cleaned[i + 1], 16)
            require(hi >= 0 && lo >= 0) { "invalid hex char at $i" }
            out[i / 2] = ((hi shl 4) or lo).toByte()
            i += 2
        }
        String(out, StandardCharsets.UTF_8)
    }

    fun sha256(text: String): String = digest("SHA-256", text)

    fun md5(text: String): String = digest("MD5", text)

    private fun digest(algo: String, text: String): String {
        val bytes = MessageDigest.getInstance(algo).digest(text.toByteArray(StandardCharsets.UTF_8))
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX_CHARS[v ushr 4])
            out.append(HEX_CHARS[v and 0x0F])
        }
        return out.toString()
    }

    fun uuid(): String = UUID.randomUUID().toString()

    /** Offline CSPRNG password with guaranteed upper, lower, digit, and symbol classes. */
    fun password(length: Int = DEFAULT_PASS_LEN): String {
        val n = length.coerceIn(MIN_PASS_LEN, MAX_PASS_LEN)
        val chars = CharArray(n)
        chars[0] = UPPER[rng.nextInt(UPPER.length)]
        chars[1] = LOWER[rng.nextInt(LOWER.length)]
        chars[2] = DIGITS[rng.nextInt(DIGITS.length)]
        chars[3] = SYMBOLS[rng.nextInt(SYMBOLS.length)]
        for (i in 4 until n) {
            chars[i] = ALL_PASS_CHARS[rng.nextInt(ALL_PASS_CHARS.length)]
        }
        // Fisher-Yates shuffle
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return String(chars)
    }

    /** OSINT indicator defanging: http(s)/ftp -> hxxp(s)/fxp, '.' -> '[.]', '@' -> '[@]'. */
    fun defang(text: String): String {
        var s = text
        s = DEFANG_HTTPS.replace(s, "hxxps://")
        s = DEFANG_HTTP.replace(s, "hxxp://")
        s = DEFANG_FTP.replace(s, "fxp://")
        s = UNDEFANGED_DOT.replace(s, "[.]")
        s = UNDEFANGED_AT.replace(s, "[@]")
        return s
    }

    /** Reverses OSINT defanging back into live indicators. */
    fun refang(text: String): String {
        var s = text
            .replace("[://]", "://")
            .replace("[:]", ":")
            .replace("(:)", ":")
            .replace("[.]", ".")
            .replace("(.)", ".")
            .replace("{.}", ".")
            .replace("[@]", "@")
            .replace("(@)", "@")
            .replace("{@}", "@")
        s = REFANG_HTTPS.replace(s, "https://")
        s = REFANG_HTTP.replace(s, "http://")
        s = REFANG_FTP.replace(s, "ftp://")
        return s
    }

    /** IPv4 CIDR subnet calculator (e.g. 192.168.1.42/24). */
    fun cidr(spec: String): Result<CidrInfo> = runCatching {
        val trimmed = spec.trim()
        val slash = trimmed.indexOf('/')
        require(slash > 0 && slash < trimmed.length - 1) { "expected <ip>/<prefix> (e.g. 10.0.0.1/24)" }
        val ipStr = trimmed.substring(0, slash)
        val prefix = trimmed.substring(slash + 1).toIntOrNull()
        require(prefix != null && prefix in 0..32) { "prefix must be 0..32" }
        val ip = parseIpv4(ipStr)
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val wildcard = mask.inv() and 0xFFFFFFFFL
        val network = ip and mask
        val broadcast = network or wildcard
        val total = 1L shl (32 - prefix)
        val (first, last, usable) = when (prefix) {
            32 -> Triple(network, network, 1L)
            31 -> Triple(network, broadcast, 2L)
            else -> Triple(network + 1L, broadcast - 1L, (total - 2L).coerceAtLeast(0L))
        }
        CidrInfo(
            input = trimmed,
            ip = formatIpv4(ip),
            prefix = prefix,
            network = formatIpv4(network),
            broadcast = formatIpv4(broadcast),
            netmask = formatIpv4(mask),
            wildcard = formatIpv4(wildcard),
            firstUsable = formatIpv4(first),
            lastUsable = formatIpv4(last),
            usableHosts = usable,
            totalAddresses = total,
        )
    }

    private fun parseIpv4(s: String): Long {
        val parts = s.split('.')
        require(parts.size == 4) { "invalid IPv4 address '$s'" }
        var ip = 0L
        for (p in parts) {
            require(p.isNotEmpty() && p.all { it in '0'..'9' }) { "invalid octet '$p'" }
            val n = p.toIntOrNull()
            require(n != null && n in 0..255) { "octet out of range '$p'" }
            ip = (ip shl 8) or n.toLong()
        }
        return ip
    }

    private fun formatIpv4(ip: Long): String =
        "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"

    const val DEFAULT_PASS_LEN = 20
    const val MIN_PASS_LEN = 8
    const val MAX_PASS_LEN = 128

    private const val HEX_CHARS = "0123456789abcdef"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#%^&*()-_=+[]{}?"
    private const val ALL_PASS_CHARS = UPPER + LOWER + DIGITS + SYMBOLS

    private val DEFANG_HTTPS = Regex("(?i)\\bhttps://")
    private val DEFANG_HTTP = Regex("(?i)\\bhttp://")
    private val DEFANG_FTP = Regex("(?i)\\bftp://")
    private val REFANG_HTTPS = Regex("(?i)\\bhxxps://")
    private val REFANG_HTTP = Regex("(?i)\\bhxxp://")
    private val REFANG_FTP = Regex("(?i)\\bfxp://")
    private val UNDEFANGED_DOT = Regex("(?<!\\[)\\.(?!\\])")
    private val UNDEFANGED_AT = Regex("(?<!\\[)@(?!\\])")

    /** Recursive-descent arithmetic & programmer expression parser. */
    private class ExprParser(private val s: String) {
        private var pos = 0

        fun parseExpression(): Double = parseBitOr()

        fun expectEnd() {
            skipWs()
            if (pos < s.length) throw IllegalArgumentException("unexpected '${s.substring(pos)}'")
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? {
            skipWs()
            return if (pos < s.length) s[pos] else null
        }

        private fun match(ch: Char): Boolean {
            if (peek() == ch) { pos++; return true }
            return false
        }

        private fun matchStr(tok: String): Boolean {
            skipWs()
            if (s.startsWith(tok, pos)) { pos += tok.length; return true }
            return false
        }

        private fun parseBitOr(): Double {
            var left = parseBitAnd()
            while (match('|')) {
                val right = parseBitAnd()
                left = (requireInt(left) or requireInt(right)).toDouble()
            }
            return left
        }

        private fun parseBitAnd(): Double {
            var left = parseShift()
            while (match('&')) {
                val right = parseShift()
                left = (requireInt(left) and requireInt(right)).toDouble()
            }
            return left
        }

        private fun parseShift(): Double {
            var left = parseAddSub()
            while (true) {
                left = when {
                    matchStr("<<") -> (requireInt(left) shl requireInt(parseAddSub()).toInt()).toDouble()
                    matchStr(">>") -> (requireInt(left) shr requireInt(parseAddSub()).toInt()).toDouble()
                    else -> return left
                }
            }
        }

        private fun parseAddSub(): Double {
            var left = parseMulDiv()
            while (true) {
                left = when {
                    match('+') -> left + parseMulDiv()
                    match('-') -> left - parseMulDiv()
                    else -> return left
                }
            }
        }

        private fun parseMulDiv(): Double {
            var left = parseUnary()
            while (true) {
                left = when {
                    match('*') -> left * parseUnary()
                    match('/') -> {
                        val r = parseUnary()
                        require(r != 0.0) { "division by zero" }
                        left / r
                    }
                    match('%') -> {
                        val r = parseUnary()
                        require(r != 0.0) { "modulo by zero" }
                        left % r
                    }
                    else -> return left
                }
            }
        }

        private fun parseUnary(): Double = when {
            match('+') -> parseUnary()
            match('-') -> -parseUnary()
            match('~') -> requireInt(parseUnary()).inv().toDouble()
            else -> parsePower()
        }

        private fun parsePower(): Double {
            val base = parsePrimary()
            return if (match('^')) {
                val exp = parseUnary()
                base.pow(exp)
            } else {
                base
            }
        }

        private fun parsePrimary(): Double {
            skipWs()
            if (match('(')) {
                val v = parseExpression()
                require(match(')')) { "missing ')'" }
                return v
            }
            if (pos >= s.length) throw IllegalArgumentException("unexpected end of expression")

            // Hex literal 0x...
            if (s.startsWith("0x", pos, ignoreCase = true)) {
                pos += 2
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] in 'a'..'f' || s[pos] in 'A'..'F' || s[pos] == '_')) pos++
                val digits = s.substring(start, pos).replace("_", "")
                require(digits.isNotEmpty()) { "empty hex literal" }
                return java.lang.Long.parseUnsignedLong(digits, 16).toDouble()
            }

            // Binary literal 0b...
            if (s.startsWith("0b", pos, ignoreCase = true)) {
                pos += 2
                val start = pos
                while (pos < s.length && (s[pos] == '0' || s[pos] == '1' || s[pos] == '_')) pos++
                val digits = s.substring(start, pos).replace("_", "")
                require(digits.isNotEmpty()) { "empty binary literal" }
                return java.lang.Long.parseUnsignedLong(digits, 2).toDouble()
            }

            // Decimal number
            if (s[pos].isDigit() || s[pos] == '.') {
                val start = pos
                var hasDot = false
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.' || s[pos] == '_')) {
                    if (s[pos] == '.') {
                        require(!hasDot) { "invalid number" }
                        hasDot = true
                    }
                    pos++
                }
                val token = s.substring(start, pos).replace("_", "")
                return token.toDoubleOrNull() ?: throw IllegalArgumentException("invalid number '$token'")
            }

            // Constants & simple functions
            if (s[pos].isLetter()) {
                val start = pos
                while (pos < s.length && s[pos].isLetterOrDigit()) pos++
                val name = s.substring(start, pos).lowercase(Locale.ROOT)
                return when (name) {
                    "pi" -> PI
                    "e" -> E
                    "sqrt" -> {
                        require(match('(')) { "expected '(' after sqrt" }
                        val arg = parseExpression()
                        require(match(')')) { "missing ')'" }
                        require(arg >= 0.0) { "sqrt of negative number" }
                        sqrt(arg)
                    }
                    "abs" -> {
                        require(match('(')) { "expected '(' after abs" }
                        val arg = parseExpression()
                        require(match(')')) { "missing ')'" }
                        abs(arg)
                    }
                    else -> throw IllegalArgumentException("unknown identifier '$name'")
                }
            }

            throw IllegalArgumentException("unexpected '${s[pos]}'")
        }

        private fun requireInt(v: Double): Long {
            require(v.isFinite() && v == floor(v) && abs(v) <= MAX_EXACT_INT) {
                "bitwise operator requires integer operand"
            }
            return v.toLong()
        }
    }
}
