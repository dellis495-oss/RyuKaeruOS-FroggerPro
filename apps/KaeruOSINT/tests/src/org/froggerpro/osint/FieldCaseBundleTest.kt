// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FieldCaseBundleTest {
    @Test
    fun packUnpackAndVerifyRoundTrip() {
        val inputs = listOf(
            CaseBundleInput("osint", "osint/target.json", """{"host":"example.org"}""".toByteArray()),
            CaseBundleInput("camera_receipt", "camera/ev-1.receipt.json", """{"id":"ev-1"}""".toByteArray(), lat = 37.7749, lon = -122.4194),
            CaseBundleInput("voice_note", "voice/memo.md", "# Memo\nAll clear.".toByteArray()),
        )
        val blob = FieldCaseBundle.pack(
            caseId = "case-001",
            createdAt = "2026-12-30T00:00:00Z",
            origin = "android",
            inputs = inputs,
            passphrase = "field-case-pass".toCharArray(),
            iterations = 1000,
        )
        assertTrue(blob.copyOfRange(0, 8).contentEquals(FieldCaseBundle.MAGIC))

        val unpacked = FieldCaseBundle.unpackAndVerify(blob, "field-case-pass".toCharArray(), iterations = 1000)
        assertEquals("case-001", unpacked.manifest.caseId)
        assertEquals("android", unpacked.manifest.origin)
        assertEquals(3, unpacked.manifest.items.size)
        assertEquals(37.7749, unpacked.manifest.items[1].lat!!, 1e-6)
        assertArrayEquals(inputs[2].content, unpacked.files["voice/memo.md"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun wrongPassphraseRejected() {
        val blob = FieldCaseBundle.pack(
            "case-002", "2026-12-30T00:00:00Z", "android",
            listOf(CaseBundleInput("osint", "a.txt", "data".toByteArray())),
            "right-pass".toCharArray(), iterations = 1000,
        )
        FieldCaseBundle.unpackAndVerify(blob, "wrong-pass".toCharArray(), iterations = 1000)
    }

    @Test
    fun rejectsTraversalAndTamperedManifestSha() {
        assertFalse(FieldCaseBundle.isSafeRelativePath("../evil.txt"))
        assertFalse(FieldCaseBundle.isSafeRelativePath("/etc/passwd"))
        assertFalse(FieldCaseBundle.isSafeRelativePath("a\\b.txt"))
        assertTrue(FieldCaseBundle.isSafeRelativePath("recon/baseline.json"))

        // Build a valid AES-GCM KCASE1 wrapping a ZIP with mismatched SHA-256 in manifest.json
        val salt = ByteArray(16) { 1 }
        val nonce = ByteArray(12) { 2 }
        val header = FieldCaseBundle.MAGIC + salt + nonce
        val badManifest = """{"case_id":"c","created_at":"t","origin":"linux","items":[{"kind":"osint","path":"x.txt","sha256":"${"0".repeat(64)}"}]}"""
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(badManifest.toByteArray()); zos.closeEntry()
                zos.putNextEntry(ZipEntry("x.txt")); zos.write("real".toByteArray()); zos.closeEntry()
            }
            bos.toByteArray()
        }
        val spec = PBEKeySpec("pw".toCharArray(), salt, 1000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(header)
        }
        val blob = header + cipher.doFinal(zipBytes)
        var failed = false
        try {
            FieldCaseBundle.unpackAndVerify(blob, "pw".toCharArray(), iterations = 1000)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue("must reject sha256 mismatch", failed)
    }

    @Test
    fun mbTilesSlippyCoords() {
        val ref = MbTilesRef.fromLatLon("sf.mbtiles", 37.7749, -122.4194, 12)
        assertEquals(655, ref.tileX)
        assertEquals(1583, ref.tileY)
    }

    @Test
    fun fieldCaseHelperExportImportAndWipe() {
        assertEquals("case-evil.kcase", FieldCaseHelper.defaultFileName("../case/evil"))
        val inputs = FieldCaseHelper.buildExportInputs(
            notes = "Target observed at port 443.",
            target = "example.org",
            createdAtIso = "2026-12-30T12:00:00Z",
        )
        assertEquals(2, inputs.size)
        val extra = inputs + CaseBundleInput("voice_note", "voice/note.bin", byteArrayOf(0, 1, 2, 3))
        val blob = FieldCaseBundle.pack(
            caseId = "case-helper-1",
            createdAt = "2026-12-30T12:00:00Z",
            origin = "android",
            inputs = extra,
            passphrase = "helper-test-pass".toCharArray(),
            iterations = 1000,
        )
        val unpacked = FieldCaseBundle.unpackAndVerify(blob, "helper-test-pass".toCharArray(), iterations = 1000)
        val osintItems = FieldCaseHelper.extractOsintItems(unpacked)
        assertEquals(2, osintItems.size)
        val formatted = FieldCaseHelper.formatOsintImport(unpacked)
        assertTrue(formatted.contains("Imported .kcase: case-helper-1"))
        assertTrue(formatted.contains("Target observed at port 443."))
        assertTrue(formatted.contains("example.org"))
        FieldCaseHelper.wipeBundle(unpacked)
        assertTrue(unpacked.files.values.all { bytes -> bytes.all { it == 0.toByte() } })
    }

    @Test(expected = IllegalArgumentException::class)
    fun readBoundedRejectsOversizedStream() {
        FieldCaseHelper.readBounded(ByteArrayInputStream(ByteArray(32)), maxBytes = 16)
    }

    @Test
    fun acceptsNumericCreatedAtFromLinuxCasebook() {
        val manifestJson = """{"case_id":"linux-01","created_at":1798648000,"origin":"linux","items":[{"kind":"osint","path":"osint/note.txt","sha256":"${"a".repeat(64)}"}]}"""
        val m = FieldCaseBundle.decodeManifest(manifestJson)
        assertEquals("linux-01", m.caseId)
        assertEquals("1798648000", m.createdAt)
        assertEquals("linux", m.origin)
        assertEquals(1, m.items.size)
    }
}
