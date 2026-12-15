// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.glyph

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlyphToolsTest {

    private val n = GlyphHalClient.GRID_SIZE

    @Test
    fun rotate90CwMapsCoordinatesAndFourRotationsEqualIdentity() {
        val src = IntArray(GlyphHalClient.GRID_CELLS)
        // Valid asymmetric points
        src[1 * n + 3] = 255 // (1, 3) -> CW90 -> (3, 11)
        src[4 * n + 1] = 150 // (4, 1) -> CW90 -> (1, 8)
        src[6 * n + 6] = 70  // center stays at (6, 6)

        val r1 = GlyphMatrixTools.rotate90Cw(src)
        assertEquals(255, r1[3 * n + 11])
        assertEquals(150, r1[1 * n + 8])
        assertEquals(70, r1[6 * n + 6])
        assertEquals(0, r1[1 * n + 3])

        // Masked corners remain 0
        assertEquals(0, r1[0])
        assertEquals(0, r1[12])

        val r4 = GlyphMatrixTools.rotate90Cw(
            GlyphMatrixTools.rotate90Cw(
                GlyphMatrixTools.rotate90Cw(r1)
            )
        )
        assertArrayEquals(src, r4)
    }

    @Test
    fun flipHorizontalAndVerticalRespectCircularMaskAndAreInvolutions() {
        val src = GlyphArtLibrary.FROG_OPEN.copyOf()
        // Add asymmetric mark at valid cell (4, 1)
        src[4 * n + 1] = 255
        src[4 * n + 11] = 0

        val fh = GlyphMatrixTools.flipHorizontal(src)
        assertEquals(255, fh[4 * n + 11])
        assertEquals(0, fh[4 * n + 1])
        assertArrayEquals(src, GlyphMatrixTools.flipHorizontal(fh))

        val fv = GlyphMatrixTools.flipVertical(src)
        assertEquals(255, fv[8 * n + 1])
        assertArrayEquals(src, GlyphMatrixTools.flipVertical(fv))

        // Verify no masked-out cells are lit
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!GlyphHalClient.isValidCell(r, c)) {
                    assertEquals(0, fh[r * n + c])
                    assertEquals(0, fv[r * n + c])
                }
            }
        }
    }

    @Test
    fun asciiArtSingleFrameAndTimelineRoundTrip() {
        val frame1 = IntArray(GlyphHalClient.GRID_CELLS)
        frame1[6 * n + 6] = 255 // '#'
        frame1[6 * n + 5] = 150 // 'o'
        frame1[6 * n + 7] = 70  // ':'

        val exported = GlyphMatrixTools.exportFrameAscii(frame1)
        val lines = exported.lines()
        assertEquals(13, lines.size)
        assertTrue(lines.all { it.length == 13 })

        val imported = GlyphMatrixTools.importFrameAscii(exported)
        assertArrayEquals(frame1, imported)

        // Multi-frame timeline export/import round-trip with FPS header
        val frame2 = GlyphMatrixTools.flipHorizontal(frame1)
        val timelineAscii = GlyphMatrixTools.exportTimelineAscii(listOf(frame1, frame2), 8f)
        assertTrue(timelineAscii.contains("FPS=8"))
        assertTrue(timelineAscii.contains("---"))

        val (parsedFrames, parsedFps) = GlyphMatrixTools.importTimelineAscii(timelineAscii)
        assertEquals(2, parsedFrames.size)
        assertEquals(8f, parsedFps)
        assertArrayEquals(frame1, parsedFrames[0])
        assertArrayEquals(frame2, parsedFrames[1])
    }

    @Test
    fun pixelTextMarqueeRendersAndScrollsCleanly() {
        val cols = GlyphMatrixTools.textToBitmapColumns("TOR 404!")
        assertTrue("Expected non-empty bitmap columns", cols.size > 20)

        // Find a frame with lit pixels inside rows 4..8
        val fA = GlyphMatrixTools.renderMarqueeFrame("TOR", scrollOffset = 4)
        val fB = GlyphMatrixTools.renderMarqueeFrame("TOR", scrollOffset = 5)
        val litA = fA.count { it > 0 }
        assertTrue("Marquee frame should light pixels", litA > 0)
        assertFalse("Scrolling by 1 column should shift frame", fA.contentEquals(fB))

        // Rows outside 4..8 should remain unlit
        for (r in 0 until n) {
            if (r in 4..8) continue
            for (c in 0 until n) {
                assertEquals(0, fA[r * n + c])
            }
        }
    }

    @Test
    fun countdownProgressArcShrinksAndPulsesRedOnCompletion() {
        val (fullGrid, fullRed) = GlyphMatrixTools.renderCountdownFrame(
            remainingSec = 300,
            totalSec = 300,
            tick = 0,
            completed = false,
        )
        val (quarterGrid, _) = GlyphMatrixTools.renderCountdownFrame(
            remainingSec = 75,
            totalSec = 300,
            tick = 0,
            completed = false,
        )
        assertEquals(0, fullRed)
        val fullBright = fullGrid.count { it >= 200 }
        val quarterBright = quarterGrid.count { it >= 200 }
        assertTrue("Full timer arc should have more bright LEDs than 25% remaining", fullBright > quarterBright)

        val (doneOnGrid, doneOnRed) = GlyphMatrixTools.renderCountdownFrame(
            remainingSec = 0,
            totalSec = 300,
            tick = 0,
            completed = true,
        )
        assertEquals(255, doneOnRed)
        assertTrue("Completion pattern should light matrix", doneOnGrid.any { it == 255 })
    }

    @Test
    fun bubbleLevelMappingAndFlatToleranceWithinTwoDegrees() {
        // Perfectly flat
        val (rFlat, cFlat) = GlyphMatrixTools.mapTiltToGrid(0f, 0f)
        assertEquals(6.0f, rFlat, 0.01f)
        assertEquals(6.0f, cFlat, 0.01f)
        assertTrue(GlyphMatrixTools.isFlatWithinDegrees(0.1f, -0.1f, 9.81f, 2.0f))

        val (flatGrid, isFlat) = GlyphMatrixTools.renderBubbleLevelFrame(0.05f, 0.05f, 9.81f)
        assertTrue(isFlat)
        assertEquals(255, flatGrid[6 * n + 6])

        // Clearly tilted (~27 degrees)
        assertFalse(GlyphMatrixTools.isFlatWithinDegrees(4.5f, 0f, 8.7f, 2.0f))
        val (_, cTilted) = GlyphMatrixTools.mapTiltToGrid(4.5f, 0f)
        assertTrue("Positive gx tilt should move bubble to left of center", cTilted < 3.0f)
        val (_, tiltedFlat) = GlyphMatrixTools.renderBubbleLevelFrame(4.5f, 0f, 8.7f)
        assertFalse(tiltedFlat)
    }

    @Test
    fun customSlotMultiFrameAnimationCyclesAndFallsBackToSingleStill() {
        val f0 = IntArray(GlyphHalClient.GRID_CELLS).apply { this[6 * n + 6] = 255 }
        val f1 = IntArray(GlyphHalClient.GRID_CELLS).apply { this[5 * n + 6] = 255 }
        val f2 = IntArray(GlyphHalClient.GRID_CELLS).apply { this[7 * n + 6] = 255 }
        val covers = arrayOf(f0, GlyphArtLibrary.EMPTY, GlyphArtLibrary.EMPTY)
        val timelines = arrayOf(listOf(f0, f1, f2), listOf(f1), listOf(f2))

        assertArrayEquals(f0, GlyphArtLibrary.renderFrame(GlyphPreset.CUSTOM_1, 0, 50, false, covers, timelines).first)
        assertArrayEquals(f1, GlyphArtLibrary.renderFrame(GlyphPreset.CUSTOM_1, 1, 50, false, covers, timelines).first)
        assertArrayEquals(f2, GlyphArtLibrary.renderFrame(GlyphPreset.CUSTOM_1, 2, 50, false, covers, timelines).first)
        assertArrayEquals(f0, GlyphArtLibrary.renderFrame(GlyphPreset.CUSTOM_1, 3, 50, false, covers, timelines).first)

        // Single-frame slot stays cleanly on frame 0 for any tick
        assertArrayEquals(f1, GlyphArtLibrary.renderFrame(GlyphPreset.CUSTOM_2, 7, 50, false, covers, timelines).first)
    }

    @Test
    fun halDiagnosticsSpiralCoversAll137ValidLedsAndProbeLightsSingleLed() {
        assertEquals(GlyphHalClient.PHYSICAL_LEDS, GlyphHalClient.PHYSICAL_COORDS.size)
        assertEquals(GlyphHalClient.PHYSICAL_LEDS, GlyphHalClient.SPIRAL_COORDS.size)
        assertEquals(GlyphHalClient.PHYSICAL_LEDS, GlyphHalClient.SPIRAL_COORDS.toSet().size)
        assertTrue(GlyphHalClient.SPIRAL_COORDS.all { (r, c) -> GlyphHalClient.isValidCell(r, c) })

        val (probeGrid, _) = GlyphMatrixTools.renderHalDiagFrame(HalDiagPattern.SINGLE_LED_PROBE, tick = 0, probeIndex = 42)
        assertEquals(1, probeGrid.count { it == 255 })
        assertEquals(1, probeGrid.count { it > 0 })
    }

    @Test
    fun quietHoursChecksSameDayAndMidnightWrapAround() {
        // Wrap-around midnight: 22:00 -> 07:00
        assertTrue(GlyphMatrixTools.isWithinQuietHours(22, 22, 7))
        assertTrue(GlyphMatrixTools.isWithinQuietHours(23, 22, 7))
        assertTrue(GlyphMatrixTools.isWithinQuietHours(0, 22, 7))
        assertTrue(GlyphMatrixTools.isWithinQuietHours(6, 22, 7))
        assertFalse(GlyphMatrixTools.isWithinQuietHours(7, 22, 7))
        assertFalse(GlyphMatrixTools.isWithinQuietHours(14, 22, 7))
        assertFalse(GlyphMatrixTools.isWithinQuietHours(21, 22, 7))

        // Same-day window: 13:00 -> 17:00
        assertTrue(GlyphMatrixTools.isWithinQuietHours(13, 13, 17))
        assertTrue(GlyphMatrixTools.isWithinQuietHours(16, 13, 17))
        assertFalse(GlyphMatrixTools.isWithinQuietHours(12, 13, 17))
        assertFalse(GlyphMatrixTools.isWithinQuietHours(17, 13, 17))

        // Empty window (start == end)
        assertFalse(GlyphMatrixTools.isWithinQuietHours(10, 10, 10))
    }

    @Test
    fun perAppNotificationRulesSerializeDeserializeAndLookup() {
        val rules = listOf(
            AppCueRule("org.thoughtcrime.securesms", GlyphPreset.SHIELD.id, redAlertFlash = true),
            AppCueRule("im.vector.app", GlyphPreset.CUSTOM_1.id, redAlertFlash = false),
        )
        val raw = GlyphMatrixTools.serializeAppRules(rules)
        val parsed = GlyphMatrixTools.deserializeAppRules(raw)
        assertEquals(2, parsed.size)
        assertEquals(rules, parsed)

        val signalRule = GlyphMatrixTools.findRuleForPackage(parsed, "ORG.THOUGHTCRIME.SECURESMS")
        assertNotNull(signalRule)
        assertEquals(GlyphPreset.SHIELD.id, signalRule!!.presetId)
        assertTrue(signalRule.redAlertFlash)

        val elementRule = GlyphMatrixTools.findRuleForPackage(parsed, "im.vector.app")
        assertNotNull(elementRule)
        assertEquals(GlyphPreset.CUSTOM_1.id, elementRule!!.presetId)
        assertFalse(elementRule.redAlertFlash)

        assertNull(GlyphMatrixTools.findRuleForPackage(parsed, "com.unknown.app"))
    }
}
