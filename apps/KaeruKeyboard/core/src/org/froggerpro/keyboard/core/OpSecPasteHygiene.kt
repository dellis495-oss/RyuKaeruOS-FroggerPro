// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

import java.security.SecureRandom
import java.util.Locale

data class HiddenCharFinding(
    val codePoint: Int,
    val label: String,
    val isBidi: Boolean,
    val count: Int,
)

data class HiddenCharReport(
    val totalCount: Int,
    val zeroWidthCount: Int,
    val bidiCount: Int,
    val findings: List<HiddenCharFinding>,
) {
    val hasWarnings: Boolean get() = totalCount > 0

    fun summary(): String {
        if (!hasWarnings) return "Clean (no hidden zero-width or bidi chars)"
        val parts = mutableListOf<String>()
        if (bidiCount > 0) parts.add("$bidiCount bidi override/isolate")
        if (zeroWidthCount > 0) parts.add("$zeroWidthCount zero-width")
        return "Warning: ${parts.joinToString(", ")}"
    }
}

data class PasteHygieneResult(
    val sanitized: String,
    val trackersRemoved: Int,
    val hiddenReport: HiddenCharReport,
) {
    val changed: Boolean get() = trackersRemoved > 0 || hiddenReport.hasWarnings
}

/**
 * Pure-Kotlin OpSec paste hygiene & ephemeral passphrase helper for KaeruKeyboard.
 * Zero Android dependencies, zero clipboard persistence, zero history retention.
 */
object OpSecPasteHygiene {
    private val TRACKER_EXACT = setOf(
        "fbclid", "gclid", "mc_eid", "igshid", "si", "ref_src",
        "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid",
        "ttclid", "igsh", "ref_url", "spm",
    )
    private val TRACKER_PREFIXES = listOf("utm_")
    private val URL_REGEX = Regex("""(?i)\bhttps?://[^\s<>"']+""")
    private val defaultRng = SecureRandom()

    fun isZeroWidth(cp: Int): Boolean = cp in 0x200B..0x200D || cp == 0xFEFF

    fun isBidiControl(cp: Int): Boolean =
        cp == 0x200E || cp == 0x200F || cp in 0x202A..0x202E || cp in 0x2066..0x2069

    fun isHiddenControl(cp: Int): Boolean = isZeroWidth(cp) || isBidiControl(cp)

    private fun labelForCodePoint(cp: Int): String = when (cp) {
        0x200B -> "ZWSP"
        0x200C -> "ZWNJ"
        0x200D -> "ZWJ"
        0x200E -> "LRM"
        0x200F -> "RLM"
        0x202A -> "LRE"
        0x202B -> "RLE"
        0x202C -> "PDF"
        0x202D -> "LRO"
        0x202E -> "RLO"
        0x2066 -> "LRI"
        0x2067 -> "RLI"
        0x2068 -> "FSI"
        0x2069 -> "PDI"
        0xFEFF -> "BOM"
        else -> "U+%04X".format(Locale.ROOT, cp)
    }

    /** Inspects [input] for zero-width (`U+200B..200D`, `FEFF`) and bidi (`200E..200F`, `202A..202E`, `2066..2069`) chars. */
    fun detectHiddenChars(input: String): HiddenCharReport {
        val counts = LinkedHashMap<Int, Int>()
        var zw = 0
        var bidi = 0
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (isBidiControl(cp)) {
                bidi++
                counts[cp] = (counts[cp] ?: 0) + 1
            } else if (isZeroWidth(cp)) {
                zw++
                counts[cp] = (counts[cp] ?: 0) + 1
            }
            i += charCount
        }
        val findings = counts.entries.map { (cp, count) ->
            HiddenCharFinding(cp, labelForCodePoint(cp), isBidiControl(cp), count)
        }
        return HiddenCharReport(zw + bidi, zw, bidi, findings)
    }

    /** Removes all zero-width and bidi homograph/override characters from [input]. */
    fun stripHiddenChars(input: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (!isHiddenControl(cp)) sb.appendCodePoint(cp)
            i += charCount
        }
        return sb.toString()
    }

    /** Strips tracking query parameters from URLs in [input], returning (cleanedText, removedCount). */
    fun stripTrackersWithCount(input: String): Pair<String, Int> {
        var removed = 0
        if (!URL_REGEX.containsMatchIn(input)) {
            if ('?' !in input) return input to 0
            return stripSingleUrl(input)
        }
        val out = URL_REGEX.replace(input) { match ->
            val raw = match.value
            val trimmedEnd = raw.trimEnd('.', ',', ';', ')', ']')
            val suffix = raw.substring(trimmedEnd.length)
            val (clean, n) = stripSingleUrl(trimmedEnd)
            removed += n
            clean + suffix
        }
        return out to removed
    }

    private fun stripSingleUrl(url: String): Pair<String, Int> {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url to 0
        val hashIdx = url.indexOf('#', qIdx)
        val base = url.substring(0, qIdx)
        val query = if (hashIdx >= 0) url.substring(qIdx + 1, hashIdx) else url.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        if (query.isEmpty()) return (base + fragment) to 0

        var removed = 0
        val kept = mutableListOf<String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eqIdx = part.indexOf('=')
            val key = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase(Locale.ROOT)
            if (isTrackerParam(key)) {
                removed++
            } else {
                kept.add(part)
            }
        }
        val rebuilt = if (kept.isEmpty()) base + fragment else "$base?${kept.joinToString("&")}$fragment"
        return rebuilt to removed
    }

    private fun isTrackerParam(key: String): Boolean =
        key in TRACKER_EXACT || TRACKER_PREFIXES.any { key.startsWith(it) }

    /** Combined paste hygiene: detects & removes hidden zero-width/bidi chars, then strips URL trackers. */
    fun inspectAndSanitize(input: String): PasteHygieneResult {
        val hidden = detectHiddenChars(input)
        val dehidden = if (hidden.hasWarnings) stripHiddenChars(input) else input
        val (cleaned, trackersRemoved) = stripTrackersWithCount(dehidden)
        return PasteHygieneResult(cleaned, trackersRemoved, hidden)
    }

    /** Ephemeral Diceware passphrase generator backed by [SecretGen.WORDLIST] without clipboard persistence. */
    @JvmOverloads
    fun generateDiceware(
        words: Int = 6,
        separator: String = "-",
        nextInt: (bound: Int) -> Int = { bound -> defaultRng.nextInt(bound) },
    ): GeneratedSecret = SecretGen.passphrase(words = words, separator = separator, nextInt = nextInt)
}
