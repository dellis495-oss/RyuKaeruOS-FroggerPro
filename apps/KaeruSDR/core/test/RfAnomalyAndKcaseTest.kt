// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.sdr.core

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RfAnomalyAndKcaseTest {

    @Test
    fun scannerProfilesCoverIsmSubGhzAviationAndEmergency() {
        val categories = SdrPresets.SCANNER_PROFILES.map { it.category }.toSet()
        assertTrue(BandCategory.ISM in categories)
        assertTrue(BandCategory.SUB_GHZ in categories)
        assertTrue(BandCategory.AVIATION in categories)
        assertTrue(BandCategory.EMERGENCY in categories)

        val ism = SdrPresets.SCANNER_PROFILES.first { it.category == BandCategory.ISM }
        assertEquals(listOf("ism433", "ism868", "ism915"), SdrPresets.presetsForProfile(ism).map { it.id })

        val av = SdrPresets.SCANNER_PROFILES.first { it.category == BandCategory.AVIATION }
        val avIds = SdrPresets.presetsForProfile(av).map { it.id }.toSet()
        assertTrue("airband" in avIds && "adsb" in avIds)

        val emg = SdrPresets.SCANNER_PROFILES.first { it.category == BandCategory.EMERGENCY }
        val emgFreqs = SdrPresets.presetsForProfile(emg).map { it.centerHz }.toSet()
        assertTrue(121_500_000L in emgFreqs)
        assertTrue(156_800_000L in emgFreqs)
        assertTrue(162_475_000L in emgFreqs)
        assertTrue(462_625_000L in emgFreqs)
    }

    @Test
    fun medianNoiseFloorAndBurstSpikeDetection() {
        val flat = FloatArray(64) { -80f }
        assertEquals(-80f, RfAnomalyDetector.medianNoiseFloor(flat), 0.01f)

        val det = RfAnomalyDetector(spikeThresholdDb = 15f, cooldownMs = 1_000L, maxEvents = 3)
        // Below threshold (+10 dB) -> ignored
        val weak = flat.clone().also { it[20] = -70f }
        assertTrue(det.analyze(weak, 433_920_000.0, 2_048_000.0, timestampMs = 1_000L, bandId = "ism433").isEmpty())

        // Strong burst (+30 dB) -> detected
        val spike = flat.clone().also { it[20] = -50f }
        val hit1 = det.analyze(spike, 433_920_000.0, 2_048_000.0, timestampMs = 1_200L, bandId = "ism433")
        assertEquals(1, hit1.size)
        assertEquals(-50f, hit1[0].powerDb, 0.01f)
        assertEquals(30f, hit1[0].snrDb, 0.01f)
        assertEquals("ism433", hit1[0].bandId)

        // Within cooldown window -> suppressed
        val hitSuppressed = det.analyze(spike, 433_920_000.0, 2_048_000.0, timestampMs = 1_500L, bandId = "ism433")
        assertTrue(hitSuppressed.isEmpty())

        // After cooldown -> recorded again
        val hit2 = det.analyze(spike, 433_920_000.0, 2_048_000.0, timestampMs = 2_500L, bandId = "ism433")
        assertEquals(1, hit2.size)

        // Trigger maxEvents eviction (3 max)
        val s2 = flat.clone().also { it[40] = -40f }
        det.analyze(s2, 433_920_000.0, 2_048_000.0, timestampMs = 3_000L, bandId = "ism433")
        val s3 = flat.clone().also { it[50] = -35f }
        det.analyze(s3, 433_920_000.0, 2_048_000.0, timestampMs = 4_000L, bandId = "ism433")

        val sum = det.summary()
        assertEquals(3, sum.burstCount)
        assertEquals(-35f, sum.maxPowerDb, 0.01f)
        assertEquals(45f, sum.maxSnrDb, 0.01f)

        val json = det.exportCaptureJson(
            bandId = "ism433",
            bandName = "ISM 433.92",
            centerHz = 433_920_000L,
            sampleRateHz = 2_048_000,
            modulation = "ASK/FSK",
            liveRadio = false,
            binsDb = s3,
            capturedAtUtc = "2026-12-30T13:00:00Z",
        )
        assertTrue(json.contains("\"burst_count\": 3"))
        assertTrue(json.contains("\"source\": \"demo\""))
        assertTrue(json.contains("\"bins_dbfs\": ["))

        det.clear()
        assertEquals(0, det.summary().burstCount)
    }

    @Test
    fun kcaseSdrCaptureRoundTripAndTamperRejection() {
        val det = RfAnomalyDetector(spikeThresholdDb = 12f)
        val bins = FloatArray(32) { -82f }.also { it[10] = -42f }
        det.analyze(bins, 1_090_000_000.0, 2_000_000.0, timestampMs = 5_000L, bandId = "adsb")
        val json = det.exportCaptureJson(
            bandId = "adsb",
            bandName = "ADS-B 1090",
            centerHz = 1_090_000_000L,
            sampleRateHz = 2_000_000,
            modulation = "PPM",
            liveRadio = true,
            binsDb = bins,
            capturedAtUtc = "2026-12-30T13:05:00Z",
        )

        val pass = "sdr-case-pass".toCharArray()
        val blob = SdrKcaseBundle.packCapture(json, pass, caseId = "case-sdr-1", iterations = 1000)
        assertTrue(blob.copyOfRange(0, 8).contentEquals(SdrKcaseBundle.MAGIC))

        val unpacked = SdrKcaseBundle.unpackAndVerify(blob, pass, iterations = 1000)
        assertEquals("case-sdr-1", unpacked.manifest.caseId)
        val item = unpacked.manifest.items.single()
        assertEquals(SdrKcaseBundle.KIND_SDR_CAPTURE, item.kind)
        assertEquals(SdrKcaseBundle.CAPTURE_PATH, item.path)
        assertEquals(json, String(unpacked.files[SdrKcaseBundle.CAPTURE_PATH]!!, StandardCharsets.UTF_8))

        // Wrong passphrase, empty passphrase, header flip, ciphertext flip must all fail closed
        assertThrowsIllegal { SdrKcaseBundle.unpackAndVerify(blob, "wrong".toCharArray(), iterations = 1000) }
        assertThrowsIllegal { SdrKcaseBundle.packCapture(json, CharArray(0), iterations = 1000) }
        assertThrowsIllegal {
            SdrKcaseBundle.unpackAndVerify(
                blob.clone().also { it[12] = (it[12].toInt() xor 0xAA).toByte() },
                pass,
                iterations = 1000,
            )
        }
        assertThrowsIllegal {
            SdrKcaseBundle.unpackAndVerify(
                blob.clone().also { it[blob.lastIndex] = (it[blob.lastIndex].toInt() xor 0x01).toByte() },
                pass,
                iterations = 1000,
            )
        }
    }

    @Test
    fun kcaseRejectsTraversalAndMismatchAndAcceptsLinuxEpochManifest() {
        assertFalse(SdrKcaseBundle.isSafeRelativePath("../evil.json"))
        assertFalse(SdrKcaseBundle.isSafeRelativePath("/etc/passwd"))
        assertFalse(SdrKcaseBundle.isSafeRelativePath("sdr\\capture.json"))
        assertTrue(SdrKcaseBundle.isSafeRelativePath("sdr/capture.json"))

        assertThrowsIllegal {
            SdrKcaseBundle.pack(
                caseId = "c1",
                createdAt = "2026-12-30T13:00:00Z",
                origin = "test",
                inputs = listOf(SdrKcaseBundle.CaseBundleInput("sdr_capture", "../bad.json", byteArrayOf(1))),
                passphrase = "pw".toCharArray(),
                iterations = 1000,
            )
        }
        assertThrowsIllegal {
            SdrKcaseBundle.pack(
                caseId = "c1",
                createdAt = "2026-12-30T13:00:00Z",
                origin = "test",
                inputs = listOf(SdrKcaseBundle.CaseBundleInput("sdr_capture", "manifest.json", byteArrayOf(1))),
                passphrase = "pw".toCharArray(),
                iterations = 1000,
            )
        }

        val payload = "{\"ok\":true}".toByteArray(StandardCharsets.UTF_8)
        val goodSha = SdrKcaseBundle.sha256Hex(payload)

        // Linux-style integer created_at with matching SHA-256 must verify cleanly
        val validLinuxBlob = wrapZipKcase(
            """{"case_id":"lin-1","created_at":1735563600,"origin":"linux","items":[{"kind":"sdr_capture","path":"sdr/capture.json","sha256":"$goodSha"}]}""",
            "sdr/capture.json",
            payload,
            "pw",
        )
        val unpacked = SdrKcaseBundle.unpackAndVerify(validLinuxBlob, "pw".toCharArray(), iterations = 1000)
        assertEquals("lin-1", unpacked.manifest.caseId)
        assertEquals("1735563600", unpacked.manifest.createdAt)

        // Mismatched SHA-256 must fail closed
        val badShaBlob = wrapZipKcase(
            """{"case_id":"lin-2","created_at":1735563600,"origin":"linux","items":[{"kind":"sdr_capture","path":"sdr/capture.json","sha256":"${"f".repeat(64)}"}]}""",
            "sdr/capture.json",
            payload,
            "pw",
        )
        assertThrowsIllegal { SdrKcaseBundle.unpackAndVerify(badShaBlob, "pw".toCharArray(), iterations = 1000) }
    }

    private fun wrapZipKcase(manifest: String, entryPath: String, content: ByteArray, pass: String): ByteArray {
        val salt = ByteArray(16) { 0x33 }
        val nonce = ByteArray(12) { 0x44 }
        val header = SdrKcaseBundle.MAGIC + salt + nonce
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(entryPath))
                zos.write(content)
                zos.closeEntry()
            }
            bos.toByteArray()
        }
        val spec = PBEKeySpec(pass.toCharArray(), salt, 1000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        return header + cipher.doFinal(zipBytes)
    }

    private fun assertThrowsIllegal(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun replaySpectrumCsvJsonAndSafety() {
        val csv = """
            2026-12-30, 16:00:00, 433000000, 434000000, 250000, 100, -80.0, -79.0, -80.0, -81.0
            2026-12-30, 16:00:01, 433000000, 434000000, 250000, 100, -80.0, -50.0, -80.0, -81.0
            2026-12-30, 16:00:02, 433000000, 434000000, 250000, 100, -80.0, -52.0, -80.0, -81.0
            2026-12-30, 16:00:03, 433000000, 434000000, 250000, 100, -80.0, -79.0, -80.0, -81.0
        """.trimIndent()
        val sumCsv = RfAnomalyDetector.replaySpectrum(csv, occupancyAboveFloorDb = 10f, spikeThresholdDb = 15f)
        assertEquals(4, sumCsv.frameCount)
        assertEquals(4, sumCsv.binCount)
        assertEquals(1, sumCsv.busiestBinIndex)
        assertEquals(-50f, sumCsv.maxPeakDb, 0.01f)
        assertEquals(50f, sumCsv.maxOccupancyPct, 0.01f)
        assertTrue(sumCsv.anomalies.isNotEmpty())

        val json = """
            {"frames":[
              {"timestamp_utc":"2026-12-30T16:00:00Z","center_hz":433920000,"sample_rate_hz":2048000,"bins_db":[-82.0,-81.0,-82.0,-80.0]},
              {"timestamp_utc":"2026-12-30T16:00:01Z","center_hz":433920000,"sample_rate_hz":2048000,"bins_db":[-82.0,-45.0,-82.0,-80.0]}
            ]}
        """.trimIndent()
        val sumJson = RfAnomalyDetector.replaySpectrum(json, spikeThresholdDb = 15f)
        assertEquals(2, sumJson.frameCount)
        assertEquals(-45f, sumJson.maxPeakDb, 0.01f)
        assertEquals(1, sumJson.busiestBinIndex)

        assertThrowsIllegal { RfAnomalyDetector.parseReplayFrames("") }
        assertThrowsIllegal { RfAnomalyDetector.parseReplayFrames("not valid replay data") }
    }
}
