// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private fun expectThrows(msg: String, block: () -> Unit) {
    var threw = false
    try {
        block()
    } catch (_: Exception) {
        threw = true
    }
    check(threw) { msg }
}

fun main() {
    // 1. Build clean and dirty JPEG samples
    val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
    val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x4A, 0x46)
    val app1Exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x06, 0x45, 0x78, 0x69, 0x66)
    val app2Icc = byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0x00, 0x04, 0x49, 0x43)
    val app13Iptc = byteArrayOf(0xFF.toByte(), 0xED.toByte(), 0x00, 0x04, 0x50, 0x53)
    val com = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x04, 0x41, 0x42)
    val sos = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0x11, 0x22, 0x33, 0xFF.toByte(), 0xD9.toByte())

    val dirtyJpeg = soi + app0 + app1Exif + app2Icc + app13Iptc + com + sos
    val dirtyAudit = ForensicCustody.inspectJpegMetadata(dirtyJpeg)
    check(dirtyAudit.isValidJpeg)
    check(!dirtyAudit.exifScrubbed)
    check(dirtyAudit.foundSegments == listOf("APP1", "APP13", "COM")) { "Unexpected segments: ${dirtyAudit.foundSegments}" }

    val cleanJpeg = ForensicCustody.stripAndVerifyJpeg(dirtyJpeg)
        ?: error("stripAndVerifyJpeg returned null for valid JPEG")
    val cleanAudit = ForensicCustody.inspectJpegMetadata(cleanJpeg)
    check(cleanAudit.isValidJpeg && cleanAudit.exifScrubbed && cleanAudit.foundSegments.isEmpty())

    // Fail-closed on non-JPEG and truncated/malformed JPEGs
    val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val pngAudit = ForensicCustody.inspectJpegMetadata(pngBytes)
    check(!pngAudit.isValidJpeg && !pngAudit.exifScrubbed && pngAudit.error != null)

    val truncatedSeg = soi + byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0x00, 0x20, 0x01, 0x02)
    val truncAudit = ForensicCustody.inspectJpegMetadata(truncatedSeg)
    check(!truncAudit.isValidJpeg && !truncAudit.exifScrubbed)

    val noSos = soi + app0
    val noSosAudit = ForensicCustody.inspectJpegMetadata(noSos)
    check(!noSosAudit.isValidJpeg && !noSosAudit.exifScrubbed)

    check(ForensicCustody.stripAndVerifyJpeg(pngBytes) == null)

    // APP1 orientation-only segment must also be detected by strict inspectJpegMetadata
    val withOrient = CameraMath.withOrientation(cleanJpeg, 6)
    val orientAudit = ForensicCustody.inspectJpegMetadata(withOrient)
    check(orientAudit.isValidJpeg && !orientAudit.exifScrubbed && orientAudit.foundSegments == listOf("APP1"))

    // 2. Canonical custody receipt generation, sorted keys, parsing, and HMAC verification
    val hmacKey = "custody-seal-key-0123456789".toByteArray(StandardCharsets.UTF_8)
    val wrongKey = "wrong-seal-key-987654321000".toByteArray(StandardCharsets.UTF_8)
    val ts = "2026-12-30T16:30:00Z"
    val receipt = ForensicCustody.generateReceipt(
        captureBytes = cleanJpeg,
        mediaType = "image/jpeg",
        timestampUtc = ts,
        lens = "1×",
        note = "gate \"north\"\nline2",
        hmacKey = hmacKey,
    )
    check(receipt.exifScrubbed)
    check(receipt.byteLength == cleanJpeg.size)
    check(receipt.captureSha256 == ForensicCustody.sha256Hex(cleanJpeg))
    check(receipt.hmacSha256 != null && receipt.hmacSha256.length == 64)

    val json = receipt.toCanonicalJson()
    // Verify compact sorted key order
    val keysOrder = listOf(
        "\"byte_length\"",
        "\"capture_sha256\"",
        "\"exif_scrubbed\"",
        "\"hmac_sha256\"",
        "\"lens\"",
        "\"media_type\"",
        "\"note\"",
        "\"timestamp_utc\"",
    )
    var lastIdx = -1
    for (k in keysOrder) {
        val idx = json.indexOf(k)
        check(idx > lastIdx) { "Canonical JSON keys out of order at $k: $json" }
        lastIdx = idx
    }
    check(!json.contains("\n") && !json.contains(": ")) { "Canonical JSON must be compact: $json" }

    // Round-trip parse and verify
    val parsed = ForensicCustody.parseReceiptJson(json)
    check(parsed == receipt) { "Receipt JSON round-trip mismatch: $parsed vs $receipt" }

    val okRes = ForensicCustody.verifyReceipt(parsed, cleanJpeg, hmacKey = hmacKey, requireSeal = true)
    check(okRes.valid && okRes.hashMatches && okRes.lengthMatches && okRes.exifAuditPassed && okRes.sealChecked && okRes.sealValid == true)

    // Wrong HMAC key fails closed
    val badKeyRes = ForensicCustody.verifyReceipt(parsed, cleanJpeg, hmacKey = wrongKey)
    check(!badKeyRes.valid && badKeyRes.sealChecked && badKeyRes.sealValid == false)

    // Missing seal fails closed when key supplied or requireSeal=true
    val unsigned = ForensicCustody.generateReceipt(cleanJpeg, timestampUtc = ts)
    check(unsigned.hmacSha256 == null)
    check(ForensicCustody.verifyReceipt(unsigned, cleanJpeg).valid)
    check(!ForensicCustody.verifyReceipt(unsigned, cleanJpeg, hmacKey = hmacKey).valid)
    check(!ForensicCustody.verifyReceipt(unsigned, cleanJpeg, requireSeal = true).valid)

    // Tampered capture bytes fail hash verification
    val mutated = cleanJpeg.copyOf().also { it[it.lastIndex - 2] = (it[it.lastIndex - 2].toInt() xor 0x01).toByte() }
    val hashFail = ForensicCustody.verifyReceipt(parsed, mutated, hmacKey = hmacKey)
    check(!hashFail.valid && !hashFail.hashMatches)

    // Receipt falsely claiming exif_scrubbed=true on dirty JPEG must fail closed
    val dirtyReceipt = ForensicCustody.generateReceipt(dirtyJpeg, timestampUtc = ts)
    check(!dirtyReceipt.exifScrubbed)
    val forgedCleanReceipt = dirtyReceipt.copy(exifScrubbed = true)
    val forgedRes = ForensicCustody.verifyReceipt(forgedCleanReceipt, dirtyJpeg)
    check(!forgedRes.valid && !forgedRes.exifAuditPassed)

    // Receipt falsely claiming exif_scrubbed=true on non-JPEG must fail closed
    val nonJpegForged = ForensicCustody.generateReceipt(pngBytes, mediaType = "image/jpeg", timestampUtc = ts)
    check(!nonJpegForged.exifScrubbed)
    val nonJpegRes = ForensicCustody.verifyReceipt(nonJpegForged.copy(exifScrubbed = true), pngBytes)
    check(!nonJpegRes.valid && !nonJpegRes.exifAuditPassed)

    // Non-UTC timestamp rejected
    expectThrows("non-UTC timestamp must throw") {
        ForensicCustody.generateReceipt(cleanJpeg, timestampUtc = "2026-12-30T16:30:00+02:00")
    }

    // 3. FieldCaseBundle-compatible .kcase pack/unpack/verify
    val pw = "forensic-passphrase-123".toCharArray()
    val blob = CameraCaseBundle.packCapture(
        caseId = "case-cam-001",
        photoBytes = cleanJpeg,
        receipt = receipt,
        passphrase = pw,
        iterations = 1_000,
    )
    check(blob.size > CameraCaseBundle.HEADER_LEN + 16)
    check(blob.copyOfRange(0, 8).contentEquals(CameraCaseBundle.MAGIC))

    val unpacked = CameraCaseBundle.unpackAndVerify(blob, pw, iterations = 1_000)
    check(unpacked.manifest.caseId == "case-cam-001")
    check(unpacked.manifest.origin == "android-camera")
    check(unpacked.manifest.items.size == 2)
    check(unpacked.manifest.items.all { it.kind == "camera_receipt" })
    val outPhoto = unpacked.files["camera/photo.jpg"] ?: error("missing photo in .kcase")
    val outReceiptBytes = unpacked.files["camera/receipt.json"] ?: error("missing receipt in .kcase")
    check(outPhoto.contentEquals(cleanJpeg))
    val outReceipt = ForensicCustody.parseReceiptJson(String(outReceiptBytes, StandardCharsets.UTF_8))
    check(ForensicCustody.verifyReceipt(outReceipt, outPhoto, hmacKey = hmacKey, requireSeal = true).valid)

    // Wrong passphrase rejected
    expectThrows("wrong passphrase must fail") {
        CameraCaseBundle.unpackAndVerify(blob, "wrong-pass".toCharArray(), iterations = 1_000)
    }

    // Tampered header (AAD) rejected
    val badHeader = blob.copyOf().also { it[10] = (it[10].toInt() xor 0xFF).toByte() }
    expectThrows("tampered AAD header must fail") {
        CameraCaseBundle.unpackAndVerify(badHeader, pw, iterations = 1_000)
    }

    // Tampered ciphertext rejected
    val badCt = blob.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x55).toByte() }
    expectThrows("tampered ciphertext must fail") {
        CameraCaseBundle.unpackAndVerify(badCt, pw, iterations = 1_000)
    }

    // Path traversal & unsafe paths rejected
    check(!CameraCaseBundle.isSafeRelativePath("../evil.jpg"))
    check(!CameraCaseBundle.isSafeRelativePath("/etc/passwd"))
    check(!CameraCaseBundle.isSafeRelativePath("camera\\evil.jpg"))
    check(!CameraCaseBundle.isSafeRelativePath("camera/./photo.jpg"))
    check(!CameraCaseBundle.isSafeRelativePath("a\u0000b.jpg"))
    check(CameraCaseBundle.isSafeRelativePath("camera/photo.jpg"))

    expectThrows("path traversal in pack must throw") {
        CameraCaseBundle.pack(
            "c1", ts, "android-camera",
            listOf(CameraCaseInput("camera_receipt", "../escape.jpg", cleanJpeg)),
            pw, iterations = 1_000,
        )
    }
    expectThrows("manifest overwrite in pack must throw") {
        CameraCaseBundle.pack(
            "c1", ts, "android-camera",
            listOf(CameraCaseInput("camera_receipt", "manifest.json", cleanJpeg)),
            pw, iterations = 1_000,
        )
    }

    fun encryptCaseZip(zip: ByteArray, passphrase: CharArray): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val hdr = CameraCaseBundle.MAGIC + salt + nonce
        val spec = PBEKeySpec(passphrase, salt, 1_000, 256)
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(hdr)
            hdr + cipher.doFinal(zip)
        } finally {
            spec.clearPassword()
            k.fill(0)
        }
    }

    // Python-style numeric created_at and SHA-256 mismatch detection in unpack
    val badShaZip = ByteArrayOutputStream().use { bos ->
        ZipOutputStream(bos).use { zos ->
            val badManifest = """{"case_id":"py-case","created_at":1798648200,"origin":"linux","items":[{"kind":"camera_receipt","path":"camera/photo.jpg","sha256":"${"0".repeat(64)}"}]}"""
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(badManifest.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("camera/photo.jpg"))
            zos.write(cleanJpeg)
            zos.closeEntry()
        }
        bos.toByteArray()
    }
    val badShaBlob = encryptCaseZip(badShaZip, pw)
    expectThrows("SHA-256 mismatch in manifest must fail") {
        CameraCaseBundle.unpackAndVerify(badShaBlob, pw, iterations = 1_000)
    }

    // Valid Python-style numeric created_at accepted
    val goodPyZip = ByteArrayOutputStream().use { bos ->
        ZipOutputStream(bos).use { zos ->
            val okManifest = """{"case_id":"py-case","created_at":1798648200,"origin":"linux","items":[{"kind":"camera_receipt","path":"camera/photo.jpg","sha256":"${ForensicCustody.sha256Hex(cleanJpeg)}"}]}"""
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(okManifest.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("camera/photo.jpg"))
            zos.write(cleanJpeg)
            zos.closeEntry()
        }
        bos.toByteArray()
    }
    val goodPyBlob = encryptCaseZip(goodPyZip, pw)
    val pyUnpacked = CameraCaseBundle.unpackAndVerify(goodPyBlob, pw, iterations = 1_000)
    check(pyUnpacked.manifest.caseId == "py-case")
    check(pyUnpacked.manifest.origin == "linux")
    check(pyUnpacked.manifest.createdAt.endsWith("Z"))

    // Crafted ZIP traversal entry inside valid AES-GCM .kcase must fail closed
    val evilZip = ByteArrayOutputStream().use { bos ->
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write("""{"case_id":"evil","created_at":1,"origin":"linux","items":[]}""".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("../evil.txt"))
            zos.write("x".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        bos.toByteArray()
    }
    val evilBlob = encryptCaseZip(evilZip, pw)
    expectThrows("ZIP path traversal must fail") {
        CameraCaseBundle.unpackAndVerify(evilBlob, pw, iterations = 1_000)
    }

    // Zeroize password test buffer
    pw.fill('\u0000')

    // Privacy audit & pre/post scrub diff (TIFF GPS IFD pointer 0x8825, XMP, ICC, COM, SOF0)
    val tiff = byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0)
    val ifd0 = byteArrayOf(1, 0, 0x25, 0x88.toByte(), 4, 0, 1, 0, 0, 0, 26, 0, 0, 0, 0, 0, 0, 0)
    val exifPayload = "Exif\u0000\u0000".toByteArray(StandardCharsets.US_ASCII) + tiff + ifd0 + "SECRET_GPS".toByteArray(StandardCharsets.US_ASCII)
    val xmpPayload = "http://ns.adobe.com/xap/1.0/\u0000<xmp/>".toByteArray(StandardCharsets.US_ASCII)
    val iccPayload = "ICC_PROFILE\u0000\u0001\u0001ok".toByteArray(StandardCharsets.US_ASCII)
    val comPayload = "Serial=99".toByteArray(StandardCharsets.US_ASCII)
    val sof0Payload = byteArrayOf(8, 0, 48, 0, 64, 3, 1, 0x11, 0, 2, 0x11, 1, 3, 0x11, 1)
    fun seg(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) + payload
    }
    val beforeGps = ByteArrayOutputStream().use { bos ->
        bos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        bos.write(seg(0xE1, exifPayload))
        bos.write(seg(0xE1, xmpPayload))
        bos.write(seg(0xE2, iccPayload))
        bos.write(seg(0xFE, comPayload))
        bos.write(seg(0xC0, sof0Payload))
        bos.write(seg(0xDA, byteArrayOf(1, 1, 0, 0, 0x3F, 0)))
        bos.write(byteArrayOf(0, 1, 2, 0xFF.toByte(), 0xD9.toByte()))
        bos.toByteArray()
    }
    val auditBefore = ForensicCustody.auditJpegPrivacy(beforeGps)
    check(auditBefore.isValidJpeg && auditBefore.width == 64 && auditBefore.height == 48)
    check(auditBefore.hasExif && auditBefore.hasXmp && auditBefore.hasGpsTag && auditBefore.hasIcc && auditBefore.hasComment)
    check(!auditBefore.privacyClean)
    check(!auditBefore.toString().contains("SECRET_GPS"))

    val afterGps = ForensicCustody.stripAndVerifyJpeg(beforeGps) ?: error("stripAndVerifyJpeg failed")
    val diffClean = ForensicCustody.privacyScrubDiff(beforeGps, afterGps)
    check(diffClean.verdict == "CLEAN")
    check(diffClean.gpsTagRemoved)
    check(diffClean.dimensionsPreserved)
    check(diffClean.remainingSensitive.isEmpty())
    check(diffClean.bytesRemoved > 0)
    check(diffClean.after.hasIcc)

    check(ForensicCustody.privacyScrubDiff(beforeGps, beforeGps).verdict == "SENSITIVE_REMAINING")
    check(ForensicCustody.privacyScrubDiff("nope".toByteArray(), afterGps).verdict == "INVALID_INPUT")

    // Redaction chain-of-custody provenance linking (backwards-compatible optional fields)
    val origSha = ForensicCustody.sha256Hex(afterGps)
    val linkKey = "link-key".toByteArray(StandardCharsets.UTF_8)
    val regions = listOf(RedactedRegion(120, 40, 80, 60), RedactedRegion(10, 10, 30, 20))
    val linked = ForensicCustody.generateReceipt(
        captureBytes = afterGps,
        mediaType = "image/jpeg",
        timestampUtc = "2026-12-31T15:00:00Z",
        hmacKey = linkKey,
        sourceSha256 = origSha,
        redactedRegions = regions,
    )
    val linkedJson = linked.toCanonicalJson()
    check(linkedJson.contains("\"redacted_regions\":[{\"h\":20,\"w\":30,\"x\":10,\"y\":10},{\"h\":60,\"w\":80,\"x\":120,\"y\":40}]"))
    check(linkedJson.contains("\"source_sha256\":\"$origSha\""))
    val parsedLinked = ForensicCustody.parseReceiptJson(linkedJson)
    check(ForensicCustody.verifyReceipt(parsedLinked, afterGps, linkKey, requireSeal = true, expectedSourceSha256 = origSha).valid)
    check(!ForensicCustody.verifyReceipt(parsedLinked, afterGps, linkKey, expectedSourceSha256 = "0".repeat(64)).valid)
    // Plain receipt omits optional provenance fields
    val plain = ForensicCustody.generateReceipt(afterGps, timestampUtc = "2026-12-31T15:00:00Z")
    check(!plain.toCanonicalJson().contains("source_sha256") && !plain.toCanonicalJson().contains("redacted_regions"))
}
