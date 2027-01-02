// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// RFC 6238 TOTP generator, Base32 decoder, and otpauth:// URI parser.
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class TotpSpec(
    val secret: String,
    val issuer: String = "",
    val account: String = "",
    val algorithm: String = "SHA1",
    val digits: Int = 6,
    val period: Int = 30,
) {
    fun toUri(): String {
        val label = when {
            issuer.isNotEmpty() && account.isNotEmpty() -> "$issuer:$account"
            account.isNotEmpty() -> account
            issuer.isNotEmpty() -> issuer
            else -> "Account"
        }
        val params = mutableListOf("secret=${secret.uppercase().replace(" ", "").trimEnd('=')}")
        if (issuer.isNotEmpty()) params.add("issuer=${percentEncode(issuer)}")
        if (algorithm.uppercase() != "SHA1") params.add("algorithm=${algorithm.uppercase()}")
        if (digits != 6) params.add("digits=$digits")
        if (period != 30) params.add("period=$period")
        return "otpauth://totp/${percentEncode(label, keepColon = true)}?${params.joinToString("&")}"
    }

    private fun percentEncode(s: String, keepColon: Boolean = false): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val safe = (c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code ||
                (keepColon && c == ':'.code)
            if (safe) append(c.toChar()) else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }
}

object Totp {
    private const val B32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun decodeBase32(input: String): ByteArray {
        val clean = input.uppercase().filter { it !in " \t\r\n-=" }
        require(clean.isNotEmpty()) { "Empty Base32 secret" }
        var buffer = 0
        var bitsLeft = 0
        val out = ArrayList<Byte>((clean.length * 5) / 8)
        for (ch in clean) {
            val idx = B32_ALPHABET.indexOf(ch)
            require(idx >= 0) { "Invalid Base32 character '$ch'" }
            buffer = (buffer shl 5) or idx
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer shr bitsLeft) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    fun code(
        secret: String,
        timestampSeconds: Long = System.currentTimeMillis() / 1000L,
        period: Int = 30,
        digits: Int = 6,
        algorithm: String = "SHA1",
    ): Pair<String, Int> {
        require(period in 1..300) { "Invalid TOTP period: $period" }
        require(digits in 6..8) { "Unsupported TOTP digits: $digits" }
        val key = decodeBase32(secret)
        val counter = Math.floorDiv(timestampSeconds, period.toLong())
        val rem = (period.toLong() - Math.floorMod(timestampSeconds, period.toLong())).toInt()
        val msg = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(counter).array()
        val jcaAlgo = when (algorithm.uppercase()) {
            "SHA1" -> "HmacSHA1"
            "SHA256" -> "HmacSHA256"
            "SHA512" -> "HmacSHA512"
            else -> throw IllegalArgumentException("Unsupported TOTP algorithm: $algorithm")
        }
        val digest = try {
            val mac = Mac.getInstance(jcaAlgo)
            mac.init(SecretKeySpec(key, jcaAlgo))
            mac.doFinal(msg)
        } finally {
            key.fill(0)
        }
        val offset = digest.last().toInt() and 0x0F
        val bin = ((digest[offset].toInt() and 0x7F) shl 24) or
            ((digest[offset + 1].toInt() and 0xFF) shl 16) or
            ((digest[offset + 2].toInt() and 0xFF) shl 8) or
            (digest[offset + 3].toInt() and 0xFF)
        var mod = 1
        repeat(digits) { mod *= 10 }
        val formatted = (bin % mod).toString().padStart(digits, '0')
        return formatted to rem
    }

    fun parseOtpAuth(uri: String): TotpSpec {
        val raw = uri.trim()
        require(raw.lowercase().startsWith("otpauth://totp/")) { "Expected otpauth://totp/... URI" }
        val after = raw.substring("otpauth://totp/".length)
        val qIdx = after.indexOf('?')
        val labelRaw = if (qIdx >= 0) after.substring(0, qIdx) else after
        val queryRaw = if (qIdx >= 0) after.substring(qIdx + 1) else ""
        val label = percentDecode(labelRaw)
        val params = LinkedHashMap<String, String>()
        if (queryRaw.isNotEmpty()) {
            for (part in queryRaw.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                if (eq > 0) {
                    params[part.substring(0, eq).lowercase()] = percentDecode(part.substring(eq + 1))
                }
            }
        }
        val secret = (params["secret"] ?: "").replace(" ", "").uppercase()
        require(secret.isNotEmpty()) { "Missing TOTP secret" }
        decodeBase32(secret)
        val colon = label.indexOf(':')
        val issuer: String
        val account: String
        if (colon >= 0) {
            issuer = params["issuer"]?.takeIf { it.isNotEmpty() } ?: label.substring(0, colon).trim()
            account = label.substring(colon + 1).trim()
        } else {
            issuer = (params["issuer"] ?: "").trim()
            account = label.trim()
        }
        val algo = (params["algorithm"] ?: "SHA1").uppercase()
        require(algo in setOf("SHA1", "SHA256", "SHA512")) { "Unsupported TOTP algorithm: $algo" }
        val digits = (params["digits"] ?: "6").toIntOrNull() ?: error("Invalid TOTP digits")
        require(digits in 6..8) { "Unsupported TOTP digits: $digits" }
        val period = (params["period"] ?: "30").toIntOrNull() ?: error("Invalid TOTP period")
        require(period in 1..300) { "Invalid TOTP period: $period" }
        return TotpSpec(secret = secret, issuer = issuer, account = account, algorithm = algo, digits = digits, period = period)
    }

    private fun percentDecode(s: String): String {
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                val v = hex.toIntOrNull(16)
                if (v != null) {
                    bytes.add(v.toByte())
                    i += 3
                    continue
                }
            } else if (ch == '+') {
                bytes.add(' '.code.toByte())
                i++
                continue
            }
            for (b in ch.toString().toByteArray(Charsets.UTF_8)) bytes.add(b)
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}
