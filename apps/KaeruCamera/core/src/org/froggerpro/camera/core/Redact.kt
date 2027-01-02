// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

/** Part of a picture in pixels; [right] and [bottom] are just outside. */
data class RedactArea(val left: Int, val top: Int, val right: Int, val bottom: Int)

enum class RedactStyle(val label: String) { BLUR("Blur"), COVER("Black out") }

/** Hides parts of a picture. The hidden pixels are replaced, not covered by a layer that could be taken off. */
object Redact {
    /** Blocks along the longer side of a blurred area. Few, because finer blocks let letters be worked out again. */
    private const val BLOCKS = 6
    private const val SMALLEST = 4

    /** The dragged rectangle, sorted and kept inside the picture. Null when it is too small to mean anything. */
    fun area(x1: Float, y1: Float, x2: Float, y2: Float, width: Int, height: Int): RedactArea? {
        val a = RedactArea(
            minOf(x1, x2).toInt().coerceIn(0, width), minOf(y1, y2).toInt().coerceIn(0, height),
            maxOf(x1, x2).toInt().coerceIn(0, width), maxOf(y1, y2).toInt().coerceIn(0, height),
        )
        return a.takeIf { it.right - it.left >= SMALLEST && it.bottom - it.top >= SMALLEST }
    }

    fun apply(pixels: IntArray, width: Int, height: Int, area: RedactArea, style: RedactStyle) {
        require(pixels.size >= width * height && area.left >= 0 && area.top >= 0 && area.right <= width && area.bottom <= height)
        val longer = maxOf(area.right - area.left, area.bottom - area.top)
        val block = if (style == RedactStyle.COVER) longer else (longer + BLOCKS - 1) / BLOCKS
        for (top in area.top until area.bottom step block) {
            for (left in area.left until area.right step block) {
                val right = minOf(left + block, area.right)
                val bottom = minOf(top + block, area.bottom)
                val colour = if (style == RedactStyle.COVER) BLACK else average(pixels, width, left, top, right, bottom)
                for (y in top until bottom) pixels.fill(colour, y * width + left, y * width + right)
            }
        }
    }

    private const val BLACK = 0xFF shl 24

    private fun average(p: IntArray, width: Int, left: Int, top: Int, right: Int, bottom: Int): Int {
        var r = 0L; var g = 0L; var b = 0L
        for (y in top until bottom) for (x in left until right) {
            val c = p[y * width + x]
            r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
        }
        val n = (right - left).toLong() * (bottom - top)
        return BLACK or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }
}
