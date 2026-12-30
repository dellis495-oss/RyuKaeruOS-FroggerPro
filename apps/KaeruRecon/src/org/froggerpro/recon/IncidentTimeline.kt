// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import java.time.Instant

/**
 * Pure-Kotlin tactical incident timeline & multi-signal correlation engine
 * matching `kaeru_recon_core.correlate_incidents` (Linux).
 */
object IncidentTimeline {
    const val DEFAULT_WINDOW_SEC = 120.0
    const val TIMELINE_PATH = "recon/timeline.json"

    enum class SignalClass(val wire: String) { WIFI("wifi"), BLE("ble"), RF("rf") }
    enum class Level(val label: String) { LOW("LOW"), MEDIUM("MEDIUM"), HIGH("HIGH"), CRITICAL("CRITICAL") }

    data class RfEventInput(
        val timestampUtc: String,
        val kind: String, // "burst_spike" or "floor_jump"
        val band: String,
        val deltaDb: Double,
        val freqHz: Double = 0.0,
        val powerDb: Double = 0.0,
    )

    data class IncidentEvent(
        val timestampUtc: String,
        val epochSec: Double,
        val signalClass: SignalClass,
        val kind: String,
        val severity: Int,
        val summary: String,
        val detail: String = "",
        val glyphAlert: String = "NONE",
    )

    data class IncidentCluster(
        val windowStartUtc: String,
        val windowEndUtc: String,
        val events: List<IncidentEvent>,
        val signalClasses: List<String>,
        val score: Int,
        val level: Level,
        val recommendedGlyph: String,
        val correlationNote: String,
    )

    data class Timeline(
        val generatedUtc: String,
        val site: String,
        val windowSec: Double,
        val clusters: List<IncidentCluster>,
        val totalEvents: Int,
        val multiClassHits: Int,
        val compositeScore: Int,
        val compositeLevel: Level,
        val recommendedGlyph: String,
    ) {
        fun toJson(): String = buildString {
            append("{\"clusters\":[")
            clusters.forEachIndexed { ci, c ->
                if (ci > 0) append(',')
                append("{\"correlation_note\":\"").append(esc(c.correlationNote))
                append("\",\"event_count\":").append(c.events.size)
                append(",\"events\":[")
                c.events.forEachIndexed { ei, e ->
                    if (ei > 0) append(',')
                    append("{\"detail\":\"").append(esc(e.detail))
                    append("\",\"epoch_sec\":").append(e.epochSec)
                    append(",\"glyph_alert\":\"").append(esc(e.glyphAlert))
                    append("\",\"kind\":\"").append(esc(e.kind))
                    append("\",\"severity\":").append(e.severity)
                    append(",\"signal_class\":\"").append(esc(e.signalClass.wire))
                    append("\",\"summary\":\"").append(esc(e.summary))
                    append("\",\"timestamp_utc\":\"").append(esc(e.timestampUtc))
                    append("\"}")
                }
                append("],\"level\":\"").append(c.level.label)
                append("\",\"recommended_glyph\":\"").append(esc(c.recommendedGlyph))
                append("\",\"score\":").append(c.score)
                append(",\"signal_classes\":[")
                c.signalClasses.forEachIndexed { si, s ->
                    if (si > 0) append(',')
                    append('"').append(esc(s)).append('"')
                }
                append("],\"window_end_utc\":\"").append(esc(c.windowEndUtc))
                append("\",\"window_start_utc\":\"").append(esc(c.windowStartUtc))
                append("\"}")
            }
            append("],\"generated_utc\":\"").append(esc(generatedUtc))
            append("\",\"site\":\"").append(esc(site))
            append("\",\"summary\":{\"cluster_count\":").append(clusters.size)
            append(",\"composite_level\":\"").append(compositeLevel.label)
            append("\",\"composite_score\":").append(compositeScore)
            append(",\"multi_class_hits\":").append(multiClassHits)
            append(",\"recommended_glyph\":\"").append(esc(recommendedGlyph))
            append("\",\"total_events\":").append(totalEvents)
            append("},\"version\":1,\"window_sec\":").append(windowSec).append('}')
        }
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    private fun parseEpoch(iso: String): Double = try {
        Instant.parse(iso.trim()).toEpochMilli() / 1000.0
    } catch (_: Exception) {
        0.0
    }

    private fun levelOf(score: Int): Level = when {
        score >= 75 -> Level.CRITICAL
        score >= 50 -> Level.HIGH
        score >= 25 -> Level.MEDIUM
        else -> Level.LOW
    }

    private fun recommendGlyph(events: List<IncidentEvent>, level: Level): String {
        val kinds = events.map { it.kind }.toSet()
        return when {
            "evil_twin" in kinds || "downgrade" in kinds -> "EVIL_TWIN"
            "ble_tracker" in kinds -> "BLE_TRACKER"
            "rf_burst" in kinds || "rf_floor_jump" in kinds -> "RF_ANOMALY"
            ("rogue_ap" in kinds || "hidden_ap" in kinds) && (level == Level.HIGH || level == Level.CRITICAL) -> "EVIL_TWIN"
            else -> "NONE"
        }
    }

    private fun scoreCluster(events: List<IncidentEvent>): IncidentCluster {
        val classes = events.map { it.signalClass.wire }.toSortedSet().toList()
        val base = events.maxOf { it.severity }
        val extra = ((events.size - 1).coerceAtLeast(0) * 5).coerceAtMost(20)
        val boost = when {
            classes.size >= 3 -> 35
            classes.size == 2 -> 20
            else -> 0
        }
        val score = (base + extra + boost).coerceIn(0, 100)
        val level = levelOf(score)
        val glyph = recommendGlyph(events, level)
        val note = if (classes.size >= 2) {
            "Correlated multi-signal incident (${classes.joinToString(" + ") { it.uppercase() }})"
        } else {
            "Single-class ${classes.first().uppercase()} cluster (${events.size} event(s))"
        }
        return IncidentCluster(
            windowStartUtc = events.first().timestampUtc,
            windowEndUtc = events.last().timestampUtc,
            events = events,
            signalClasses = classes,
            score = score,
            level = level,
            recommendedGlyph = glyph,
            correlationNote = note,
        )
    }

    fun correlate(
        report: SiteBaseline.AnomalyReport?,
        rfEvents: List<RfEventInput> = emptyList(),
        windowSec: Double = DEFAULT_WINDOW_SEC,
        site: String = "default",
        generatedUtc: String = KcaseExporter.utcIsoNow(),
    ): Timeline {
        require(windowSec > 0.0) { "windowSec must be > 0" }
        val events = ArrayList<IncidentEvent>()
        val effSite = (report?.site ?: site).trim().ifEmpty { "default" }.take(64)

        if (report != null) {
            val baseTs = report.generatedAtUtc.ifBlank { generatedUtc }
            val baseEp = parseEpoch(baseTs)
            for (alert in report.alerts) {
                val mapped = when (alert.kind) {
                    SiteBaseline.AlertKind.ROGUE_AP -> Triple("evil_twin", 55, "EVIL_TWIN")
                    SiteBaseline.AlertKind.SECURITY_DOWNGRADE -> Triple("downgrade", 50, "EVIL_TWIN")
                    SiteBaseline.AlertKind.HIDDEN_SSID -> Triple("hidden_ap", 25, "NONE")
                    SiteBaseline.AlertKind.NEW_AP -> Triple("rogue_ap", 35, "NONE")
                    SiteBaseline.AlertKind.PERSISTENT_TRACKER -> continue // added from persistentTrackers below
                    SiteBaseline.AlertKind.NEW_BLE -> continue
                }
                events.add(
                    IncidentEvent(
                        timestampUtc = baseTs,
                        epochSec = baseEp,
                        signalClass = SignalClass.WIFI,
                        kind = mapped.first,
                        severity = mapped.second,
                        summary = "${alert.kind.label}: ${alert.identifier}",
                        detail = alert.summary,
                        glyphAlert = mapped.third,
                    ),
                )
            }
            for (tracker in report.persistentTrackers) {
                val ts = if (tracker.lastSeenMs > 0L) Instant.ofEpochMilli(tracker.lastSeenMs).toString() else baseTs
                val ep = if (tracker.lastSeenMs > 0L) tracker.lastSeenMs / 1000.0 else baseEp
                val label = tracker.name.ifBlank { tracker.address.ifBlank { tracker.key } }
                events.add(
                    IncidentEvent(
                        timestampUtc = ts,
                        epochSec = ep,
                        signalClass = SignalClass.BLE,
                        kind = "ble_tracker",
                        severity = 50,
                        summary = "Persistent BLE tracker: $label",
                        detail = "${tracker.windowCount} distinct windows",
                        glyphAlert = "BLE_TRACKER",
                    ),
                )
            }
        }

        for (rf in rfEvents) {
            val kind = if (rf.kind == "floor_jump") "rf_floor_jump" else "rf_burst"
            val sev = if (kind == "rf_floor_jump") 48 else 40
            events.add(
                IncidentEvent(
                    timestampUtc = rf.timestampUtc,
                    epochSec = parseEpoch(rf.timestampUtc),
                    signalClass = SignalClass.RF,
                    kind = kind,
                    severity = sev,
                    summary = "RF ${kind.removePrefix("rf_")} on ${rf.band} (+${"%.1f".format(rf.deltaDb)} dB)",
                    detail = "${rf.freqHz} Hz @ ${rf.powerDb} dBFS",
                    glyphAlert = "RF_ANOMALY",
                ),
            )
        }

        val sorted = events.sortedWith(compareBy({ it.epochSec }, { it.signalClass.wire }, { it.kind }, { it.summary }))
        val clusters = ArrayList<IncidentCluster>()
        if (sorted.isNotEmpty()) {
            var cur = mutableListOf(sorted.first())
            for (ev in sorted.drop(1)) {
                if ((ev.epochSec - cur.last().epochSec) <= windowSec) {
                    cur.add(ev)
                } else {
                    clusters.add(scoreCluster(cur))
                    cur = mutableListOf(ev)
                }
            }
            clusters.add(scoreCluster(cur))
        }
        val multiHits = clusters.count { it.signalClasses.size >= 2 }
        val compScore = clusters.maxOfOrNull { it.score } ?: 0
        val compLevel = levelOf(compScore)
        val topGlyph = if (sorted.isEmpty()) "NONE" else recommendGlyph(sorted, compLevel)
        return Timeline(
            generatedUtc = generatedUtc,
            site = effSite,
            windowSec = windowSec,
            clusters = clusters,
            totalEvents = sorted.size,
            multiClassHits = multiHits,
            compositeScore = compScore,
            compositeLevel = compLevel,
            recommendedGlyph = topGlyph,
        )
    }
}
