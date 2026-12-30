// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.glyph

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TacticalAlertsTest {
    private val requiredAlerts = listOf(
        TacticalAlert.EVIL_TWIN,
        TacticalAlert.BLE_TRACKER,
        TacticalAlert.RF_ANOMALY,
        TacticalAlert.DURESS_COVERT,
        TacticalAlert.KILLSWITCH_TRIP,
    )

    private fun assertMasked(frame: PostureFrame) {
        assertEquals(GlyphTelemetryHud.GRID_CELLS, frame.grid.size)
        assertTrue("redLed out of range: ${frame.redLedLevel}", frame.redLedLevel in 0..255)
        for (r in 0 until GlyphTelemetryHud.GRID_SIZE) {
            for (c in 0 until GlyphTelemetryHud.GRID_SIZE) {
                val v = frame.grid[r * GlyphTelemetryHud.GRID_SIZE + c]
                assertTrue("brightness out of range: $v", v in 0..255)
                if (!PostureTriggers.isValidCell(r, c)) {
                    assertEquals("invalid circular LED ($r,$c) must stay 0", 0, v)
                }
            }
        }
    }

    @Test
    fun allFiveTacticalAlertStatesExistAndRespectMask() {
        assertEquals(5, TacticalAlert.ALERT_STATES.size)
        assertEquals(requiredAlerts.toSet(), TacticalAlert.ALERT_STATES.toSet())
        for (alert in requiredAlerts) {
            assertTrue("alert ${alert.name} must be active", alert.isActive)
            assertTrue("cadence must be positive for ${alert.name}", alert.cadenceMs > 0L)
            for (tick in 0..10) {
                val frame = GlyphTelemetryHud.renderTacticalAlert(alert, tick)
                assertMasked(frame)
                assertTrue("${alert.name} tick $tick must light at least 1 pixel", frame.grid.sum() > 0)
            }
        }
    }

    @Test
    fun allFivePatternsArePairwiseDistinct() {
        val frames = requiredAlerts.map { GlyphTelemetryHud.renderTacticalAlert(it, tick = 0) }
        for (i in frames.indices) {
            for (j in i + 1 until frames.size) {
                assertFalse(
                    "${requiredAlerts[i].name} and ${requiredAlerts[j].name} must produce distinct frames",
                    frames[i].grid.contentEquals(frames[j].grid),
                )
            }
        }
    }

    @Test
    fun overtAlertsAnimateAcrossTicksAndUseExpectedRedLed() {
        val overt = listOf(
            TacticalAlert.EVIL_TWIN,
            TacticalAlert.BLE_TRACKER,
            TacticalAlert.RF_ANOMALY,
            TacticalAlert.KILLSWITCH_TRIP,
        )
        for (alert in overt) {
            assertFalse("${alert.name} must not be covert", alert.covert)
            assertTrue("${alert.name} should use red LED", alert.usesRedLed)
            val f0 = GlyphTelemetryHud.renderTacticalAlert(alert, tick = 0)
            val f1 = GlyphTelemetryHud.renderTacticalAlert(alert, tick = 1)
            assertFalse("${alert.name} must animate between ticks 0 and 1", f0.grid.contentEquals(f1.grid))
            assertTrue("${alert.name} peak tick must drive red LED", maxOf(f0.redLedLevel, f1.redLedLevel) > 0)
        }
        assertTrue(
            "KILLSWITCH_TRIP red LED should be >= EVIL_TWIN",
            GlyphTelemetryHud.renderTacticalAlert(TacticalAlert.KILLSWITCH_TRIP, 0).redLedLevel >=
                GlyphTelemetryHud.renderTacticalAlert(TacticalAlert.EVIL_TWIN, 0).redLedLevel,
        )
    }

    @Test
    fun duressCovertIsUltraDimZeroRedAndHighestPriority() {
        val duress = TacticalAlert.DURESS_COVERT
        assertTrue(duress.covert)
        assertFalse(duress.usesRedLed)
        for (tick in 0..20) {
            val f = GlyphTelemetryHud.renderTacticalAlert(duress, tick)
            assertMasked(f)
            assertEquals("DURESS_COVERT must never light the Red LED", 0, f.redLedLevel)
            assertTrue(
                "DURESS_COVERT brightness must stay <= ${GlyphTelemetryHud.COVERT_MAX_BRIGHTNESS}",
                f.grid.max() <= GlyphTelemetryHud.COVERT_MAX_BRIGHTNESS,
            )
            assertTrue("DURESS_COVERT must light <= 4 discreet LEDs", f.grid.count { it > 0 } <= 4)
        }
        // Preempts even IDS_ALERT and KILLSWITCH_TRIP
        val rendered = GlyphTelemetryHud.render(
            TelemetryState(
                posture = TelemetryPosture.NORMAL,
                idsAlert = true,
                tacticalAlert = TacticalAlert.DURESS_COVERT,
                tick = 0,
            ),
        )
        assertEquals(0, rendered.redLedLevel)
        assertTrue(rendered.grid.max() <= GlyphTelemetryHud.COVERT_MAX_BRIGHTNESS)
        assertEquals(TacticalAlert.DURESS_COVERT, TacticalAlert.highestPriority(requiredAlerts))
    }

    @Test
    fun telemetryParsingMappingAndJsonSerialization() {
        assertEquals(TacticalAlert.EVIL_TWIN, TacticalAlert.fromId("evil_twin"))
        assertEquals(TacticalAlert.EVIL_TWIN, TacticalAlert.fromId("  EVIL_TWIN "))
        assertEquals(TacticalAlert.BLE_TRACKER, TacticalAlert.fromId("ble-tracker"))
        assertEquals(TacticalAlert.RF_ANOMALY, TacticalAlert.fromId("rf_anomaly"))
        assertEquals(TacticalAlert.DURESS_COVERT, TacticalAlert.fromId("DURESS-COVERT"))
        assertEquals(TacticalAlert.KILLSWITCH_TRIP, TacticalAlert.fromId("killswitch_trip"))
        assertEquals(TacticalAlert.NONE, TacticalAlert.fromId(null))
        assertEquals(TacticalAlert.NONE, TacticalAlert.fromId("unknown_alert"))

        val state = TelemetryState(posture = TelemetryPosture.HARDENED, tacticalAlert = TacticalAlert.BLE_TRACKER, tick = 2)
        val json = state.toJson()
        assertTrue(json.contains("\"tactical_alert\":\"ble_tracker\""))
        assertEquals(GlyphTelemetryHud.renderTacticalAlert(TacticalAlert.BLE_TRACKER, 2), GlyphTelemetryHud.render(state))

        // Killswitch overrides IDS alert; RF_ANOMALY yields to IDS alert
        val ksVsIds = GlyphTelemetryHud.render(TelemetryState(idsAlert = true, tacticalAlert = TacticalAlert.KILLSWITCH_TRIP, tick = 0))
        assertEquals(GlyphTelemetryHud.renderTacticalAlert(TacticalAlert.KILLSWITCH_TRIP, 0), ksVsIds)
        val rfVsIds = GlyphTelemetryHud.render(TelemetryState(idsAlert = true, tacticalAlert = TacticalAlert.RF_ANOMALY, tick = 0))
        assertEquals(PostureTriggers.renderIdsAlertFlash(0), rfVsIds)
    }
}
