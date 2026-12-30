// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IncidentTimelineTest {
    @Test
    fun correlatesWifiBleAndRfIntoCriticalCluster() {
        val baseMs = Instant.parse("2026-12-30T16:00:00Z").toEpochMilli()
        val report = SiteBaseline.AnomalyReport(
            site = "alpha",
            generatedAtUtc = "2026-12-30T16:00:00Z",
            baselineWifiCount = 2,
            baselineBleCount = 1,
            alerts = listOf(
                SiteBaseline.DiffAlert(
                    kind = SiteBaseline.AlertKind.ROGUE_AP,
                    severity = SiteBaseline.Severity.HIGH,
                    identifier = "CorpNet",
                    summary = "Unknown BSSID",
                ),
            ),
            persistentTrackers = listOf(
                SiteBaseline.PersistentTracker(
                    key = "fp:tag1",
                    address = "AA:BB:CC:DD:EE:01",
                    name = "Tag1",
                    distinctWindows = listOf("w1", "w2", "w3"),
                    windowCount = 3,
                    sightingCount = 3,
                    firstSeenMs = baseMs,
                    lastSeenMs = baseMs + 45_000L,
                    maxRssi = -58,
                ),
            ),
        )
        val rf = listOf(
            IncidentTimeline.RfEventInput("2026-12-30T16:01:10Z", "burst_spike", "ISM 433.92", 24.0, 433920000.0, -40.0),
            IncidentTimeline.RfEventInput("2026-12-30T16:10:00Z", "floor_jump", "ISM 915", 12.0, 915000000.0, -60.0),
        )
        val tl = IncidentTimeline.correlate(report, rf, windowSec = 120.0)
        assertEquals(4, tl.totalEvents)
        assertEquals(2, tl.clusters.size)
        assertEquals(1, tl.multiClassHits)
        assertEquals(IncidentTimeline.Level.CRITICAL, tl.compositeLevel)
        assertEquals("EVIL_TWIN", tl.recommendedGlyph)
        assertEquals(listOf("ble", "rf", "wifi"), tl.clusters[0].signalClasses)
        assertEquals("RF_ANOMALY", tl.clusters[1].recommendedGlyph)
        assertTrue(tl.toJson().contains("\"recommended_glyph\":\"EVIL_TWIN\""))
    }

    @Test
    fun emptyReportProducesLowNone() {
        val tl = IncidentTimeline.correlate(null, emptyList())
        assertEquals(0, tl.totalEvents)
        assertEquals(0, tl.compositeScore)
        assertEquals(IncidentTimeline.Level.LOW, tl.compositeLevel)
        assertEquals("NONE", tl.recommendedGlyph)
    }
}
