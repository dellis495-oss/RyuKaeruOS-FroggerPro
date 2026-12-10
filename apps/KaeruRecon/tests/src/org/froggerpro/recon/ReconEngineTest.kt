// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ConnectException
import java.net.SocketTimeoutException

@RunWith(AndroidJUnit4::class)
class ReconEngineTest {
    private fun sec(c: String) = ReconEngine.classifySecurity(c).first

    @Test fun wifiSecurityLabels() {
        assertEquals("OWE (Enhanced Open)", sec("[RSN-OWE-CCMP][ESS]"))
        assertEquals("WPA3", sec("[RSN-SAE-CCMP][ESS]"))
        assertEquals("WPA2/WPA3 transition", sec("[RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals("WPA2", sec("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS][WPS]"))
        assertEquals("WPA", sec("[WPA-PSK-TKIP][ESS]"))
        assertEquals("WEP", sec("[WEP][ESS]"))
        assertEquals("OPEN", sec("[ESS]"))
        assertEquals("OPEN", sec("[ESS][OWE_TRANSITION]"))
        assertEquals("WPA2/3-Enterprise", sec("[WPA2-EAP-CCMP][RSN-EAP-CCMP][ESS]"))
        assertEquals("WPA3-Enterprise 192-bit", sec("[RSN-EAP_SUITE_B_192-GCMP-256][ESS]"))
    }

    @Test fun ssidDecoding() {
        assertEquals("Home", ReconEngine.decodeSsid("\"Home\"", fromWifiSsid = true))
        assertEquals("", ReconEngine.decodeSsid("<unknown ssid>", fromWifiSsid = true))
        assertEquals("", ReconEngine.decodeSsid("000000", fromWifiSsid = true))
        assertEquals("ABC", ReconEngine.decodeSsid("414243", fromWifiSsid = true))
        // Legacy SSID field is plain text: a name that looks like hex must stay as-is.
        assertEquals("cafe", ReconEngine.decodeSsid("cafe", fromWifiSsid = false))
        assertEquals("", ReconEngine.decodeSsid(null, fromWifiSsid = false))
    }

    @Test fun lanPrefersWifiOverCellular() {
        assertTrue(ReconEngine.lanPriority("wlan0") < ReconEngine.lanPriority("rmnet_data0"))
        assertTrue(ReconEngine.lanPriority("eth0") < ReconEngine.lanPriority("tun0"))
    }

    @Test fun transitionModeIsFlagged() {
        assertNotNull(ReconEngine.classifySecurity("[RSN-PSK+SAE-CCMP][ESS]").second)
    }

    @Test fun ipNeighParsing() {
        val out = """
            192.168.1.1 dev wlan0 lladdr aa:bb:cc:dd:ee:ff REACHABLE
            192.168.1.9 dev wlan0  FAILED
            fe80::1 dev wlan0 lladdr 11:22:33:44:55:66 router STALE
        """.trimIndent()
        val e = ReconEngine.parseIpNeigh(out)
        assertEquals(2, e.size)
        assertEquals("192.168.1.1", e[0].ip)
        assertEquals("AA:BB:CC:DD:EE:FF", e[0].mac)
        assertEquals("wlan0", e[0].iface)
    }

    @Test fun procArpParsing() {
        val out = "IP address HW type Flags HW address Mask Device\n" +
            "192.168.1.1 0x1 0x2 aa:bb:cc:dd:ee:ff * wlan0\n" +
            "192.168.1.7 0x1 0x0 00:00:00:00:00:00 * wlan0\n"
        assertEquals(1, ReconEngine.parseProcArp(out).size)
    }

    @Test fun refusedMeansAlive() {
        assertTrue(ReconEngine.isAliveError(ConnectException("failed to connect to /10.0.0.2 (port 80): connect failed: ECONNREFUSED (Connection refused)")))
        assertFalse(ReconEngine.isAliveError(ConnectException("failed to connect: EHOSTUNREACH (No route to host)")))
        assertFalse(ReconEngine.isAliveError(SocketTimeoutException("timeout")))
    }
}
