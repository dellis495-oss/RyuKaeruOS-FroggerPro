// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqP(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object OnePagePackerTest {
    fun fillsFirstFreeCells() {
        val occ = listOf(OnePagePacker.Rect(0, 0, 5, 1))
        val out = OnePagePacker.pack(5, 5, occ, listOf(OnePagePacker.Item(7, 1, 1), OnePagePacker.Item(8, 1, 1)))
        eqP(OnePagePacker.Cell(0, 1), out[7], "first")
        eqP(OnePagePacker.Cell(1, 1), out[8], "second")
    }

    fun respectsSpansAndSkipsWhatDoesNotFit() {
        val occ = listOf(OnePagePacker.Rect(0, 0, 4, 4), OnePagePacker.Rect(0, 4, 3, 1))
        val items = listOf(
            OnePagePacker.Item(1, 5, 1), // no full row free
            OnePagePacker.Item(2, 1, 2), // column 4, rows 0-1
            OnePagePacker.Item(3, 2, 1), // row 4, cols 3-4
        )
        val out = OnePagePacker.pack(5, 5, occ, items)
        eqP(null, out[1], "too wide")
        eqP(OnePagePacker.Cell(4, 0), out[2], "tall")
        eqP(OnePagePacker.Cell(3, 4), out[3], "wide")
    }

    fun placedItemsOccupyCells() {
        val out = OnePagePacker.pack(2, 1, emptyList(),
            listOf(OnePagePacker.Item(1, 1, 1), OnePagePacker.Item(2, 1, 1), OnePagePacker.Item(3, 1, 1)))
        eqP(OnePagePacker.Cell(0, 0), out[1], "a")
        eqP(OnePagePacker.Cell(1, 0), out[2], "b")
        eqP(null, out[3], "full")
    }

    fun ignoresOutOfBoundsOccupants() {
        val out = OnePagePacker.pack(2, 2, listOf(OnePagePacker.Rect(-1, -1, 9, 2)), listOf(OnePagePacker.Item(1, 1, 1)))
        eqP(OnePagePacker.Cell(0, 1), out[1], "clipped")
    }
}

fun main() {
    OnePagePackerTest.fillsFirstFreeCells()
    OnePagePackerTest.respectsSpansAndSkipsWhatDoesNotFit()
    OnePagePackerTest.placedItemsOccupyCells()
    OnePagePackerTest.ignoresOutOfBoundsOccupants()
}
