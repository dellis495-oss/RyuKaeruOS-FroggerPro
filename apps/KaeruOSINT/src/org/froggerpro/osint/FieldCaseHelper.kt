// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin helpers for exporting, reading, inspecting, and safely importing .kcase bundles.
package org.froggerpro.osint

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object FieldCaseHelper {
    const val MAX_BUNDLE_READ_BYTES = 32 * 1024 * 1024
    const val MAX_IMPORT_TEXT_CHARS = 100_000
    const val CASEBOOK_ITEM_PATH = "osint/casebook.md"
    const val TARGET_ITEM_PATH = "osint/target.json"
    private val SAFE_FILENAME_RE = Regex("[^A-Za-z0-9._-]+")

    fun defaultCaseId(nowMillis: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("'case-'yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(nowMillis))

    fun isoTimestamp(nowMillis: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(nowMillis))

    fun sanitizeCaseId(raw: String): String {
        val cleaned = raw.trim()
            .replace("..", "-")
            .replace(SAFE_FILENAME_RE, "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-', '.', '_')
        return cleaned.take(64).ifEmpty { "case" }
    }

    fun defaultFileName(caseId: String): String = "${sanitizeCaseId(caseId)}.kcase"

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

    fun buildExportInputs(notes: String, target: String, createdAtIso: String): List<CaseBundleInput> {
        val inputs = ArrayList<CaseBundleInput>(2)
        if (notes.isNotBlank()) {
            inputs += CaseBundleInput(
                kind = "osint",
                path = CASEBOOK_ITEM_PATH,
                content = notes.toByteArray(StandardCharsets.UTF_8),
            )
        }
        val cleanTarget = target.trim()
        if (cleanTarget.isNotEmpty()) {
            val json = """{"target":"${escJson(cleanTarget)}","exported_at":"${escJson(createdAtIso)}"}"""
            inputs += CaseBundleInput(
                kind = "osint",
                path = TARGET_ITEM_PATH,
                content = json.toByteArray(StandardCharsets.UTF_8),
            )
        }
        return inputs
    }

    /** Reads up to [maxBytes] from [input], failing closed if the stream exceeds the cap. */
    fun readBounded(input: InputStream, maxBytes: Int = MAX_BUNDLE_READ_BYTES): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            require(total <= maxBytes) { "Bundle exceeds maximum supported size (${maxBytes / (1024 * 1024)} MB)" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Extracts verified, safe-path, valid UTF-8 text items with kind == "osint". */
    fun extractOsintItems(bundle: UnpackedCaseBundle): List<Pair<CaseItemMeta, String>> {
        val results = ArrayList<Pair<CaseItemMeta, String>>()
        for (item in bundle.manifest.items) {
            if (item.kind != "osint") continue
            if (!FieldCaseBundle.isSafeRelativePath(item.path)) continue
            val bytes = bundle.files[item.path] ?: continue
            if (bytes.any { it == 0.toByte() }) continue
            val text = decodeUtf8Strict(bytes) ?: continue
            if (text.isNotBlank()) {
                results += item to text
            }
        }
        return results
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String? {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    /** Formats extracted OSINT items into a bounded Markdown block ready for Casebook append. */
    fun formatOsintImport(bundle: UnpackedCaseBundle): String {
        val items = extractOsintItems(bundle)
        if (items.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("## Imported .kcase: ").append(bundle.manifest.caseId)
        sb.append("\nOrigin: ").append(bundle.manifest.origin)
        sb.append(" | Created: ").append(bundle.manifest.createdAt)
        sb.append(" | Verified items: ").append(bundle.manifest.items.size)
        for ((meta, text) in items) {
            sb.append("\n\n### ").append(meta.path)
            sb.append(" (sha256:").append(meta.sha256.take(12)).append("…)\n")
            val remaining = MAX_IMPORT_TEXT_CHARS - sb.length
            if (remaining <= 0) {
                sb.append("\n…[truncated]")
                break
            }
            if (text.length > remaining) {
                sb.append(text.take(remaining)).append("\n…[truncated]")
                break
            }
            sb.append(text.trimEnd())
        }
        return sb.toString().trim()
    }

    /** Formats verified manifest metadata for sensitive clipboard copy. */
    fun formatManifestSummary(manifest: CaseManifest): String = buildString {
        appendLine("Case ID: ${manifest.caseId}")
        appendLine("Created: ${manifest.createdAt}")
        appendLine("Origin: ${manifest.origin}")
        appendLine("Items: ${manifest.items.size} (all SHA-256 verified)")
        for (item in manifest.items) {
            append("- [${item.kind}] ${item.path} sha256=${item.sha256.take(16)}…")
            if (item.lat != null && item.lon != null) {
                append(" (${item.lat}, ${item.lon})")
            }
            appendLine()
        }
    }.trim()

    /** Overwrites decrypted file payloads in memory once inspection/import is finished. */
    fun wipeBundle(bundle: UnpackedCaseBundle) {
        for (data in bundle.files.values) {
            data.fill(0)
        }
    }
}
