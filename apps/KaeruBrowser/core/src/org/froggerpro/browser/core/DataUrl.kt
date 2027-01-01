// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser.core

import java.io.ByteArrayOutputStream
import java.util.Base64

/** Reads files that a page writes into an address itself: `data:text/csv;base64,YSxi`. */
object DataUrl {
    /** The content, or null when [url] is not a valid data address. */
    fun bytes(url: String): ByteArray? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val plain = percent(url, comma + 1) ?: return null
        if (!url.substring(5, comma).trimEnd().endsWith(";base64", ignoreCase = true)) return plain
        // Line breaks and a missing end are allowed in browsers.
        var n = 0
        for (b in plain) if (b.toInt() !in SPACE) plain[n++] = b
        return try { Base64.getDecoder().decode(if (n == plain.size) plain else plain.copyOf(n)) } catch (_: IllegalArgumentException) { null }
    }

    private val SPACE = setOf(9, 10, 12, 13, 32)

    private fun percent(s: String, from: Int): ByteArray? {
        val out = ByteArrayOutputStream(s.length - from)
        var i = from
        while (i < s.length) {
            val c = s[i]
            when {
                c == '#' -> break
                c == '%' -> {
                    val hi = s.getOrNull(i + 1)?.digitToIntOrNull(16)
                    val lo = s.getOrNull(i + 2)?.digitToIntOrNull(16)
                    if (hi == null || lo == null) return null
                    out.write(hi * 16 + lo)
                    i += 3
                    continue
                }
                c.code < 0x80 -> out.write(c.code)
                Character.isHighSurrogate(c) && i + 1 < s.length -> { out.write(s.substring(i, i + 2).toByteArray()); i++ }
                else -> out.write(c.toString().toByteArray())
            }
            i++
        }
        return out.toByteArray()
    }
}
