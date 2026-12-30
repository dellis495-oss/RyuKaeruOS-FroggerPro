// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// RF burst & power-spike anomaly detector using median noise floor and configurable SNR threshold.
package org.froggerpro.sdr.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class RfBurstEvent(
    val freqHz: Double,
    val powerDb: Float,
    val noiseFloorDb: Float,
    val snrDb: Float,
    val binIndex: Int,
    val timestampMs: Long,
    val bandId: String = "",
)

data class RfAnomalySummary(
    val noiseFloorDb: Float,
    val burstCount: Int,
    val maxPowerDb: Float,
    val maxSnrDb: Float,
    val events: List<RfBurstEvent>,
)

/**
 * Stateful RF burst / power-spike anomaly watcher.
 * Computes median noise floor per PSD frame, flags local spikes exceeding [spikeThresholdDb],
 * and suppresses duplicate triggers on the same frequency bucket within [cooldownMs].
 */
class RfAnomalyDetector(
    spikeThresholdDb: Float = DEFAULT_SPIKE_THRESHOLD_DB,
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val maxEvents: Int = DEFAULT_MAX_EVENTS,
    val minSepBins: Int = 6,
) {
    @Volatile
    var spikeThresholdDb: Float = spikeThresholdDb
        private set

    private val history = ArrayDeque<RfBurstEvent>()
    private val lastTriggerByKey = HashMap<String, Long>()
    @Volatile
    private var lastFloorDb: Float = -95f

    fun setThreshold(db: Float) {
        require(db.isFinite() && db in 3f..80f) { "Threshold out of bounds: $db" }
        spikeThresholdDb = db
    }

    /** Analyze one PSD frame and return any newly triggered burst events. */
    fun analyze(
        binsDb: FloatArray,
        centerHz: Double,
        sampleRateHz: Double,
        timestampMs: Long,
        bandId: String = "",
    ): List<RfBurstEvent> {
        if (binsDb.size < 3) return emptyList()
        val floor = medianNoiseFloor(binsDb)
        lastFloorDb = floor
        val peaks = SdrDsp.detectPeaks(
            binsDb = binsDb,
            centerHz = centerHz,
            sampleRateHz = sampleRateHz,
            thresholdAboveFloorDb = spikeThresholdDb,
            maxPeaks = 12,
            minSepBins = minSepBins,
        )
        if (peaks.isEmpty()) return emptyList()

        val newEvents = mutableListOf<RfBurstEvent>()
        synchronized(this) {
            for (pk in peaks) {
                // Quantize frequency to 25 kHz bucket for cooldown deduplication.
                val bucket = (pk.freqHz / 25_000.0).roundToInt()
                val key = "$bandId:$bucket"
                val prevTs = lastTriggerByKey[key]
                if (prevTs != null && timestampMs >= prevTs && (timestampMs - prevTs) < cooldownMs) {
                    continue
                }
                lastTriggerByKey[key] = timestampMs
                val evt = RfBurstEvent(
                    freqHz = pk.freqHz,
                    powerDb = pk.powerDb,
                    noiseFloorDb = round2(floor),
                    snrDb = pk.snrDb,
                    binIndex = pk.binIndex,
                    timestampMs = timestampMs,
                    bandId = bandId,
                )
                history.addFirst(evt)
                newEvents += evt
            }
            while (history.size > maxEvents) {
                history.removeLast()
            }
            // Keep cooldown map bounded on long sessions.
            if (lastTriggerByKey.size > 512) {
                val cutoff = timestampMs - cooldownMs * 4
                lastTriggerByKey.entries.removeIf { abs(it.value - timestampMs) > cooldownMs * 4 || it.value < cutoff }
            }
        }
        return newEvents
    }

    fun events(): List<RfBurstEvent> = synchronized(this) { history.toList() }

    fun summary(): RfAnomalySummary = synchronized(this) {
        if (history.isEmpty()) {
            RfAnomalySummary(
                noiseFloorDb = round2(lastFloorDb),
                burstCount = 0,
                maxPowerDb = -120f,
                maxSnrDb = 0f,
                events = emptyList(),
            )
        } else {
            RfAnomalySummary(
                noiseFloorDb = round2(lastFloorDb),
                burstCount = history.size,
                maxPowerDb = history.maxOf { it.powerDb },
                maxSnrDb = history.maxOf { it.snrDb },
                events = history.toList(),
            )
        }
    }

    fun clear() = synchronized(this) {
        history.clear()
        lastTriggerByKey.clear()
    }

    /** Build deterministic JSON payload suitable for `.kcase` (`sdr/capture.json`). */
    fun exportCaptureJson(
        bandId: String,
        bandName: String,
        centerHz: Long,
        sampleRateHz: Int,
        modulation: String,
        liveRadio: Boolean,
        binsDb: FloatArray,
        capturedAtUtc: String,
    ): String {
        val sum = summary()
        return buildString {
            append("{\n")
            append("  \"version\": 1,\n")
            append("  \"captured_at_utc\": \"").append(esc(capturedAtUtc)).append("\",\n")
            append("  \"source\": \"").append(if (liveRadio) "rtl_tcp" else "demo").append("\",\n")
            append("  \"band_id\": \"").append(esc(bandId)).append("\",\n")
            append("  \"band_name\": \"").append(esc(bandName)).append("\",\n")
            append("  \"center_hz\": ").append(centerHz).append(",\n")
            append("  \"sample_rate_hz\": ").append(sampleRateHz).append(",\n")
            append("  \"modulation\": \"").append(esc(modulation)).append("\",\n")
            append("  \"spike_threshold_db\": ").append(String.format(Locale.US, "%.2f", spikeThresholdDb)).append(",\n")
            append("  \"noise_floor_dbfs\": ").append(String.format(Locale.US, "%.2f", sum.noiseFloorDb)).append(",\n")
            append("  \"burst_count\": ").append(sum.burstCount).append(",\n")
            append("  \"max_power_dbfs\": ").append(String.format(Locale.US, "%.2f", sum.maxPowerDb)).append(",\n")
            append("  \"max_snr_db\": ").append(String.format(Locale.US, "%.2f", sum.maxSnrDb)).append(",\n")
            append("  \"anomalies\": [\n")
            sum.events.forEachIndexed { i, e ->
                append("    {\"freq_hz\": ").append(String.format(Locale.US, "%.1f", e.freqHz))
                append(", \"power_dbfs\": ").append(String.format(Locale.US, "%.2f", e.powerDb))
                append(", \"noise_floor_dbfs\": ").append(String.format(Locale.US, "%.2f", e.noiseFloorDb))
                append(", \"snr_db\": ").append(String.format(Locale.US, "%.2f", e.snrDb))
                append(", \"bin_index\": ").append(e.binIndex)
                append(", \"timestamp_ms\": ").append(e.timestampMs)
                append(", \"band_id\": \"").append(esc(e.bandId)).append("\"}")
                if (i < sum.events.lastIndex) append(',')
                append('\n')
            }
            append("  ],\n")
            append("  \"bins_dbfs\": [")
            binsDb.forEachIndexed { i, v ->
                if (i > 0) append(',')
                append(String.format(Locale.US, "%.2f", v))
            }
            append("]\n")
            append("}")
        }
    }

    companion object {
        const val DEFAULT_SPIKE_THRESHOLD_DB = 15f
        const val DEFAULT_COOLDOWN_MS = 1_000L
        const val DEFAULT_MAX_EVENTS = 100

        /** Median dBFS power across all bins. */
        fun medianNoiseFloor(binsDb: FloatArray): Float {
            if (binsDb.isEmpty()) return -120f
            val sorted = binsDb.sortedArray()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 0) {
                (sorted[mid - 1] + sorted[mid]) / 2f
            } else {
                sorted[mid]
            }
        }

        private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f

        private fun esc(s: String): String = buildString(s.length) {
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }
}
