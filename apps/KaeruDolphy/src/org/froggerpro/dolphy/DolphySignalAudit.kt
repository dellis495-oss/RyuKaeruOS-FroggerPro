// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline pure-Kotlin Flipper signal auditor (.sub/.ir/.nfc/.rfid), capture diff,
// static DuckyScript risk scanner, and KCASE1 .kcase audit bundle packer/verifier.
package org.froggerpro.dolphy

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class DolphySecurityClass {
    FIXED_CLONEABLE,
    ROLLING_AUTHENTICATED,
    RAW_UNCLASSIFIED,
    UNKNOWN,
}

data class SignalAudit(
    val kind: String,
    val valid: Boolean,
    val protocol: String,
    val securityClass: DolphySecurityClass,
    val frequencyHz: Long,
    val uidHex: String,
    val keyFingerprint: String,
    val rawSampleCount: Int,
    val weakKeys: List<String>,
    val signalFingerprint: String,
    val findings: List<String>,
    val summary: String,
) {
    fun toJson(): String = buildString {
        append("{")
        append("\"findings\":[${findings.joinToString(",") { "\"${jsonEsc(it)}\"" }}],")
        append("\"frequency_hz\":$frequencyHz,")
        append("\"key_fingerprint\":\"${jsonEsc(keyFingerprint)}\",")
        append("\"kind\":\"${jsonEsc(kind)}\",")
        append("\"protocol\":\"${jsonEsc(protocol)}\",")
        append("\"raw_sample_count\":$rawSampleCount,")
        append("\"security_class\":\"${securityClass.name}\",")
        append("\"signal_fingerprint\":\"${jsonEsc(signalFingerprint)}\",")
        append("\"summary\":\"${jsonEsc(summary)}\",")
        append("\"uid_hex\":\"${jsonEsc(uidHex)}\",")
        append("\"valid\":$valid,")
        append("\"weak_keys\":[${weakKeys.joinToString(",") { "\"${jsonEsc(it)}\"" }}]")
        append("}")
    }
}

data class SignalDiffItem(val category: String, val detail: String)

data class SignalDiffReport(
    val identical: Boolean,
    val baselineFingerprint: String,
    val currentFingerprint: String,
    val items: List<SignalDiffItem>,
)

data class DuckyFinding(
    val rule: String,
    val line: Int,
    val weight: Int,
    val detail: String,
)

data class DuckyAuditReport(
    val score: Int,
    val level: String, // LOW | MEDIUM | HIGH | CRITICAL
    val commandCount: Int,
    val findings: List<DuckyFinding>,
) {
    fun toJson(): String = buildString {
        append("{")
        append("\"command_count\":$commandCount,")
        append("\"findings\":[")
        append(findings.joinToString(",") {
            "{\"detail\":\"${jsonEsc(it.detail)}\",\"line\":${it.line},\"rule\":\"${jsonEsc(it.rule)}\",\"weight\":${it.weight}}"
        })
        append("],")
        append("\"level\":\"${jsonEsc(level)}\",")
        append("\"score\":$score")
        append("}")
    }
}

private fun jsonEsc(s: String): String = buildString {
    for (c in s) when (c) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\b' -> append("\\b")
        '\u000c' -> append("\\f")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
    }
}

object DolphySignalAudit {
    const val MAX_AUDIT_BYTES = 4 * 1024 * 1024
    const val CASEBOOK_KIND = "sdr_capture"

    val WEAK_MIFARE_KEYS: Set<String> = setOf(
        "FFFFFFFFFFFF",
        "A0A1A2A3A4A5",
        "D3F7D3F7D3F7",
        "000000000000",
        "B0B1B2B3B4B5",
    )

    private val FIXED_PROTOS = listOf(
        "princeton", "pt2262", "em4100", "hidprox", "hid", "indala", "awid",
        "mifare classic", "came", "nice flo", "linear",
    )
    private val ROLLING_PROTOS = listOf(
        "keeloq", "secplus", "security+", "desfire", "ntag424", "mifare plus", "aes",
    )
    private val ANSI_RE = Regex("\\u001B\\[[0-9;?]*[A-Za-z]")
    private val BIDI_CHARS = setOf(
        '\u202a', '\u202b', '\u202c', '\u202d', '\u202e',
        '\u2066', '\u2067', '\u2068', '\u2069',
    )
    private val HEX_BYTE_RE = Regex("[0-9A-Fa-f]{2}")
    private val HEX12_RE = Regex("\\b[0-9A-Fa-f]{12}\\b")
    private val INT_SIGNED_RE = Regex("-?\\d+")
    private val INT_POS_RE = Regex("\\d+")
    private val UID_HEX_RE = Regex("(?:[0-9A-Fa-f]{2}\\s+)*[0-9A-Fa-f]{2}")
    private val B64_BLOB_RE = Regex("[A-Za-z0-9+/]{32,}={0,2}")

    private data class DuckyRule(val id: String, val detail: String, val weight: Int, val regex: Regex)

    private val DUCKY_RULES = listOf(
        DuckyRule(
            "PIPE_TO_SHELL", "Remote script piped directly to shell", 40,
            Regex("\\b(?:curl|wget)\\b[^\\n|]*\\|\\s*(?:sh|bash|zsh|ash|dash|python3?|perl|iex)\\b", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "POWERSHELL_ENCODED", "Obfuscated/hidden PowerShell execution", 35,
            Regex("\\b(?:powershell|pwsh)(?:\\.exe)?\\b[^\\n]*(?:-enc(?:odedcommand)?|-w(?:indowstyle)?\\s+hidden|-nop(?:rofile)?|iex\\b|invoke-expression)", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "DESTRUCTIVE_CMD", "Destructive filesystem/disk command", 35,
            Regex("(?:\\brm\\s+-[a-z]*r[a-z]*f\\b|\\brm\\s+-[a-z]*f[a-z]*r\\b|\\bmkfs\\b|\\bdd\\s+if=|\\bshred\\b|\\bformat\\s+[a-z]:)", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "PERSISTENCE", "Startup/persistence modification", 25,
            Regex("(?:\\breg\\s+add\\b|\\bschtasks\\b|\\bcrontab\\b|\\bsystemctl\\s+enable\\b|\\bhklm\\\\|\\bhkcu\\\\|/etc/cron|~/\\.bashrc)", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "PRIV_ESC", "Privilege escalation command", 20,
            Regex("(?:\\bsudo\\b|\\bsu\\s+-?\\s*root\\b|\\bchmod\\s+[+0-7]*[467s][0-7]{0,3}\\b|\\bsetuid\\b)", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "EXFIL_CHANNEL", "External URL or reverse-shell/exfil channel", 20,
            Regex("(?:https?://|ftp://|/dev/tcp/|\\bncat\\b|\\bsocat\\b|\\bnc\\s+-[a-z]*[ec]\\b|\\bnc\\s+\\d+\\.\\d+\\.\\d+\\.\\d+)", RegexOption.IGNORE_CASE),
        ),
        DuckyRule(
            "BASE64_OBFUSCATION", "Base64 decoding or long encoded blob", 20,
            Regex("(?:\\bbase64\\s+(?:-d|--decode)\\b|frombase64string)", RegexOption.IGNORE_CASE),
        ),
    )

    fun sanitizeDisplayText(text: String, maxLen: Int = 240): String {
        val noAnsi = ANSI_RE.replace(text, "")
        val out = buildString(noAnsi.length) {
            for (ch in noAnsi) {
                if ((ch == ' ' || (ch.code >= 0x20 && ch.code != 0x7F)) && ch !in BIDI_CHARS) {
                    append(ch)
                }
            }
        }
        return out.trim().take(maxLen)
    }

    private fun normHex(valStr: String): String =
        valStr.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun computeSignalFingerprint(
        kind: String,
        protocol: String,
        frequencyHz: Long,
        uidHex: String,
        keyHex: String,
        rawSampleCount: Int,
    ): String {
        val canon = "DOLPHY1|${kind.lowercase()}|${protocol.trim().lowercase()}|$frequencyHz|${uidHex.uppercase()}|${keyHex.uppercase()}|$rawSampleCount"
        return sha256Hex(canon.toByteArray(Charsets.UTF_8))
    }

    fun classifyProtocol(kind: String, protocol: String, devType: String = ""): DolphySecurityClass {
        val combo = "$protocol $devType".trim().lowercase()
        if (combo.isEmpty()) return DolphySecurityClass.UNKNOWN
        if (ROLLING_PROTOS.any { it in combo }) return DolphySecurityClass.ROLLING_AUTHENTICATED
        if (FIXED_PROTOS.any { it in combo }) return DolphySecurityClass.FIXED_CLONEABLE
        if (kind == "sub" && protocol.trim().equals("RAW", ignoreCase = true)) return DolphySecurityClass.RAW_UNCLASSIFIED
        return DolphySecurityClass.UNKNOWN
    }

    fun findWeakMifareKeys(text: String): List<String> {
        val found = HashSet<String>()
        for (rawLine in text.lineSequence()) {
            val rhs = if (':' in rawLine) rawLine.substringAfter(':') else rawLine
            val tokens = HEX_BYTE_RE.findAll(rhs).map { it.value.uppercase() }.toList()
            for (i in 0..tokens.size - 6) {
                val cand = tokens.subList(i, i + 6).joinToString("")
                if (cand in WEAK_MIFARE_KEYS) found.add(cand)
            }
            for (m in HEX12_RE.findAll(rawLine)) {
                val cand = m.value.uppercase()
                if (cand in WEAK_MIFARE_KEYS) found.add(cand)
            }
        }
        return found.sorted()
    }

    private fun parseKv(text: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#') || ':' !in line) continue
            val k = line.substringBefore(':').trim()
            val v = line.substringAfter(':').trim()
            map[k] = v
        }
        return map
    }

    private fun detectKind(filename: String, text: String): String {
        val head = text.take(120)
        return when {
            "Flipper SubGhz" in head -> "sub"
            "IR signals file" in head || "IR library file" in head || "Flipper IR" in head -> "ir"
            "Flipper NFC" in head -> "nfc"
            "Flipper RFID" in head -> "rfid"
            filename.lowercase().endsWith(".sub") -> "sub"
            filename.lowercase().endsWith(".ir") -> "ir"
            filename.lowercase().endsWith(".nfc") -> "nfc"
            filename.lowercase().endsWith(".rfid") -> "rfid"
            else -> "sub"
        }
    }

    fun auditSignalCapture(filename: String, text: String): SignalAudit {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_AUDIT_BYTES) { "Capture exceeds 4 MiB audit limit" }
        val kind = detectKind(filename, text)
        val fields = parseKv(text)
        val findings = mutableListOf<String>()
        var valid = true
        var proto = ""
        var devType = ""
        var freqHz = 0L
        var uidHex = ""
        var keyHex = ""
        var rawSamples = 0
        var weakKeys: List<String> = emptyList()

        when (kind) {
            "sub" -> {
                if ("SubGhz" !in fields["Filetype"].orEmpty()) { valid = false; findings.add("Parse error: Missing Flipper SubGhz Filetype") }
                if ("Version" !in fields) { valid = false; findings.add("Parse error: Missing Version field") }
                proto = sanitizeDisplayText(fields["Protocol"].orEmpty(), 64)
                freqHz = fields["Frequency"]?.toLongOrNull() ?: 0L
                if (freqHz == 0L) { valid = false; findings.add("Parse error: Missing or invalid Frequency") }
                keyHex = normHex(fields["Key"].orEmpty())
                if (proto.equals("RAW", ignoreCase = true)) {
                    rawSamples = INT_SIGNED_RE.findAll(fields["RAW_Data"].orEmpty()).count()
                    if (rawSamples == 0) { valid = false; findings.add("Parse error: RAW protocol requires RAW_Data") }
                }
            }
            "ir" -> {
                if ("IR" !in fields["Filetype"].orEmpty()) { valid = false; findings.add("Parse error: Missing Flipper IR Filetype") }
                val blocks = text.split(Regex("(?m)^#\\s*$"))
                val protos = sortedSetOf<String>()
                val cmds = mutableListOf<String>()
                var signals = 0
                for (blk in blocks) {
                    val kv = parseKv(blk)
                    if ("name" !in kv) continue
                    signals++
                    when (kv["type"]) {
                        "parsed" -> {
                            val p = sanitizeDisplayText(kv["protocol"].orEmpty(), 32)
                            if (p.isNotEmpty()) protos.add(p)
                            cmds.add(normHex(kv["address"].orEmpty()) + normHex(kv["command"].orEmpty()))
                        }
                        "raw" -> {
                            rawSamples += INT_POS_RE.findAll(kv["data"].orEmpty()).count()
                            if (freqHz == 0L) freqHz = kv["frequency"]?.toLongOrNull() ?: 0L
                        }
                        else -> { valid = false; findings.add("Parse error: Invalid IR signal type") }
                    }
                }
                if (signals == 0) { valid = false; findings.add("Parse error: No IR signals found") }
                proto = if (protos.isNotEmpty()) protos.joinToString(",") else if (rawSamples > 0) "RAW" else ""
                keyHex = cmds.sorted().joinToString("")
            }
            "nfc" -> {
                if ("NFC" !in fields["Filetype"].orEmpty()) { valid = false; findings.add("Parse error: Missing Flipper NFC Filetype") }
                val rawUid = fields["UID"].orEmpty()
                if (rawUid.isEmpty() || !UID_HEX_RE.matches(rawUid)) { valid = false; findings.add("Parse error: Invalid UID hex bytes") }
                devType = sanitizeDisplayText(fields["Device type"].orEmpty(), 64)
                proto = devType
                uidHex = normHex(rawUid)
                weakKeys = findWeakMifareKeys(text)
                rawSamples = fields.keys.count { it.startsWith("Block ") || it.startsWith("Page ") }
                if (weakKeys.isNotEmpty()) {
                    findings.add("Default/weak MIFARE Classic key(s) detected: ${weakKeys.joinToString(", ")}")
                }
            }
            "rfid" -> {
                if ("RFID" !in fields["Filetype"].orEmpty()) { valid = false; findings.add("Parse error: Missing Flipper RFID Filetype") }
                proto = sanitizeDisplayText(fields["Key type"].orEmpty(), 64)
                val rawData = fields["Data"].orEmpty()
                if (rawData.isEmpty() || !UID_HEX_RE.matches(rawData)) { valid = false; findings.add("Parse error: Invalid RFID Data hex bytes") }
                keyHex = normHex(rawData)
                uidHex = keyHex
            }
        }

        val secClass = classifyProtocol(kind, proto, devType)
        val orderedFindings = buildList {
            addAll(findings)
            when (secClass) {
                DolphySecurityClass.FIXED_CLONEABLE ->
                    add("Fixed-code/static-cloneable protocol (${proto.ifEmpty { devType }}) — replay/cloning risk.")
                DolphySecurityClass.ROLLING_AUTHENTICATED ->
                    add("Rolling-code/authenticated protocol (${proto.ifEmpty { devType }}).")
                DolphySecurityClass.RAW_UNCLASSIFIED ->
                    add("RAW capture requires manual review to determine fixed vs rolling coding.")
                DolphySecurityClass.UNKNOWN -> Unit
            }
        }

        val keyFp = if (keyHex.isNotEmpty()) sha256Hex(keyHex.toByteArray(Charsets.US_ASCII)).take(8) else ""
        val sigFp = computeSignalFingerprint(kind, proto, freqHz, uidHex, keyHex, rawSamples)
        val summary = "${kind.uppercase()} · ${proto.ifEmpty { "?" }} · ${secClass.name} · fp:${sigFp.take(12)}"
        return SignalAudit(
            kind = kind,
            valid = valid,
            protocol = proto,
            securityClass = secClass,
            frequencyHz = freqHz,
            uidHex = uidHex,
            keyFingerprint = keyFp,
            rawSampleCount = rawSamples,
            weakKeys = weakKeys,
            signalFingerprint = sigFp,
            findings = orderedFindings,
            summary = summary,
        )
    }

    fun diffSignals(baseline: SignalAudit, current: SignalAudit): SignalDiffReport {
        val items = mutableListOf<SignalDiffItem>()
        if (baseline.kind != current.kind) {
            items.add(SignalDiffItem("KIND_CHANGE", "${baseline.kind} -> ${current.kind}"))
        }
        if (!baseline.protocol.equals(current.protocol, ignoreCase = true)) {
            items.add(SignalDiffItem("PROTOCOL_CHANGE", "${baseline.protocol.ifEmpty { "none" }} -> ${current.protocol.ifEmpty { "none" }}"))
        }
        if (baseline.frequencyHz != current.frequencyHz) {
            val delta = current.frequencyHz - baseline.frequencyHz
            val sign = if (delta >= 0) "+" else ""
            items.add(SignalDiffItem("FREQUENCY_DRIFT", "${baseline.frequencyHz} Hz -> ${current.frequencyHz} Hz (delta $sign$delta Hz)"))
        }
        if (baseline.uidHex != current.uidHex) {
            items.add(SignalDiffItem("UID_CHANGE", "${baseline.uidHex.ifEmpty { "none" }} -> ${current.uidHex.ifEmpty { "none" }}"))
        }
        if (baseline.keyFingerprint != current.keyFingerprint) {
            items.add(SignalDiffItem("KEY_CHANGE", "key_fp ${baseline.keyFingerprint.ifEmpty { "none" }} -> ${current.keyFingerprint.ifEmpty { "none" }}"))
        }
        if (baseline.rawSampleCount != current.rawSampleCount) {
            items.add(SignalDiffItem("TIMING_DRIFT", "samples ${baseline.rawSampleCount} -> ${current.rawSampleCount}"))
        }
        if (baseline.securityClass == DolphySecurityClass.ROLLING_AUTHENTICATED &&
            current.securityClass == DolphySecurityClass.FIXED_CLONEABLE
        ) {
            items.add(SignalDiffItem("SECURITY_DOWNGRADE", "${baseline.securityClass.name} -> ${current.securityClass.name}"))
        }
        val newWeak = current.weakKeys.filter { it !in baseline.weakKeys }.sorted()
        if (newWeak.isNotEmpty()) {
            items.add(SignalDiffItem("WEAK_KEY_ADDED", "Added weak MIFARE key(s): ${newWeak.joinToString(", ")}"))
        }
        return SignalDiffReport(
            identical = baseline.signalFingerprint == current.signalFingerprint && items.isEmpty(),
            baselineFingerprint = baseline.signalFingerprint,
            currentFingerprint = current.signalFingerprint,
            items = items,
        )
    }

    fun auditDuckyScript(text: String): DuckyAuditReport {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_AUDIT_BYTES) { "DuckyScript exceeds 4 MiB audit limit" }
        val findings = mutableListOf<DuckyFinding>()
        val seenRules = HashSet<String>()
        var cmdCount = 0
        var score = 0

        text.lines().forEachIndexed { idx, raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEachIndexed
            val first = line.substringBefore(' ').substringBefore('\t').uppercase()
            if (first == "REM") return@forEachIndexed
            cmdCount++
            val lineno = idx + 1
            for (rule in DUCKY_RULES) {
                if (rule.regex.containsMatchIn(line)) {
                    if (seenRules.add(rule.id)) score += rule.weight
                    findings.add(DuckyFinding(rule.id, lineno, rule.weight, rule.detail))
                }
            }
            if ("BASE64_OBFUSCATION" !in seenRules && B64_BLOB_RE.containsMatchIn(line)) {
                seenRules.add("BASE64_OBFUSCATION")
                score += 20
                findings.add(DuckyFinding("BASE64_OBFUSCATION", lineno, 20, "Long base64-like encoded blob"))
            }
        }
        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 75 -> "CRITICAL"
            clamped >= 45 -> "HIGH"
            clamped >= 20 -> "MEDIUM"
            else -> "LOW"
        }
        return DuckyAuditReport(clamped, level, cmdCount, findings)
    }
}

/** KCASE1\\0\\0 encrypted .kcase bundle packer/verifier compatible with kaeru_casebook.py (kind="sdr_capture"). */
object DolphyKcaseBundle {
    private val MAGIC = byteArrayOf('K'.code.toByte(), 'C'.code.toByte(), 'A'.code.toByte(), 'S'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte(), 0, 0)
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val DEFAULT_ITERATIONS = 210_000
    private val ALLOWED_KINDS = setOf("camera_receipt", "recon_baseline", "sdr_capture", "osint", "voice_note", "mbtiles_ref")
    private val SAFE_CASE_RE = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val rng = SecureRandom()

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    fun packAudit(
        caseId: String,
        filename: String,
        captureBytes: ByteArray,
        auditJson: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase required" }
        require(captureBytes.size <= DolphySignalAudit.MAX_AUDIT_BYTES) { "Capture exceeds 4 MiB limit" }
        val safeCase = caseId.filter { it.isLetterOrDigit() || it in "._-" }.ifEmpty { "kaerudolphy-audit" }.take(64)
        require(SAFE_CASE_RE.matches(safeCase) && ".." !in safeCase) { "Invalid caseId" }
        val ext = filename.substringAfterLast('.', "txt").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(8).ifEmpty { "txt" }
        val capPath = "dolphy/capture.$ext"
        val auditPath = "dolphy/audit.json"
        val createdAt = Instant.now().toString()
        val manifest = buildString {
            append("{\"case_id\":\"$safeCase\",\"created_at\":\"$createdAt\",\"items\":[")
            append("{\"kind\":\"${DolphySignalAudit.CASEBOOK_KIND}\",\"path\":\"$auditPath\",\"sha256\":\"${sha256Hex(auditJson)}\",\"size\":${auditJson.size}},")
            append("{\"kind\":\"${DolphySignalAudit.CASEBOOK_KIND}\",\"path\":\"$capPath\",\"sha256\":\"${sha256Hex(captureBytes)}\",\"size\":${captureBytes.size}}")
            append("],\"version\":1}")
        }.toByteArray(Charsets.UTF_8)

        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            for ((path, data) in listOf("manifest.json" to manifest, auditPath to auditJson, capPath to captureBytes)) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(data)
                zos.closeEntry()
            }
        }
        val zipBytes = zipOut.toByteArray()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val nonce = ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        val header = MAGIC + salt + nonce
        val key = deriveKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            val ct = cipher.doFinal(zipBytes)
            ByteBuffer.allocate(header.size + ct.size).order(ByteOrder.BIG_ENDIAN).put(header).put(ct).array()
        } finally {
            key.fill(0)
            zipBytes.fill(0)
        }
    }

    data class UnpackedBundle(val manifestJson: String, val files: Map<String, ByteArray>)

    fun unpackAndVerify(blob: ByteArray, passphrase: CharArray, iterations: Int = DEFAULT_ITERATIONS): UnpackedBundle {
        require(blob.size > MAGIC.size + SALT_LEN + NONCE_LEN + 16) { "Truncated .kcase bundle" }
        require(blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "Invalid .kcase magic" }
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val nonce = blob.copyOfRange(MAGIC.size + SALT_LEN, MAGIC.size + SALT_LEN + NONCE_LEN)
        val header = blob.copyOfRange(0, MAGIC.size + SALT_LEN + NONCE_LEN)
        val ct = blob.copyOfRange(header.size, blob.size)
        val key = deriveKey(passphrase, salt, iterations)
        val zipBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(ct)
        } catch (e: Exception) {
            throw IllegalArgumentException("Failed to decrypt .kcase bundle: wrong passphrase or tampered data", e)
        } finally {
            key.fill(0)
        }
        val files = LinkedHashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    require(!name.startsWith("/") && ".." !in name && '\\' !in name) { "Unsafe ZIP entry: $name" }
                    require(name !in files) { "Duplicate ZIP entry: $name" }
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(4096)
                    while (true) {
                        val n = zis.read(tmp)
                        if (n <= 0) break
                        require(buf.size() + n <= DolphySignalAudit.MAX_AUDIT_BYTES + 65536) { "ZIP entry too large" }
                        buf.write(tmp, 0, n)
                    }
                    files[name] = buf.toByteArray()
                }
            }
        } finally {
            zipBytes.fill(0)
        }
        val manifestBytes = files.remove("manifest.json") ?: error("Missing manifest.json")
        val manifestStr = manifestBytes.toString(Charsets.UTF_8)
        // Verify every manifest entry kind, existence, and SHA-256 (accepts string or numeric created_at).
        val itemRe = Regex("\\{[^}]*\"kind\"\\s*:\\s*\"([^\"]+)\"[^}]*\"path\"\\s*:\\s*\"([^\"]+)\"[^}]*\"sha256\"\\s*:\\s*\"([0-9a-fA-F]{64})\"[^}]*\\}")
        val matches = itemRe.findAll(manifestStr).toList()
        require(matches.isNotEmpty()) { "Manifest contains no items" }
        for (m in matches) {
            val kind = m.groupValues[1]
            val path = m.groupValues[2]
            val expectedSha = m.groupValues[3].lowercase()
            require(kind in ALLOWED_KINDS) { "Disallowed manifest kind: $kind" }
            val actualBytes = files[path] ?: error("Manifest references missing file: $path")
            val actualSha = sha256Hex(actualBytes)
            require(MessageDigest.isEqual(actualSha.toByteArray(Charsets.US_ASCII), expectedSha.toByteArray(Charsets.US_ASCII))) {
                "SHA-256 mismatch for $path"
            }
        }
        return UnpackedBundle(manifestStr, files)
    }
}
