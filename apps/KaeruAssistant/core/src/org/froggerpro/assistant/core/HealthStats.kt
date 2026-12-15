// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure-Kotlin aggregation for periodic HealthJob samples, redacted System -> Chat
 * troubleshooting handoffs, and Markdown conversation export.
 */
object HealthStats {
    private val SPARK_BLOCKS = charArrayOf('▁', '▂', '▃', '▄', '▅', '▆', '▇', '█')
    private val THERMAL_NAMES = listOf("Normal", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown")

    data class Sample(
        val timestampMs: Long,
        val batteryPct: Int,
        val availRamMiB: Long,
        val screenOn: Boolean,
        val charging: Boolean,
        val thermalStatus: Int,
        val tempCelsius: Double? = null,
    )

    data class Summary(
        val count: Int,
        val firstTimestampMs: Long,
        val lastTimestampMs: Long,
        val batteryMin: Int,
        val batteryMax: Int,
        val batteryAvg: Double,
        val ramMinMiB: Long,
        val ramMaxMiB: Long,
        val ramAvgMiB: Double,
        val tempMinC: Double?,
        val tempMaxC: Double?,
        val tempAvgC: Double?,
        val thermalMax: Int,
        val thermalAvg: Double,
        val screenOnCount: Int,
        val chargingCount: Int,
        val batterySparkline: String,
        val ramSparkline: String,
    )

    fun thermalLabel(level: Int): String = THERMAL_NAMES.getOrNull(level) ?: "Level $level"

    /**
     * Parses CSV rows recorded by HealthJob.
     * Supports both 6-column legacy rows and 7-column rows with tenths-of-degree-C temperature.
     */
    fun parseSamples(raw: String?): List<Sample> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<Sample>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val f = line.split(',')
            if (f.size < 6) continue
            val ts = f[0].trim().toLongOrNull() ?: continue
            val batt = f[1].trim().toIntOrNull() ?: continue
            val ram = f[2].trim().toLongOrNull() ?: continue
            val screen = f[3].trim() == "1"
            val charging = f[4].trim() == "1"
            val thermal = f[5].trim().toIntOrNull() ?: continue
            if (batt !in 0..100 || ram < 0L || thermal < 0) continue
            val tempDeci = f.getOrNull(6)?.trim()?.toIntOrNull()
            val tempC = if (tempDeci != null && tempDeci in -300..1200) tempDeci / 10.0 else null
            out.add(Sample(ts, batt, ram, screen, charging, thermal, tempC))
        }
        return out
    }

    fun summarize(samples: List<Sample>): Summary? {
        if (samples.isEmpty()) return null
        val battValues = samples.map { it.batteryPct }
        val ramValues = samples.map { it.availRamMiB }
        val temps = samples.mapNotNull { it.tempCelsius }
        val thermals = samples.map { it.thermalStatus }
        val recent = samples.takeLast(16)
        val ramMin = ramValues.min()
        val ramMax = ramValues.max()
        return Summary(
            count = samples.size,
            firstTimestampMs = samples.first().timestampMs,
            lastTimestampMs = samples.last().timestampMs,
            batteryMin = battValues.min(),
            batteryMax = battValues.max(),
            batteryAvg = battValues.average(),
            ramMinMiB = ramMin,
            ramMaxMiB = ramMax,
            ramAvgMiB = ramValues.average(),
            tempMinC = temps.minOrNull(),
            tempMaxC = temps.maxOrNull(),
            tempAvgC = if (temps.isEmpty()) null else temps.average(),
            thermalMax = thermals.max(),
            thermalAvg = thermals.average(),
            screenOnCount = samples.count { it.screenOn },
            chargingCount = samples.count { it.charging },
            batterySparkline = sparkline(recent.map { it.batteryPct.toDouble() }, 0.0, 100.0),
            ramSparkline = sparkline(recent.map { it.availRamMiB.toDouble() }, ramMin.toDouble(), maxOf(ramMax.toDouble(), ramMin.toDouble() + 1.0)),
        )
    }

    fun sparkline(values: List<Double>, minVal: Double, maxVal: Double): String {
        if (values.isEmpty()) return ""
        val span = (maxVal - minVal).coerceAtLeast(1e-6)
        return buildString(values.size) {
            for (v in values) {
                val ratio = ((v - minVal) / span).coerceIn(0.0, 1.0)
                val idx = (ratio * (SPARK_BLOCKS.size - 1)).roundToInt().coerceIn(0, SPARK_BLOCKS.lastIndex)
                append(SPARK_BLOCKS[idx])
            }
        }
    }

    fun formatSummary(summary: Summary): String = buildString {
        appendLine("Samples: ${summary.count} (${summary.screenOnCount} active, ${summary.chargingCount} charging)")
        appendLine(
            String.format(
                Locale.US,
                "Battery: min %d%% · avg %.1f%% · max %d%%",
                summary.batteryMin,
                summary.batteryAvg,
                summary.batteryMax,
            ),
        )
        appendLine(
            String.format(
                Locale.US,
                "Free RAM: min %d MiB · avg %.0f MiB · max %d MiB",
                summary.ramMinMiB,
                summary.ramAvgMiB,
                summary.ramMaxMiB,
            ),
        )
        if (summary.tempMinC != null && summary.tempAvgC != null && summary.tempMaxC != null) {
            appendLine(
                String.format(
                    Locale.US,
                    "Battery temp: min %.1f °C · avg %.1f °C · max %.1f °C",
                    summary.tempMinC,
                    summary.tempAvgC,
                    summary.tempMaxC,
                ),
            )
        }
        append(
            String.format(
                Locale.US,
                "Thermal peak: %s (avg %.1f)",
                thermalLabel(summary.thermalMax),
                summary.thermalAvg,
            ),
        )
    }

    /**
     * Builds a redacted, size-bounded prompt suitable for local offline Qwen troubleshooting.
     */
    fun buildTroubleshootingPrompt(section: String, rawDiagnostics: String, maxBodyChars: Int = 2200): String {
        val cleanSection = section.trim().ifBlank { "Device Diagnostics" }.take(80)
        val redacted = ReportRedactor.redact(rawDiagnostics.trim())
        val bounded = if (redacted.length > maxBodyChars) {
            redacted.take(maxBodyChars) + "\n...(truncated)"
        } else {
            redacted
        }
        return buildString {
            appendLine("Troubleshoot this local $cleanSection snapshot from my phone. Highlight any anomalies, likely causes, and 3 concrete local checks:")
            appendLine()
            append(bounded)
        }
    }

    /**
     * Exports a conversation as portable Markdown (for clipboard copy or SAF .md save).
     */
    fun formatChatMarkdown(
        title: String,
        entries: List<Triple<String, String, String?>>,
    ): String = buildString {
        val heading = title.trim().ifBlank { "Kaeru Assistant Conversation" }
        appendLine("# $heading")
        appendLine()
        for ((author, text, meta) in entries) {
            appendLine("## $author")
            appendLine()
            appendLine(text.trimEnd())
            if (!meta.isNullOrBlank()) {
                appendLine()
                appendLine("_${meta.trim()}_")
            }
            appendLine()
        }
    }.trimEnd() + "\n"
}
