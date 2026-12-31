// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin forensic chain-of-custody receipt generator/verifier, JPEG metadata audit,
// and FieldCaseBundle-compatible encrypted .kcase packer/verifier (zero Android/network deps).
package org.froggerpro.camera.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Result of auditing a JPEG byte stream for residual APP1 (Exif/XMP), APP13 (IPTC/Photoshop),
 * or COM (comment) metadata segments. Fail-closed on truncated/malformed/non-JPEG inputs.
 */
data class JpegMetadataAudit(
    val isValidJpeg: Boolean,
    val exifScrubbed: Boolean,
    val foundSegments: List<String>,
    val error: String? = null,
)

data class JpegSegmentInfo(
    val marker: String,
    val name: String,
    val kind: String,
    val bytes: Int,
    val hasGpsTag: Boolean = false,
)

data class JpegPrivacyAudit(
    val isValidJpeg: Boolean,
    val width: Int? = null,
    val height: Int? = null,
    val segments: List<JpegSegmentInfo> = emptyList(),
    val hasExif: Boolean = false,
    val hasXmp: Boolean = false,
    val hasGpsTag: Boolean = false,
    val hasIptc: Boolean = false,
    val hasComment: Boolean = false,
    val hasIcc: Boolean = false,
    val exifScrubbed: Boolean = false,
    val privacyClean: Boolean = false,
    val error: String? = null,
)

data class PrivacyScrubDiff(
    val verdict: String, // "CLEAN" | "SENSITIVE_REMAINING" | "INVALID_INPUT"
    val before: JpegPrivacyAudit,
    val after: JpegPrivacyAudit,
    val removedSegments: List<JpegSegmentInfo>,
    val remainingSensitive: List<JpegSegmentInfo>,
    val bytesRemoved: Int,
    val gpsTagRemoved: Boolean,
    val dimensionsPreserved: Boolean,
)

/**
 * Canonical forensic custody receipt (no GPS, IMEI, or device identifiers).
 * JSON keys are serialized compactly in strict alphabetical order:
 * byte_length, capture_sha256, exif_scrubbed, [hmac_sha256], [lens], media_type, [note], timestamp_utc.
 */
data class RedactedRegion(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    init {
        require(x >= 0 && y >= 0 && w > 0 && h > 0) { "Invalid redacted region bounds: ($x,$y,$w,$h)" }
    }
}

data class CustodyReceipt(
    val timestampUtc: String,
    val captureSha256: String,
    val byteLength: Int,
    val mediaType: String = "image/jpeg",
    val exifScrubbed: Boolean,
    val lens: String? = null,
    val note: String? = null,
    val hmacSha256: String? = null,
    val sourceSha256: String? = null,
    val redactedRegions: List<RedactedRegion>? = null,
) {
    /** Compact, deterministic canonical JSON with alphabetically sorted keys. */
    fun toCanonicalJson(includeSeal: Boolean = true): String = buildString {
        val fields = ArrayList<Pair<String, String>>(10)
        fields.add("byte_length" to byteLength.toString())
        fields.add("capture_sha256" to jsonString(captureSha256.lowercase()))
        fields.add("exif_scrubbed" to exifScrubbed.toString())
        if (includeSeal && hmacSha256 != null) {
            fields.add("hmac_sha256" to jsonString(hmacSha256.lowercase()))
        }
        if (lens != null) {
            fields.add("lens" to jsonString(lens))
        }
        fields.add("media_type" to jsonString(mediaType))
        if (note != null) {
            fields.add("note" to jsonString(note))
        }
        if (!redactedRegions.isNullOrEmpty()) {
            val sortedRegs = redactedRegions.sortedWith(compareBy({ it.y }, { it.x }, { it.h }, { it.w }))
            val regJson = buildString {
                append('[')
                sortedRegs.forEachIndexed { idx, r ->
                    if (idx > 0) append(',')
                    append("{\"h\":").append(r.h)
                    append(",\"w\":").append(r.w)
                    append(",\"x\":").append(r.x)
                    append(",\"y\":").append(r.y)
                    append('}')
                }
                append(']')
            }
            fields.add("redacted_regions" to regJson)
        }
        if (sourceSha256 != null) {
            fields.add("source_sha256" to jsonString(sourceSha256.lowercase()))
        }
        fields.add("timestamp_utc" to jsonString(timestampUtc))
        fields.sortBy { it.first }
        append('{')
        fields.forEachIndexed { idx, (k, v) ->
            if (idx > 0) append(',')
            append(jsonString(k)).append(':').append(v)
        }
        append('}')
    }

    internal companion object {
        fun jsonString(s: String): String = buildString(s.length + 2) {
            append('"')
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }
    }
}

data class ReceiptVerificationResult(
    val valid: Boolean,
    val hashMatches: Boolean,
    val lengthMatches: Boolean,
    val exifAuditPassed: Boolean,
    val sealChecked: Boolean,
    val sealValid: Boolean?,
    val errors: List<String>,
)

object ForensicCustody {
    internal val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
    private const val MARKER_SOI = 0xD8
    private const val MARKER_EOI = 0xD9
    private const val MARKER_SOS = 0xDA
    private const val MARKER_TEM = 0x01
    private const val MARKER_APP1 = 0xE1
    private const val MARKER_APP13 = 0xED
    private const val MARKER_COM = 0xFE

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    fun hmacSha256Hex(key: ByteArray, data: ByteArray): String {
        require(key.isNotEmpty()) { "HMAC key must not be empty" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    /**
     * Inspects JPEG bytes for APP1 (0xFFE1 Exif/XMP), APP13 (0xFFED IPTC/Photoshop), and
     * COM (0xFFFE comment) segments prior to SOS (0xFFDA).
     * Fail-closed: non-JPEG, truncated, or malformed inputs return `isValidJpeg = false, exifScrubbed = false`.
     */
    fun inspectJpegMetadata(bytes: ByteArray): JpegMetadataAudit {
        if (bytes.size < 4) {
            return JpegMetadataAudit(false, false, emptyList(), "Data too short to be a valid JPEG")
        }
        if ((bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != MARKER_SOI) {
            return JpegMetadataAudit(false, false, emptyList(), "Missing JPEG SOI marker (0xFFD8)")
        }
        val found = LinkedHashSet<String>()
        var pos = 2
        while (pos < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                return JpegMetadataAudit(false, false, found.toList(), "Malformed JPEG marker stream at offset $pos")
            }
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= bytes.size) {
                return JpegMetadataAudit(false, false, found.toList(), "Truncated JPEG marker at EOF")
            }
            val marker = bytes[pos].toInt() and 0xFF
            pos++
            if (marker == MARKER_EOI || marker == MARKER_SOS) {
                return JpegMetadataAudit(
                    isValidJpeg = true,
                    exifScrubbed = found.isEmpty(),
                    foundSegments = found.toList(),
                )
            }
            if (marker in 0xD0..0xD7 || marker == MARKER_TEM) {
                continue
            }
            if (pos + 2 > bytes.size) {
                return JpegMetadataAudit(false, false, found.toList(), "Truncated JPEG segment length at offset $pos")
            }
            val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > bytes.size) {
                return JpegMetadataAudit(false, false, found.toList(), "Invalid/truncated JPEG segment length ($segLen) at offset $pos")
            }
            when (marker) {
                MARKER_APP1 -> found.add("APP1")
                MARKER_APP13 -> found.add("APP13")
                MARKER_COM -> found.add("COM")
            }
            pos += segLen
        }
        return JpegMetadataAudit(false, false, found.toList(), "JPEG ended without SOS/EOI marker")
    }

    /**
     * Losslessly strips APP1/APP13/COM metadata segments via [CameraMath.stripJpegMetadata]
     * and re-verifies the output with [inspectJpegMetadata]. Returns null on any failure.
     */
    fun stripAndVerifyJpeg(jpeg: ByteArray): ByteArray? {
        val stripped = CameraMath.stripJpegMetadata(jpeg) ?: return null
        val audit = inspectJpegMetadata(stripped)
        return if (audit.isValidJpeg && audit.exifScrubbed) stripped else null
    }

    /**
     * Checks whether an APP1 Exif payload contains TIFF tag 0x8825 (GPSInfoIFDPointer).
     * Strictly returns a boolean — never extracts, decodes, or logs raw GPS coordinates.
     */
    private fun exifHasGpsIfd(bytes: ByteArray, start: Int, len: Int): Boolean {
        if (len < 14) return false
        if (bytes[start].toInt() != 'E'.code || bytes[start + 1].toInt() != 'x'.code ||
            bytes[start + 2].toInt() != 'i'.code || bytes[start + 3].toInt() != 'f'.code ||
            bytes[start + 4].toInt() != 0 || bytes[start + 5].toInt() != 0
        ) return false
        val tiff = start + 6
        val tiffLen = len - 6
        val littleEndian = when {
            bytes[tiff].toInt() == 'I'.code && bytes[tiff + 1].toInt() == 'I'.code -> true
            bytes[tiff].toInt() == 'M'.code && bytes[tiff + 1].toInt() == 'M'.code -> false
            else -> return false
        }
        fun u16(off: Int): Int {
            val b0 = bytes[tiff + off].toInt() and 0xFF
            val b1 = bytes[tiff + off + 1].toInt() and 0xFF
            return if (littleEndian) b0 or (b1 shl 8) else (b0 shl 8) or b1
        }
        fun u32(off: Int): Long {
            val b0 = bytes[tiff + off].toLong() and 0xFF
            val b1 = bytes[tiff + off + 1].toLong() and 0xFF
            val b2 = bytes[tiff + off + 2].toLong() and 0xFF
            val b3 = bytes[tiff + off + 3].toLong() and 0xFF
            return if (littleEndian) b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            else (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
        if (u16(2) != 42) return false
        val ifdOff = u32(4)
        if (ifdOff < 8L || ifdOff + 2L > tiffLen) return false
        val count = u16(ifdOff.toInt()).coerceAtMost(256)
        var pos = ifdOff.toInt() + 2
        for (i in 0 until count) {
            if (pos + 12 > tiffLen) return false
            if (u16(pos) == 0x8825) return true
            pos += 12
        }
        return false
    }

    private fun startsWithAscii(bytes: ByteArray, start: Int, len: Int, prefix: String): Boolean {
        if (len < prefix.length) return false
        for (i in prefix.indices) {
            if ((bytes[start + i].toInt() and 0xFF) != prefix[i].code) return false
        }
        return true
    }

    /** Classifies JPEG segments for privacy auditing (never extracts raw GPS coordinates). */
    fun auditJpegPrivacy(bytes: ByteArray): JpegPrivacyAudit {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != MARKER_SOI) {
            return JpegPrivacyAudit(isValidJpeg = false, error = "Missing JPEG SOI marker")
        }
        val segments = ArrayList<JpegSegmentInfo>()
        var width: Int? = null
        var height: Int? = null
        var hasExif = false
        var hasXmp = false
        var hasGps = false
        var hasIptc = false
        var hasComment = false
        var hasIcc = false
        var pos = 2
        while (pos < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                return JpegPrivacyAudit(isValidJpeg = false, segments = segments, error = "Malformed marker stream at $pos")
            }
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= bytes.size) {
                return JpegPrivacyAudit(isValidJpeg = false, segments = segments, error = "Truncated JPEG marker")
            }
            val marker = bytes[pos].toInt() and 0xFF
            pos++
            if (marker == MARKER_EOI || marker == MARKER_SOS) {
                val sensitivePresent = segments.any { it.marker == "0xFFE1" || it.marker == "0xFFED" || it.marker == "0xFFFE" }
                return JpegPrivacyAudit(
                    isValidJpeg = true,
                    width = width,
                    height = height,
                    segments = segments,
                    hasExif = hasExif,
                    hasXmp = hasXmp,
                    hasGpsTag = hasGps,
                    hasIptc = hasIptc,
                    hasComment = hasComment,
                    hasIcc = hasIcc,
                    exifScrubbed = !sensitivePresent,
                    privacyClean = !sensitivePresent,
                )
            }
            if (marker in 0xD0..0xD7 || marker == MARKER_TEM) continue
            if (pos + 2 > bytes.size) {
                return JpegPrivacyAudit(isValidJpeg = false, segments = segments, error = "Truncated segment length at $pos")
            }
            val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > bytes.size) {
                return JpegPrivacyAudit(isValidJpeg = false, segments = segments, error = "Invalid segment length at $pos")
            }
            val payStart = pos + 2
            val payLen = segLen - 2
            when (marker) {
                0xC0, 0xC1, 0xC2 -> if (payLen >= 5) {
                    height = ((bytes[payStart + 1].toInt() and 0xFF) shl 8) or (bytes[payStart + 2].toInt() and 0xFF)
                    width = ((bytes[payStart + 3].toInt() and 0xFF) shl 8) or (bytes[payStart + 4].toInt() and 0xFF)
                }
                0xE0 -> segments.add(JpegSegmentInfo("0xFFE0", "APP0", "jfif", segLen))
                MARKER_APP1 -> when {
                    startsWithAscii(bytes, payStart, payLen, "Exif\u0000\u0000") -> {
                        val gpsFlag = exifHasGpsIfd(bytes, payStart, payLen)
                        hasExif = true
                        hasGps = hasGps || gpsFlag
                        segments.add(JpegSegmentInfo("0xFFE1", "APP1", "exif", segLen, gpsFlag))
                    }
                    startsWithAscii(bytes, payStart, payLen, "http://ns.adobe.com/xap/1.0/") -> {
                        hasXmp = true
                        segments.add(JpegSegmentInfo("0xFFE1", "APP1", "xmp", segLen))
                    }
                    else -> segments.add(JpegSegmentInfo("0xFFE1", "APP1", "other", segLen))
                }
                0xE2 -> {
                    val icc = startsWithAscii(bytes, payStart, payLen, "ICC_PROFILE\u0000")
                    if (icc) hasIcc = true
                    segments.add(JpegSegmentInfo("0xFFE2", "APP2", if (icc) "icc" else "other", segLen))
                }
                MARKER_APP13 -> {
                    hasIptc = true
                    segments.add(JpegSegmentInfo("0xFFED", "APP13", "iptc", segLen))
                }
                MARKER_COM -> {
                    hasComment = true
                    segments.add(JpegSegmentInfo("0xFFFE", "COM", "com", segLen))
                }
            }
            pos += segLen
        }
        return JpegPrivacyAudit(isValidJpeg = false, width = width, height = height, segments = segments, error = "Missing SOS/EOI")
    }

    /** Lossless pre/post scrub privacy diff (never exposes raw GPS coordinates). */
    fun privacyScrubDiff(beforeBytes: ByteArray, afterBytes: ByteArray): PrivacyScrubDiff {
        val before = auditJpegPrivacy(beforeBytes)
        val after = auditJpegPrivacy(afterBytes)
        if (!before.isValidJpeg || !after.isValidJpeg) {
            return PrivacyScrubDiff("INVALID_INPUT", before, after, emptyList(), emptyList(), 0, false, false)
        }
        val sensitive = setOf("0xFFE1", "0xFFED", "0xFFFE")
        val afterKeys = after.segments.map { it.marker to it.kind }.toSet()
        val removed = before.segments.filter { (it.marker to it.kind) !in afterKeys || it.marker in sensitive }
        val remaining = after.segments.filter { it.marker in sensitive }
        val verdict = if (remaining.isEmpty()) "CLEAN" else "SENSITIVE_REMAINING"
        return PrivacyScrubDiff(
            verdict = verdict,
            before = before,
            after = after,
            removedSegments = removed,
            remainingSensitive = remaining,
            bytesRemoved = (beforeBytes.size - afterBytes.size).coerceAtLeast(0),
            gpsTagRemoved = before.hasGpsTag && !after.hasGpsTag,
            dimensionsPreserved = before.width == after.width && before.height == after.height,
        )
    }

    /**
     * Generates a canonical [CustodyReceipt] for [captureBytes].
     * Automatically audits JPEG metadata when [mediaType] is `image/jpeg` (never trusting an unverified claim).
     * When [hmacKey] is provided, seals the unsigned canonical JSON via HMAC-SHA256.
     */
    fun generateReceipt(
        captureBytes: ByteArray,
        mediaType: String = "image/jpeg",
        timestampUtc: String = Instant.now().toString(),
        lens: String? = null,
        note: String? = null,
        hmacKey: ByteArray? = null,
        sourceSha256: String? = null,
        redactedRegions: List<RedactedRegion>? = null,
    ): CustodyReceipt {
        require(mediaType.isNotBlank()) { "media_type must not be blank" }
        require(isValidIsoUtc(timestampUtc)) { "timestamp_utc must be valid ISO-8601 UTC: $timestampUtc" }
        val cleanSource = sourceSha256?.trim()?.lowercase()?.ifEmpty { null }
        if (cleanSource != null) {
            require(SHA256_RE.matches(cleanSource)) { "Invalid source_sha256: must be 64-char hex" }
        }
        val cleanRegions = redactedRegions?.takeIf { it.isNotEmpty() }
            ?.sortedWith(compareBy({ it.y }, { it.x }, { it.h }, { it.w }))
        val exifVerified = if (mediaType.equals("image/jpeg", ignoreCase = true)) {
            val audit = inspectJpegMetadata(captureBytes)
            audit.isValidJpeg && audit.exifScrubbed
        } else {
            false
        }
        val cleanLens = lens?.trim()?.ifEmpty { null }
        val cleanNote = note?.trim()?.ifEmpty { null }
        val unsigned = CustodyReceipt(
            timestampUtc = timestampUtc,
            captureSha256 = sha256Hex(captureBytes),
            byteLength = captureBytes.size,
            mediaType = mediaType,
            exifScrubbed = exifVerified,
            lens = cleanLens,
            note = cleanNote,
            hmacSha256 = null,
            sourceSha256 = cleanSource,
            redactedRegions = cleanRegions,
        )
        val seal = hmacKey?.let {
            hmacSha256Hex(it, unsigned.toCanonicalJson(includeSeal = false).toByteArray(StandardCharsets.UTF_8))
        }
        return unsigned.copy(hmacSha256 = seal)
    }

    /** Parses and strictly validates a canonical custody receipt JSON string. */
    @Suppress("UNCHECKED_CAST")
    fun parseReceiptJson(json: String): CustodyReceipt {
        val root = CanonicalJsonReader(json).parseRoot() as? Map<String, Any?>
            ?: throw IllegalArgumentException("Receipt JSON root must be an object")
        val timestampUtc = root["timestamp_utc"] as? String
            ?: throw IllegalArgumentException("Missing timestamp_utc")
        require(isValidIsoUtc(timestampUtc)) { "Invalid timestamp_utc: $timestampUtc" }
        val captureSha = (root["capture_sha256"] as? String)?.lowercase()
            ?: throw IllegalArgumentException("Missing capture_sha256")
        require(SHA256_RE.matches(captureSha)) { "Invalid capture_sha256" }
        val byteLenNum = root["byte_length"] as? Long
            ?: throw IllegalArgumentException("Missing or non-integer byte_length")
        require(byteLenNum in 0..Int.MAX_VALUE.toLong()) { "Invalid byte_length: $byteLenNum" }
        val mediaType = root["media_type"] as? String
            ?: throw IllegalArgumentException("Missing media_type")
        require(mediaType.isNotBlank()) { "media_type must not be blank" }
        val exifScrubbed = root["exif_scrubbed"] as? Boolean
            ?: throw IllegalArgumentException("Missing exif_scrubbed")
        val lens = when (val v = root["lens"]) {
            null -> null
            is String -> v
            else -> throw IllegalArgumentException("Invalid lens field")
        }
        val note = when (val v = root["note"]) {
            null -> null
            is String -> v
            else -> throw IllegalArgumentException("Invalid note field")
        }
        val hmac = when (val v = root["hmac_sha256"]) {
            null -> null
            is String -> v.lowercase().also {
                require(SHA256_RE.matches(it)) { "Invalid hmac_sha256" }
            }
            else -> throw IllegalArgumentException("Invalid hmac_sha256 field")
        }
        val sourceSha = when (val v = root["source_sha256"]) {
            null -> null
            is String -> v.lowercase().also {
                require(SHA256_RE.matches(it)) { "Invalid source_sha256" }
            }
            else -> throw IllegalArgumentException("Invalid source_sha256 field")
        }
        val regions = when (val v = root["redacted_regions"]) {
            null -> null
            is List<*> -> v.map { item ->
                val m = item as? Map<String, Any?> ?: throw IllegalArgumentException("Invalid redacted region entry")
                val x = (m["x"] as? Long)?.toInt() ?: throw IllegalArgumentException("Invalid region x")
                val y = (m["y"] as? Long)?.toInt() ?: throw IllegalArgumentException("Invalid region y")
                val w = (m["w"] as? Long)?.toInt() ?: throw IllegalArgumentException("Invalid region w")
                val h = (m["h"] as? Long)?.toInt() ?: throw IllegalArgumentException("Invalid region h")
                RedactedRegion(x, y, w, h)
            }.takeIf { it.isNotEmpty() }
            else -> throw IllegalArgumentException("Invalid redacted_regions field")
        }
        return CustodyReceipt(
            timestampUtc = timestampUtc,
            captureSha256 = captureSha,
            byteLength = byteLenNum.toInt(),
            mediaType = mediaType,
            exifScrubbed = exifScrubbed,
            lens = lens,
            note = note,
            hmacSha256 = hmac,
            sourceSha256 = sourceSha,
            redactedRegions = regions,
        )
    }

    /**
     * Verifies a [CustodyReceipt] against [captureBytes]:
     * - Checks exact byte length and constant-time SHA-256 hash match.
     * - Checks ISO-8601 UTC timestamp validity.
     * - If claiming `exifScrubbed = true` on `image/jpeg`, independently re-audits JPEG segments (fail-closed).
     * - If [hmacKey] is provided (or [requireSeal] is true), verifies `hmac_sha256` in constant time via [MessageDigest.isEqual].
     * - If [expectedSourceSha256] is provided, verifies `source_sha256` provenance link in constant time.
     */
    fun verifyReceipt(
        receipt: CustodyReceipt,
        captureBytes: ByteArray,
        hmacKey: ByteArray? = null,
        requireSeal: Boolean = false,
        expectedSourceSha256: String? = null,
    ): ReceiptVerificationResult {
        val errors = ArrayList<String>()
        if (receipt.sourceSha256 != null && !SHA256_RE.matches(receipt.sourceSha256)) {
            errors.add("Invalid source_sha256 format")
        } else if (expectedSourceSha256 != null) {
            val src = receipt.sourceSha256
            if (src == null || !MessageDigest.isEqual(
                    src.lowercase().toByteArray(StandardCharsets.US_ASCII),
                    expectedSourceSha256.trim().lowercase().toByteArray(StandardCharsets.US_ASCII),
                )
            ) {
                errors.add("source_sha256 provenance mismatch")
            }
        }
        if (!isValidIsoUtc(receipt.timestampUtc)) {
            errors.add("Invalid ISO-8601 UTC timestamp")
        }
        val lengthMatches = receipt.byteLength == captureBytes.size
        if (!lengthMatches) {
            errors.add("Byte length mismatch: receipt=${receipt.byteLength}, actual=${captureBytes.size}")
        }
        val actualSha = sha256Hex(captureBytes)
        val hashMatches = SHA256_RE.matches(receipt.captureSha256) && MessageDigest.isEqual(
            actualSha.toByteArray(StandardCharsets.US_ASCII),
            receipt.captureSha256.lowercase().toByteArray(StandardCharsets.US_ASCII),
        )
        if (!hashMatches) {
            errors.add("SHA-256 mismatch")
        }
        val exifAuditPassed = if (receipt.exifScrubbed && receipt.mediaType.equals("image/jpeg", ignoreCase = true)) {
            val audit = inspectJpegMetadata(captureBytes)
            if (!audit.isValidJpeg) {
                errors.add("Receipt claims EXIF scrubbed but JPEG is invalid: ${audit.error}")
                false
            } else if (!audit.exifScrubbed) {
                errors.add("Receipt claims EXIF scrubbed but metadata found: ${audit.foundSegments.joinToString(",")}")
                false
            } else {
                true
            }
        } else {
            true
        }

        var sealChecked = false
        var sealValid: Boolean? = null
        if (hmacKey != null) {
            sealChecked = true
            val claimed = receipt.hmacSha256
            if (claimed == null || !SHA256_RE.matches(claimed)) {
                sealValid = false
                errors.add("Missing or malformed hmac_sha256 seal")
            } else {
                val expected = hmacSha256Hex(
                    hmacKey,
                    receipt.toCanonicalJson(includeSeal = false).toByteArray(StandardCharsets.UTF_8),
                )
                val ok = MessageDigest.isEqual(
                    expected.toByteArray(StandardCharsets.US_ASCII),
                    claimed.lowercase().toByteArray(StandardCharsets.US_ASCII),
                )
                sealValid = ok
                if (!ok) errors.add("HMAC-SHA256 seal verification failed")
            }
        } else if (requireSeal) {
            sealChecked = true
            sealValid = false
            errors.add("HMAC key required to verify seal")
        }

        return ReceiptVerificationResult(
            valid = errors.isEmpty(),
            hashMatches = hashMatches,
            lengthMatches = lengthMatches,
            exifAuditPassed = exifAuditPassed,
            sealChecked = sealChecked,
            sealValid = sealValid,
            errors = errors,
        )
    }

    private fun isValidIsoUtc(ts: String): Boolean {
        if (ts.isBlank() || !ts.endsWith("Z")) return false
        return try {
            Instant.parse(ts)
            true
        } catch (_: Exception) {
            false
        }
    }
}

data class CameraCaseItemMeta(
    val kind: String,
    val path: String,
    val sha256: String,
) {
    init {
        require(kind in CameraCaseBundle.ALLOWED_KINDS) { "Unsupported case item kind: $kind" }
        require(CameraCaseBundle.isSafeRelativePath(path)) { "Unsafe case item path: $path" }
        require(ForensicCustody.SHA256_RE.matches(sha256)) { "Invalid item sha256" }
    }
}

data class CameraCaseManifest(
    val caseId: String,
    val createdAt: String,
    val origin: String,
    val items: List<CameraCaseItemMeta>,
)

data class CameraCaseInput(
    val kind: String,
    val path: String,
    val content: ByteArray,
)

data class UnpackedCameraCase(
    val manifest: CameraCaseManifest,
    val files: Map<String, ByteArray>,
)

/**
 * FieldCaseBundle-compatible encrypted `.kcase` packer & verifier (Contract #27):
 * - Header (36B, passed as AAD): magic `"KCASE1\0\0"` (8B) + salt (16B) + nonce (12B)
 * - KDF: PBKDF2-HMAC-SHA256, 210,000 iterations, 256-bit key
 * - Cipher: AES-256-GCM (128-bit tag) over a ZIP containing `manifest.json` and items
 * - Zeroizes derived key and decrypted ZIP buffers; enforces safe relative paths and size bounds.
 */
object CameraCaseBundle {
    val MAGIC: ByteArray = byteArrayOf(
        'K'.code.toByte(), 'C'.code.toByte(), 'A'.code.toByte(), 'S'.code.toByte(),
        'E'.code.toByte(), '1'.code.toByte(), 0, 0,
    )
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val HEADER_LEN = 8 + SALT_LEN + NONCE_LEN // 36 bytes
    const val DEFAULT_ITERATIONS = 210_000
    const val MAX_ENTRIES = 512
    const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 128 * 1024 * 1024
    const val MANIFEST_ENTRY = "manifest.json"
    const val KIND_CAMERA_RECEIPT = "camera_receipt"
    val ALLOWED_KINDS: Set<String> = setOf(
        "camera_receipt",
        "recon_baseline",
        "sdr_capture",
        "osint",
        "voice_note",
        "mbtiles_ref",
    )
    private val rng = SecureRandom()

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.startsWith('\\') || '\\' in path) return false
        if (path.any { it.code < 0x20 }) return false
        val segments = path.split('/')
        return segments.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** Convenience packer for a forensic photo + canonical custody receipt (both `kind = "camera_receipt"`). */
    fun packCapture(
        caseId: String,
        photoBytes: ByteArray,
        receipt: CustodyReceipt,
        passphrase: CharArray,
        photoFileName: String = "photo.jpg",
        receiptFileName: String = "receipt.json",
        origin: String = "android-camera",
        createdAt: String = receipt.timestampUtc,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray = ByteArray(SALT_LEN).also { rng.nextBytes(it) },
        nonce: ByteArray = ByteArray(NONCE_LEN).also { rng.nextBytes(it) },
    ): ByteArray {
        val photoPath = if ('/' in photoFileName) photoFileName else "camera/$photoFileName"
        val receiptPath = if ('/' in receiptFileName) receiptFileName else "camera/$receiptFileName"
        val receiptBytes = receipt.toCanonicalJson(includeSeal = true).toByteArray(StandardCharsets.UTF_8)
        return pack(
            caseId = caseId,
            createdAt = createdAt,
            origin = origin,
            inputs = listOf(
                CameraCaseInput(KIND_CAMERA_RECEIPT, photoPath, photoBytes),
                CameraCaseInput(KIND_CAMERA_RECEIPT, receiptPath, receiptBytes),
            ),
            passphrase = passphrase,
            iterations = iterations,
            salt = salt,
            nonce = nonce,
        )
    }

    fun pack(
        caseId: String,
        createdAt: String,
        origin: String,
        inputs: List<CameraCaseInput>,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray = ByteArray(SALT_LEN).also { rng.nextBytes(it) },
        nonce: ByteArray = ByteArray(NONCE_LEN).also { rng.nextBytes(it) },
    ): ByteArray {
        require(caseId.isNotBlank()) { "case_id must not be blank" }
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= 1_000) { "PBKDF2 iterations must be >= 1000" }
        require(salt.size == SALT_LEN && nonce.size == NONCE_LEN) { "Invalid salt or nonce length" }
        require(inputs.size <= MAX_ENTRIES - 1) { "Too many items in case bundle" }

        val seen = HashSet<String>()
        var totalBytes = 0L
        val items = inputs.map { inp ->
            require(inp.path != MANIFEST_ENTRY) { "Item path cannot overwrite $MANIFEST_ENTRY" }
            require(isSafeRelativePath(inp.path)) { "Unsafe item path: ${inp.path}" }
            require(seen.add(inp.path)) { "Duplicate item path: ${inp.path}" }
            require(inp.content.size <= MAX_ENTRY_BYTES) { "Item exceeds size limit: ${inp.path}" }
            totalBytes += inp.content.size
            require(totalBytes <= MAX_TOTAL_BYTES) { "Bundle exceeds total size limit" }
            CameraCaseItemMeta(
                kind = inp.kind,
                path = inp.path,
                sha256 = ForensicCustody.sha256Hex(inp.content),
            )
        }
        val manifest = CameraCaseManifest(caseId, createdAt, origin, items)
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zos.write(encodeManifest(manifest).toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
                for (inp in inputs) {
                    zos.putNextEntry(ZipEntry(inp.path))
                    zos.write(inp.content)
                    zos.closeEntry()
                }
            }
            bos.toByteArray()
        }

        val header = MAGIC + salt + nonce
        val key = deriveKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            header + cipher.doFinal(zipBytes)
        } finally {
            key.fill(0)
            zipBytes.fill(0)
        }
    }

    fun unpackAndVerify(
        blob: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): UnpackedCameraCase {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= 1_000) { "PBKDF2 iterations must be >= 1000" }
        require(blob.size > HEADER_LEN + 16) { "Case bundle too short" }
        for (i in MAGIC.indices) {
            require(blob[i] == MAGIC[i]) { "Invalid KCASE1 magic" }
        }
        val header = blob.copyOfRange(0, HEADER_LEN)
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val nonce = blob.copyOfRange(MAGIC.size + SALT_LEN, HEADER_LEN)
        val ct = blob.copyOfRange(HEADER_LEN, blob.size)
        val key = deriveKey(passphrase, salt, iterations)
        val zipBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(ct)
        } catch (exc: AEADBadTagException) {
            throw IllegalArgumentException("Wrong passphrase or tampered .kcase bundle", exc)
        } finally {
            key.fill(0)
        }

        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    require(files.size < MAX_ENTRIES) { "Too many entries in .kcase ZIP" }
                    val name = entry.name
                    require(isSafeRelativePath(name)) { "Unsafe ZIP entry path: $name" }
                    require(name !in files) { "Duplicate ZIP entry: $name" }
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var entryLen = 0
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        entryLen += n
                        total += n
                        require(entryLen <= MAX_ENTRY_BYTES) { "ZIP entry exceeds size limit: $name" }
                        require(total <= MAX_TOTAL_BYTES) { ".kcase ZIP exceeds total size limit" }
                        out.write(buf, 0, n)
                    }
                    files[name] = out.toByteArray()
                }
            }
        } finally {
            zipBytes.fill(0)
        }

        val manifestBytes = files.remove(MANIFEST_ENTRY)
            ?: throw IllegalArgumentException("Missing $MANIFEST_ENTRY")
        val manifest = decodeManifest(String(manifestBytes, StandardCharsets.UTF_8))
        for (item in manifest.items) {
            val data = files[item.path]
                ?: throw IllegalArgumentException("Missing listed case item: ${item.path}")
            val actual = ForensicCustody.sha256Hex(data)
            if (!MessageDigest.isEqual(
                    actual.toByteArray(StandardCharsets.US_ASCII),
                    item.sha256.lowercase().toByteArray(StandardCharsets.US_ASCII),
                )
            ) {
                throw IllegalArgumentException("SHA-256 mismatch for case item: ${item.path}")
            }
        }
        return UnpackedCameraCase(manifest, files)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    internal fun encodeManifest(m: CameraCaseManifest): String = buildString {
        append('{')
        append("\"case_id\":").append(CustodyReceipt.jsonString(m.caseId)).append(',')
        append("\"created_at\":").append(CustodyReceipt.jsonString(m.createdAt)).append(',')
        append("\"items\":[")
        m.items.forEachIndexed { i, it ->
            if (i > 0) append(',')
            append("{\"kind\":").append(CustodyReceipt.jsonString(it.kind))
            append(",\"path\":").append(CustodyReceipt.jsonString(it.path))
            append(",\"sha256\":").append(CustodyReceipt.jsonString(it.sha256.lowercase()))
            append('}')
        }
        append("],\"origin\":").append(CustodyReceipt.jsonString(m.origin))
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    internal fun decodeManifest(json: String): CameraCaseManifest {
        val root = CanonicalJsonReader(json).parseRoot() as? Map<String, Any?>
            ?: error("Invalid manifest JSON")
        val caseId = root["case_id"] as? String ?: error("Missing case_id")
        val createdAt = when (val raw = root["created_at"]) {
            is String -> raw
            is Number -> Instant.ofEpochSecond(raw.toLong()).toString()
            else -> error("Missing created_at")
        }
        val origin = root["origin"] as? String ?: error("Missing origin")
        val rawItems = root["items"] as? List<*> ?: emptyList<Any?>()
        val items = rawItems.map { elem ->
            val m = elem as? Map<String, Any?> ?: error("Invalid manifest item")
            CameraCaseItemMeta(
                kind = m["kind"] as? String ?: error("Missing item.kind"),
                path = m["path"] as? String ?: error("Missing item.path"),
                sha256 = (m["sha256"] as? String ?: error("Missing item.sha256")).lowercase(),
            )
        }
        return CameraCaseManifest(caseId, createdAt, origin, items)
    }
}

private class CanonicalJsonReader(private val s: String) {
    private var p = 0

    fun parseRoot(): Any? {
        ws()
        val v = value()
        ws()
        require(p == s.length) { "Trailing JSON at $p" }
        return v
    }

    private fun ws() {
        while (p < s.length && s[p].isWhitespace()) p++
    }

    private fun value(): Any? {
        ws()
        require(p < s.length) { "Unexpected EOF" }
        return when (s[p]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> lit("true", true)
            'f' -> lit("false", false)
            'n' -> lit("null", null)
            '-', in '0'..'9' -> num()
            else -> error("Bad JSON char '${s[p]}' at $p")
        }
    }

    private fun lit(t: String, v: Any?): Any? {
        require(s.startsWith(t, p)) { "Expected $t at $p" }
        p += t.length
        return v
    }

    private fun obj(): Map<String, Any?> {
        p++
        val m = LinkedHashMap<String, Any?>()
        ws()
        if (p < s.length && s[p] == '}') {
            p++
            return m
        }
        while (true) {
            ws()
            require(p < s.length && s[p] == '"') { "Expected key at $p" }
            val k = str()
            ws()
            require(p < s.length && s[p] == ':') { "Expected ':'" }
            p++
            m[k] = value()
            ws()
            require(p < s.length) { "Unterminated object" }
            when (s[p++]) {
                ',' -> continue
                '}' -> return m
                else -> error("Expected ',' or '}'")
            }
        }
    }

    private fun arr(): List<Any?> {
        p++
        val l = ArrayList<Any?>()
        ws()
        if (p < s.length && s[p] == ']') {
            p++
            return l
        }
        while (true) {
            l.add(value())
            ws()
            require(p < s.length) { "Unterminated array" }
            when (s[p++]) {
                ',' -> continue
                ']' -> return l
                else -> error("Expected ',' or ']'")
            }
        }
    }

    private fun str(): String {
        p++
        val sb = StringBuilder()
        while (p < s.length) {
            val c = s[p++]
            if (c == '"') return sb.toString()
            if (c == '\\') {
                require(p < s.length) { "Unterminated escape" }
                when (val e = s[p++]) {
                    '"', '\\', '/' -> sb.append(e)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        require(p + 4 <= s.length) { "Truncated \\u escape" }
                        sb.append(s.substring(p, p + 4).toInt(16).toChar())
                        p += 4
                    }
                    else -> error("Invalid escape \\$e")
                }
            } else {
                sb.append(c)
            }
        }
        error("Unterminated string")
    }

    private fun num(): Number {
        val st = p
        if (s[p] == '-') p++
        while (p < s.length && s[p].isDigit()) p++
        var flt = false
        if (p < s.length && s[p] == '.') {
            flt = true
            p++
            while (p < s.length && s[p].isDigit()) p++
        }
        if (p < s.length && (s[p] == 'e' || s[p] == 'E')) {
            flt = true
            p++
            if (p < s.length && (s[p] == '+' || s[p] == '-')) p++
            while (p < s.length && s[p].isDigit()) p++
        }
        val tok = s.substring(st, p)
        return if (flt) tok.toDouble() else tok.toLong()
    }
}
