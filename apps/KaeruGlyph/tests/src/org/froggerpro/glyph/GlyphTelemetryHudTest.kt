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
class GlyphTelemetryHudTest {
    private fun assertMasked(frame: PostureFrame) {
        assertEquals(GlyphTelemetryHud.GRID_CELLS, frame.grid.size)
        for (r in 0 until GlyphTelemetryHud.GRID_SIZE) {
            for (c in 0 until GlyphTelemetryHud.GRID_SIZE) {
                val v = frame.grid[r * GlyphTelemetryHud.GRID_SIZE + c]
                assertTrue("out of range: $v", v in 0..255)
                if (!PostureTriggers.isValidCell(r, c)) {
                    assertEquals("invalid LED ($r,$c) must stay 0", 0, v)
                }
            }
        }
    }

    @Test
    fun allPosturesRespectCircularMaskAndDimCap() {
        for (p in TelemetryPosture.entries) {
            val f = GlyphTelemetryHud.render(
                TelemetryState(posture = p, micActive = true, sshActive = true, transferProgressPct = 60, sdrSignalPct = 75, tick = 0),
            )
            assertMasked(f)
            if (p == TelemetryPosture.RF || p == TelemetryPosture.AIRGAP) {
                assertTrue("RF/Airgap must cap brightness <= 64", f.grid.max() <= 64)
            }
        }
    }

    @Test
    fun transferAndSdrBarsScaleMonotonically() {
        val t0 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(transferProgressPct = 0)), 6)
        val t50 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(transferProgressPct = 50)), 6)
        val t100 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(transferProgressPct = 100)), 6)
        assertTrue("drop bar must grow: $t0 < $t50 < $t100", t0 == 0 && t50 > 0 && t100 > t50)

        val s0 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(sdrSignalPct = 0)), 9)
        val s50 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(sdrSignalPct = 50)), 9)
        val s100 = GlyphTelemetryHud.litCountOnRow(GlyphTelemetryHud.render(TelemetryState(sdrSignalPct = 100)), 9)
        assertTrue("sdr bar must grow: $s0 < $s50 < $s100", s0 == 0 && s50 > 0 && s100 > s50)
    }

    @Test
    fun idsAlertOverridesFrameAndDrivesRedLed() {
        val normal = GlyphTelemetryHud.render(TelemetryState(posture = TelemetryPosture.DARK, idsAlert = false, tick = 0))
        val alertOn = GlyphTelemetryHud.render(TelemetryState(posture = TelemetryPosture.DARK, idsAlert = true, tick = 0))
        val alertOff = GlyphTelemetryHud.render(TelemetryState(posture = TelemetryPosture.DARK, idsAlert = true, tick = 1))
        assertFalse(normal.grid.contentEquals(alertOn.grid))
        assertTrue(alertOn.redLedLevel > normal.redLedLevel)
        assertEquals(0, alertOff.grid.sum())
    }

    @Test
    fun subsystemIndicatorsLightExpectedCornerLeds() {
        val f = GlyphTelemetryHud.render(
            TelemetryState(micActive = true, cameraActive = true, sshActive = true, usbNcmActive = true),
        )
        assertTrue(f.grid[GlyphTelemetryHud.MIC_LED.first * 13 + GlyphTelemetryHud.MIC_LED.second] > 0)
        assertTrue(f.grid[GlyphTelemetryHud.CAMERA_LED.first * 13 + GlyphTelemetryHud.CAMERA_LED.second] > 0)
        assertTrue(f.grid[GlyphTelemetryHud.SSH_LED.first * 13 + GlyphTelemetryHud.SSH_LED.second] > 0)
        assertTrue(f.grid[GlyphTelemetryHud.USB_NCM_LED.first * 13 + GlyphTelemetryHud.USB_NCM_LED.second] > 0)
        assertTrue(f.redLedLevel > 0)
    }

    @Test
    fun sdrDbNormalizationAndJsonSerialization() {
        assertEquals(0, GlyphTelemetryHud.normalizeSdrDb(-120f))
        assertEquals(50, GlyphTelemetryHud.normalizeSdrDb(-55f))
        assertEquals(100, GlyphTelemetryHud.normalizeSdrDb(-5f))
        val json = TelemetryState(posture = TelemetryPosture.TOR, transferProgressPct = 150, sdrSignalPct = -5).toJson()
        assertTrue(json.contains("\"posture\":\"tor\""))
        assertTrue(json.contains("\"transfer_pct\":100"))
        assertTrue(json.contains("\"sdr_pct\":0"))
    }
}
