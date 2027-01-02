// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Offline Suite-Wide Report Bridge: classifies JSON/text reports emitted by KaeruRecon,
 * KaeruPrivacyAudit, KaeruOSINT, and RyuHeart, summarizes key findings, redacts PII/secrets
 * via [ReportRedactor], and emits structured 1-tap prompts for local GGUF models.
 */
enum class SuiteReportSource(val label: String) {
    RECON("KaeruRecon"),
    PRIVACY_AUDIT("KaeruPrivacyAudit"),
    OSINT("KaeruOSINT"),
    RYUHEART("RyuHeart"),
    UNKNOWN("Suite Report"),
}

data class ParsedSuiteReport(
    val source: SuiteReportSource,
    val title: String,
    val findingCount: Int,
    val highSeverityCount: Int,
    val redactedExcerpt: String,
    val highlights: List<String>,
)

object SuiteReportBridge {
    private val highTokens = Regex("""(?i)\b(critical|high|rogue|evil[_ ]?twin|downgrade|tracker|open|wep|expired|compromised|alert|warn(?:ing)?)\b""")
    private val findingLine = Regex("""(?im)^\s*(?:[-*•]|\d+[.)]|\[(?:!|high|crit|warn|med)\])\s+(.+)""")

    /** Auto-detect the originating suite app from JSON keys or report headings. */
    fun detectSource(raw: String): SuiteReportSource {
        val lower = raw.lowercase()
        return when {
            "bssid" in lower || "evil twin" in lower || "\"wifi\"" in lower && "\"ble\"" in lower || "rogue_ap" in lower ->
                SuiteReportSource.RECON
            "posture" in lower && ("permission" in lower || "privacy" in lower || "tracker" in lower) || "sensor" in lower && "escalation" in lower ->
                SuiteReportSource.PRIVACY_AUDIT
            "rdap" in lower || "whois" in lower || "subdomain" in lower || "dns" in lower && "header" in lower || "osint" in lower ->
                SuiteReportSource.OSINT
            "ryuheart" in lower || "chroot" in lower || "security mode" in lower || "slot b" in lower || "source_slot" in lower ->
                SuiteReportSource.RYUHEART
            else -> SuiteReportSource.UNKNOWN
        }
    }

    /** Parse any raw JSON/text report into a redacted summary object ready for local AI analysis. */
    fun parse(raw: String, sourceHint: SuiteReportSource? = null, maxChars: Int = 4_000): ParsedSuiteReport {
        val clean = raw.trim()
        val source = sourceHint ?: detectSource(clean)
        val redacted = ReportRedactor.redact(clean).let {
            if (it.length > maxChars) it.take(maxChars) + "\n…[truncated]" else it
        }
        val lines = redacted.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val title = lines.firstOrNull { !it.startsWith("{") && !it.startsWith("[") && it.length in 4..80 }
            ?: "${source.label} Report"

        val highlights = mutableListOf<String>()
        var highCount = 0
        var findingCount = 0

        // Structured JSON hints when present
        val jsonCounts = listOf(
            "\"findings\"" to "findings",
            "\"alerts\"" to "alerts",
            "\"issues\"" to "issues",
            "\"wifi\"" to "Wi-Fi entries",
            "\"ble\"" to "BLE entries",
        )
        for ((key, label) in jsonCounts) {
            if (clean.contains(key)) {
                val arrCount = countJsonArrayItems(clean, key)
                if (arrCount > 0) {
                    findingCount += arrCount
                    highlights += "$arrCount $label detected"
                }
            }
        }

        // Line-level finding extraction
        for (match in findingLine.findAll(redacted)) {
            val body = match.groupValues[1].trim()
            if (body.isNotEmpty()) {
                findingCount++
                if (highTokens.containsMatchIn(body)) highCount++
                if (highlights.size < 6) highlights += body.take(120)
            }
        }

        // Fallback high-severity token scan when report is unstructured JSON/prose
        if (highCount == 0) {
            highCount = highTokens.findAll(redacted).count().coerceAtMost(50)
        }
        if (findingCount == 0 && highCount > 0) {
            findingCount = highCount
        }

        return ParsedSuiteReport(
            source = source,
            title = title,
            findingCount = findingCount,
            highSeverityCount = highCount,
            redactedExcerpt = redacted,
            highlights = highlights.distinct().take(6),
        )
    }

    /** Generate a structured, redacted prompt suitable for a 1-tap offline GGUF model query. */
    fun buildPrompt(report: ParsedSuiteReport, focusQuestion: String = ""): String = buildString {
        append("You are an offline security analyst running locally on Ryū KaeruOS.\n")
        append("Analyze the following redacted ").append(report.source.label).append(" report.\n")
        append("Report: ").append(report.title)
        if (report.findingCount > 0) append(" (").append(report.findingCount).append(" items, ").append(report.highSeverityCount).append(" flagged)")
        append("\n\n")
        if (focusQuestion.isNotBlank()) {
            append("Priority question: ").append(focusQuestion.trim()).append("\n\n")
        } else {
            append("Return:\n")
            append("1. Top 3 concrete risks ranked by impact.\n")
            append("2. Immediate device-level mitigations (offline-first).\n")
            append("3. Follow-up checks to run in the Kaeru suite.\n\n")
        }
        append("```text\n")
        append(report.redactedExcerpt)
        append("\n```")
    }

    /** Convenience helper: parse + redact + generate prompt in one call. */
    fun redactAndPrompt(raw: String, sourceHint: SuiteReportSource? = null, focusQuestion: String = ""): String =
        buildPrompt(parse(raw, sourceHint), focusQuestion)

    private fun countJsonArrayItems(json: String, key: String): Int {
        val idx = json.indexOf(key)
        if (idx < 0) return 0
        val open = json.indexOf('[', idx + key.length)
        if (open < 0 || open > idx + key.length + 12) return 0
        var depth = 0
        var objects = 0
        for (i in open until json.length) {
            when (json[i]) {
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return objects
                }
                '{' -> if (depth == 1) objects++
            }
        }
        return objects
    }
}
