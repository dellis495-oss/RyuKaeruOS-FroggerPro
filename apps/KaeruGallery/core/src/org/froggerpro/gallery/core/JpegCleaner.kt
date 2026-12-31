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
                out.write(0xFF)
                out.write(marker)
                out.write(jpeg, p, len)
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
        while (p + 4 <= b.size && u8(b, p) == 0xFF) {
            val marker = u8(b, p + 1)
            if (marker == 0xDA || marker == 0xD9) return 1
            val len = (u8(b, p + 2) shl 8) or u8(b, p + 3)
            if (len < 2 || p + 2 + len > b.size) return 1
            if (marker == 0xE1 && startsWith(b, p + 4, len - 2, "Exif\u0000\u0000")) return tiffOrientation(b, p + 10, p + 2 + len)
            p += 2 + len
        }
        return 1
    }

    private fun tiffOrientation(b: ByteArray, t: Int, end: Int): Int {
        if (t + 8 > end) return 1
        val little = u8(b, t) == 'I'.code
        fun n(at: Int, bytes: Int): Long =
            (0 until bytes).fold(0L) { v, i -> (v shl 8) or u8(b, at + if (little) bytes - 1 - i else i).toLong() }
        val ifd = t + n(t + 4, 4)
        if (ifd < t || ifd + 2 > end) return 1
        val count = n(ifd.toInt(), 2).toInt()
        for (i in 0 until count) {
            val e = ifd.toInt() + 2 + i * 12
            if (e + 12 > end) return 1
            if (n(e, 2) == 0x0112L) return n(e + 8, 2).toInt()
        }
        return 1
    }

    private fun orientationSegment(value: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 34) + "Exif\u0000\u0000MM".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, value.toByte(), 0, 0, 0, 0, 0, 0)
}
