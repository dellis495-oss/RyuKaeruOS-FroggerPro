// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// 100% Offline Privacy Hygiene & Crypto Studio:
// - URL tracker scrubber, SafeLinks/Google/Facebook/YouTube/Proofpoint redirect unwrapper,
//   and Punycode (xn--) / IDN homograph detector.
// - CSPRNG secret studio (Custom Password, Diceware Passphrase, Hex 128/256, Base64URL, UUIDv4).
// - Offline password strength & pattern auditor (entropy, crack-time tier, walks, repeats, dates).
// - Deep Unicode confusable, Trojan-Source BiDi (U+202E), and Tag-character stego inspector.
package org.froggerpro.privacyaudit

import java.net.IDN
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import kotlin.math.log2

object PrivacyTools {

    private val RNG = SecureRandom()

    // ----------------------------- Offline URL Tracker Scrubber & Unwrapper -----------------------------

    enum class UrlCleanMode(val title: String) {
        STANDARD("Standard UTM/Ads"),
        AGGRESSIVE("Aggressive"),
        STRIP_ALL("Strip All Query"),
    }

    data class UrlCleanResult(
        val original: String,
        val cleaned: String,
        val unwrappedFrom: String? = null,
        val removedParams: List<String> = emptyList(),
        val punycodeWarning: Boolean = false,
        val homographWarning: Boolean = false,
        val hostDecoded: String? = null,
        val isCleartextHttp: Boolean = false,
    )

    private val STANDARD_TRACKER_EXACT = setOf(
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "msclkid", "yclid", "twclid", "ttclid",
        "li_fat_id", "epik", "sccid", "irclickid", "rb_clickid", "wickedid",
        "mc_cid", "mc_eid", "igshid", "igsh", "si", "ref_src", "ref_url", "spm",
        "_openstat", "vero_id", "hsctatracking", "_hsenc", "_hsmi", "mkt_tok",
        "oly_enc_id", "oly_anon_id", "s_cid", "icid", "ncid", "cmpid",
        "_ga", "_gl", "_gac", "ved", "ei", "oq", "gs_lcrp", "sourceid", "aqs", "feature", "pp",
        "yclid", "ysclid", "zanpid", "kclickid", "ef_id", "s_kwcid", "ad_id", "adset_id",
        "campaign_id", "hsa_acc", "hsa_cam", "hsa_grp", "hsa_ad", "hsa_src", "hsa_tgt",
        "hsa_kw", "hsa_mt", "hsa_net", "hsa_ver",
    )

    private val STANDARD_TRACKER_PREFIXES = listOf(
        "utm_", "pk_", "mtm_", "piwik_", "ga_", "hsa_", "oly_", "mc_", "fb_",
    )

    private val AGGRESSIVE_TRACKER_EXACT = setOf(
        "ref", "referrer", "source", "src", "campaign", "medium", "content", "term",
        "click_id", "clickid", "cid", "sid", "tid", "uid", "rid", "pid", "aid",
        "aff_id", "affiliate", "partner", "promo", "share", "shared", "tracking",
        "track", "trk", "tag", "linkcode", "psc", "qid", "sr", "keywords",
        "dib", "dib_tag", "smid", "spla", "crid", "sprefix", "th", "s", "t",
        "context", "app", "client", "u", "ei", "ved", "usg", "sa", "ust",
        "x_source", "via", "from", "origin", "email", "subscriber_id", "token",
    )

    private val AGGRESSIVE_TRACKER_PREFIXES = listOf(
        "pf_rd_", "pd_rd_", "ref_", "trk_", "track_", "aff_", "camp_", "ad_",
    )

    private data class ParsedUrl(
        val scheme: String,
        val authority: String,
        val host: String,
        val path: String,
        val query: String?,
        val fragment: String?,
    )

    private fun parseUrlParts(raw: String): ParsedUrl? {
        val trimmed = raw.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = trimmed.substring(0, schemeEnd).lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return null
        val afterScheme = trimmed.substring(schemeEnd + 3)
        val hashIdx = afterScheme.indexOf('#')
        val withoutHash = if (hashIdx >= 0) afterScheme.substring(0, hashIdx) else afterScheme
        val fragment = if (hashIdx >= 0) afterScheme.substring(hashIdx + 1) else null
        val qIdx = withoutHash.indexOf('?')
        val beforeQuery = if (qIdx >= 0) withoutHash.substring(0, qIdx) else withoutHash
        val query = if (qIdx >= 0) withoutHash.substring(qIdx + 1) else null
        val slashIdx = beforeQuery.indexOf('/')
        val authority = if (slashIdx >= 0) beforeQuery.substring(0, slashIdx) else beforeQuery
        val path = if (slashIdx >= 0) beforeQuery.substring(slashIdx) else ""
        if (authority.isBlank()) return null
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringBefore(']') + "]"
        } else {
            hostPort.substringBefore(':')
        }
        return ParsedUrl(scheme, authority, host, path, query, fragment)
    }

    private fun decodeParam(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun parseQueryPairs(query: String?): List<Pair<String, String?>> {
        if (query.isNullOrEmpty()) return emptyList()
        return query.split('&').filter { it.isNotEmpty() }.map { part ->
            val eq = part.indexOf('=')
            if (eq >= 0) part.substring(0, eq) to part.substring(eq + 1) else part to null
        }
    }

    private fun tryUnwrapOnce(url: String): Pair<String, String>? {
        val parts = parseUrlParts(url) ?: return null
        val hostLower = parts.host.lowercase(Locale.US)
        val pathLower = parts.path.lowercase(Locale.US)
        val pairs = parseQueryPairs(parts.query)

        // Proofpoint v3: https://urldefense.com/v3/__https://example.com/...__;...
        if (hostLower.endsWith("urldefense.com") && parts.path.contains("/v3/__")) {
            val start = parts.path.indexOf("__") + 2
            val end = parts.path.indexOf("__", start)
            if (end > start) {
                val inner = parts.path.substring(start, end)
                if (inner.startsWith("http://", true) || inner.startsWith("https://", true)) {
                    return "Proofpoint v3" to inner
                }
            }
        }

        // Proofpoint v2: urldefense.proofpoint.com/v2/url?u=...
        if (hostLower.endsWith("urldefense.proofpoint.com")) {
            val uVal = pairs.firstOrNull { it.first.equals("u", true) }?.second
            if (!uVal.isNullOrBlank()) {
                val restored = decodeParam(uVal.replace('-', '%').replace('_', '/'))
                if (restored.startsWith("http://", true) || restored.startsWith("https://", true)) {
                    return "Proofpoint v2" to restored
                }
            }
        }

        // Microsoft SafeLinks: *.safelinks.protection.outlook.com/?url=...
        if (hostLower.endsWith("safelinks.protection.outlook.com")) {
            val target = pairs.firstOrNull { it.first.equals("url", true) }?.second?.let { decodeParam(it) }
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                return "Microsoft SafeLinks" to target
            }
        }

        // Google redirect: www.google.com/url?q=... or ?url=...
        if ((hostLower == "google.com" || hostLower.endsWith(".google.com") || hostLower.contains(".google.")) &&
            (pathLower == "/url" || pathLower == "/imgres")
        ) {
            val target = pairs.firstOrNull { it.first.equals("q", true) || it.first.equals("url", true) }
                ?.second?.let { decodeParam(it) }
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                return "Google Redirect" to target
            }
        }

        // Facebook / Instagram link shim: l.facebook.com/l.php?u=..., lm.facebook.com/l.php?u=..., l.instagram.com/?u=...
        if (hostLower == "l.facebook.com" || hostLower == "lm.facebook.com" ||
            hostLower == "l.instagram.com" || hostLower == "l.messenger.com"
        ) {
            val target = pairs.firstOrNull { it.first.equals("u", true) }?.second?.let { decodeParam(it) }
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                return "Meta Link Shim" to target
            }
        }

        // YouTube redirect: youtube.com/redirect?q=...
        if ((hostLower == "youtube.com" || hostLower.endsWith(".youtube.com")) && pathLower == "/redirect") {
            val target = pairs.firstOrNull { it.first.equals("q", true) }?.second?.let { decodeParam(it) }
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                return "YouTube Redirect" to target
            }
        }

        // Generic redirector path (/redirect, /out, /goto, /track) with explicit http(s) url/target/redirect param
        if (pathLower.contains("redirect") || pathLower.startsWith("/out") || pathLower.startsWith("/goto")) {
            val target = pairs.firstOrNull { (k, _) ->
                val kl = k.lowercase(Locale.US)
                kl == "url" || kl == "target" || kl == "redirect" || kl == "dest" || kl == "destination" || kl == "r"
            }?.second?.let { decodeParam(it) }
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                return "Redirect Wrapper ($hostLower)" to target
            }
        }

        return null
    }

    private fun isTrackerParam(name: String, mode: UrlCleanMode): Boolean {
        val k = name.lowercase(Locale.US)
        return when (mode) {
            UrlCleanMode.STRIP_ALL -> true
            UrlCleanMode.STANDARD ->
                k in STANDARD_TRACKER_EXACT || STANDARD_TRACKER_PREFIXES.any { k.startsWith(it) }
            UrlCleanMode.AGGRESSIVE ->
                k in STANDARD_TRACKER_EXACT ||
                    STANDARD_TRACKER_PREFIXES.any { k.startsWith(it) } ||
                    k in AGGRESSIVE_TRACKER_EXACT ||
                    AGGRESSIVE_TRACKER_PREFIXES.any { k.startsWith(it) }
        }
    }

    /**
     * Offline URL tracker scrubber & redirect unwrapper.
     * Unwraps nested SafeLinks / Google / Meta / YouTube / Proofpoint wrappers, strips tracking
     * query parameters per [mode], and flags Punycode (`xn--`), IDN homographs, and cleartext `http://`.
     */
    fun cleanUrl(rawInput: String, mode: UrlCleanMode = UrlCleanMode.STANDARD): UrlCleanResult {
        val original = rawInput.trim()
        if (original.isEmpty()) return UrlCleanResult("", "")
        val normalized = if ("://" !in original && '.' in original && ' ' !in original) {
            "https://$original"
        } else original

        var current = normalized
        val unwrapChain = mutableListOf<String>()
        for (hop in 0 until 4) {
            val unwrapped = tryUnwrapOnce(current) ?: break
            unwrapChain += unwrapped.first
            current = unwrapped.second
        }

        val parts = parseUrlParts(current) ?: return UrlCleanResult(
            original = original,
            cleaned = current,
            unwrappedFrom = unwrapChain.joinToString(" → ").ifEmpty { null },
        )

        val pairs = parseQueryPairs(parts.query)
        val kept = mutableListOf<String>()
        val removed = mutableListOf<String>()
        for ((k, v) in pairs) {
            if (isTrackerParam(k, mode)) {
                removed += k
            } else {
                kept += if (v != null) "$k=$v" else k
            }
        }

        // Clean tracking fragment if it looks like #utm_... or in STRIP_ALL if fragment contains utm_
        val cleanFrag = parts.fragment?.takeUnless { frag ->
            val fl = frag.lowercase(Locale.US)
            fl.startsWith("utm_") || fl.contains("fbclid=") || fl.contains("gclid=")
        }

        val rebuilt = buildString {
            append(parts.scheme).append("://").append(parts.authority).append(parts.path)
            if (kept.isNotEmpty()) append('?').append(kept.joinToString("&"))
            if (cleanFrag != null) append('#').append(cleanFrag)
        }

        val hostLower = parts.host.lowercase(Locale.US)
        val hasPunycode = hostLower.split('.').any { it.startsWith("xn--") }
        val decodedHost = runCatching { IDN.toUnicode(parts.host) }.getOrNull()
        val hostToInspect = decodedHost ?: parts.host
        val unicodeInfo = inspectUnicodeDeep(hostToInspect)
        val hasNonAsciiHost = hostToInspect.any { it.code > 0x7F }
        val homograph = unicodeInfo.mixedScriptWarning || unicodeInfo.homoglyphCount > 0 || (hasPunycode && hasNonAsciiHost)

        return UrlCleanResult(
            original = original,
            cleaned = rebuilt,
            unwrappedFrom = unwrapChain.joinToString(" → ").ifEmpty { null },
            removedParams = removed,
            punycodeWarning = hasPunycode,
            homographWarning = homograph,
            hostDecoded = decodedHost?.takeIf { it != parts.host },
            isCleartextHttp = parts.scheme == "http",
        )
    }

    // ----------------------------- Expanded CSPRNG Secret & Passphrase Studio -----------------------------

    enum class SecretMode(val title: String) {
        PASSWORD("Password"),
        PASSPHRASE("Diceware"),
        HEX_128("Hex 128b"),
        HEX_256("Hex 256b"),
        BASE64URL("Base64URL"),
        UUID_V4("UUIDv4"),
    }

    data class PasswordOptions(
        val length: Int = 24,
        val useLower: Boolean = true,
        val useUpper: Boolean = true,
        val useDigits: Boolean = true,
        val useSymbols: Boolean = true,
        val excludeAmbiguous: Boolean = false,
    )

    data class PassphraseOptions(
        val words: Int = 6,
        val separator: String = "-",
        val capitalize: Boolean = false,
        val appendDigit: Boolean = false,
    )

    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val DIGITS = "0123456789"
    private const val SYMBOLS = "!@#\$%^&*()-_=+[]{}:;,.?"
    private val AMBIGUOUS = setOf('0', 'O', 'o', '1', 'l', 'I', '|')

    fun generateCustomPassword(opts: PasswordOptions): Pair<String, Double> {
        val len = opts.length.coerceIn(4, 128)
        fun filter(s: String): String = if (opts.excludeAmbiguous) s.filter { it !in AMBIGUOUS } else s

        val buckets = mutableListOf<String>()
        if (opts.useLower) buckets += filter(LOWER)
        if (opts.useUpper) buckets += filter(UPPER)
        if (opts.useDigits) buckets += filter(DIGITS)
        if (opts.useSymbols) buckets += filter(SYMBOLS)
        if (buckets.isEmpty()) buckets += filter(LOWER)

        val pool = buckets.joinToString("")
        val chars = CharArray(len)
        var idx = 0
        // Guarantee at least one char from each selected bucket when length allows.
        for (b in buckets) {
            if (idx < len) {
                chars[idx++] = b[RNG.nextInt(b.length)]
            }
        }
        while (idx < len) {
            chars[idx++] = pool[RNG.nextInt(pool.length)]
        }
        // CSPRNG Fisher-Yates shuffle.
        for (i in len - 1 downTo 1) {
            val j = RNG.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        val entropy = len * log2(pool.length.toDouble())
        return String(chars) to entropy
    }

    fun generateCustomPassphrase(opts: PassphraseOptions, list: List<String>): Pair<String, Double> {
        val safeList = if (list.isNotEmpty()) list else listOf("anchor", "cipher", "falcon", "quartz")
        val count = opts.words.coerceIn(2, 16)
        val picked = MutableList(count) {
            val w = safeList[RNG.nextInt(safeList.size)]
            if (opts.capitalize && w.isNotEmpty()) {
                w.replaceFirstChar { it.uppercaseChar() }
            } else w
        }
        var entropy = count * log2(safeList.size.toDouble())
        if (opts.appendDigit) {
            val digitIdx = RNG.nextInt(count)
            val digit = RNG.nextInt(10)
            picked[digitIdx] = picked[digitIdx] + digit.toString()
            entropy += log2(10.0)
        }
        return picked.joinToString(opts.separator) to entropy
    }

    fun generateHexToken(bits: Int = 256): Pair<String, Double> {
        val bytes = ByteArray((bits.coerceIn(64, 512) + 7) / 8)
        RNG.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return hex to (bytes.size * 8.0)
    }

    fun generateBase64UrlSecret(byteCount: Int = 32): Pair<String, Double> {
        val bytes = ByteArray(byteCount.coerceIn(12, 64))
        RNG.nextBytes(bytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return encoded to (bytes.size * 8.0)
    }

    fun generateUuidV4(): Pair<String, Double> {
        val b = ByteArray(16)
        RNG.nextBytes(b)
        b[6] = ((b[6].toInt() and 0x0F) or 0x40).toByte() // version 4
        b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
        val hex = b.joinToString("") { "%02x".format(it) }
        val uuid = "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
        return uuid to 122.0
    }

    // ----------------------------- Offline Password Strength & Pattern Auditor -----------------------------

    data class PasswordAuditReport(
        val length: Int,
        val rawEntropyBits: Double,
        val effectiveEntropyBits: Double,
        val tierIndex: Int,
        val crackTimeTier: String,
        val hasLower: Boolean,
        val hasUpper: Boolean,
        val hasDigits: Boolean,
        val hasSymbols: Boolean,
        val hasUnicode: Boolean,
        val warnings: List<String>,
    )

    private val KEYBOARD_ROWS = listOf(
        "qwertyuiop",
        "asdfghjkl",
        "zxcvbnm",
        "qwertzuiop",
        "azertyuiop",
        "1234567890",
        "1qaz2wsx3edc4rfv5tgb6yhn7ujm8ik,9ol.0p;/",
        "!@#\$%^&*()",
    )

    private val COMMON_WEAK_SUBSTRINGS = listOf(
        "password", "passw0rd", "admin", "letmein", "welcome", "dragon", "monkey",
        "master", "shadow", "football", "iloveyou", "trustno1", "sunshine", "princess",
        "secret", "login", "root", "toor", "qwerty", "asdfgh", "zxcvbn", "abcdef",
        "android", "google", "lineage", "nothing", "kaeru", "123456", "654321", "111111",
    )

    private val RE_YEAR = Regex("""(?<!\d)(?:19[5-9]\d|20[0-3]\d)(?!\d)""")
    private val RE_REPEAT_CHAR = Regex("""(.)\1{2,}""")
    private val RE_REPEAT_CHUNK = Regex("""(.{2,6})\1+""")

    private fun normalizeLeet(s: String): String = buildString(s.length) {
        for (c in s.lowercase(Locale.US)) {
            append(
                when (c) {
                    '0' -> 'o'
                    '1', '!' -> 'i'
                    '3' -> 'e'
                    '4', '@' -> 'a'
                    '5', '$' -> 's'
                    '7' -> 't'
                    '8' -> 'b'
                    else -> c
                },
            )
        }
    }

    private fun hasKeyboardWalk(lower: String): String? {
        if (lower.length < 4) return null
        for (row in KEYBOARD_ROWS) {
            val rev = row.reversed()
            for (i in 0..row.length - 4) {
                val sub = row.substring(i, i + 4)
                if (sub in lower) return sub
                val rsub = rev.substring(i, i + 4)
                if (rsub in lower) return rsub
            }
        }
        return null
    }

    private fun hasSequentialRun(s: String): Boolean {
        if (s.length < 4) return false
        var asc = 1
        var desc = 1
        for (i in 1 until s.length) {
            val d = s[i].code - s[i - 1].code
            if (d == 1) {
                asc++
                desc = 1
            } else if (d == -1) {
                desc++
                asc = 1
            } else {
                asc = 1
                desc = 1
            }
            if (asc >= 4 || desc >= 4) return true
        }
        return false
    }

    fun auditPassword(candidate: String): PasswordAuditReport {
        if (candidate.isEmpty()) {
            return PasswordAuditReport(
                length = 0,
                rawEntropyBits = 0.0,
                effectiveEntropyBits = 0.0,
                tierIndex = 0,
                crackTimeTier = "Empty",
                hasLower = false,
                hasUpper = false,
                hasDigits = false,
                hasSymbols = false,
                hasUnicode = false,
                warnings = emptyList(),
            )
        }
        val hasLower = candidate.any { it in 'a'..'z' }
        val hasUpper = candidate.any { it in 'A'..'Z' }
        val hasDigits = candidate.any { it in '0'..'9' }
        val hasUnicode = candidate.any { it.code > 0x7E }
        val hasSymbols = candidate.any { it.code in 0x20..0x7E && !it.isLetterOrDigit() }

        var pool = 0
        if (hasLower) pool += 26
        if (hasUpper) pool += 26
        if (hasDigits) pool += 10
        if (hasSymbols) pool += 33
        if (hasUnicode) pool += 64
        if (pool == 0) pool = 1

        val rawBits = candidate.length * log2(pool.toDouble())
        var effective = rawBits
        val warnings = mutableListOf<String>()
        val lower = candidate.lowercase(Locale.US)
        val deLeet = normalizeLeet(candidate)

        if (candidate.length < 8) {
            warnings += "Very short (${candidate.length} chars) — aim for 14+ characters"
            effective *= 0.65
        } else if (candidate.length < 12) {
            warnings += "Short (${candidate.length} chars) — 14+ characters recommended"
            effective *= 0.85
        }

        val walk = hasKeyboardWalk(lower)
        if (walk != null) {
            warnings += "Keyboard walk detected (\"$walk\")"
            effective -= 18.0
        }

        if (hasSequentialRun(lower)) {
            warnings += "Sequential character/digit run (e.g. abcd / 1234)"
            effective -= 15.0
        }

        if (RE_REPEAT_CHAR.containsMatchIn(candidate)) {
            warnings += "Repeated identical characters (3+ in a row)"
            effective -= 14.0
        } else if (RE_REPEAT_CHUNK.containsMatchIn(lower)) {
            warnings += "Repeated pattern chunk detected"
            effective -= 12.0
        }

        RE_YEAR.find(candidate)?.value?.let { yr ->
            warnings += "Contains calendar year ($yr) — easy dictionary guess"
            effective -= 10.0
        }

        val weakHit = COMMON_WEAK_SUBSTRINGS.firstOrNull { w -> w in lower || w in deLeet }
        if (weakHit != null) {
            warnings += "Contains common/weak word or l33t variant (\"$weakHit\")"
            effective -= 26.0
        }

        val uniqueRatio = candidate.toSet().size.toDouble() / candidate.length.toDouble()
        if (candidate.length >= 6 && uniqueRatio < 0.45) {
            warnings += "Low character diversity (${candidate.toSet().size} unique chars)"
            effective *= 0.72
        }

        val classesUsed = listOf(hasLower, hasUpper, hasDigits, hasSymbols).count { it }
        if (classesUsed <= 1 && candidate.length < 16) {
            warnings += "Single character class only"
        }

        effective = effective.coerceIn(0.0, rawBits)

        val tierIndex = when {
            effective < 36.0 -> 0
            effective < 56.0 -> 1
            effective < 76.0 -> 2
            effective < 100.0 -> 3
            else -> 4
        }
        val crackTier = when {
            effective < 30.0 -> "Instant (< 1 sec @ 10B/s GPU)"
            effective < 44.0 -> "Seconds to Minutes"
            effective < 56.0 -> "Hours to Days"
            effective < 70.0 -> "Months to Years"
            effective < 86.0 -> "Centuries"
            else -> "10^6+ Years (Offline-Resistant)"
        }

        return PasswordAuditReport(
            length = candidate.length,
            rawEntropyBits = rawBits,
            effectiveEntropyBits = effective,
            tierIndex = tierIndex,
            crackTimeTier = crackTier,
            hasLower = hasLower,
            hasUpper = hasUpper,
            hasDigits = hasDigits,
            hasSymbols = hasSymbols,
            hasUnicode = hasUnicode,
            warnings = warnings,
        )
    }

    // ----------------------------- Deep Unicode Confusable, Trojan-Source & Stego Inspector -----------------------------

    enum class UnicodeFindingKind(val label: String) {
        TROJAN_BIDI("BiDi / Trojan Source"),
        TAG_STEGO("Tag Watermark / Stego"),
        ZERO_WIDTH("Zero-Width / Invisible"),
        HOMOGLYPH("Confusable Homoglyph"),
        CONTROL("Control Char"),
    }

    data class UnicodeFinding(
        val index: Int,
        val codePoint: Int,
        val hex: String,
        val name: String,
        val script: String,
        val kind: UnicodeFindingKind,
        val lookalikeAscii: Char? = null,
    )

    data class DeepUnicodeReport(
        val original: String,
        val cleaned: String,
        val deconfusable: String,
        val findings: List<UnicodeFinding>,
        val removedCount: Int,
        val trojanBidiCount: Int,
        val tagStegoCount: Int,
        val hiddenTagPayload: String,
        val zeroWidthCount: Int,
        val homoglyphCount: Int,
        val mixedScriptWarning: Boolean,
        val scriptsFound: List<String>,
    )

    private val TROJAN_BIDI_CODEPOINTS = mapOf(
        0x202A to "LEFT-TO-RIGHT EMBEDDING (LRE)",
        0x202B to "RIGHT-TO-LEFT EMBEDDING (RLE)",
        0x202C to "POP DIRECTIONAL FORMATTING (PDF)",
        0x202D to "LEFT-TO-RIGHT OVERRIDE (LRO)",
        0x202E to "RIGHT-TO-LEFT OVERRIDE (RLO — Trojan Source!)",
        0x2066 to "LEFT-TO-RIGHT ISOLATE (LRI)",
        0x2067 to "RIGHT-TO-LEFT ISOLATE (RLI)",
        0x2068 to "FIRST STRONG ISOLATE (FSI)",
        0x2069 to "POP DIRECTIONAL ISOLATE (PDI)",
        0x200E to "LEFT-TO-RIGHT MARK (LRM)",
        0x200F to "RIGHT-TO-LEFT MARK (RLM)",
        0x061C to "ARABIC LETTER MARK (ALM)",
    )

    private val ZERO_WIDTH_CODEPOINTS = mapOf(
        0x200B to "ZERO WIDTH SPACE (ZWSP)",
        0x200C to "ZERO WIDTH NON-JOINER (ZWNJ)",
        0x200D to "ZERO WIDTH JOINER (ZWJ)",
        0x2060 to "WORD JOINER (WJ)",
        0x2061 to "FUNCTION APPLICATION",
        0x2062 to "INVISIBLE TIMES",
        0x2063 to "INVISIBLE SEPARATOR",
        0x2064 to "INVISIBLE PLUS",
        0xFEFF to "ZERO WIDTH NO-BREAK SPACE (BOM)",
        0x00AD to "SOFT HYPHEN (SHY)",
        0x034F to "COMBINING GRAPHEME JOINER",
        0x180E to "MONGOLIAN VOWEL SEPARATOR",
        0x2800 to "BRAILLE PATTERN BLANK",
        0x3164 to "HANGUL FILLER",
    )

    /** Curated Cyrillic & Greek confusable homoglyphs mapped to their Latin lookalike. */
    private val HOMOGLYPH_TO_ASCII: Map<Int, Char> = mapOf(
        // Cyrillic lowercase
        0x0430 to 'a', // а
        0x0435 to 'e', // е
        0x043E to 'o', // о
        0x0440 to 'p', // р
        0x0441 to 'c', // с
        0x0443 to 'y', // у
        0x0445 to 'x', // х
        0x0455 to 's', // ѕ
        0x0456 to 'i', // і
        0x0458 to 'j', // ј
        0x04BB to 'h', // һ
        0x04CF to 'l', // ӏ
        0x043A to 'k', // к
        0x043C to 'm', // м
        // Cyrillic uppercase
        0x0410 to 'A', // А
        0x0412 to 'B', // В
        0x0415 to 'E', // Е
        0x041A to 'K', // К
        0x041C to 'M', // М
        0x041D to 'H', // Н
        0x041E to 'O', // О
        0x0420 to 'P', // Р
        0x0421 to 'C', // С
        0x0422 to 'T', // Т
        0x0425 to 'X', // Х
        0x0405 to 'S', // Ѕ
        0x0406 to 'I', // І
        0x0408 to 'J', // Ј
        // Greek lowercase
        0x03B1 to 'a', // α
        0x03BF to 'o', // ο
        0x03BD to 'v', // ν
        0x03C1 to 'p', // ρ
        0x03C4 to 't', // τ
        0x03C7 to 'x', // χ
        0x03B9 to 'i', // ι
        0x03BA to 'k', // κ
        // Greek uppercase
        0x0391 to 'A', // Α
        0x0392 to 'B', // Β
        0x0395 to 'E', // Ε
        0x0396 to 'Z', // Ζ
        0x0397 to 'H', // Η
        0x0399 to 'I', // Ι
        0x039A to 'K', // Κ
        0x039C to 'M', // Μ
        0x039D to 'N', // Ν
        0x039F to 'O', // Ο
        0x03A1 to 'P', // Ρ
        0x03A4 to 'T', // Τ
        0x03A7 to 'X', // Χ
        0x03A5 to 'Y', // Υ
    )

    private fun codePointHex(cp: Int): String =
        if (cp <= 0xFFFF) "U+%04X".format(cp) else "U+%X".format(cp)

    private fun safeCharName(cp: Int): String =
        runCatching { Character.getName(cp) }.getOrNull() ?: "CODEPOINT ${codePointHex(cp)}"

    fun inspectUnicodeDeep(input: String): DeepUnicodeReport {
        val cleaned = StringBuilder(input.length)
        val deconfusable = StringBuilder(input.length)
        val hiddenTag = StringBuilder()
        val findings = mutableListOf<UnicodeFinding>()
        val scripts = linkedSetOf<String>()

        var hasLatin = false
        var hasCyrillic = false
        var hasGreek = false
        var trojanCount = 0
        var tagCount = 0
        var zwCount = 0
        var homoglyphCount = 0
        var removedCount = 0

        var charPos = 0
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val scriptObj = Character.UnicodeScript.of(cp)
            val scriptName = scriptObj.name
            if (scriptObj != Character.UnicodeScript.COMMON && scriptObj != Character.UnicodeScript.INHERITED) {
                scripts += scriptName
            }
            when (scriptObj) {
                Character.UnicodeScript.LATIN -> hasLatin = true
                Character.UnicodeScript.CYRILLIC -> hasCyrillic = true
                Character.UnicodeScript.GREEK -> hasGreek = true
                else -> {}
            }

            when {
                cp in TROJAN_BIDI_CODEPOINTS -> {
                    trojanCount++
                    removedCount++
                    findings += UnicodeFinding(
                        index = charPos,
                        codePoint = cp,
                        hex = codePointHex(cp),
                        name = TROJAN_BIDI_CODEPOINTS[cp]!!,
                        script = scriptName,
                        kind = UnicodeFindingKind.TROJAN_BIDI,
                    )
                }
                cp in 0xE0000..0xE007F -> {
                    tagCount++
                    removedCount++
                    val ascii = cp - 0xE0000
                    if (ascii in 0x20..0x7E) hiddenTag.append(ascii.toChar())
                    findings += UnicodeFinding(
                        index = charPos,
                        codePoint = cp,
                        hex = codePointHex(cp),
                        name = if (ascii in 0x20..0x7E) "TAG '${ascii.toChar()}' (Hidden Stego)" else "UNICODE TAG (${codePointHex(cp)})",
                        script = "TAG",
                        kind = UnicodeFindingKind.TAG_STEGO,
                        lookalikeAscii = if (ascii in 0x20..0x7E) ascii.toChar() else null,
                    )
                }
                cp in ZERO_WIDTH_CODEPOINTS -> {
                    zwCount++
                    removedCount++
                    findings += UnicodeFinding(
                        index = charPos,
                        codePoint = cp,
                        hex = codePointHex(cp),
                        name = ZERO_WIDTH_CODEPOINTS[cp]!!,
                        script = scriptName,
                        kind = UnicodeFindingKind.ZERO_WIDTH,
                    )
                }
                cp in HOMOGLYPH_TO_ASCII -> {
                    val lookalike = HOMOGLYPH_TO_ASCII[cp]!!
                    homoglyphCount++
                    findings += UnicodeFinding(
                        index = charPos,
                        codePoint = cp,
                        hex = codePointHex(cp),
                        name = "${safeCharName(cp)} (looks like '$lookalike')",
                        script = scriptName,
                        kind = UnicodeFindingKind.HOMOGLYPH,
                        lookalikeAscii = lookalike,
                    )
                    cleaned.appendCodePoint(cp)
                    deconfusable.append(lookalike)
                }
                (cp < 0x20 && cp != 0x09 && cp != 0x0A && cp != 0x0D) || cp == 0x7F -> {
                    removedCount++
                    findings += UnicodeFinding(
                        index = charPos,
                        codePoint = cp,
                        hex = codePointHex(cp),
                        name = safeCharName(cp),
                        script = "CONTROL",
                        kind = UnicodeFindingKind.CONTROL,
                    )
                }
                else -> {
                    cleaned.appendCodePoint(cp)
                    deconfusable.appendCodePoint(cp)
                }
            }
            i += Character.charCount(cp)
            charPos++
        }

        val mixed = hasLatin && (hasCyrillic || hasGreek)
        return DeepUnicodeReport(
            original = input,
            cleaned = cleaned.toString(),
            deconfusable = deconfusable.toString(),
            findings = findings,
            removedCount = removedCount,
            trojanBidiCount = trojanCount,
            tagStegoCount = tagCount,
            hiddenTagPayload = hiddenTag.toString(),
            zeroWidthCount = zwCount,
            homoglyphCount = homoglyphCount,
            mixedScriptWarning = mixed,
            scriptsFound = scripts.toList(),
        )
    }
}
