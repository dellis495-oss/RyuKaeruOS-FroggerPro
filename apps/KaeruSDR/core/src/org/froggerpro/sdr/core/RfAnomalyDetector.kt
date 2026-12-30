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

data class ReplayFrame(
    val timestampUtc: String,
    val centerHz: Double,
    val sampleRateHz: Double,
    val binsDb: FloatArray,
    val band: String = "",
)

data class ReplaySummary(
    val frameCount: Int,
    val binCount: Int,
    val centerHz: Double,
    val sampleRateHz: Double,
    val overallFloorDb: Float,
    val occupancyCutoffDb: Float,
    val maxPeakDb: Float,
    val busiestBinIndex: Int,
    val busiestFreqHz: Double,
    val maxOccupancyPct: Float,
    val peakHoldDb: FloatArray,
    val avgDb: FloatArray,
    val occupancyPct: FloatArray,
    val anomalies: List<RfBurstEvent>,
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
        const val MAX_REPLAY_BYTES = 8 * 1024 * 1024

        /** Parse recorded spectrum sweep CSV (`rtl_power`/`hackrf_sweep`) or JSON frames (fail-closed, 8 MiB cap). */
        @Suppress("UNCHECKED_CAST")
        fun parseReplayFrames(text: String): List<ReplayFrame> {
            require(text.isNotBlank()) { "Replay input is empty" }
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_REPLAY_BYTES) { "Replay input exceeds 8 MiB limit" }
            val trimmed = text.trim()
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                val parsed = SimpleReplayJson(trimmed).parseRoot()
                val rawList: List<Any?> = when {
                    parsed is Map<*, *> && parsed["frames"] is List<*> -> parsed["frames"] as List<Any?>
                    parsed is List<*> -> parsed
                    parsed is Map<*, *> -> listOf(parsed)
                    else -> throw IllegalArgumentException("Malformed replay JSON")
                }
                require(rawList.isNotEmpty()) { "Replay JSON contains no frames" }
                return rawList.mapIndexed { idx, elem ->
                    val m = elem as? Map<String, Any?> ?: throw IllegalArgumentException("Replay frame $idx must be an object")
                    val rawBins = (m["bins_db"] ?: m["bins_dbfs"]) as? List<*>
                        ?: throw IllegalArgumentException("Replay frame $idx missing bins_db/bins_dbfs")
                    require(rawBins.size >= 3) { "Replay frame $idx needs at least 3 bins" }
                    val bins = FloatArray(rawBins.size) { i ->
                        val v = (rawBins[i] as? Number)?.toFloat()
                            ?: throw IllegalArgumentException("Replay frame $idx has non-numeric bin")
                        require(v.isFinite()) { "Replay frame $idx has non-finite bin" }
                        v
                    }
                    val centerHz = (m["center_hz"] as? Number)?.toDouble() ?: 0.0
                    val sampleRateHz = (m["sample_rate_hz"] as? Number)?.toDouble() ?: 0.0
                    require(centerHz > 0.0 && sampleRateHz > 0.0) { "Replay frame $idx requires positive center_hz and sample_rate_hz" }
                    ReplayFrame(
                        timestampUtc = (m["timestamp_utc"] ?: m["captured_at_utc"] ?: "").toString(),
                        centerHz = centerHz,
                        sampleRateHz = sampleRateHz,
                        binsDb = bins,
                        band = (m["band"] ?: m["band_name"] ?: "").toString(),
                    )
                }
            }
            val frames = ArrayList<ReplayFrame>()
            for (line in trimmed.lineSequence()) {
                val cols = line.split(',')
                if (cols.size < 7) continue
                val lowHz = cols[2].trim().toDoubleOrNull() ?: continue
                val highHz = cols[3].trim().toDoubleOrNull() ?: continue
                if (highHz <= lowHz) continue
                val binValues = cols.drop(6).mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() }?.toFloatOrNull() }
                if (binValues.size < 3 || binValues.any { !it.isFinite() }) continue
                val dateS = cols[0].trim()
                val timeS = cols[1].trim()
                val ts = if (dateS.isNotEmpty() && timeS.isNotEmpty()) "${dateS}T${timeS}Z" else ""
                frames.add(
                    ReplayFrame(
                        timestampUtc = ts,
                        centerHz = (lowHz + highHz) / 2.0,
                        sampleRateHz = highHz - lowHz,
                        binsDb = binValues.toFloatArray(),
                    ),
                )
            }
            require(frames.isNotEmpty()) { "No valid spectrum replay frames found in CSV input" }
            return frames
        }

        /** Replay spectrum frames computing per-bucket peak-hold, average, occupancy %, and burst anomalies. */
        fun replaySpectrum(
            text: String,
            occupancyAboveFloorDb: Float = 10f,
            spikeThresholdDb: Float = 15f,
        ): ReplaySummary {
            val frames = parseReplayFrames(text)
            val binCount = frames.first().binsDb.size
            val centerHz = frames.first().centerHz
            val sampleRateHz = frames.first().sampleRateHz
            val detector = RfAnomalyDetector(spikeThresholdDb = spikeThresholdDb, cooldownMs = 0L)

            val resampled = ArrayList<FloatArray>(frames.size)
            frames.forEachIndexed { idx, fr ->
                val arr = if (fr.binsDb.size == binCount) fr.binsDb else FloatArray(binCount) { i ->
                    val pos = i.toDouble() * (fr.binsDb.size - 1) / (binCount - 1).coerceAtLeast(1)
                    val lo = pos.toInt().coerceIn(0, fr.binsDb.lastIndex)
                    val hi = (lo + 1).coerceIn(0, fr.binsDb.lastIndex)
                    val frac = (pos - lo).toFloat()
                    fr.binsDb[lo] * (1f - frac) + fr.binsDb[hi] * frac
                }
                resampled.add(arr)
                detector.analyze(arr, fr.centerHz, fr.sampleRateHz, timestampMs = idx * 1_000L, bandId = fr.band)
            }

            val allVals = FloatArray(resampled.size * binCount)
            var cursor = 0
            for (row in resampled) {
                System.arraycopy(row, 0, allVals, cursor, binCount)
                cursor += binCount
            }
            val floorDb = medianNoiseFloor(allVals)
            val occCutoff = floorDb + occupancyAboveFloorDb
            val peakHold = FloatArray(binCount) { Float.NEGATIVE_INFINITY }
            val avg = FloatArray(binCount)
            val occ = FloatArray(binCount)
            for (i in 0 until binCount) {
                var sum = 0.0
                var hits = 0
                var maxV = Float.NEGATIVE_INFINITY
                for (row in resampled) {
                    val v = row[i]
                    sum += v
                    if (v > maxV) maxV = v
                    if (v >= occCutoff) hits++
                }
                peakHold[i] = round2(maxV)
                avg[i] = round2((sum / resampled.size).toFloat())
                occ[i] = round2((hits * 100f) / resampled.size)
            }
            var busiestIdx = 0
            for (i in 1 until binCount) {
                if (occ[i] > occ[busiestIdx] || (occ[i] == occ[busiestIdx] && peakHold[i] > peakHold[busiestIdx])) {
                    busiestIdx = i
                }
            }
            val lowHz = centerHz - sampleRateHz / 2.0
            val busiestFreq = lowHz + busiestIdx * (sampleRateHz / binCount.toDouble())
            return ReplaySummary(
                frameCount = frames.size,
                binCount = binCount,
                centerHz = centerHz,
                sampleRateHz = sampleRateHz,
                overallFloorDb = round2(floorDb),
                occupancyCutoffDb = round2(occCutoff),
                maxPeakDb = peakHold.maxOrNull() ?: -120f,
                busiestBinIndex = busiestIdx,
                busiestFreqHz = busiestFreq,
                maxOccupancyPct = occ.maxOrNull() ?: 0f,
                peakHoldDb = peakHold,
                avgDb = avg,
                occupancyPct = occ,
                anomalies = detector.events(),
            )
        }

        private class SimpleReplayJson(private val s: String) {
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
                    else -> throw IllegalArgumentException("Bad JSON char at $p")
                }
            }
            private fun lit(t: String, v: Any?): Any? {
                require(s.startsWith(t, p)) { "Expected $t" }
                p += t.length; return v
            }
            private fun obj(): Map<String, Any?> {
                p++; val m = LinkedHashMap<String, Any?>(); ws()
                if (p < s.length && s[p] == '}') { p++; return m }
                while (true) {
                    ws(); require(p < s.length && s[p] == '"') { "Expected key" }
                    val k = str(); ws(); require(p < s.length && s[p] == ':') { "Expected ':'" }; p++
                    m[k] = value(); ws(); require(p < s.length) { "Unterminated object" }
                    when (s[p++]) { ',' -> continue; '}' -> return m; else -> throw IllegalArgumentException("Bad separator") }
                }
            }
            private fun arr(): List<Any?> {
                p++; val l = ArrayList<Any?>(); ws()
                if (p < s.length && s[p] == ']') { p++; return l }
                while (true) {
                    l.add(value()); ws(); require(p < s.length) { "Unterminated array" }
                    when (s[p++]) { ',' -> continue; ']' -> return l; else -> throw IllegalArgumentException("Bad separator") }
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
                                require(p + 4 <= s.length) { "Bad \\u escape" }
                                sb.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape")
                        }
                    } else sb.append(c)
                }
                throw IllegalArgumentException("Unterminated string")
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
