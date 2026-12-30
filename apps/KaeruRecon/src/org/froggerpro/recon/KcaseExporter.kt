// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// FieldCaseBundle-compatible (.kcase) encrypted evidence packer/verifier for KaeruRecon.
// Format: "KCASE1\0\0" (8B) + salt (16B) + nonce (12B) + AES-256-GCM(ZIP with manifest.json).
package org.froggerpro.recon

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin packer/unpacker/verifier wire-compatible with `FieldCaseBundle.kt` (Android)
 * and `kaeru_casebook.py` (Linux).
 */
object KcaseExporter {
    val MAGIC: ByteArray = byteArrayOf(
        'K'.code.toByte(), 'C'.code.toByte(), 'A'.code.toByte(), 'S'.code.toByte(),
        'E'.code.toByte(), '1'.code.toByte(), 0, 0,
    )
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val HEADER_LEN = 8 + SALT_LEN + NONCE_LEN
    const val DEFAULT_ITERATIONS = 210_000
    const val MAX_ENTRIES = 512
    const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 128 * 1024 * 1024
    const val MANIFEST_ENTRY = "manifest.json"
    const val ANOMALIES_PATH = "recon/anomalies.json"
    const val KIND_RECON_BASELINE = "recon_baseline"

    val ALLOWED_KINDS: Set<String> = setOf(
        "camera_receipt",
        "recon_baseline",
        "sdr_capture",
        "osint",
        "voice_note",
        "mbtiles_ref",
    )

    private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
    private val rng = SecureRandom()

    data class CaseItemMeta(
        val kind: String,
        val path: String,
        val sha256: String,
        val lat: Double? = null,
        val lon: Double? = null,
    ) {
        init {
            require(kind in ALLOWED_KINDS) { "Unsupported case item kind: $kind" }
            require(isSafeRelativePath(path)) { "Unsafe case item path: $path" }
            require(SHA256_RE.matches(sha256)) { "Invalid item sha256: $sha256" }
        }
    }

    data class CaseManifest(
        val caseId: String,
        val createdAt: String,
        val origin: String,
        val items: List<CaseItemMeta>,
    )

    data class CaseBundleInput(
        val kind: String,
        val path: String,
        val content: ByteArray,
        val lat: Double? = null,
        val lon: Double? = null,
    )

    data class UnpackedCaseBundle(
        val manifest: CaseManifest,
        val files: Map<String, ByteArray>,
    )

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.startsWith('\\') || '\\' in path) return false
        if (path.any { it.code < 0x20 }) return false
        val segments = path.split('/')
        return segments.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    fun utcIsoNow(): String {
        val df = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        df.timeZone = TimeZone.getTimeZone("UTC")
        return df.format(Date())
    }

    /** Convenience packer for a KaeruRecon Tactical Anomaly Watch report. */
    fun packAnomalyReport(
        report: SiteBaseline.AnomalyReport,
        passphrase: CharArray,
        caseId: String = "recon-${report.site.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "site" }}-${System.currentTimeMillis() / 1000}",
        createdAt: String = report.generatedAtUtc.ifBlank { utcIsoNow() },
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        val jsonBytes = SiteBaseline.anomalyReportToJson(report).toByteArray(StandardCharsets.UTF_8)
        return try {
            pack(
                caseId = caseId,
                createdAt = createdAt,
                origin = "android-kaerurecon",
                inputs = listOf(
                    CaseBundleInput(
                        kind = KIND_RECON_BASELINE,
                        path = ANOMALIES_PATH,
                        content = jsonBytes,
                    ),
                ),
                passphrase = passphrase,
                iterations = iterations,
            )
        } finally {
            jsonBytes.fill(0)
        }
    }

    fun pack(
        caseId: String,
        createdAt: String,
        origin: String,
        inputs: List<CaseBundleInput>,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray = ByteArray(SALT_LEN).also { rng.nextBytes(it) },
        nonce: ByteArray = ByteArray(NONCE_LEN).also { rng.nextBytes(it) },
    ): ByteArray {
        require(caseId.isNotBlank()) { "Case ID must not be empty" }
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= 1_000) { "PBKDF2 iterations must be >= 1000" }
        require(salt.size == SALT_LEN && nonce.size == NONCE_LEN) { "Invalid salt or nonce length" }
        require(inputs.size <= MAX_ENTRIES - 1) { "Too many items in case bundle" }

        val seen = HashSet<String>()
        val items = inputs.map { inp ->
            require(inp.path != MANIFEST_ENTRY) { "Item path cannot overwrite $MANIFEST_ENTRY" }
            require(isSafeRelativePath(inp.path)) { "Unsafe case item path: ${inp.path}" }
            require(seen.add(inp.path)) { "Duplicate item path: ${inp.path}" }
            CaseItemMeta(
                kind = inp.kind,
                path = inp.path,
                sha256 = sha256Hex(inp.content),
                lat = inp.lat,
                lon = inp.lon,
            )
        }
        val manifest = CaseManifest(caseId, createdAt, origin, items)
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zos.write(encodeManifest(manifest).toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
                for (inp in inputs) {
                    zos.putNextEntry(ZipEntry(inp.path))
                    zos.write(inp.content)
                    zos.closeEntry()
                }
            }
            bos.toByteArray()
        }

        val header = MAGIC + salt + nonce
        val key = deriveKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            header + cipher.doFinal(zipBytes)
        } finally {
            key.fill(0)
            zipBytes.fill(0)
        }
    }

    fun unpackAndVerify(
        blob: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): UnpackedCaseBundle {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= 1_000) { "PBKDF2 iterations must be >= 1000" }
        require(blob.size > HEADER_LEN + 16) { "Case bundle too short" }
        for (i in MAGIC.indices) {
            require(blob[i] == MAGIC[i]) { "Invalid KCASE1 magic" }
        }
        val header = blob.copyOfRange(0, HEADER_LEN)
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val nonce = blob.copyOfRange(MAGIC.size + SALT_LEN, HEADER_LEN)
        val ct = blob.copyOfRange(HEADER_LEN, blob.size)
        val key = deriveKey(passphrase, salt, iterations)
        val zipBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(ct)
        } catch (exc: AEADBadTagException) {
            throw IllegalArgumentException("Wrong passphrase or tampered .kcase bundle", exc)
        } finally {
            key.fill(0)
        }

        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    require(files.size < MAX_ENTRIES) { "Too many entries in .kcase ZIP" }
                    val name = entry.name
                    require(isSafeRelativePath(name)) { "Unsafe ZIP entry path: $name" }
                    require(name !in files) { "Duplicate ZIP entry: $name" }
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var entryLen = 0
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        entryLen += n
                        total += n
                        require(entryLen <= MAX_ENTRY_BYTES) { "ZIP entry exceeds size limit: $name" }
                        require(total <= MAX_TOTAL_BYTES) { ".kcase ZIP exceeds total size limit" }
                        out.write(buf, 0, n)
                    }
                    files[name] = out.toByteArray()
                }
            }
        } finally {
            zipBytes.fill(0)
        }

        val manifestBytes = files.remove(MANIFEST_ENTRY) ?: throw IllegalArgumentException("Missing $MANIFEST_ENTRY")
        val manifest = decodeManifest(String(manifestBytes, StandardCharsets.UTF_8))
        for (item in manifest.items) {
            val data = files[item.path] ?: throw IllegalArgumentException("Missing listed case item: ${item.path}")
            val actual = sha256Hex(data)
            if (!MessageDigest.isEqual(
                    actual.toByteArray(StandardCharsets.US_ASCII),
                    item.sha256.lowercase(Locale.US).toByteArray(StandardCharsets.US_ASCII),
                )
            ) {
                throw IllegalArgumentException("SHA-256 mismatch for case item: ${item.path}")
            }
        }
        return UnpackedCaseBundle(manifest, files)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun escJson(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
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

    internal fun encodeManifest(m: CaseManifest): String = buildString {
        append('{')
        append("\"case_id\":\"").append(escJson(m.caseId)).append("\",")
        append("\"created_at\":\"").append(escJson(m.createdAt)).append("\",")
        append("\"origin\":\"").append(escJson(m.origin)).append("\",")
        append("\"items\":[")
        m.items.forEachIndexed { i, it ->
            if (i > 0) append(',')
            append("{\"kind\":\"").append(escJson(it.kind))
            append("\",\"path\":\"").append(escJson(it.path))
            append("\",\"sha256\":\"").append(it.sha256.lowercase(Locale.US)).append('"')
            if (it.lat != null) append(",\"lat\":").append(it.lat)
            if (it.lon != null) append(",\"lon\":").append(it.lon)
            append('}')
        }
        append("]}")
    }

    @Suppress("UNCHECKED_CAST")
    internal fun decodeManifest(json: String): CaseManifest {
        val root = JsonReader(json).parseRoot() as? Map<String, Any?> ?: error("Invalid manifest JSON")
        val caseId = root["case_id"] as? String ?: error("Missing case_id")
        val createdAt = when (val raw = root["created_at"]) {
            is String -> raw
            is Number -> raw.toString()
            else -> error("Missing created_at")
        }
        val origin = root["origin"] as? String ?: error("Missing origin")
        val rawItems = root["items"] as? List<*> ?: emptyList<Any?>()
        val items = rawItems.map { elem ->
            val m = elem as? Map<String, Any?> ?: error("Invalid manifest item")
            CaseItemMeta(
                kind = m["kind"] as? String ?: error("Missing item.kind"),
                path = m["path"] as? String ?: error("Missing item.path"),
                sha256 = (m["sha256"] as? String ?: error("Missing item.sha256")).lowercase(Locale.US),
                lat = (m["lat"] as? Number)?.toDouble(),
                lon = (m["lon"] as? Number)?.toDouble(),
            )
        }
        return CaseManifest(caseId, createdAt, origin, items)
    }

    private class JsonReader(private val s: String) {
        private var p = 0
        fun parseRoot(): Any? {
            ws(); val v = value(); ws()
            require(p == s.length) { "Trailing JSON at $p" }
            return v
        }
        private fun ws() { while (p < s.length && s[p].isWhitespace()) p++ }
        private fun value(): Any? {
            ws(); require(p < s.length) { "Unexpected EOF" }
            return when (s[p]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                '-', in '0'..'9' -> num()
                else -> error("Bad JSON char '${s[p]}' at $p")
            }
        }
        private fun lit(t: String, v: Any?): Any? {
            require(s.startsWith(t, p)) { "Expected $t at $p" }
            p += t.length; return v
        }
        private fun obj(): Map<String, Any?> {
            p++; val m = LinkedHashMap<String, Any?>(); ws()
            if (p < s.length && s[p] == '}') { p++; return m }
            while (true) {
                ws(); require(p < s.length && s[p] == '"') { "Expected key at $p" }
                val k = str(); ws(); require(p < s.length && s[p] == ':') { "Expected ':'" }; p++
                m[k] = value(); ws(); require(p < s.length) { "Unterminated object" }
                when (s[p++]) { ',' -> continue; '}' -> return m; else -> error("Expected ',' or '}'") }
            }
        }
        private fun arr(): List<Any?> {
            p++; val l = ArrayList<Any?>(); ws()
            if (p < s.length && s[p] == ']') { p++; return l }
            while (true) {
                l.add(value()); ws(); require(p < s.length) { "Unterminated array" }
                when (s[p++]) { ',' -> continue; ']' -> return l; else -> error("Expected ',' or ']'") }
            }
        }
        private fun str(): String {
            p++; val sb = StringBuilder()
            while (p < s.length) {
                val c = s[p++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    require(p < s.length) { "Unterminated escape" }
                    when (val e = s[p++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                        'u' -> {
                            require(p + 4 <= s.length) { "Truncated \\u escape" }
                            sb.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4
                        }
                        else -> error("Invalid escape \\$e")
                    }
                } else sb.append(c)
            }
            error("Unterminated string")
        }
        private fun num(): Number {
            val st = p
            if (s[p] == '-') p++
            while (p < s.length && s[p].isDigit()) p++
            var flt = false
            if (p < s.length && s[p] == '.') { flt = true; p++; while (p < s.length && s[p].isDigit()) p++ }
            if (p < s.length && (s[p] == 'e' || s[p] == 'E')) {
                flt = true; p++; if (p < s.length && (s[p] == '+' || s[p] == '-')) p++
                while (p < s.length && s[p].isDigit()) p++
            }
            val tok = s.substring(st, p)
            return if (flt) tok.toDouble() else tok.toLong()
        }
    }
}
