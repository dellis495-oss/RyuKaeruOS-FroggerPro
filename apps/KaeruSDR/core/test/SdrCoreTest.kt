// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.sdr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdrCoreTest {
    @Test
    fun presetsCoverTacticalBands() {
        val names = SdrPresets.ALL.map { it.name }.toSet()
        for (req in listOf("ISM 433.92", "ISM 868", "ISM 915", "FM Broadcast", "Airband", "NOAA APT", "ADS-B 1090")) {
            assertTrue("missing $req", req in names)
        }
    }

    @Test
    fun fftPsdAndPeakDetection() {
        val (re, im) = SdrDsp.generateSyntheticIq(512, 2_048_000.0, frameIndex = 0, seed = 42)
        val psd = SdrDsp.computePsdDb(re, im, 512)
        assertEquals(512, psd.size)
        assertTrue(psd.all { it in -120f..0f })

        val peaks = SdrDsp.detectPeaks(psd, 433_920_000.0, 2_048_000.0, thresholdAboveFloorDb = 12f)
        assertTrue(peaks.size >= 3)
        assertTrue(kotlin.math.abs(peaks[0].freqHz - 433_920_000.0) < 20_000.0)
        assertTrue(peaks[0].snrDb > 15f)
    }

    @Test
    fun u8IqAndRtlTcpFraming() {
        val (re, im) = SdrDsp.parseU8Iq(byteArrayOf(255.toByte(), 128.toByte(), 0, 255.toByte(), 127))
        assertEquals(2, re.size)
        assertTrue(re[0] > 0.99f)
        assertTrue(re[1] < -0.99f)
        assertTrue(im[1] > 0.99f)

        val cmd = SdrPresets.buildRtlTcpCmd(0x01, 433_920_000)
        assertEquals(5, cmd.size)
        assertEquals(0x01.toByte(), cmd[0])

        val hdr = byteArrayOf('R'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), '0'.code.toByte(), 0, 0, 0, 5, 0, 0, 0, 29)
        val parsed = SdrPresets.parseRtlTcpHeader(hdr)
        assertEquals("RTL0", parsed.magic)
        assertEquals(5, parsed.tunerType)
        assertEquals(29, parsed.gainCount)
    }

    @Test
    fun csvWaterfallAndExport() {
        val rows = SdrPresets.parseRtlPowerCsv("2026-12-29, 12:00:00, 433000000, 434000000, 250000, 100, -70.1, -40.2, -68.5, -69.0\n")
        assertEquals(1, rows.size)
        assertEquals(433_500_000.0, rows[0].centerHz, 0.1)

        val wf = WaterfallBuffer(16, rows = 4)
        for (i in 0 until 6) wf.push(FloatArray(8) { -70f + i })
        val mat = wf.matrix()
        assertEquals(4, mat.size)
        assertEquals(16, mat[0].size)
        assertEquals(-65f, mat[0][0], 0.01f)

        val csv = SdrDsp.exportSpectrumCsv(floatArrayOf(-70f, -50f), 433_920_000.0, 2_000_000.0)
        assertTrue(csv.contains("freq_hz,power_dbfs"))
        assertTrue(csv.contains("-50.00"))
    }

    @Test
    fun bookmarksCanBeTuned() {
        assertEquals("adsb", SdrPresets.forBookmark(Bookmark("planes", 1_090_000_000L)).id)
        val own = SdrPresets.forBookmark(Bookmark("mine", 446_006_250L, "NFM"))
        assertEquals(446_006_250L to 2_048_000, own.centerHz to own.sampleRateHz)
    }

    @Test
    fun bookmarksSurviveSavingAndDamage() {
        val list = listOf(Bookmark("My\tradio\nhere", 433_920_000L, "ASK/FSK"), Bookmark("", 1L))
        val back = BookmarkText.read(BookmarkText.write(list))
        org.junit.Assert.assertEquals(listOf("My radio here" to 433_920_000L, "" to 1L), back.map { it.label to it.freqHz })
        org.junit.Assert.assertTrue(BookmarkText.read("").isEmpty() && BookmarkText.read("x\ty\tz\n5").isEmpty())
    }
}
