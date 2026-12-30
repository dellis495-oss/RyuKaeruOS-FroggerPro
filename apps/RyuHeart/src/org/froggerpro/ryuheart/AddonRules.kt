// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin rules, validators, and parsers for RyuHeart Wave-2 addons (Shared Contracts #27).
package org.froggerpro.ryuheart

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object AddonRules {
    val HANDOFF_KINDS = setOf("clipboard", "url", "note")
    val BOOT_TARGETS = setOf("linux", "android")
    val BOOT_POSTURES = setOf("normal", "hardened", "dark", "rf", "lab")
    val BOOT_APPS = setOf(
        "ryuheart", "terminal", "browser", "notes", "pass", "recon",
        "net", "sdr", "osint", "drop", "files", "camera",
    )
    val USB_GADGET_PROFILES = listOf("lockdown", "ncm", "hid", "mass-storage-ro", "adb")

    const val HANDOFF_TTL_SEC = 300L
    const val BOOT_INTENT_TTL_SEC = 600L
    const val MAX_HANDOFF_TEXT = 16_384

    data class HandoffPayload(
        val kind: String,
        val text: String,
        val createdAt: Long,
        val ttlSec: Long = HANDOFF_TTL_SEC,
        val origin: String = "android",
    ) {
        fun isExpired(nowSec: Long): Boolean = nowSec > createdAt + ttlSec
    }

    data class BootIntentPayload(
        val targetOs: String,
        val posture: String?,
        val app: String?,
        val createdAt: Long,
        val ttlSec: Long = BOOT_INTENT_TTL_SEC,
        val nonce: String,
        val hmac: String,
    ) {
        fun isExpired(nowSec: Long): Boolean = nowSec > createdAt + ttlSec
    }

    data class DoctorSummary(
        val passCount: Int,
        val warnCount: Int,
        val failCount: Int,
        val tamperDetected: Boolean,
        val lines: List<String>,
    )

    private fun jsonEsc(s: String): String = buildString(s.length + 4) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    /** Formats a contract #27 §1 cross-slot handoff JSON payload. */
    fun buildHandoffJson(kind: String, text: String, nowSec: Long, ttlSec: Long = HANDOFF_TTL_SEC, origin: String = "android"): String {
        val k = kind.trim().lowercase()
        require(k in HANDOFF_KINDS) { "Invalid handoff kind: $kind" }
        require(origin == "android" || origin == "linux") { "Invalid origin: $origin" }
        require(text.length <= MAX_HANDOFF_TEXT) { "Handoff text exceeds $MAX_HANDOFF_TEXT characters" }
        require(ttlSec in 1L..3600L) { "Invalid handoff TTL: $ttlSec" }
        return buildString {
            append("{\"v\":1,\"kind\":\"").append(k)
            append("\",\"text\":\"").append(jsonEsc(text))
            append("\",\"created_at\":").append(nowSec)
            append(",\"ttl_sec\":").append(ttlSec)
            append(",\"origin\":\"").append(origin).append("\"}")
        }
    }

    /** Minimal strict parser for contract #27 §1 handoff JSON (returns null on malformed/expired). */
    fun parseHandoffJson(raw: String, nowSec: Long): HandoffPayload? {
        val v = extractLongField(raw, "v") ?: return null
        if (v != 1L) return null
        val kind = extractStringField(raw, "kind") ?: return null
        if (kind !in HANDOFF_KINDS) return null
        val text = extractStringField(raw, "text") ?: return null
        val createdAt = extractLongField(raw, "created_at") ?: return null
        val ttlSec = extractLongField(raw, "ttl_sec") ?: return null
        val origin = extractStringField(raw, "origin") ?: return null
        if (origin != "android" && origin != "linux") return null
        val p = HandoffPayload(kind, text, createdAt, ttlSec, origin)
        return if (p.isExpired(nowSec)) null else p
    }

    fun computeBootIntentHmac(key: ByteArray, canonical: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Formats a contract #27 §2 cross-slot boot intent JSON payload with strict allowlists + HMAC. */
    fun buildBootIntentJson(
        targetOs: String,
        posture: String?,
        app: String?,
        nowSec: Long,
        hmacKey: ByteArray,
        ttlSec: Long = BOOT_INTENT_TTL_SEC,
        nonce: String = randomHex(16),
    ): String {
        val target = targetOs.trim().lowercase()
        require(target in BOOT_TARGETS) { "Invalid boot target: $targetOs" }
        val p = posture?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        require(p == null || p in BOOT_POSTURES) { "Invalid posture: $posture" }
        val a = app?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        require(a == null || a in BOOT_APPS) { "Disallowed app id: $app" }
        require(ttlSec in 1L..3600L) { "Invalid boot intent TTL: $ttlSec" }
        require(HEX_RE.matches(nonce)) { "Invalid nonce" }
        val canonical = "1|$target|${p.orEmpty()}|${a.orEmpty()}|$nowSec|$ttlSec|$nonce"
        val hmac = computeBootIntentHmac(hmacKey, canonical)
        return buildString {
            append("{\"v\":1,\"target_os\":\"").append(target)
            append("\",\"posture\":").append(if (p == null) "null" else "\"$p\"")
            append(",\"app\":").append(if (a == null) "null" else "\"$a\"")
            append(",\"created_at\":").append(nowSec)
            append(",\"ttl_sec\":").append(ttlSec)
            append(",\"nonce\":\"").append(nonce.lowercase())
            append("\",\"hmac\":\"").append(hmac).append("\"}")
        }
    }

    /** Validates USB gadget profile and optional ISO path for `kaeru-usb-gadget.sh`. */
    fun validateUsbGadgetArgs(profile: String, isoPath: String? = null): String? {
        val p = profile.trim().lowercase()
        if (p !in USB_GADGET_PROFILES) return "Unsupported USB gadget profile: $profile"
        if (p == "mass-storage-ro") {
            val iso = isoPath?.trim().orEmpty()
            if (iso.isEmpty()) return "Provide a read-only .iso path"
            if (!iso.startsWith("/") || ".." in iso || !iso.lowercase().endsWith(".iso")) {
                return "ISO must be an absolute .iso path without '..'"
            }
            if (!SAFE_PATH_RE.matches(iso)) return "ISO path contains unsupported characters"
        }
        return null
    }

    /** Parses `kaeru-doctor.sh` text output into pass/warn/fail counts + tamper flag. */
    fun parseDoctorOutput(output: String): DoctorSummary {
        var pass = 0
        var warn = 0
        var fail = 0
        var tamper = false
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            val upper = line.uppercase()
            when {
                upper.startsWith("PASS") || upper.startsWith("[PASS]") || upper.startsWith("OK:") -> pass++
                upper.startsWith("WARN") || upper.startsWith("[WARN]") -> warn++
                upper.startsWith("FAIL") || upper.startsWith("[FAIL]") || upper.startsWith("ERROR") -> fail++
            }
            if ("TAMPER" in upper || "MISMATCH" in upper || "DIGEST" in upper && "FAIL" in upper) tamper = true
        }
        return DoctorSummary(pass, warn, fail, tamper, lines)
    }

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun extractStringField(json: String, name: String): String? {
        val needle = "\"$name\""
        val idx = json.indexOf(needle)
        if (idx < 0) return null
        var p = idx + needle.length
        while (p < json.length && (json[p].isWhitespace() || json[p] == ':')) p++
        if (p >= json.length || json[p] != '"') return null
        p++
        val sb = StringBuilder()
        while (p < json.length) {
            val c = json[p++]
            if (c == '"') return sb.toString()
            if (c == '\\') {
                if (p >= json.length) return null
                when (val e = json[p++]) {
                    '"', '\\', '/' -> sb.append(e)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (p + 4 > json.length) return null
                        val cp = json.substring(p, p + 4).toIntOrNull(16) ?: return null
                        sb.append(cp.toChar())
                        p += 4
                    }
                    else -> return null
                }
            } else {
                sb.append(c)
            }
        }
        return null
    }

    private fun extractLongField(json: String, name: String): Long? {
        val needle = "\"$name\""
        val idx = json.indexOf(needle)
        if (idx < 0) return null
        var p = idx + needle.length
        while (p < json.length && (json[p].isWhitespace() || json[p] == ':')) p++
        val start = p
        if (p < json.length && json[p] == '-') p++
        while (p < json.length && json[p].isDigit()) p++
        return if (p > start) json.substring(start, p).toLongOrNull() else null
    }

    private val HEX_RE = Regex("^[0-9a-fA-F]{16,128}$")
    private val SAFE_PATH_RE = Regex("^/[A-Za-z0-9._/\\-]+$")
}
