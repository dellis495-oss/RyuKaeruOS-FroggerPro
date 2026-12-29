// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTimelineTest {
    @Test
    fun diffDetectsPermissionEscalationAndBackgroundWakeups() {
        val now = 1_767_000_000_000L
        val prev = PermissionTimeline.TimelineSnapshot(
            capturedAtMs = now - 3_600_000L,
            appLabels = mapOf("com.example.cam" to "CameraX", "com.example.util" to "Util"),
            permissions = mapOf(
                "com.example.cam" to setOf("android.permission.CAMERA"),
                "com.example.util" to setOf("android.permission.VIBRATE"),
            ),
        )
        val cur = PermissionTimeline.TimelineSnapshot(
            capturedAtMs = now,
            appLabels = mapOf("com.example.cam" to "CameraX", "com.example.util" to "Util"),
            permissions = mapOf(
                "com.example.cam" to setOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO"),
                "com.example.util" to setOf("android.permission.VIBRATE"),
            ),
            sensorEvents = listOf(
                PermissionTimeline.SensorAccessEvent(
                    packageName = "com.example.cam",
                    appLabel = "CameraX",
                    sensor = PermissionTimeline.SensorKind.MIC,
                    timestampMs = now - 120_000L,
                    inBackground = true,
                    durationMs = 8_000L,
                ),
                // Stale event outside 24h window must be pruned.
                PermissionTimeline.SensorAccessEvent(
                    packageName = "com.example.util",
                    appLabel = "Util",
                    sensor = PermissionTimeline.SensorKind.LOCATION,
                    timestampMs = now - (PermissionTimeline.WINDOW_MS_24H + 60_000L),
                    inBackground = true,
                ),
            ),
        )

        val report = PermissionTimeline.diffSnapshots(prev, cur, nowMs = now)
        assertEquals(1, report.escalatedApps)
        assertEquals(1, report.backgroundWakeups)
        assertEquals(1, report.recentEvents.size)
        assertEquals(1, report.deltas.size)
        assertTrue(report.deltas[0].newlySensitive.contains("android.permission.RECORD_AUDIO"))
        assertTrue(report.alerts.all { it.severity == PermissionTimeline.AlertSeverity.HIGH })
        assertEquals(2, report.alerts.size)
    }

    @Test
    fun diffFlagsRepeatedRapidSensorWakeups() {
        val now = 1_767_000_000_000L
        val events = (1..3).map { idx ->
            PermissionTimeline.SensorAccessEvent(
                packageName = "com.example.map",
                appLabel = "Maps",
                sensor = PermissionTimeline.SensorKind.LOCATION,
                timestampMs = now - idx * 60_000L,
                inBackground = false,
            )
        }
        val cur = PermissionTimeline.TimelineSnapshot(now, mapOf("com.example.map" to "Maps"), emptyMap(), events)
        val report = PermissionTimeline.diffSnapshots(null, cur, nowMs = now)
        assertEquals(0, report.escalatedApps)
        assertEquals(0, report.backgroundWakeups)
        assertEquals(1, report.alerts.size)
        assertEquals(PermissionTimeline.AlertSeverity.MEDIUM, report.alerts[0].severity)
    }

    @Test
    fun snapshotJsonRoundTripPreservesFields() {
        val now = 1_767_000_000_000L
        val snap = PermissionTimeline.TimelineSnapshot(
            capturedAtMs = now,
            appLabels = mapOf("org.test" to "Test App"),
            permissions = mapOf("org.test" to setOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO")),
            sensorEvents = listOf(
                PermissionTimeline.SensorAccessEvent(
                    packageName = "org.test",
                    appLabel = "Test App",
                    sensor = PermissionTimeline.SensorKind.CAMERA,
                    timestampMs = now - 30_000L,
                    inBackground = true,
                    durationMs = 4_000L,
                ),
            ),
        )
        val raw = PermissionTimeline.toJson(snap)
        val parsed = PermissionTimeline.fromJson(raw)
        assertNotNull(parsed)
        assertEquals(snap.capturedAtMs, parsed!!.capturedAtMs)
        assertEquals(snap.appLabels, parsed.appLabels)
        assertEquals(snap.permissions, parsed.permissions)
        assertEquals(1, parsed.sensorEvents.size)
        assertEquals(PermissionTimeline.SensorKind.CAMERA, parsed.sensorEvents[0].sensor)
        assertTrue(parsed.sensorEvents[0].inBackground)
    }
}
