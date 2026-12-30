// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class LensFacing { BACK, FRONT }

data class RawLensSpec(
    val cameraId: String,
    val facing: LensFacing,
    val focalLengthMm: Float,
    val sensorWidthMm: Float = 0f,
    val isLogicalMultiCam: Boolean = false,
)

data class ClassifiedLens(
    val cameraId: String,
    val facing: LensFacing,
    val label: String,
    val relativeZoom: Float,
    val eq35mm: Float,
    val isDefaultMain: Boolean = false,
)

/** Mirror horizontally first (when [mirror]), then rotate clockwise by [rotationDegrees]. */
data class UprightTransform(val rotationDegrees: Int, val mirror: Boolean)

/**
 * Pure Kotlin camera utilities: lossless JPEG EXIF/GPS/XMP/IPTC/Comment scrubber,
 * 35mm-equivalent multi-lens classifier (0.6x UW / 1x Main / 3.5x Tele + Front),
 * EV compensation & recording timer formatters, and spirit-level tilt threshold.
 */
object CameraMath {
    /**
     * Losslessly strips APP1 (EXIF/GPS/XMP), APP13 (IPTC/Photoshop), and COM (comment) segments
     * from a JPEG byte array while preserving SOI, APP0 (JFIF), APP2 (ICC), quantization/Huffman
     * tables, SOF*, SOS + compressed scan payload, and EOI. Returns null if not a valid JPEG.
     */
    fun stripJpegMetadata(jpeg: ByteArray): ByteArray? {
        if (jpeg.size < 4) return null
        if ((jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) return null
        val out = ByteArrayOutputStream(jpeg.size)
        out.write(0xFF)
        out.write(0xD8)

        var pos = 2
        while (pos < jpeg.size) {
            // Skip fill bytes 0xFF
            if ((jpeg[pos].toInt() and 0xFF) != 0xFF) return null
            while (pos < jpeg.size && (jpeg[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= jpeg.size) break
            val marker = jpeg[pos].toInt() and 0xFF
            pos++

            // End of image
            if (marker == 0xD9) {
                out.write(0xFF)
                out.write(0xD9)
                return out.toByteArray()
            }
            // Start of scan: copy marker + remaining entropy-coded scan data verbatim until EOF
            if (marker == 0xDA) {
                out.write(0xFF)
                out.write(0xDA)
                out.write(jpeg, pos, jpeg.size - pos)
                return out.toByteArray()
            }
            // Standalone markers without length (RST0..RST7, TEM)
            if (marker in 0xD0..0xD7 || marker == 0x01) {
                out.write(0xFF)
                out.write(marker)
                continue
            }
            if (pos + 2 > jpeg.size) return null
            val segLen = ((jpeg[pos].toInt() and 0xFF) shl 8) or (jpeg[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > jpeg.size) return null

            val strip = marker == 0xE1 || marker == 0xED || marker == 0xFE
            if (!strip) {
                out.write(0xFF)
                out.write(marker)
                out.write(jpeg, pos, segLen)
            }
            pos += segLen
        }
        return out.toByteArray()
    }

    /** Adds a 36-byte EXIF block that holds only the orientation, so a stripped photo still shows upright. */
    fun withOrientation(jpeg: ByteArray, exifOrientation: Int): ByteArray {
        require(exifOrientation in 1..8 && jpeg.size > 4 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte())
        // JFIF wants its own block (APP0) first.
        val at = if (jpeg.size >= 6 && jpeg[2] == 0xFF.toByte() && jpeg[3] == 0xE0.toByte()) {
            val app0Len = ((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF)
            val end = 4 + app0Len
            if (app0Len >= 2 && end <= jpeg.size) end else 2
        } else 2
        val block = byteArrayOf(
            0xFF.toByte(), 0xE1.toByte(), 0, 34, 'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, // big-endian, first directory at 8
            0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, exifOrientation.toByte(), 0, 0, // one entry: orientation, one short
            0, 0, 0, 0, // no further directory
        )
        return jpeg.copyOfRange(0, at) + block + jpeg.copyOfRange(at, jpeg.size)
    }

    /**
     * Maps an EXIF orientation value (1..8) to the transform that shows the image upright.
     * Falls back to the rotation reported with the capture when EXIF is missing or says "normal".
     */
    fun uprightTransform(exifOrientation: Int, captureRotationDegrees: Int): UprightTransform = when (exifOrientation) {
        2 -> UprightTransform(0, mirror = true)
        3 -> UprightTransform(180, mirror = false)
        4 -> UprightTransform(180, mirror = true)
        5 -> UprightTransform(270, mirror = true)
        6 -> UprightTransform(90, mirror = false)
        7 -> UprightTransform(90, mirror = true)
        8 -> UprightTransform(270, mirror = false)
        else -> UprightTransform(((captureRotationDegrees % 360) + 360) % 360, mirror = false)
    }

    /** Smallest power-of-two sample size that brings the longest edge down to [maxEdge] or less. */
    fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
        val longest = maxOf(width, height)
        var sample = 1
        while (maxEdge > 0 && longest / sample > maxEdge) sample *= 2
        return sample
    }

    /** Computes 35mm-equivalent focal length when sensor width is available, else raw focal length. */
    fun eq35mm(spec: RawLensSpec): Float =
        if (spec.sensorWidthMm > 0.5f && spec.focalLengthMm > 0.1f) {
            (spec.focalLengthMm * 36.0f) / spec.sensorWidthMm
        } else {
            spec.focalLengthMm.coerceAtLeast(0.1f)
        }

    /**
     * Classifies detected rear and front cameras into clean selectable lenses (e.g., 0.6x / 1x / 3.5x + Front).
     * Prefers the logical multi-cam as the 1x Main lens (for CameraX Extensions & smooth zoom) and
     * deduplicates physical cameras whose focal length matches an already-selected lens within 12%.
     */
    fun classifyLenses(specs: List<RawLensSpec>): List<ClassifiedLens> {
        if (specs.isEmpty()) return emptyList()
        val back = specs.filter { it.facing == LensFacing.BACK }
        val front = specs.filter { it.facing == LensFacing.FRONT }

        val out = mutableListOf<ClassifiedLens>()
        if (back.isNotEmpty()) {
            // Choose 1x main: prefer logical multi-cam, else lens closest to 24mm eq (or middle focal)
            val main = back.firstOrNull { it.isLogicalMultiCam }
                ?: back.minByOrNull { abs(eq35mm(it) - 24f) }
                ?: back.first()
            val mainEq = eq35mm(main).coerceAtLeast(0.1f)

            val selectedBack = mutableListOf(main)
            for (cand in back) {
                if (cand.cameraId == main.cameraId) continue
                val candEq = eq35mm(cand)
                val dup = selectedBack.any { existing ->
                    val exEq = eq35mm(existing)
                    abs(candEq - exEq) / maxOf(exEq, 0.1f) < 0.14f
                }
                if (!dup) selectedBack += cand
            }

            selectedBack
                .sortedBy { eq35mm(it) }
                .forEach { spec ->
                    val eq = eq35mm(spec)
                    val ratio = if (spec.cameraId == main.cameraId) 1.0f else (eq / mainEq)
                    val label = formatZoomLabel(ratio, isMain = spec.cameraId == main.cameraId)
                    out += ClassifiedLens(
                        cameraId = spec.cameraId,
                        facing = LensFacing.BACK,
                        label = label,
                        relativeZoom = ratio,
                        eq35mm = eq,
                        isDefaultMain = spec.cameraId == main.cameraId,
                    )
                }
        }

        if (front.isNotEmpty()) {
            val selfie = front.first()
            out += ClassifiedLens(
                cameraId = selfie.cameraId,
                facing = LensFacing.FRONT,
                label = "Front",
                relativeZoom = 1.0f,
                eq35mm = eq35mm(selfie),
                isDefaultMain = false,
            )
        }
        return out
    }

    fun formatZoomLabel(ratio: Float, isMain: Boolean = false): String {
        if (isMain) return "1×"
        val rounded = (ratio * 10f).roundToInt() / 10f
        return if (abs(rounded - rounded.roundToInt()) < 0.05f && rounded >= 1f) {
            "${rounded.roundToInt()}×"
        } else {
            String.format(Locale.US, "%.1f×", rounded.coerceAtLeast(0.5f))
        }
    }

    fun formatEv(index: Int, stepEv: Float): String {
        val ev = index * stepEv
        if (abs(ev) < 0.05f) return "0.0 EV"
        val sign = if (ev > 0f) "+" else ""
        return String.format(Locale.US, "%s%.1f EV", sign, ev)
    }

    fun formatDurationSec(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val m = s / 60L
        val rem = s % 60L
        return String.format(Locale.US, "%02d:%02d", m, rem)
    }

    fun isLevelAngle(rollDegrees: Float, toleranceDeg: Float = 1.5f): Boolean {
        val norm = abs(rollDegrees % 90f)
        val distToCardinal = minOf(norm, 90f - norm)
        return distToCardinal <= toleranceDeg
    }
}
