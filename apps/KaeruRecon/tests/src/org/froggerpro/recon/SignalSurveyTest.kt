// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignalSurveyTest {
    private fun spot(name: String, vararg nets: Pair<String, Int>) =
        SignalSurvey.Spot(name, 1L, nets.map { (s, r) -> SignalSurvey.Reading(s, "00:00:00:00:00:0" + s.length, "5 GHz", r) })

    @Test
    fun comparesOneNetworkAcrossSpots() {
        val rows = SignalSurvey.compare(listOf(spot("Desk", "home" to -40), spot("Attic", "home" to -81, "cafe" to -60), spot("Yard")), "home")
        assertEquals(listOf("Desk", "Attic", "Yard"), rows.map { it.spot })
        assertEquals(listOf(-40, -81, null), rows.map { it.rssi })
        assertEquals("Weak", rows[1].word)
        assertEquals("Not seen", rows[2].word)
    }

    @Test
    fun strongestAccessPointCounts() {
        val s = SignalSurvey.Spot("Hall", 1L, listOf(
            SignalSurvey.Reading("home", "a", "2.4 GHz", -70), SignalSurvey.Reading("home", "b", "5 GHz", -52)))
        assertEquals(-52, SignalSurvey.compare(listOf(s), "home").single().rssi)
    }

    @Test
    fun networksSeenInMostSpotsComeFirst() {
        val spots = listOf(spot("a", "x" to -30, "home" to -60), spot("b", "home" to -70))
        assertEquals(listOf("home", "x"), SignalSurvey.networks(spots))
    }

    @Test
    fun savedTextReadsBackTheSame() {
        val spots = listOf(spot("Küche\t\n|1", "a|b\t" to -40), spot("empty"))
        assertEquals(spots, SignalSurvey.decode(SignalSurvey.encode(spots)))
        assertTrue(SignalSurvey.decode(null).isEmpty())
        assertTrue(SignalSurvey.decode("junk\nmore").isEmpty())
    }

    @Test
    fun sameNameReplacesTheSpot() {
        val one = SignalSurvey.save(emptyList(), spot("Desk", "home" to -40))
        val two = SignalSurvey.save(one, spot(" desk ", "home" to -50))
        assertEquals(-50, two.single().readings.single().rssi)
        assertEquals("desk", two.single().name)
        assertNull(two.getOrNull(1))
        assertFalse(SignalSurvey.save(two, spot("  ")).size > 1)
    }

    @Test
    fun csvCannotRunFormulas() {
        val csv = SignalSurvey.csv(listOf(spot("Desk", "=cmd()" to -40)))
        assertTrue(csv, ",'=cmd()," in csv)
        assertTrue(csv.startsWith("spot,time_utc,network,access_point,band,dbm\n"))
    }
}
