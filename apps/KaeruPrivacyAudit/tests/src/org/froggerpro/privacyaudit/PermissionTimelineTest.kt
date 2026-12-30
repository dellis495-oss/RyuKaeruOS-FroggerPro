// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTimelineTest {
    private val now = 1_767_000_000_000L
    private fun snap(at: Long, vararg perms: Pair<String, Set<String>>) =
        PermissionTimeline.TimelineSnapshot(at, perms.associate { it.first to "Label ${it.first}" }, perms.toMap())

    @Test
    fun newSensitivePermissionIsReported() {
        val prev = snap(now - 3_600_000L, "cam" to setOf("android.permission.CAMERA"), "gone" to setOf("android.permission.CAMERA"))
        val cur = snap(now, "cam" to setOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO"))
        val report = PermissionTimeline.diffSnapshots(prev, cur)
        assertEquals(1, report.escalatedApps)
        assertEquals(setOf("android.permission.RECORD_AUDIO"), report.deltas[0].newlySensitive)
        assertEquals(PermissionTimeline.AlertSeverity.HIGH, report.alerts.single().severity)
        assertEquals("RECORD_AUDIO", report.alerts.single().detail)
    }

    @Test
    fun withoutBaselineNothingIsClaimed() {
        val report = PermissionTimeline.diffSnapshots(null, snap(now, "cam" to setOf("android.permission.CAMERA")))
        assertNull(report.previousAtMs)
        assertTrue(report.alerts.isEmpty())
    }

    @Test
    fun snapshotJsonRoundTrip() {
        val snap = PermissionTimeline.TimelineSnapshot(now, mapOf("org.test" to "Test \"App\"\n"), mapOf("org.test" to setOf("a", "b")))
        assertEquals(snap, PermissionTimeline.fromJson(PermissionTimeline.toJson(snap)))
        assertNull(PermissionTimeline.fromJson("{broken"))
        // A baseline saved by the version that still listed sensor events
        val old = """{"capturedAtMs":5,"appLabels":{},"permissions":{"p":["a"]},"sensorEvents":[{"packageName":"p"}]}"""
        assertEquals(mapOf("p" to setOf("a")), PermissionTimeline.fromJson(old)!!.permissions)
    }
}
