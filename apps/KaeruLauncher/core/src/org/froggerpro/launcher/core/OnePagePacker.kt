// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** Packs off-page home items into the free cells of the single home page, row-major, first fit. */
object OnePagePacker {
    data class Rect(val x: Int, val y: Int, val spanX: Int, val spanY: Int)
    data class Item(val id: Int, val spanX: Int, val spanY: Int)
    data class Cell(val x: Int, val y: Int)

    /** New cell per item id; items that don't fit anywhere are absent from the result. */
    fun pack(cols: Int, rows: Int, occupied: List<Rect>, items: List<Item>): Map<Int, Cell> {
        if (cols <= 0 || rows <= 0) return emptyMap()
        val grid = Array(rows) { BooleanArray(cols) }
        fun mark(r: Rect) {
            for (y in maxOf(0, r.y) until minOf(rows, r.y + r.spanY))
                for (x in maxOf(0, r.x) until minOf(cols, r.x + r.spanX)) grid[y][x] = true
        }
        fun free(x: Int, y: Int, sx: Int, sy: Int): Boolean {
            for (j in y until y + sy) for (i in x until x + sx) if (grid[j][i]) return false
            return true
        }
        occupied.forEach(::mark)
        val out = LinkedHashMap<Int, Cell>()
        for (it in items) {
            val sx = it.spanX.coerceAtLeast(1)
            val sy = it.spanY.coerceAtLeast(1)
            if (sx > cols || sy > rows) continue
            search@ for (y in 0..rows - sy) for (x in 0..cols - sx) {
                if (free(x, y, sx, sy)) {
                    mark(Rect(x, y, sx, sy))
                    out[it.id] = Cell(x, y)
                    break@search
                }
            }
        }
        return out
    }
}
