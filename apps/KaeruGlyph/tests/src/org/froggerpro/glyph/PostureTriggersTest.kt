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
class PostureTriggersTest {
    private fun assertMasked(frame: PostureFrame) {
        assertEquals(PostureTriggers.GRID_CELLS, frame.grid.size)
        for (r in 0 until PostureTriggers.GRID_SIZE) {
            for (c in 0 until PostureTriggers.GRID_SIZE) {
                val v = frame.grid[r * PostureTriggers.GRID_SIZE + c]
                assertTrue("brightness out of range: $v", v in 0..255)
                if (!PostureTriggers.isValidCell(r, c)) {
                    assertEquals("invalid circular LED ($r,$c) must stay 0", 0, v)
                }
            }
        }
    }

    @Test
    fun allSignalsRespectCircularMaskAndBounds() {
        for (sig in PostureSignal.entries) {
            for (t in 0..5) {
                val frame = PostureTriggers.render(sig, tick = t, vuLevel = 0.7f)
                assertMasked(frame)
            }
        }
    }

    @Test
    fun darkPulseAnimatesAndRfRemainsDim() {
        val f0 = PostureTriggers.renderDarkPulse(0)
        val f1 = PostureTriggers.renderDarkPulse(3)
        assertFalse("dark pulse must animate across ticks", f0.grid.contentEquals(f1.grid))
        assertEquals(0, f0.redLedLevel)

        val rf = PostureTriggers.renderRfSilentDim()
        assertTrue("RF mode must stay ultra-dim", rf.grid.max() <= 36)
        assertTrue("RF center LED must be lit", rf.grid.sum() > 0)
        assertEquals(0, rf.redLedLevel)
    }

    @Test
    fun alertSignalsDriveRedLedAndFlash() {
        val idsOn = PostureTriggers.renderIdsAlertFlash(0)
        val idsOff = PostureTriggers.renderIdsAlertFlash(1)
        assertTrue(idsOn.grid.sum() > 0)
        assertEquals(0, idsOff.grid.sum())
        assertTrue(idsOn.redLedLevel > idsOff.redLedLevel)

        val rogue0 = PostureTriggers.renderRogueApStrobe(0)
        val rogue2 = PostureTriggers.renderRogueApStrobe(2)
        assertFalse(rogue0.grid.contentEquals(rogue2.grid))
        assertTrue(rogue0.redLedLevel > 0)
    }

    @Test
    fun hardenedLockIsSymmetricAndVoiceVuScalesMonotonically() {
        val lock = PostureTriggers.renderHardenedCornerLock()
        for (r in 0 until 13) for (c in 0 until 13) {
            assertEquals(lock.grid[r * 13 + c], lock.grid[r * 13 + (12 - c)])
            assertEquals(lock.grid[r * 13 + c], lock.grid[(12 - r) * 13 + c])
        }

        val low = PostureTriggers.renderVoiceVuMeter(0.1f).grid.sum()
        val mid = PostureTriggers.renderVoiceVuMeter(0.5f).grid.sum()
        val high = PostureTriggers.renderVoiceVuMeter(0.95f).grid.sum()
        assertTrue("VU must increase with level: $low < $mid < $high", low < mid && mid < high)
    }

    @Test
    fun exportJsonIncludesAllSignals() {
        val json = PostureTriggers.exportConfigJson(mapOf(PostureSignal.RF to false))
        assertTrue(json.contains("\"version\": 1"))
        assertTrue(json.contains("\"grid_size\": 13"))
        for (sig in PostureSignal.entries) {
            assertTrue("missing ${sig.id}", json.contains("\"id\": \"${sig.id}\""))
        }
        assertTrue(json.contains("\"id\": \"rf\", \"label\": \"RF Silent\", \"enabled\": false"))
    }
}
