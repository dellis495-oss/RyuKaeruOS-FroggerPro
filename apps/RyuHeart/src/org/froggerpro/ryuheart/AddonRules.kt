// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin rules, validators, and parsers for RyuHeart Wave-2/Wave-3 addons
// (Shared Contracts #27 + Ephemeral Clipboard Bridge + Panic Self-Test).
package org.froggerpro.ryuheart

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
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
    val YUBIKEY_MODES = listOf("hmac-sha1-composite", "hmac-sha1-only")
    val CLIP_TTL_OPTIONS = listOf(60L, 120L, 300L, 600L)
    val BACKUP_APPS = listOf(
        "kaeru-pass", "kaeru-notes", "kaeru-osint", "kaeru-camera",
        "kaeru-recon", "kaeru-sdr", "vault",
    )

    const val HANDOFF_TTL_SEC = 300L
    const val BOOT_INTENT_TTL_SEC = 600L
    const val MAX_HANDOFF_TEXT = 16_384
    const val CLIP_DEFAULT_TTL_SEC = 120L
    const val MAX_CLIP_BYTES = 65_536

    data class HandoffPayload(
        val kind: String,
        val text: String,
        val createdAt: Long,
        val ttlSec: Long = HANDOFF_TTL_SEC,
        val origin: String = "android",
    ) {
        fun isExpired(nowSec: Long): Boolean = nowSec > createdAt + ttlSec
    }

    data class ClipPayload(
        val origin: String,
        val label: String,
        val once: Boolean,
        val createdAt: Long,
        val ttlSec: Long,
        val nonce: String,
        val dataB64: String,
        val hmac: String,
        val text: String,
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
        val checks: List<Pair<String, String>> = emptyList(),
    ) {
        val statusLevel: String
            get() = when {
                tamperDetected -> "TAMPER"
                failCount > 0 -> "FAIL"
                warnCount > 0 -> "WARN"
                // No check result at all (tool missing, no output) says nothing about the phone.
                passCount == 0 -> "UNKNOWN"
                else -> "OK"
            }
    }

    data class YubiKeyStatus(
        val present: Boolean,
        val count: Int,
        val enrolled: Boolean,
        val target: String,
        val serial: String,
        val slot: String,
        val mode: String,
        val allowUsb: Boolean,
        val lockOnRemove: Boolean,
        val challengeSet: Boolean,
    )

    data class UsbGadgetStatus(
        val available: Boolean,
        val udc: String,
        val funcs: String,
        val sysUsbConfig: String,
        val massStorageRo: String,
    ) {
        val activeProfileLabel: String
            get() = when {
                !available -> "unavailable"
                funcs.isBlank() || funcs == "none" -> "lockdown"
                "ncm" in funcs -> "ncm"
                "hid" in funcs -> "hid"
                "mass_storage" in funcs -> if (massStorageRo == "1") "mass-storage-ro" else "mass-storage"
                "adb" in sysUsbConfig -> "adb"
                else -> funcs
            }
    }

    data class PanicStatus(
        val available: Boolean,
        val stateLabel: String,
        val level: String, // "OK" | "WARN" | "FAIL" | "UNKNOWN"
        val dryRunPassed: Boolean?,
        val lines: List<String>,
    )

    data class BackupSnapshot(
        val app: String,
        val id: String,
        val file: String,
        val origin: String,
        val createdAt: String,
        val createdEpoch: Long,
        val bytes: Long,
        val sha256: String,
        val hmac: String,
    )

    data class BackupVerifyResult(
        val checked: Int,
        val okCount: Int,
        val failCount: Int,
        val lines: List<String>,
    ) {
        val statusLevel: String
            get() = when {
                failCount > 0 -> "FAIL"
                checked == 0 -> "EMPTY"
                else -> "OK"
            }
    }

    data class UsbLinuxKit(
        val kitId: String,
        val distro: String,
        val layout: String,
        val dir: String,
    )

    data class ReadinessItem(
        val name: String,
        val level: String, // "OK" | "WARN" | "FAIL" | "UNCHECKED"
        val detail: String,
    )

    data class DeviceReadiness(
        val items: List<ReadinessItem>,
        val checkedCount: Int,
        val totalCount: Int,
        val overallLevel: String, // "OK" | "WARN" | "FAIL" | "UNCHECKED"
    )

    data class UsbVaultBackup(
        val label: String,
        val snapshotCount: Int,
        val createdUtc: String,
        val dir: String,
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

    /** Validates an ephemeral clipboard slot name against path traversal and shell metacharacters. */
    fun validateClipSlot(slot: String): String? {
        val s = slot.trim()
        if (!CLIP_SLOT_RE.matches(s)) return "Slot must be 1-32 chars of A-Z, a-z, 0-9, '_' or '-'"
        return null
    }

    fun computeClipHmac(key: ByteArray, canonical: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /**
     * Strict parser for `ryu-shared.sh clip-get` JSON envelope.
     * Verifies version, origin, TTL bounds, expiry, nonce/HMAC format, optional HMAC key, and Base64 payload.
     */
    fun parseClipJson(raw: String, nowSec: Long, hmacKeyHex: ByteArray? = null): ClipPayload? {
        val v = extractLongField(raw, "v") ?: return null
        if (v != 1L) return null
        val origin = extractStringField(raw, "origin") ?: return null
        if (origin != "android" && origin != "linux") return null
        val label = extractStringField(raw, "label") ?: return null
        if (!CLIP_LABEL_RE.matches(label)) return null
        val once = extractBoolField(raw, "once") ?: return null
        val createdAt = extractLongField(raw, "created_at") ?: return null
        val ttlSec = extractLongField(raw, "ttl_sec") ?: return null
        if (ttlSec !in 1L..3600L) return null
        val nonce = extractStringField(raw, "nonce") ?: return null
        if (!HEX_LOWER_RE.matches(nonce)) return null
        val dataB64 = extractStringField(raw, "data_b64") ?: return null
        val hmac = extractStringField(raw, "hmac") ?: return null
        if (!HMAC_HEX_RE.matches(hmac)) return null
        if (nowSec > createdAt + ttlSec) return null
        if (hmacKeyHex != null) {
            val onceNum = if (once) "1" else "0"
            val canonical = "1|$origin|$label|$onceNum|$createdAt|$ttlSec|$nonce|$dataB64"
            val expected = computeClipHmac(hmacKeyHex, canonical)
            if (!MessageDigest.isEqual(hmac.toByteArray(Charsets.US_ASCII), expected.toByteArray(Charsets.US_ASCII))) {
                return null
            }
        }
        val decodedBytes = runCatching { Base64.getDecoder().decode(dataB64) }.getOrNull() ?: return null
        if (decodedBytes.size > MAX_CLIP_BYTES) return null
        val text = decodedBytes.toString(Charsets.UTF_8)
        return ClipPayload(origin, label, once, createdAt, ttlSec, nonce, dataB64, hmac, text)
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
        // Both ryu-shared scripts sign a missing value as the word null.
        val canonical = "1|$target|${p ?: "null"}|${a ?: "null"}|$nowSec|$ttlSec|$nonce"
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

    /** Validates `kaeru-yubikey enroll` arguments strictly to match the device helper. */
    fun validateYubiKeyEnrollArgs(
        target: String,
        serial: String,
        slot: String,
        challengeHex: String = "",
        mode: String = "hmac-sha1-composite",
    ): String? {
        val tgt = target.trim()
        val targetOk = tgt == "ryu-shared" ||
            (tgt.startsWith("vault:") && VAULT_NAME_RE.matches(tgt.removePrefix("vault:")))
        if (!targetOk) return "Target must be 'ryu-shared' or 'vault:<name>'"
        val ser = serial.trim()
        if (!YK_SERIAL_RE.matches(ser)) return "Serial must be 1-16 numeric digits"
        if (slot.trim() != "1" && slot.trim() != "2") return "Slot must be 1 or 2"
        val chal = challengeHex.trim()
        if (chal.isNotEmpty() && !YK_CHALLENGE_RE.matches(chal)) {
            return "Challenge hex must be blank (auto) or exactly 64 hex chars"
        }
        if (mode.trim() !in YUBIKEY_MODES) return "Unsupported YubiKey mode: $mode"
        return null
    }

    /** Parses `kaeru-yubikey status` key=value output. */
    fun parseYubiKeyStatus(output: String): YubiKeyStatus {
        val kv = parseKvLines(output)
        return YubiKeyStatus(
            present = kv["present"] == "1",
            count = kv["count"]?.toIntOrNull() ?: 0,
            enrolled = kv["enrolled"] == "1",
            target = kv["target"].orEmpty(),
            serial = kv["serial"].orEmpty(),
            slot = kv["slot"].orEmpty(),
            mode = kv["mode"].orEmpty().ifBlank { "hmac-sha1-composite" },
            allowUsb = kv["allow_usb"] == "1",
            lockOnRemove = kv["lock_on_remove"] == "1",
            challengeSet = kv["challenge_set"] == "1",
        )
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

    /** Parses `kaeru-usb-gadget status` key=value output. */
    fun parseUsbGadgetStatus(output: String): UsbGadgetStatus {
        val kv = parseKvLines(output)
        return UsbGadgetStatus(
            available = kv["gadget"] == "ok",
            udc = kv["udc"].orEmpty(),
            funcs = kv["funcs"].orEmpty(),
            sysUsbConfig = kv["sys_usb_config"].orEmpty(),
            massStorageRo = kv["mass_storage_ro"].orEmpty(),
        )
    }

    /** Parses `kaeru-panic --status` or `--dry-run` output into a structured UI state. */
    fun parsePanicStatus(output: String, exitCode: Int = 0): PanicStatus {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            return PanicStatus(
                available = exitCode != 127,
                stateLabel = if (exitCode == 127) "NOT INSTALLED" else if (exitCode == 0) "NO OUTPUT" else "EXIT $exitCode",
                level = if (exitCode == 0 || exitCode == 127) "UNKNOWN" else "FAIL",
                dryRunPassed = null,
                lines = emptyList(),
            )
        }
        val joined = lines.joinToString("\n")
        val upper = joined.uppercase()
        // `--deadman-status` always exits 0, so its own fields decide the result.
        val kv = parseKvLines(output)
        kv["deadman_configured"]?.let { configured ->
            val (label, level) = when {
                exitCode != 0 -> "CHECK FAIL" to "FAIL"
                kv["deadman_tampered"] != "0" -> "DEAD-MAN TAMPERED" to "FAIL"
                kv["deadman_expired"] != "0" -> "DEAD-MAN EXPIRED" to "FAIL"
                configured != "1" -> "DEAD-MAN NOT SET" to "WARN"
                else -> "HEARTBEAT SET" to "OK"
            }
            return PanicStatus(true, label, level, dryRunPassed = null, lines = lines)
        }
        // `--status` also prints dry_run=0; only a real dry run counts as one.
        val isDryRun = "DRY-RUN" in upper || "DRY RUN" in upper || "DRY_RUN=1" in upper
        val failWord = exitCode != 0 || "ERROR" in upper || "FAILED" in upper || "FAIL:" in upper || "[FAIL]" in upper
        val warnWord = "WARN" in upper || "MISSING" in upper || "NOT ARMED" in upper || "PARTIAL" in upper ||
            lines.any { it.endsWith("_bin_present=0") }
        val dryRunPassed: Boolean? = if (isDryRun) !failWord else null
        val stateLabel = when {
            exitCode == 127 || "NOT INSTALLED" in upper -> "NOT INSTALLED"
            failWord -> if (isDryRun) "DRY-RUN FAIL" else "CHECK FAIL"
            warnWord -> "WARN"
            isDryRun -> "DRY-RUN OK"
            "ARMED" in upper || "READY" in upper || "OK" in upper -> "READY"
            else -> if (exitCode == 0) "OK" else "UNKNOWN"
        }
        val level = when {
            exitCode == 127 -> "UNKNOWN"
            failWord -> "FAIL"
            warnWord -> "WARN"
            else -> "OK"
        }
        return PanicStatus(
            available = exitCode != 127,
            stateLabel = stateLabel,
            level = level,
            dryRunPassed = dryRunPassed,
            lines = lines,
        )
    }

    /**
     * Parses `kaeru-doctor.sh` output (supports `check` key=value, `json`, and legacy PASS/WARN/FAIL lines)
     * into pass/warn/fail counts + tamper flag + structured check chips.
     */
    fun parseDoctorOutput(output: String, exitCode: Int = 0): DoctorSummary {
        var pass = 0
        var warn = 0
        var fail = 0
        var tamper = false
        val checks = mutableListOf<Pair<String, String>>()
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // Detect JSON format produced by `kaeru-doctor json`.
        val jsonLine = lines.firstOrNull { it.startsWith("{") && it.endsWith("}") }
        val kv = if (jsonLine != null) {
            buildMap {
                for (k in listOf(
                    "selinux", "posture", "guard", "ota_guard", "ota_other_slot",
                    "ota_allow_over_linux", "slotb_luks", "ryu_shared", "verified_boot",
                    "flash_locked", "tripwire", "tripwire_detail",
                )) {
                    extractStringField(jsonLine, k)?.let { put(k, it) }
                }
                extractBoolField(jsonLine, "tamper")?.let { put("tamper", it.toString()) }
            }
        } else {
            parseKvLines(output)
        }

        if (kv.isNotEmpty() && ("selinux" in kv || "tripwire" in kv || "slotb_luks" in kv || "ota_guard" in kv)) {
            kv["selinux"]?.let { v ->
                checks += "SELinux" to v
                if (v.equals("Enforcing", ignoreCase = true)) pass++ else fail++
            }
            kv["tripwire"]?.let { v ->
                checks += "Tripwire" to v
                when (v.lowercase()) {
                    "ok" -> pass++
                    "no_baseline" -> warn++
                    "tamper" -> { fail++; tamper = true }
                    else -> warn++
                }
            }
            if (kv["tamper"] == "true") tamper = true
            kv["ota_guard"]?.let { v ->
                checks += "OTA guard" to v
                when (v.lowercase()) {
                    "ok" -> pass++
                    "warn_allow_over_linux", "missing" -> warn++
                    else -> fail++
                }
            }
            kv["slotb_luks"]?.let { v ->
                checks += "Slot B LUKS" to v
                when (v.lowercase()) {
                    "luks2" -> pass++
                    "unreadable" -> warn++
                    else -> fail++
                }
            }
            kv["ryu_shared"]?.let { v ->
                checks += "ryu_shared" to v
                when (v.lowercase()) {
                    "unlocked", "locked" -> pass++
                    "uninitialized", "unavailable", "absent" -> warn++
                    else -> warn++
                }
            }
            kv["verified_boot"]?.let { v ->
                checks += "AVB" to v
                when (v.lowercase()) {
                    "green" -> pass++
                    "yellow", "orange" -> warn++
                    "red" -> fail++
                    else -> Unit
                }
            }
        }

        // Also honor legacy PASS/WARN/FAIL/ERROR lines and explicit tamper markers on non-JSON lines.
        for (line in lines) {
            if (line.startsWith("{") && line.endsWith("}")) continue
            val upper = line.uppercase()
            when {
                upper.startsWith("PASS") || upper.startsWith("[PASS]") || upper.startsWith("OK:") -> pass++
                upper.startsWith("WARN") || upper.startsWith("[WARN]") -> warn++
                upper.startsWith("FAIL") || upper.startsWith("[FAIL]") || upper.startsWith("ERROR") -> fail++
            }
            if ("TAMPER DETECTED" in upper || "TAMPER" in upper || "MISMATCH" in upper || ("DIGEST" in upper && "FAIL" in upper)) {
                tamper = true
            }
        }
        // A run that stopped early (timeout, crash) must not pass on the checks it did finish.
        if (exitCode != 0 && exitCode != 127 && fail == 0 && !tamper) fail++
        return DoctorSummary(pass, warn, fail, tamper, lines, checks)
    }

    private fun parseKvLines(text: String): Map<String, String> = buildMap {
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            val eq = line.indexOf('=')
            if (eq > 0 && !line.startsWith("{") && !line.startsWith("[")) {
                val k = line.substring(0, eq).trim()
                val v = line.substring(eq + 1).trim()
                if (KV_KEY_RE.matches(k)) put(k, v)
            }
        }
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

    private fun extractBoolField(json: String, name: String): Boolean? {
        val needle = "\"$name\""
        val idx = json.indexOf(needle)
        if (idx < 0) return null
        var p = idx + needle.length
        while (p < json.length && (json[p].isWhitespace() || json[p] == ':')) p++
        return when {
            json.startsWith("true", p) -> true
            json.startsWith("false", p) -> false
            else -> null
        }
    }

    private val HEX_RE = Regex("^[0-9a-fA-F]{16,128}$")
    private val HEX_LOWER_RE = Regex("^[0-9a-f]{16,128}$")
    private val HMAC_HEX_RE = Regex("^[0-9a-f]{64}$")
    private val CLIP_SLOT_RE = Regex("^[A-Za-z0-9_-]{1,32}$")
    private val CLIP_LABEL_RE = Regex("^[A-Za-z0-9._ -]{1,64}$")
    private val YK_SERIAL_RE = Regex("^[0-9]{1,16}$")
    private val YK_CHALLENGE_RE = Regex("^[0-9a-fA-F]{64}$")
    private val VAULT_NAME_RE = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val BACKUP_ID_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
    private val KV_KEY_RE = Regex("^[a-z0-9_]+$")
    private val SAFE_PATH_RE = Regex("^/[A-Za-z0-9._/\\-]+$")

    /** Validates a backup target app name against the `ryu-shared.sh` allowlist. */
    fun validateBackupApp(app: String): String? {
        val a = app.trim()
        return if (a in BACKUP_APPS) null else "Unsupported backup app: $app"
    }

    /** Validates a backup snapshot id against traversal and shell metacharacters. */
    fun validateBackupId(id: String): String? {
        val s = id.trim()
        if (!BACKUP_ID_RE.matches(s) || ".." in s) return "Snapshot id must be 1-64 safe chars without '..'"
        return null
    }

    /** Validates backup retention count (1..1000). */
    fun validateBackupKeep(raw: String): Int? {
        val n = raw.trim().toIntOrNull() ?: return null
        return if (n in 1..1000) n else null
    }

    /** Validates an absolute source path for `ryu-shared.sh backup-put --file`. */
    fun validateBackupSourcePath(path: String): String? {
        val p = path.trim()
        if (p.isEmpty()) return "Provide an absolute encrypted file path"
        if (!p.startsWith("/") || ".." in p) return "Path must be absolute and contain no '..'"
        if (!SAFE_PATH_RE.matches(p)) return "Path contains unsupported characters"
        return null
    }

    /** Parses `ryu-shared.sh backup-list` JSON-lines output strictly. */
    fun parseBackupList(output: String): List<BackupSnapshot> {
        val out = mutableListOf<BackupSnapshot>()
        for (rawLine in output.lines()) {
            val line = rawLine.trim()
            if (!line.startsWith("{") || !line.endsWith("}")) continue
            val v = extractLongField(line, "v") ?: continue
            if (v != 1L) continue
            val app = extractStringField(line, "app") ?: continue
            if (app !in BACKUP_APPS) continue
            val id = extractStringField(line, "id") ?: continue
            if (!BACKUP_ID_RE.matches(id) || ".." in id) continue
            val file = extractStringField(line, "file") ?: continue
            val origin = extractStringField(line, "origin") ?: continue
            if (origin != "android" && origin != "linux") continue
            val createdAt = extractStringField(line, "created_at") ?: continue
            val createdEpoch = extractLongField(line, "created_epoch") ?: continue
            val bytes = extractLongField(line, "bytes") ?: continue
            val sha256 = extractStringField(line, "sha256") ?: continue
            val hmac = extractStringField(line, "hmac") ?: continue
            if (!HMAC_HEX_RE.matches(sha256) || !HMAC_HEX_RE.matches(hmac)) continue
            out += BackupSnapshot(app, id, file, origin, createdAt, createdEpoch, bytes, sha256, hmac)
        }
        return out.sortedWith(compareByDescending<BackupSnapshot> { it.createdEpoch }.thenByDescending { it.id })
    }

    /** Parses `ryu-shared.sh backup-verify` output into counts and fail-closed status. */
    fun parseBackupVerify(output: String, exitCode: Int = 0): BackupVerifyResult {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var checked = 0
        var ok = 0
        var fail = 0
        var sawSummary = false
        for (line in lines) {
            if (line.startsWith("checked=")) {
                val kv = parseKvTokens(line)
                kv["checked"]?.toIntOrNull()?.let { checked = it }
                kv["ok"]?.toIntOrNull()?.let { ok = it }
                kv["failed"]?.toIntOrNull()?.let { fail = it }
                sawSummary = true
            } else if (!sawSummary) {
                when {
                    line.startsWith("OK ") -> { ok++; checked++ }
                    line.startsWith("FAIL ") -> { fail++; checked++ }
                }
            }
        }
        if (exitCode != 0 && fail == 0) {
            fail = 1
            if (checked == 0) checked = 1
        }
        return BackupVerifyResult(checked, ok, fail, lines)
    }

    private fun parseKvTokens(line: String): Map<String, String> = buildMap {
        for (tok in line.split(Regex("\\s+"))) {
            val eq = tok.indexOf('=')
            if (eq > 0) put(tok.substring(0, eq), tok.substring(eq + 1))
        }
    }

    /** Validates a USB Field Kit directory path against traversal and shell metacharacters. */
    fun validateUsbKitPath(path: String): String? {
        val p = path.trim()
        if (p.isEmpty()) return "Select or enter a field-kit path"
        if (!p.startsWith("/") || ".." in p) return "Kit path must be absolute and contain no '..'"
        if (!SAFE_PATH_RE.matches(p)) return "Kit path contains unsupported characters"
        return null
    }

    /** Validates a USB vault backup bundle label (no traversal, max 64 safe chars). */
    fun validateBackupLabel(label: String): String? {
        val s = label.trim()
        if (s.isEmpty()) return null // blank defaults to UTC timestamp in kaeru-usb-backup
        if (!BACKUP_ID_RE.matches(s) || ".." in s) return "Label must be 1-64 safe chars without '..'"
        return null
    }

    /** Parses `kaeru-usb-backup --list` output (`BACKUP|<label>|<count>|<created_utc>|<dir>`). */
    fun parseUsbBackupList(output: String): List<UsbVaultBackup> = buildList {
        for (rawLine in output.lines()) {
            val line = rawLine.trim()
            if (!line.startsWith("BACKUP|")) continue
            val parts = line.split('|', limit = 5)
            if (parts.size != 5) continue
            val label = parts[1].trim()
            val count = parts[2].trim().toIntOrNull() ?: continue
            val created = parts[3].trim()
            val dir = parts[4].trim()
            if (label.isEmpty() || !BACKUP_ID_RE.matches(label) || ".." in label) continue
            if (count < 0 || !dir.startsWith("/") || ".." in dir) continue
            add(UsbVaultBackup(label, count, created, dir))
        }
    }

    /** Parses `kaeru-usb-linux --list` output (`KIT|<id>|<distro>|<layout>|<dir>`). */
    fun parseUsbLinuxKits(output: String): List<UsbLinuxKit> = buildList {
        for (rawLine in output.lines()) {
            val line = rawLine.trim()
            if (!line.startsWith("KIT|")) continue
            val parts = line.split('|', limit = 5)
            if (parts.size != 5) continue
            val id = parts[1].trim()
            val distro = parts[2].trim()
            val layout = parts[3].trim()
            val dir = parts[4].trim()
            if (id.isEmpty() || layout != "ryu_linux") continue
            if (validateUsbKitPath(dir) != null) continue
            add(UsbLinuxKit(id, distro.ifBlank { "linux" }, layout, dir))
        }
    }

    /**
     * Computes a strict DeviceReadiness scorecard from REAL probe outputs only.
     * Any probe that has not been run yet is marked `UNCHECKED` — never faked green.
     */
    fun computeDeviceReadiness(
        doctor: DoctorSummary?,
        deadman: PanicStatus?,
        backupVerify: BackupVerifyResult?,
        privacyBaselineJson: String?,
    ): DeviceReadiness {
        val items = mutableListOf<ReadinessItem>()
        items += if (doctor == null) {
            ReadinessItem("Boot Integrity", "UNCHECKED", "Not yet audited")
        } else {
            val lvl = when (doctor.statusLevel) {
                "TAMPER", "FAIL" -> "FAIL"
                "WARN" -> "WARN"
                "UNKNOWN" -> "UNCHECKED"
                else -> "OK"
            }
            ReadinessItem("Boot Integrity", lvl, "${doctor.statusLevel} (${doctor.passCount}P/${doctor.warnCount}W/${doctor.failCount}F)")
        }
        items += if (deadman == null) {
            ReadinessItem("Dead-Man / Panic", "UNCHECKED", "Not yet checked")
        } else {
            val lvl = when (deadman.level) {
                "FAIL" -> "FAIL"
                "WARN" -> "WARN"
                "OK" -> "OK"
                else -> "UNCHECKED"
            }
            ReadinessItem("Dead-Man / Panic", lvl, deadman.stateLabel)
        }
        items += if (backupVerify == null) {
            ReadinessItem("Vault Backups", "UNCHECKED", "Not yet verified")
        } else {
            val lvl = when (backupVerify.statusLevel) {
                "FAIL" -> "FAIL"
                "EMPTY" -> "WARN"
                else -> "OK"
            }
            ReadinessItem("Vault Backups", lvl, "${backupVerify.okCount}/${backupVerify.checked} verified")
        }
        items += if (privacyBaselineJson.isNullOrBlank()) {
            ReadinessItem("Privacy Baseline", "UNCHECKED", "No KPA1 report pasted")
        } else {
            // A KPA1 snapshot has "score"; the drift report KaeruPrivacyAudit copies has "current_score".
            val score = (extractLongField(privacyBaselineJson, "current_score")
                ?: extractLongField(privacyBaselineJson, "score"))
                ?.takeIf { extractStringField(privacyBaselineJson, "format") == "KPA1" }
            if (score == null || score !in 0L..100L) {
                ReadinessItem("Privacy Baseline", "FAIL", "Invalid baseline JSON")
            } else {
                val lvl = when {
                    score >= 80L -> "OK"
                    score >= 50L -> "WARN"
                    else -> "FAIL"
                }
                ReadinessItem("Privacy Baseline", lvl, "Pasted score $score/100")
            }
        }
        val checked = items.count { it.level != "UNCHECKED" }
        val overall = when {
            items.any { it.level == "FAIL" } -> "FAIL"
            items.any { it.level == "WARN" } -> "WARN"
            checked == 0 -> "UNCHECKED"
            checked < items.size -> "WARN"
            else -> "OK"
        }
        return DeviceReadiness(items, checked, items.size, overall)
    }
}
