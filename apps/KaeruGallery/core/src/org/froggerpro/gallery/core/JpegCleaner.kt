// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery.core

import java.io.ByteArrayOutputStream

/**
 * Removes everything from a JPEG that is not the picture: location, camera, dates, comments, and
 * whatever is attached behind the picture (motion video, second image). The pixels are not touched.
 * Only the rotation and the colour profile stay.
 */
object JpegCleaner {
    /** The clean file, or null when [jpeg] is not a complete JPEG. */
    fun clean(jpeg: ByteArray): ByteArray? {
        if (jpeg.size < 4 || u8(jpeg, 0) != 0xFF || u8(jpeg, 1) != 0xD8) return null
        val out = ByteArrayOutputStream(jpeg.size)
        out.write(jpeg, 0, 2)
        orientation(jpeg).takeIf { it in 2..8 }?.let { out.write(orientationSegment(it)) }
        var p = 2
        while (true) {
            // Any number of FF bytes may come before a marker.
            if (p >= jpeg.size || u8(jpeg, p) != 0xFF) return null
            while (p < jpeg.size && u8(jpeg, p) == 0xFF) p++
            if (p >= jpeg.size) return null
            val marker = u8(jpeg, p++)
            when (marker) {
                0xD9 -> { out.write(0xFF); out.write(0xD9); return out.toByteArray() }
                0x00, 0xD8 -> return null
                0x01, in 0xD0..0xD7 -> { out.write(0xFF); out.write(marker); continue }
            }
            if (p + 2 > jpeg.size) return null
            val len = (u8(jpeg, p) shl 8) or u8(jpeg, p + 1)
            if (len < 2 || p + len > jpeg.size) return null
            if (keep(jpeg, marker, p + 2, len - 2)) {
                if (marker == 0xE0 && startsWith(jpeg, p + 2, len - 2, "JFIF\u0000") && len - 2 >= 14 &&
                    (u8(jpeg, p + 2 + 12) != 0 || u8(jpeg, p + 2 + 13) != 0)
                ) {
                    // Strip embedded uncompressed JFIF thumbnail while keeping the clean header.
                    out.write(0xFF)
                    out.write(marker)
                    out.write(0x00)
                    out.write(0x10)
                    out.write(jpeg, p + 2, 12)
                    out.write(0x00)
                    out.write(0x00)
                } else {
                    out.write(0xFF)
                    out.write(marker)
                    out.write(jpeg, p, len)
                }
            }
            p += len
            if (marker == 0xDA) {
                val start = p
                while (p + 1 < jpeg.size && !(u8(jpeg, p) == 0xFF && u8(jpeg, p + 1).let { it != 0 && it !in 0xD0..0xD7 })) p++
                if (p + 1 >= jpeg.size) return null
                out.write(jpeg, start, p - start)
            }
        }
    }

    private fun keep(b: ByteArray, marker: Int, at: Int, len: Int): Boolean = when (marker) {
        0xE0 -> startsWith(b, at, len, "JFIF\u0000")
        0xE2 -> startsWith(b, at, len, "ICC_PROFILE\u0000")
        0xEE -> startsWith(b, at, len, "Adobe")
        in 0xE1..0xEF, 0xFE -> false
        else -> true
    }

    private fun startsWith(b: ByteArray, at: Int, len: Int, text: String) =
        len >= text.length && text.indices.all { b[at + it] == text[it].code.toByte() }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    /** The rotation from the first Exif block, or 1 when there is none. */
    fun orientation(b: ByteArray): Int {
        var p = 2
        while (p < b.size && u8(b, p) == 0xFF) {
            while (p < b.size && u8(b, p) == 0xFF) p++
            if (p >= b.size) return 1
            val marker = u8(b, p++)
            if (marker == 0xDA || marker == 0xD9 || marker == 0x00 || marker == 0xD8) return 1
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (p + 2 > b.size) return 1
            val len = (u8(b, p) shl 8) or u8(b, p + 1)
            if (len < 2 || p + len > b.size) return 1
            if (marker == 0xE1 && startsWith(b, p + 2, len - 2, "Exif\u0000\u0000")) return tiffOrientation(b, p + 8, p + len)
            p += len
        }
        return 1
    }

    private fun tiffOrientation(b: ByteArray, t: Int, end: Int): Int {
        if (t + 8 > end) return 1
        val b0 = u8(b, t)
        val b1 = u8(b, t + 1)
        val little = when {
            b0 == 'I'.code && b1 == 'I'.code -> true
            b0 == 'M'.code && b1 == 'M'.code -> false
            else -> return 1
        }
        fun n(at: Int, bytes: Int): Long =
            (0 until bytes).fold(0L) { v, i -> (v shl 8) or u8(b, at + if (little) bytes - 1 - i else i).toLong() }
        if (n(t + 2, 2) != 42L) return 1
        val ifd = t + n(t + 4, 4)
        if (ifd < t || ifd + 2 > end) return 1
        val maxEntries = (end - ifd.toInt() - 2) / 12
        val count = minOf(n(ifd.toInt(), 2).toInt(), maxEntries)
        for (i in 0 until count) {
            val e = ifd.toInt() + 2 + i * 12
            if (n(e, 2) == 0x0112L) return n(e + 8, 2).toInt()
        }
        return 1
    }

    private fun orientationSegment(value: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 34) + "Exif\u0000\u0000MM".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, value.toByte(), 0, 0, 0, 0, 0, 0)
}
