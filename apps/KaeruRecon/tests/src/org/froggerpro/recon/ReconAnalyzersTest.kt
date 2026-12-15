// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class ReconAnalyzersTest {

    private fun ap(
        ssid: String,
        bssid: String,
        vendor: String = "Ubiquiti",
        freqMhz: Int = 2437,
        channel: Int = 6,
        band: String = "2.4 GHz",
        widthMhz: Int = 20,
        rssi: Int = -55,
        security: String = "WPA3",
        riskFlag: String? = null,
        hidden: Boolean = false,
        standard: String = "802.11ax (Wi-Fi 6)",
        isDfs: Boolean = ReconAnalyzers.isDfsChannel(channel, band),
    ) = ReconEngine.WifiAp(
        ssid = ssid,
        bssid = bssid,
        vendor = vendor,
        freqMhz = freqMhz,
        channel = channel,
        band = band,
        widthMhz = widthMhz,
        rssi = rssi,
        security = security,
        riskFlag = riskFlag,
        hidden = hidden,
        standard = standard,
        isDfs = isDfs,
    )

    // ----------------------------- Wi-Fi Evil-Twin & Channel Advisor -----------------------------

    @Test fun evilTwinFlagsMixedSecurityAndVendorConflict() {
        val aps = listOf(
            ap("CorpWiFi", "18:E8:29:11:22:33", vendor = "Ubiquiti", security = "WPA3"),
            ap("CorpWiFi", "00:13:37:AA:BB:CC", vendor = "Hak5/WiFi Pineapple", security = "OPEN", riskFlag = "OPEN (unencrypted)"),
        )
        val alerts = ReconAnalyzers.analyzeWifiEvilTwins(aps)
        val mixed = alerts.firstOrNull { it.kind == ReconAnalyzers.EvilTwinKind.MIXED_SECURITY }
        val vendor = alerts.firstOrNull { it.kind == ReconAnalyzers.EvilTwinKind.VENDOR_CONFLICT }
        assertNotNull(mixed)
        assertNotNull(vendor)
        assertEquals(ReconAnalyzers.Severity.HIGH, mixed!!.severity)
        assertEquals(ReconAnalyzers.Severity.HIGH, vendor!!.severity)
    }

    @Test fun oweTransitionPairDoesNotFalsePositive() {
        val aps = listOf(
            ap("PublicNet", "18:E8:29:00:00:01", vendor = "Ubiquiti", security = "OPEN", riskFlag = "OPEN (OWE-capable clients use the encrypted twin BSS)"),
            ap("PublicNet", "18:E8:29:00:00:02", vendor = "Ubiquiti", security = "OWE (Enhanced Open)", riskFlag = null),
        )
        val alerts = ReconAnalyzers.analyzeWifiEvilTwins(aps)
        assertTrue("Benign OWE transition pair should not trigger Evil-Twin", alerts.isEmpty())
    }

    @Test fun evilTwinFlagsHiddenVisibleOverlap() {
        val aps = listOf(
            ap("Office5G", "18:E8:29:44:55:01", vendor = "Ubiquiti", freqMhz = 5180, channel = 36, band = "5 GHz", rssi = -52, security = "WPA3"),
            ap("<Hidden SSID>", "18:E8:29:44:55:02", vendor = "Ubiquiti", freqMhz = 5180, channel = 36, band = "5 GHz", rssi = -54, security = "OPEN", riskFlag = "OPEN (unencrypted)", hidden = true),
        )
        val alerts = ReconAnalyzers.analyzeWifiEvilTwins(aps)
        val hiddenAlert = alerts.firstOrNull { it.kind == ReconAnalyzers.EvilTwinKind.HIDDEN_OVERLAP }
        assertNotNull(hiddenAlert)
        assertEquals(ReconAnalyzers.Severity.HIGH, hiddenAlert!!.severity)
    }

    @Test fun multiBandChannelAdvisorCovers24And5NonDfsDfsAnd6Psc() {
        val aps = listOf(
            // Heavy 2.4 GHz congestion on Ch 1 and Ch 6 -> best should be 11
            ap("A1", "AA:00:00:00:00:01", freqMhz = 2412, channel = 1, band = "2.4 GHz", rssi = -45),
            ap("A2", "AA:00:00:00:00:02", freqMhz = 2437, channel = 6, band = "2.4 GHz", rssi = -48),
            // 5 GHz congestion on Ch 36 (80 MHz) and DFS Ch 52
            ap("B1", "AA:00:00:00:00:03", freqMhz = 5180, channel = 36, band = "5 GHz", widthMhz = 80, rssi = -45),
            ap("B2", "AA:00:00:00:00:04", freqMhz = 5260, channel = 52, band = "5 GHz", widthMhz = 40, rssi = -50),
            // 6 GHz AP on PSC Ch 5
            ap("C1", "AA:00:00:00:00:05", freqMhz = 5975, channel = 5, band = "6 GHz", widthMhz = 160, rssi = -50),
        )
        val advice = ReconAnalyzers.adviseWifiChannels(aps)
        assertEquals(11, advice.best24?.bestChannel)
        assertNotNull(advice.best5NonDfs)
        assertTrue(advice.best5NonDfs!!.bestChannel in ReconAnalyzers.FIVE_GHZ_NON_DFS_CHANNELS)
        assertTrue(advice.best5NonDfs!!.bestChannel >= 149) // avoids 36-48 overlap
        assertNotNull(advice.best5Dfs)
        assertTrue(advice.best5Dfs!!.bestChannel in ReconAnalyzers.FIVE_GHZ_DFS_CHANNELS)
        assertTrue(advice.best5Dfs!!.bestChannel != 52)
        assertEquals(1, advice.dfsApCount)
        assertEquals(1, advice.nonDfs5ApCount)
        assertNotNull(advice.best6Psc)
        assertTrue(ReconAnalyzers.is6GhzPscChannel(advice.best6Psc!!.bestChannel))
        assertTrue(advice.best6Psc!!.bestChannel != 5)
    }

    @Test fun wifiFilterPresetsAndSortModes() {
        val aps = listOf(
            ap("StrongSecure", "AA:00:00:00:00:01", channel = 36, band = "5 GHz", rssi = -40, security = "WPA3", standard = "802.11be (Wi-Fi 7)"),
            ap("WeakOpen", "AA:00:00:00:00:02", channel = 1, band = "2.4 GHz", rssi = -80, security = "OPEN", riskFlag = "OPEN (unencrypted)", standard = "802.11n (Wi-Fi 4)"),
            ap("DfsEnt", "AA:00:00:00:00:03", channel = 100, band = "5 GHz", rssi = -60, security = "WPA2/3-Enterprise", standard = "802.11ax (Wi-Fi 6)"),
            ap("<Hidden SSID>", "AA:00:00:00:00:04", channel = 6, band = "2.4 GHz", rssi = -70, security = "WPA2", hidden = true, standard = "802.11n (Wi-Fi 4)"),
        )
        assertEquals(1, ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.WEAK, "", ReconAnalyzers.WifiSortMode.RSSI).size)
        assertEquals(1, ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.ENTERPRISE, "", ReconAnalyzers.WifiSortMode.RSSI).size)
        assertEquals(1, ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.HIDDEN, "", ReconAnalyzers.WifiSortMode.RSSI).size)
        assertEquals(2, ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.WIFI_6_7, "", ReconAnalyzers.WifiSortMode.RSSI).size)
        assertEquals(1, ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.DFS, "", ReconAnalyzers.WifiSortMode.RSSI).size)

        val byRisk = ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.ALL, "", ReconAnalyzers.WifiSortMode.RISK)
        assertEquals("WeakOpen", byRisk.first().ssid)
        val byChan = ReconAnalyzers.filterAndSortWifi(aps, "All", ReconAnalyzers.WifiFilterPreset.ALL, "", ReconAnalyzers.WifiSortMode.CHANNEL)
        assertEquals(1, byChan.first().channel)
    }

    // ----------------------------- BLE Advertisement & Beacon Decoders -----------------------------

    private fun hexBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test fun decodeIBeaconAndAdStructures() {
        // AD1: Flags 0x06 | AD2: Apple iBeacon (UUID E2C56DB5-DFFB-48D2-B060-D0F5A71096E0, Major 1, Minor 2, TX -59/0xC5)
        val raw = hexBytes(
            "02 01 06 " +
                "1A FF 4C 00 02 15 " +
                "E2 C5 6D B5 DF FB 48 D2 B0 60 D0 F5 A7 10 96 E0 " +
                "00 01 00 02 C5"
        )
        val frame = ReconAnalyzers.decodeBleAdvertisement(raw)
        assertEquals(2, frame.adStructures.size)
        assertEquals("LE General, BR/EDR Off", frame.flagsText)
        assertEquals(1, frame.beacons.size)
        val b = frame.beacons.first()
        assertEquals("iBeacon", b.protocol)
        val map = b.details.toMap()
        assertEquals("E2C56DB5-DFFB-48D2-B060-D0F5A71096E0", map["UUID"])
        assertEquals("1", map["Major"])
        assertEquals("2", map["Minor"])
        assertEquals("-59 dBm", map["TX @ 1m"])
    }

    @Test fun decodeEddystoneUidUrlAndTlm() {
        // Eddystone-UID: frame 0x00, TX -20 (0xEC), 10B namespace, 6B instance
        val uidRaw = hexBytes("17 16 AA FE 00 EC 0102030405060708090A 112233445566")
        val uidFrame = ReconAnalyzers.decodeBleAdvertisement(uidRaw)
        assertEquals("Eddystone-UID", uidFrame.beacons.first().subtype)
        assertEquals("0102030405060708090A", uidFrame.beacons.first().details.toMap()["Namespace"])
        assertEquals("112233445566", uidFrame.beacons.first().details.toMap()["Instance"])

        // Eddystone-URL: https://www. (0x01) + "kaeru" + ".org" (0x08)
        val urlRaw = hexBytes("0D 16 AA FE 10 F0 01 6B 61 65 72 75 08")
        val urlFrame = ReconAnalyzers.decodeBleAdvertisement(urlRaw)
        assertEquals("Eddystone-URL", urlFrame.beacons.first().subtype)
        assertEquals("https://www.kaeru.org", urlFrame.beacons.first().details.toMap()["URL"])

        // Eddystone-TLM: ver 0x00, batt 3000mV (0x0BB8), temp 25.5C (0x1980), pdu 1000 (0x000003E8), uptime 36000 tenths (3600s = 1h 0m 0s, 0x00008CA0)
        val tlmRaw = hexBytes("11 16 AA FE 20 00 0B B8 19 80 00 00 03 E8 00 00 8C A0")
        val tlmFrame = ReconAnalyzers.decodeBleAdvertisement(tlmRaw)
        assertEquals("Eddystone-TLM", tlmFrame.beacons.first().subtype)
        val tlmMap = tlmFrame.beacons.first().details.toMap()
        assertEquals("3000 mV", tlmMap["Battery"])
        assertEquals("25.5 °C", tlmMap["Temp"])
        assertEquals("1000", tlmMap["PDU Count"])
        assertEquals("1h 0m 0s", tlmMap["Uptime"])
    }

    @Test fun decodeAppleContinuitySwiftPairAndFastPair() {
        // Apple FindMy/AirTag (subtype 0x12, len 0x02, status 0x90 -> battery Low (bits 6..7 = 2)) + AirPods Pro 2 (subtype 0x07)
        val findMyRaw = hexBytes("07 FF 4C 00 12 02 90 01")
        val findMy = ReconAnalyzers.decodeBleAdvertisement(findMyRaw)
        assertEquals("FindMy / AirTag", findMy.beacons.first().subtype)
        assertEquals("Low", findMy.beacons.first().details.toMap()["Battery"])
        assertNotNull(findMy.beacons.first().trackerHint)

        // Apple AirPods Pro (2nd gen): subtype 0x07, len 0x08, byte0=0x01, model=0x1420, ... batt1=0x87 (L=80%,R=70%), batt2=0x09 (Case=90%)
        val airpodsRaw = hexBytes("0D FF 4C 00 07 08 01 14 20 00 00 00 87 09")
        val airpods = ReconAnalyzers.decodeBleAdvertisement(airpodsRaw)
        assertEquals("AirPods / Beats", airpods.beacons.first().subtype)
        assertEquals("AirPods Pro (2nd gen)", airpods.beacons.first().details.toMap()["Device"])
        assertEquals("80% / 70% / 90%", airpods.beacons.first().details.toMap()["Battery (L/R/Case)"])

        // Apple AirDrop (0x05)
        val airdropRaw = hexBytes("07 FF 4C 00 05 02 AA BB")
        assertEquals("AirDrop", ReconAnalyzers.decodeBleAdvertisement(airdropRaw).beacons.first().subtype)

        // Microsoft SwiftPair: CID 0x0006, 0x03, scenario 0x00, rssi 0x80, name "Surface"
        val swiftRaw = hexBytes("0D FF 06 00 03 00 80 53 75 72 66 61 63 65")
        val swift = ReconAnalyzers.decodeBleAdvertisement(swiftRaw)
        assertEquals("Microsoft SwiftPair", swift.beacons.first().protocol)
        assertEquals("Surface", swift.beacons.first().details.toMap()["Display Name"])

        // Google Fast Pair: Service Data 0xFE2C + 3-byte Model ID 112233
        val fpRaw = hexBytes("06 16 2C FE 11 22 33")
        val fp = ReconAnalyzers.decodeBleAdvertisement(fpRaw)
        assertEquals("Google Fast Pair", fp.beacons.first().protocol)
        assertEquals("0x112233", fp.beacons.first().details.toMap()["Model ID"])
    }

    @Test fun followingTrackerRespectsThresholdsAndTrustedAllowlist() {
        assertTrue(ReconAnalyzers.isFollowingTracker(isTracker = true, isTrusted = false, firstSeenMs = 0L, lastSeenMs = 60_000L, hits = 3, minDurationSec = 60L, minHits = 3))
        assertFalse(ReconAnalyzers.isFollowingTracker(isTracker = true, isTrusted = false, firstSeenMs = 0L, lastSeenMs = 59_000L, hits = 3, minDurationSec = 60L, minHits = 3))
        assertFalse(ReconAnalyzers.isFollowingTracker(isTracker = true, isTrusted = false, firstSeenMs = 0L, lastSeenMs = 120_000L, hits = 2, minDurationSec = 60L, minHits = 3))
        assertFalse(ReconAnalyzers.isFollowingTracker(isTracker = true, isTrusted = true, firstSeenMs = 0L, lastSeenMs = 300_000L, hits = 10, minDurationSec = 30L, minHits = 2))
    }

    // ----------------------------- Cell IMSI-Catcher & GNSS Integrity -----------------------------

    private fun tower(
        tech: String = "5G NR",
        registered: Boolean = true,
        plmn: String = "310-410",
        cellId: String = "12345",
        tacLac: String = "5001",
        pciPsc: String = "101",
        arfcn: String = "NRARFCN 640000",
        dbm: Int = -82,
    ) = ReconEngine.CellTower(tech, registered, plmn, cellId, tacLac, pciPsc, arfcn, dbm, null)

    @Test fun cellAnomalyMonitorFlagsDowngradeTacJumpZeroNeighborsAndTestPlmn() {
        // Step 1: Healthy 5G NR serving + neighbor
        val healthy = listOf(
            tower(tech = "5G NR", registered = true, plmn = "310-410", tacLac = "5001", dbm = -85),
            tower(tech = "4G LTE", registered = false, plmn = "310-410", tacLac = "5001", dbm = -95),
        )
        val (anoms1, base1) = ReconAnalyzers.analyzeCellAnomalies(healthy, null)
        assertTrue(anoms1.isEmpty())

        // Step 2: Sudden TAC jump on same PLMN + neighbor list disappears while signal strong
        val tacJump = listOf(
            tower(tech = "4G LTE", registered = true, plmn = "310-410", tacLac = "9999", pciPsc = "404", dbm = -64),
        )
        val (anoms2, base2) = ReconAnalyzers.analyzeCellAnomalies(tacJump, base1)
        val codes2 = anoms2.map { it.code }.toSet()
        assertTrue("TAC_LAC_JUMP" in codes2)
        assertTrue("ZERO_NEIGHBORS" in codes2)
        assertTrue("SIGNAL_SPIKE_HANDOVER" in codes2)

        // Step 3: Forced downgrade to 2G GSM on test PLMN 001-01
        val rogue2g = listOf(
            tower(tech = "2G GSM", registered = true, plmn = "001-01", tacLac = "1", dbm = -58),
        )
        val (anoms3, _) = ReconAnalyzers.analyzeCellAnomalies(rogue2g, base2)
        val codes3 = anoms3.map { it.code }.toSet()
        assertTrue("TECH_DOWNGRADE_2G" in codes3)
        assertTrue("UNKNOWN_PLMN" in codes3)
    }

    @Test fun gnssIntegrityDetectsUniformSpooferAndVerifiesDualFreqNaturalSky() {
        // Spoofed sky: 8 GPS-only sats at nearly identical 41 dB-Hz and flat elevation, bogus altitude
        val spoofed = (1..8).map { sv ->
            ReconAnalyzers.GnssSat(
                constellation = "GPS",
                svid = sv,
                cn0DbHz = 41.0f + (sv % 2) * 0.4f,
                elevationDeg = 35f + (sv % 3) * 2f,
                azimuthDeg = sv * 45f,
                usedInFix = true,
                carrierFreqHz = 1_575_420_000f,
            )
        }
        val badFix = ReconAnalyzers.GnssFixInfo(accuracyM = 0f, altitudeM = 25000.0)
        val spoofReport = ReconAnalyzers.analyzeGnssIntegrity(spoofed, badFix)
        assertEquals("SPOOF RISK", spoofReport.status)
        val codes = spoofReport.anomalies.map { it.code }.toSet()
        assertTrue("CN0_UNIFORM" in codes)
        assertTrue("SINGLE_CONSTELLATION" in codes)
        assertTrue("NARROW_ELEVATION_SPREAD" in codes)
        assertTrue("ALTITUDE_SANITY" in codes)
        assertTrue("ACCURACY_ZERO" in codes)
        assertFalse(spoofReport.dualFreqDetected)

        // Natural multi-constellation dual-frequency sky (L1 + L5)
        val natural = listOf(
            ReconAnalyzers.GnssSat("GPS", 1, 38f, 75f, 20f, true, 1_575_420_000f),
            ReconAnalyzers.GnssSat("GPS", 1, 34f, 75f, 20f, true, 1_176_450_000f),
            ReconAnalyzers.GnssSat("Galileo", 11, 41f, 55f, 110f, true, 1_575_420_000f),
            ReconAnalyzers.GnssSat("Galileo", 11, 31f, 55f, 110f, true, 1_176_450_000f),
            ReconAnalyzers.GnssSat("GLONASS", 4, 29f, 30f, 210f, true, 1_602_000_000f),
            ReconAnalyzers.GnssSat("BeiDou", 7, 24f, 18f, 315f, true, 1_561_098_000f),
        )
        val goodFix = ReconAnalyzers.GnssFixInfo(accuracyM = 3.5f, altitudeM = 120.0)
        val goodReport = ReconAnalyzers.analyzeGnssIntegrity(natural, goodFix)
        assertEquals("VERIFIED", goodReport.status)
        assertTrue(goodReport.dualFreqDetected)
        assertTrue(goodReport.l1Count > 0 && goodReport.l5Count > 0)
        assertTrue(goodReport.anomalies.isEmpty())
    }

    // ----------------------------- LAN ARP Detector, Profiles & Service Parsers -----------------------------

    @Test fun arpDetectorFlagsDuplicateIpv4MacAndGatewayChangeWithoutV6FalsePositive() {
        val entries = listOf(
            ReconEngine.ArpEntry("192.168.1.1", "AA:BB:CC:DD:EE:01", "wlan0", "Ubiquiti"),
            ReconEngine.ArpEntry("fe80::1", "AA:BB:CC:DD:EE:01", "wlan0", "Ubiquiti"), // normal v6 on same host
            ReconEngine.ArpEntry("192.168.1.50", "AA:BB:CC:DD:EE:01", "wlan0", "Ubiquiti"), // duplicate IPv4 MAC!
        )
        val audit1 = ReconAnalyzers.analyzeArpTable(entries)
        assertEquals(1, audit1.alerts.size)
        assertEquals("DUPLICATE_MAC", audit1.alerts.first().code)
        assertEquals(ReconAnalyzers.Severity.HIGH, audit1.alerts.first().severity)

        // Second scan: gateway MAC changed!
        val entries2 = listOf(
            ReconEngine.ArpEntry("192.168.1.1", "00:13:37:99:88:77", "wlan0", "Hak5/WiFi Pineapple"),
        )
        val audit2 = ReconAnalyzers.analyzeArpTable(entries2, audit1.gatewayMacs)
        assertEquals(1, audit2.alerts.size)
        assertEquals("GATEWAY_MAC_CHANGED", audit2.alerts.first().code)
        assertEquals(ReconAnalyzers.Severity.HIGH, audit2.alerts.first().severity)
    }

    @Test fun portProfilesAndCustomPortParsing() {
        assertEquals(8, ReconAnalyzers.PortScanProfile.QUICK_8.ports.size)
        assertEquals(10, ReconAnalyzers.PortScanProfile.WEB_10.ports.size)
        assertEquals(14, ReconAnalyzers.PortScanProfile.INFRA_14.ports.size)
        assertEquals(12, ReconAnalyzers.PortScanProfile.DB_IOT_12.ports.size)
        assertEquals(28, ReconAnalyzers.PortScanProfile.FULL_28.ports.size)

        val custom = ReconAnalyzers.parseCustomPorts("22, 80, 443, 8000-8002, 99999, abc, -1")
        assertEquals(listOf(22, 80, 443, 8000, 8001, 8002), custom.keys.toList())
        assertEquals("SSH", custom[22])
        assertEquals("HTTP-8000", custom[8000])
        assertEquals("TCP-8001", custom[8001])

        // Respects maxPorts cap
        val capped = ReconAnalyzers.parseCustomPorts("1-500", maxPorts = 16)
        assertEquals(16, capped.size)
    }

    @Test fun httpProbeAndSsdpAndMdnsParsing() {
        val rawHttp = "HTTP/1.1 200 OK\r\nServer: nginx/1.24\r\nX-Powered-By: OpenWrt\r\n\r\n<html><head><title>  Router Admin  </title></head></html>"
        val http = ReconAnalyzers.parseHttpProbeResponse(rawHttp)
        assertEquals("HTTP/1.1 200 OK", http.statusLine)
        assertEquals("nginx/1.24", http.serverHeader)
        assertEquals("OpenWrt", http.poweredBy)
        assertEquals("Router Admin", http.htmlTitle)

        val ssdp = ReconAnalyzers.parseSsdpResponse(
            "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\nSERVER: Linux/5.15 UPnP/1.1 MiniUPnPd/2.3\r\nLOCATION: http://192.168.1.1:5000/rootDesc.xml\r\n\r\n",
            "192.168.1.1",
        )
        assertNotNull(ssdp)
        assertEquals("SSDP", ssdp!!.protocol)
        assertEquals(5000, ssdp.port)
        assertEquals("192.168.1.1", ssdp.ip)

        // Query builder sanity
        val query = ReconAnalyzers.buildMdnsPtrQuery("_http._tcp.local", unicastResponse = true)
        assertTrue(query.size > 20)
        assertEquals(0x80.toByte(), query[query.size - 2]) // QU bit set
        assertEquals(0x01.toByte(), query[query.size - 1])

        // Minimal synthetic mDNS response with 1 PTR answer: _http._tcp.local -> MyNAS._http._tcp.local
        val pkt = ByteArrayOutputStream().apply {
            // Header: ID=0, Flags=0x8400 (response), QD=0, AN=1, NS=0, AR=0
            write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0))
            // Name: _http._tcp.local (offset 12)
            write(byteArrayOf(5)); write("_http".toByteArray())
            write(byteArrayOf(4)); write("_tcp".toByteArray())
            write(byteArrayOf(5)); write("local".toByteArray())
            write(0)
            // Type PTR (12), Class IN (1), TTL 120, RDLEN 8 (len 5 "MyNAS" + 2-byte ptr 0xC00C)
            write(byteArrayOf(0, 12, 0, 1, 0, 0, 0, 120, 0, 8))
            write(byteArrayOf(5)); write("MyNAS".toByteArray())
            write(byteArrayOf(0xC0.toByte(), 12)) // pointer to _http._tcp.local
        }.toByteArray()
        val mdns = ReconAnalyzers.parseMdnsResponse(pkt, pkt.size, "192.168.1.20")
        assertEquals(1, mdns.size)
        assertEquals("mDNS", mdns.first().protocol)
        assertEquals("MyNAS", mdns.first().name)
        assertEquals("_http._tcp.local", mdns.first().serviceType)

        // Non-response packet returns empty
        assertNull(ReconAnalyzers.parseSsdpResponse("INVALID", "192.168.1.2"))
    }
}
