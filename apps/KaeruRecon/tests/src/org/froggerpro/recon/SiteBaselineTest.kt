// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SiteBaselineTest {
    @Test
    fun hostileNetworkNameKeepsTheJsonValid() {
        val name = "bad\u0001\u001Bname"
        val snap = SiteBaseline.Snapshot(
            site = "s", ble = emptyList(),
            wifi = listOf(SiteBaseline.WifiEntry("AA:BB:CC:DD:EE:01", name, "5 GHz", 36, -52, "WPA3-SAE")),
        )
        val json = SiteBaseline.toJson(snap)
        assertTrue(json.none { it.code < 0x20 && it != '\n' })
        assertEquals(name, SiteBaseline.fromJson(json)!!.wifi[0].ssid)
    }

    @Test
    fun jsonRoundTripMatchesCrossOsSchema() {
        val snap = SiteBaseline.Snapshot(
            version = 1,
            site = "HQ \"Lab\"",
            wifi = listOf(
                SiteBaseline.WifiEntry("AA:BB:CC:DD:EE:01", "CorpNet", "5 GHz", 36, -52, "WPA3-SAE", false),
                SiteBaseline.WifiEntry("AA:BB:CC:DD:EE:02", "", "2.4 GHz", 6, -74, "WPA2-PSK", true),
            ),
            ble = listOf(
                SiteBaseline.BleEntry("11:22:33:44:55:66", "AirTag?", -68, 4),
            ),
        )
        val json = SiteBaseline.toJson(snap)
        assertTrue(json.contains("\"version\": 1"))
        assertTrue(json.contains("\"site\": \"HQ \\\"Lab\\\"\""))
        assertTrue(json.contains("\"wifi\": ["))
        assertTrue(json.contains("\"ble\": ["))
        assertTrue(json.contains("\"seenCount\": 4"))

        val parsed = SiteBaseline.fromJson(json)
        assertNotNull(parsed)
        assertEquals(snap, parsed)
        assertNull(SiteBaseline.fromJson("not json"))
    }

    @Test
    fun detectsRogueApDowngradeHiddenAndPersistentBleTracker() {
        val baseline = SiteBaseline.Snapshot(
            site = "office",
            wifi = listOf(
                SiteBaseline.WifiEntry("AA:00:00:00:00:01", "CorpWiFi", "5 GHz", 36, -50, "WPA3", false),
                SiteBaseline.WifiEntry("AA:00:00:00:00:02", "GuestWiFi", "2.4 GHz", 1, -60, "WPA2", false),
            ),
            ble = listOf(
                SiteBaseline.BleEntry("11:11:11:11:11:11", "Own watch", -70, 9),
            ),
        )
        val currentWifi = listOf(
            // Unchanged WPA3 AP
            SiteBaseline.WifiEntry("AA:00:00:00:00:01", "CorpWiFi", "5 GHz", 36, -51, "WPA3", false),
            // Downgraded WPA2 -> Open
            SiteBaseline.WifiEntry("AA:00:00:00:00:02", "GuestWiFi", "2.4 GHz", 1, -58, "Open", false),
            // Evil-twin candidate matching CorpWiFi SSID with new BSSID
            SiteBaseline.WifiEntry("FF:EE:DD:CC:BB:AA", "CorpWiFi", "2.4 GHz", 6, -42, "Open", false),
            // New hidden network
            SiteBaseline.WifiEntry("BB:11:22:33:44:55", "", "5 GHz", 149, -78, "WPA2", true),
        )
        val currentBle = listOf(
            // Known from the baseline -> never an alert, however often it is seen
            SiteBaseline.BleEntry("11:11:11:11:11:11", "Own watch", -66, 40),
            // New and seen 4 times >= threshold 3 -> alert
            SiteBaseline.BleEntry("DE:AD:BE:EF:00:01", "UnknownTag", -66, 4),
            // Seen only once -> no alert
            SiteBaseline.BleEntry("CA:FE:BA:BE:00:02", "Headset", -72, 1),
        )

        val res = SiteBaseline.diff(baseline, currentWifi, currentBle)
        assertFalse(res.clean)
        assertEquals(1, res.downgrades.size)
        assertEquals(2, res.newBssids.size)
        assertEquals(1, res.hiddenSsids.size)
        assertEquals(1, res.newBle.size)

        val kinds = res.alerts.map { it.kind }.toSet()
        assertTrue(SiteBaseline.AlertKind.SECURITY_DOWNGRADE in kinds)
        assertTrue(SiteBaseline.AlertKind.ROGUE_AP in kinds)
        assertTrue(SiteBaseline.AlertKind.HIDDEN_SSID in kinds)
        assertTrue(SiteBaseline.AlertKind.NEW_BLE in kinds)
        assertEquals(SiteBaseline.Severity.HIGH, res.alerts.first().severity)
    }

    @Test
    fun cleanScanProducesNoAlerts() {
        val baseline = SiteBaseline.Snapshot(
            site = "home",
            wifi = listOf(SiteBaseline.WifiEntry("AA:00:00:00:00:01", "Home5G", "5 GHz", 36, -50, "WPA3", false)),
            ble = listOf(SiteBaseline.BleEntry("11:11:11:11:11:11", "Watch", -65, 1)),
        )
        val res = SiteBaseline.diff(baseline, baseline.wifi, baseline.ble)
        assertTrue(res.clean)
        assertTrue(res.alerts.isEmpty())
    }

    @Test
    fun wifiAndBluetoothPagesShareOneBaseline() {
        val wifi = SiteBaseline.Snapshot(site = "home", wifi = listOf(SiteBaseline.WifiEntry("AA:00:00:00:00:01", "Home", "5 GHz", 36, -50, "WPA3", false)), ble = emptyList())
        val ble = SiteBaseline.Snapshot(site = "home", wifi = emptyList(), ble = listOf(SiteBaseline.BleEntry("11:11:11:11:11:11", "Watch", -65, 1)))
        // A half that was never recorded raises no alerts.
        assertTrue(SiteBaseline.diff(wifi, wifi.wifi, listOf(SiteBaseline.BleEntry("22:22:22:22:22:22", "", -65, 9))).clean)
        assertTrue(SiteBaseline.diff(ble, wifi.wifi, ble.ble).clean)
        val both = SiteBaseline.merge(wifi, ble)
        assertEquals(wifi.wifi, both.wifi)
        assertEquals(ble.ble, both.ble)
        assertTrue(SiteBaseline.merge(wifi, ble.copy(site = "office")).wifi.isEmpty())
    }

    @Test
    fun readsBaselinesWrittenByOldLinuxVersions() {
        val old = """{"version": 1, "site": "x", "wifi": [], "ble": [{"mac": "aa:bb:cc:dd:ee:ff", "name": "Tag", "rssi_dbm": -61}]}"""
        assertEquals(SiteBaseline.BleEntry("AA:BB:CC:DD:EE:FF", "Tag", -61, 1), SiteBaseline.fromJson(old)!!.ble.single())
    }

    @Test
    fun securityRanksFollowTheScannerLabels() {
        assertEquals(0, SiteBaseline.securityRank("OPEN"))
        assertEquals(0, SiteBaseline.securityRank("[ESS]"))
        assertTrue(SiteBaseline.securityRank("OWE (Enhanced Open)") > 0)
    }
}
