// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnomalyWatchAndKcaseTest {

    @Test
    fun detectsEvilTwinSecurityDowngradeAndHiddenRogueAp() {
        val baseline = SiteBaseline.Snapshot(
            site = "hq",
            wifi = listOf(
                SiteBaseline.WifiEntry("AA:00:00:00:00:01", "CorpNet", "5 GHz", 36, -50, "WPA3", false),
                SiteBaseline.WifiEntry("AA:00:00:00:00:02", "OpsNet", "5 GHz", 149, -60, "WPA2", false),
            ),
            ble = listOf(
                SiteBaseline.BleEntry("11:11:11:11:11:11", "TrustedWatch", -65, 5),
            ),
        )
        val liveWifi = listOf(
            // Known AP downgraded WPA2 -> OPEN
            SiteBaseline.WifiEntry("AA:00:00:00:00:02", "OpsNet", "5 GHz", 149, -58, "OPEN", false),
            // Evil Twin: same SSID as CorpNet, new BSSID, weaker security
            SiteBaseline.WifiEntry("FE:ED:FA:CE:00:01", "CorpNet", "2.4 GHz", 6, -40, "OPEN", false),
            // New hidden AP
            SiteBaseline.WifiEntry("DE:AD:00:00:00:99", "", "2.4 GHz", 11, -72, "WPA2", true),
            // Unknown rogue BSSID with new SSID
            SiteBaseline.WifiEntry("BA:AD:00:00:00:77", "FreeAirport", "2.4 GHz", 1, -55, "OPEN", false),
        )
        val report = SiteBaseline.watch(
            baseline = baseline,
            currentWifi = liveWifi,
            currentBle = emptyList(),
            generatedAtUtc = "2026-12-30T12:00:00Z",
        )

        assertFalse(report.clean)
        val evil = report.alerts.firstOrNull { it.kind == SiteBaseline.AlertKind.ROGUE_AP }
        assertTrue("Expected Evil Twin alert", evil != null)
        assertTrue("Evil Twin should note downgrade", evil!!.summary.contains("DOWNGRADE"))
        assertEquals(SiteBaseline.Severity.HIGH, evil.severity)
        assertTrue(report.alerts.any { it.kind == SiteBaseline.AlertKind.SECURITY_DOWNGRADE })
        assertTrue(report.alerts.any { it.kind == SiteBaseline.AlertKind.HIDDEN_SSID })
        assertTrue(report.alerts.any { it.kind == SiteBaseline.AlertKind.NEW_AP })
    }

    @Test
    fun detectsPersistentBleTrackerAcrossDistinctWindows() {
        val fp = SiteBaseline.bleFingerprint("TagX", listOf("0000FEED"), "Tile Tracker (0xFEED)")
        val sightings = listOf(
            // Same tracker seen with rotating MAC across 3 distinct location windows
            SiteBaseline.BleWindowSighting("AA:11:11:11:11:01", "TagX", fp, -70, "loc-home", 1_000L),
            SiteBaseline.BleWindowSighting("AA:11:11:11:11:02", "TagX", fp, -64, "loc-cafe", 400_000L),
            SiteBaseline.BleWindowSighting("AA:11:11:11:11:03", "TagX", fp, -59, "loc-office", 900_000L),
            // Seen 3 times in the SAME window -> must NOT trigger
            SiteBaseline.BleWindowSighting("BB:22:22:22:22:01", "Passerby", "", -78, "loc-cafe", 401_000L),
            SiteBaseline.BleWindowSighting("BB:22:22:22:22:01", "Passerby", "", -77, "loc-cafe", 402_000L),
            SiteBaseline.BleWindowSighting("BB:22:22:22:22:01", "Passerby", "", -76, "loc-cafe", 403_000L),
            // Seen in 3 time buckets by MAC (no explicit windowId) -> MUST trigger
            SiteBaseline.BleWindowSighting("CC:33:33:33:33:01", "", "", -62, "", 1_000L),
            SiteBaseline.BleWindowSighting("CC:33:33:33:33:01", "", "", -60, "", 301_000L),
            SiteBaseline.BleWindowSighting("CC:33:33:33:33:01", "", "", -58, "", 601_000L),
            // Baseline-known watch -> must NOT trigger
            SiteBaseline.BleWindowSighting("11:11:11:11:11:11", "OwnWatch", "", -60, "loc-home", 1_000L),
            SiteBaseline.BleWindowSighting("11:11:11:11:11:11", "OwnWatch", "", -60, "loc-cafe", 400_000L),
            SiteBaseline.BleWindowSighting("11:11:11:11:11:11", "OwnWatch", "", -60, "loc-office", 900_000L),
        )
        val baseline = SiteBaseline.Snapshot(
            site = "route",
            wifi = emptyList(),
            ble = listOf(SiteBaseline.BleEntry("11:11:11:11:11:11", "OwnWatch", -60, 10)),
        )
        val report = SiteBaseline.watch(
            baseline = baseline,
            currentWifi = emptyList(),
            currentBle = emptyList(),
            bleSightings = sightings,
            minTrackerWindows = 3,
            windowDurationMs = 300_000L,
            generatedAtUtc = "2026-12-30T12:15:00Z",
        )
        assertEquals(2, report.persistentTrackers.size)
        assertTrue(report.alerts.count { it.kind == SiteBaseline.AlertKind.PERSISTENT_TRACKER } == 2)
        assertTrue(report.persistentTrackers.any { it.windowCount == 3 && it.address == "AA:11:11:11:11:03" })
        assertTrue(report.persistentTrackers.any { it.windowCount == 3 && it.address == "CC:33:33:33:33:01" })

        val json = SiteBaseline.anomalyReportToJson(report)
        assertTrue(json.contains("\"persistent_trackers\": ["))
        assertTrue(json.contains("PERSISTENT_TRACKER"))
    }

    @Test
    fun kcaseAnomalyReportRoundTripAndTamperRejection() {
        val report = SiteBaseline.AnomalyReport(
            site = "field-alpha",
            generatedAtUtc = "2026-12-30T12:30:00Z",
            baselineWifiCount = 4,
            baselineBleCount = 2,
            alerts = listOf(
                SiteBaseline.DiffAlert(
                    SiteBaseline.AlertKind.ROGUE_AP,
                    SiteBaseline.Severity.HIGH,
                    "FE:ED:FA:CE:00:01",
                    "Evil-twin candidate: 'CorpNet'",
                ),
            ),
            persistentTrackers = emptyList(),
        )
        val pass = "strong-field-pass".toCharArray()
        val blob = KcaseExporter.packAnomalyReport(report, pass, caseId = "case-recon-1", iterations = 1000)
        assertTrue(blob.copyOfRange(0, 8).contentEquals(KcaseExporter.MAGIC))

        val unpacked = KcaseExporter.unpackAndVerify(blob, pass, iterations = 1000)
        assertEquals("case-recon-1", unpacked.manifest.caseId)
        assertEquals("2026-12-30T12:30:00Z", unpacked.manifest.createdAt)
        assertEquals(1, unpacked.manifest.items.size)
        val item = unpacked.manifest.items.single()
        assertEquals(KcaseExporter.KIND_RECON_BASELINE, item.kind)
        assertEquals(KcaseExporter.ANOMALIES_PATH, item.path)
        val payload = String(unpacked.files[KcaseExporter.ANOMALIES_PATH]!!, StandardCharsets.UTF_8)
        assertTrue(payload.contains("field-alpha"))
        assertTrue(payload.contains("FE:ED:FA:CE:00:01"))

        // Wrong passphrase must fail closed
        assertThrowsIllegal { KcaseExporter.unpackAndVerify(blob, "wrong".toCharArray(), iterations = 1000) }
        // Empty passphrase must fail closed
        assertThrowsIllegal { KcaseExporter.packAnomalyReport(report, CharArray(0), iterations = 1000) }
        // Flip header byte (AAD-authenticated)
        val badHeader = blob.clone().also { it[10] = (it[10].toInt() xor 0xFF).toByte() }
        assertThrowsIllegal { KcaseExporter.unpackAndVerify(badHeader, pass, iterations = 1000) }
        // Flip ciphertext byte
        val badCt = blob.clone().also { it[blob.lastIndex] = (it[blob.lastIndex].toInt() xor 0x01).toByte() }
        assertThrowsIllegal { KcaseExporter.unpackAndVerify(badCt, pass, iterations = 1000) }
    }

    @Test
    fun kcaseRejectsPathTraversalAndShaMismatch() {
        assertFalse(KcaseExporter.isSafeRelativePath(""))
        assertFalse(KcaseExporter.isSafeRelativePath("../evil.json"))
        assertFalse(KcaseExporter.isSafeRelativePath("/etc/passwd"))
        assertFalse(KcaseExporter.isSafeRelativePath("recon\\anomalies.json"))
        assertFalse(KcaseExporter.isSafeRelativePath("recon/./anomalies.json"))
        assertTrue(KcaseExporter.isSafeRelativePath("recon/anomalies.json"))

        // Path traversal input rejected on pack
        assertThrowsIllegal {
            KcaseExporter.pack(
                caseId = "c1",
                createdAt = "2026-12-30T12:00:00Z",
                origin = "test",
                inputs = listOf(KcaseExporter.CaseBundleInput("recon_baseline", "../escape.json", byteArrayOf(1))),
                passphrase = "pw".toCharArray(),
                iterations = 1000,
            )
        }
        // manifest.json overwrite rejected
        assertThrowsIllegal {
            KcaseExporter.pack(
                caseId = "c1",
                createdAt = "2026-12-30T12:00:00Z",
                origin = "test",
                inputs = listOf(KcaseExporter.CaseBundleInput("recon_baseline", "manifest.json", byteArrayOf(1))),
                passphrase = "pw".toCharArray(),
                iterations = 1000,
            )
        }

        // Valid AES-GCM wrapping a ZIP with mismatched SHA-256 and integer created_at
        val salt = ByteArray(16) { 0x11 }
        val nonce = ByteArray(12) { 0x22 }
        val header = KcaseExporter.MAGIC + salt + nonce
        val badManifest = """{"case_id":"c1","created_at":1735560000,"origin":"linux","items":[{"kind":"recon_baseline","path":"recon/anomalies.json","sha256":"${"0".repeat(64)}"}]}"""
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(badManifest.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("recon/anomalies.json"))
                zos.write("{\"ok\":true}".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            bos.toByteArray()
        }
        val spec = PBEKeySpec("pw".toCharArray(), salt, 1000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        val blob = header + cipher.doFinal(zipBytes)
        assertThrowsIllegal { KcaseExporter.unpackAndVerify(blob, "pw".toCharArray(), iterations = 1000) }
    }

    private fun assertThrowsIllegal(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
