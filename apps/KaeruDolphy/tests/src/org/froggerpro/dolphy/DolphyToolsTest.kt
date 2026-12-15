// SPDX-License-Identifier: GPL-3.0-only
// Pure logic unit tests for KaeruDolphy's IR encoders, HID layouts & DuckyScript parser,
// BLE beacon encoders & GATT lookup, NFC APDU/WSC/vCard builders, QR Studio, .sub parser, and UART Hex TX.
package org.froggerpro.dolphy

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DolphyToolsTest {

    // ---- IR Protocol Encoders & Timing Analyzer ----

    @Test fun irEncodersProduceValidAlternatingPositiveTimings() {
        val patterns = mapOf(
            "RC5" to IrEngine.encodeRc5(0x00, 0x0C),
            "RC5_toggle" to IrEngine.encodeRc5(0x05, 0x10, toggle = true),
            "RC6" to IrEngine.encodeRc6(0x00, 0x0C),
            "JVC" to IrEngine.encodeJvc(0x03, 0x17),
            "Kaseikyo" to IrEngine.encodeKaseikyo(0x0080, 0x3D),
            "LG32" to IrEngine.encodeLg32(0x04, 0x0800),
        )
        for ((name, pat) in patterns) {
            assertTrue("$name should have >= 10 timings", pat.size >= 10)
            assertEquals("$name should have even mark/space count", 0, pat.size % 2)
            assertTrue("$name all timings must be > 0", pat.all { it > 0 })
        }
        // Verify exact leaders for pulse-distance protocols
        assertEquals(8400, patterns["JVC"]!![0])
        assertEquals(4200, patterns["JVC"]!![1])
        assertEquals(3456, patterns["Kaseikyo"]!![0])
        assertEquals(1728, patterns["Kaseikyo"]!![1])
        assertEquals(9000, patterns["LG32"]!![0])
        assertEquals(4500, patterns["LG32"]!![1])
        assertEquals(2666, patterns["RC6"]!![0])
    }

    @Test fun irFlipperParserAndTimingAnalyzer() {
        val sampleIr = """
            Filetype: IR signals file
            Version: 1
            name: Philips_Pwr
            type: parsed
            protocol: RC5
            address: 00 00 00 00
            command: 0C 00 00 00
            #
            name: Pana_Pwr
            type: parsed
            protocol: Kaseikyo
            address: 80 00 00 00
            command: 3D 00 00 00
            #
            name: Jvc_Pwr
            type: parsed
            protocol: JVC
            address: 03 00 00 00
            command: 17 00 00 00
        """.trimIndent()
        val parsed = IrEngine.parseFlipperIr(sampleIr, "Lab")
        assertEquals(3, parsed.size)
        assertEquals(36000, parsed[0].frequencyHz)
        assertEquals(37000, parsed[1].frequencyHz)
        assertEquals(38000, parsed[2].frequencyHz)

        val kaseikyoStats = IrEngine.analyzeTimings(parsed[1])
        assertTrue(kaseikyoStats.protocolHint.contains("Kaseikyo"))
        assertTrue(kaseikyoStats.totalDurationMs > 50.0)
        assertEquals(kaseikyoStats.edgeCount, kaseikyoStats.markCount + kaseikyoStats.spaceCount)
    }

    // ---- HID Keyboard Layouts & DuckyScript Parsing ----

    @Test fun hidKeyboardLayoutsDifferAppropriately() {
        // US vs DE: y and z swapped
        val usY = HidEngine.charToHid('y', HidKeyboardLayout.US_QWERTY)
        val deY = HidEngine.charToHid('y', HidKeyboardLayout.DE_QWERTZ)
        val usZ = HidEngine.charToHid('z', HidKeyboardLayout.US_QWERTY)
        val deZ = HidEngine.charToHid('z', HidKeyboardLayout.DE_QWERTZ)
        assertEquals(usZ, deY)
        assertEquals(usY, deZ)

        // US vs FR: a/q swapped and digits require Shift on AZERTY
        assertEquals(HidEngine.charToHid('q', HidKeyboardLayout.US_QWERTY), HidEngine.charToHid('a', HidKeyboardLayout.FR_AZERTY))
        assertEquals(0x02, HidEngine.charToHid('1', HidKeyboardLayout.FR_AZERTY)?.first)
        assertEquals(0x00, HidEngine.charToHid('1', HidKeyboardLayout.US_QWERTY)?.first)

        // US vs UK: @ and " swapped
        assertNotEquals(HidEngine.charToHid('@', HidKeyboardLayout.US_QWERTY), HidEngine.charToHid('@', HidKeyboardLayout.UK_QWERTY))
        assertEquals(0x64, HidEngine.charToHid('\\', HidKeyboardLayout.UK_QWERTY)?.second)

        // ES: @ uses AltGr (0x40) + 2 (0x1F)
        assertEquals(0x40 to 0x1F, HidEngine.charToHid('@', HidKeyboardLayout.ES_QWERTY))
    }

    @Test fun duckyScriptExtendedDirectivesParseCleanly() {
        val hold = HidEngine.parseDuckyCommand("HOLD SHIFT")
        assertTrue(hold is DuckyParsedOp.HoldKey)
        assertEquals(0x02, (hold as DuckyParsedOp.HoldKey).modifier)

        assertTrue(HidEngine.parseDuckyCommand("RELEASE") is DuckyParsedOp.ReleaseAll)

        val pause = HidEngine.parseDuckyCommand("PAUSE 750")
        assertEquals(DuckyParsedOp.Pause(750L), pause)
        assertEquals(DuckyParsedOp.Pause(500L), HidEngine.parseDuckyCommand("PAUSE"))

        assertEquals(DuckyParsedOp.Media(HidMediaKey.PLAY_PAUSE), HidEngine.parseDuckyCommand("MEDIA_PLAY"))
        assertEquals(DuckyParsedOp.Media(HidMediaKey.MUTE), HidEngine.parseDuckyCommand("MEDIA_MUTE"))
        assertEquals(DuckyParsedOp.Media(HidMediaKey.VOL_UP), HidEngine.parseDuckyCommand("MEDIA_VOL_UP"))
        assertEquals(DuckyParsedOp.Media(HidMediaKey.VOL_DOWN), HidEngine.parseDuckyCommand("MEDIA_VOL_DOWN"))

        val prt = HidEngine.parseDuckyCommand("PRINTSCREEN") as DuckyParsedOp.KeyCombo
        assertEquals(0x46, prt.keycode)

        val strLn = HidEngine.parseDuckyCommand("STRINGLN echo ok") as DuckyParsedOp.TypeString
        assertTrue(strLn.enter)
        assertEquals("echo ok", strLn.text)
    }

    // ---- BLE Beacons & GATT UUID Lookup ----

    @Test fun bleBeaconPayloadEncoders() {
        val ib = BleEngine.encodeIBeaconPayload("E2C56DB5-DFFB-48D2-B060-D0F5A71096E0", major = 0x0102, minor = 0x0304, txPowerDbm = -59)
        assertNotNull(ib)
        assertEquals(23, ib!!.size)
        assertEquals(0x02.toByte(), ib[0])
        assertEquals(0x15.toByte(), ib[1])
        assertEquals(0x01.toByte(), ib[18])
        assertEquals(0x02.toByte(), ib[19])
        assertEquals(0x03.toByte(), ib[20])
        assertEquals(0x04.toByte(), ib[21])
        assertEquals((-59).toByte(), ib[22])

        val eddyUrl = BleEngine.encodeEddystoneUrlPayload("https://kaeruos.org", -20)
        assertNotNull(eddyUrl)
        assertEquals(0x10.toByte(), eddyUrl!![0]) // URL frame
        assertEquals((-20).toByte(), eddyUrl[1])
        assertEquals(0x03.toByte(), eddyUrl[2])   // https://
        assertEquals(0x08.toByte(), eddyUrl.last()) // compressed ".org"

        val eddyUid = BleEngine.encodeEddystoneUidPayload("00112233445566778899", "AABBCCDDEEFF", -18)
        assertNotNull(eddyUid)
        assertEquals(20, eddyUid!!.size)
        assertEquals(0x00.toByte(), eddyUid[0])

        val alt = BleEngine.encodeAltBeaconPayload("2F234454CF6D4A0FADF2F4911BA9FFA600010002", -59)
        assertNotNull(alt)
        assertEquals(24, alt!!.size)
        assertEquals(0xBE.toByte(), alt[0])
        assertEquals(0xAC.toByte(), alt[1])

        // Invalid inputs return null cleanly
        assertNull(BleEngine.encodeIBeaconPayload("not-a-uuid", 1, 1))
        assertNull(BleEngine.encodeEddystoneUrlPayload("ftp://unsupported.com"))
    }

    @Test fun bleStandardGattUuidLookup() {
        assertEquals("Battery Service", BleEngine.lookupGattUuidName("0000180f-0000-1000-8000-00805f9b34fb"))
        assertEquals("Battery Level", BleEngine.lookupGattUuidName("00002a19-0000-1000-8000-00805f9b34fb"))
        assertEquals("Device Information", BleEngine.lookupGattUuidName("180A"))
        assertEquals("Nordic UART Service (NUS)", BleEngine.lookupGattUuidName("6e400001-b5a3-f393-e0a9-e50e24dcca9e"))
        assertEquals("Flipper Serial Service", BleEngine.lookupGattUuidName("8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000"))
    }

    // ---- NFC APDU Status Word Decoder, CC Decoder, Wi-Fi WSC & vCard ----

    @Test fun nfcApduStatusWordDecodingAndParsing() {
        assertTrue(NfcEngine.decodeStatusWord(0x90, 0x00).startsWith("OK"))
        assertTrue(NfcEngine.decodeStatusWord(0x6A, 0x82).contains("not found", ignoreCase = true))
        assertTrue(NfcEngine.decodeStatusWord(0x69, 0x82).contains("Security", ignoreCase = true))
        assertTrue(NfcEngine.decodeStatusWord(0x61, 0x10).contains("16 bytes"))
        assertTrue(NfcEngine.decodeStatusWord(0x63, 0xC2).contains("2 retries"))
        assertTrue(NfcEngine.decodeStatusWord(0x6C, 0x20).contains("32 bytes"))

        val parsedOk = NfcEngine.parseApduResponse("00 A4 04 00 00", byteArrayOf(0x4F, 0x4B, 0x90.toByte(), 0x00))
        assertTrue(parsedOk.ok)
        assertEquals("9000", parsedOk.swHex)
        assertEquals("OK", parsedOk.dataAscii)

        val parsedNotFound = NfcEngine.parseApduResponse("00 A4 04 00 00", byteArrayOf(0x6A, 0x82.toByte()))
        assertFalse(parsedNotFound.ok)
        assertEquals("6A82", parsedNotFound.swHex)

        val cc = NfcEngine.decodeCapabilityContainer(byteArrayOf(0xE1.toByte(), 0x10, 0x12, 0x00))
        assertTrue(cc.contains("NTAG213"))
        assertTrue(cc.contains("W:open"))
    }

    @Test fun nfcWifiWscAndVcardBuilders() {
        val wsc = NfcEngine.buildWifiWscPayload("KaeruLab", WifiAuthType.WPA2, "secret123")
        // Outer TLV must start with Credential tag 0x100E
        assertEquals(0x10.toByte(), wsc[0])
        assertEquals(0x0E.toByte(), wsc[1])
        val wscHex = BleEngine.toHex(wsc)
        // Must contain SSID tag 10 45 and Network Key tag 10 27
        assertTrue(wscHex.contains("10 45"))
        assertTrue(wscHex.contains("10 27"))

        val vcard = NfcEngine.buildVcardPayload("Ada Lovelace", "+1-555-0199", "ada@kaeru.local", "KaeruOS")
        assertTrue(vcard.startsWith("BEGIN:VCARD"))
        assertTrue(vcard.contains("FN:Ada Lovelace"))
        assertTrue(vcard.contains("ORG:KaeruOS"))
        assertTrue(vcard.endsWith("END:VCARD"))
    }

    // ---- QR Studio Builders & Multi-EC Encoder ----

    @Test fun qrPayloadBuildersAndErrorCorrectionLevels() {
        val wifi = QrEncoder.buildWifiPayload("My;Net:1", WifiAuthType.WPA3, "p@ss;1", hidden = true)
        assertEquals("WIFI:T:SAE;S:My\\;Net\\:1;P:p@ss\\;1;H:true;;", wifi)

        val geo = QrEncoder.buildGeoPayload("35.6762", "139.6503", "Tokyo Lab")
        assertEquals("geo:35.6762,139.6503?q=35.6762,139.6503(Tokyo%20Lab)", geo)

        val totp = QrEncoder.buildTotpPayload("KaeruOS", "op@local", "jbsw y3dp-ehpk 3pxp")
        assertTrue(totp.startsWith("otpauth://totp/KaeruOS:op%40local?secret=JBSWY3DPEHPK3PXP&issuer=KaeruOS"))

        // Encode across all 4 EC levels (L, M, Q, H)
        for (ec in QrEcLevel.entries) {
            val mat = QrEncoder.encode(wifi, ec)
            assertNotNull("QR encode failed for EC ${ec.name}", mat)
            assertTrue("QR size >= 21", mat!!.size >= 21)
            assertEquals(mat.size * mat.size, mat.modules.size)
        }
        // Higher EC level requires >= version size than L for a medium payload
        val medium = "https://kaeruos.local/diagnostics/device/report?id=99887766554433221100"
        val mL = QrEncoder.encode(medium, QrEcLevel.L)!!
        val mH = QrEncoder.encode(medium, QrEcLevel.H)!!
        assertTrue("EC H matrix should be >= EC L matrix", mH.size >= mL.size)
    }

    // ---- Flipper .sub Signal Parser ----

    @Test fun flipperSubParserHandlesKeyAndRawFiles() {
        val keySub = """
            Filetype: Flipper SubGhz Key File
            Version: 1
            Frequency: 433920000
            Preset: FuriHalSubGhzPresetOok650Async
            Protocol: Princeton
            Bit: 24
            Key: 00 00 00 00 00 55 AA 01
            TE: 350
        """.trimIndent()
        val s1 = FlipperVault.parseFlipperSub("gate.sub", keySub)
        assertEquals(433_920_000L, s1.frequencyHz)
        assertEquals("433.92 MHz", s1.frequencyMhzLabel())
        assertEquals("Ook650Async", s1.preset)
        assertEquals("Princeton", s1.protocol)
        assertEquals(24, s1.bits)
        assertEquals(350, s1.teUs)
        assertEquals("00 00 00 00 00 55 AA 01", s1.keyHex)

        val rawSub = """
            Filetype: Flipper SubGhz RAW File
            Version: 1
            Frequency: 315000000
            Preset: FuriHalSubGhzPreset2FSKDev238Async
            Protocol: RAW
            RAW_Data: 500 -500 1000 -250 750 -1500
        """.trimIndent()
        val s2 = FlipperVault.parseFlipperSub("raw_fob.sub", rawSub)
        assertEquals(6, s2.rawSampleCount)
        assertEquals(3, s2.rawPositiveCount)
        assertEquals(3, s2.rawNegativeCount)
        assertEquals(250, s2.rawMinPulseUs)
        assertEquals(1500, s2.rawMaxPulseUs)
        assertEquals(4.5, s2.rawTotalDurationMs, 0.01)
    }

    // ---- UART Hex TX Parser & Hex Dump ----

    @Test fun uartHexTxParserAndDumpFormatter() {
        assertArrayEquals(
            byteArrayOf(0xAA.toByte(), 0x55, 0x01, 0x0D, 0x0A),
            UartEngine.parseHexTx("AA 55 01 0D 0A"),
        )
        assertArrayEquals(
            byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            UartEngine.parseHexTx("0xDE, 0xAD, 0xBE, 0xEF"),
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x02, 0x03),
            UartEngine.parseHexTx("010203"),
        )
        assertNull(UartEngine.parseHexTx("ZZ 11"))
        assertNull(UartEngine.parseHexTx("123"))
        assertNull(UartEngine.parseHexTx("   "))

        val dump = UartEngine.formatHexDump(byteArrayOf(0x41, 0x42, 0x00), "RX")
        assertTrue(dump.contains("[RX] 41 42 00"))
        assertTrue(dump.contains("|AB.|"))
    }
}
