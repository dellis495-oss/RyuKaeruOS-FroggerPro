// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

fun main() {
    val w = 64; val h = 48
    fun picture() = IntArray(w * h) { i -> if ((i % w + i / w) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }

    // The dragged corners may come in any order and leave the picture.
    check(Redact.area(50f, 40f, 10f, 8f, w, h) == RedactArea(10, 8, 50, 40))
    check(Redact.area(-20f, -5f, 1000f, 1000f, w, h) == RedactArea(0, 0, w, h))
    check(Redact.area(10f, 10f, 11f, 30f, w, h) == null) { "a tap is not an area" }

    val area = RedactArea(16, 8, 48, 40)
    val cover = picture(); Redact.apply(cover, w, h, area, RedactStyle.COVER)
    val blur = picture(); Redact.apply(blur, w, h, area, RedactStyle.BLUR)
    val before = picture()
    for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x
        if (x in 16 until 48 && y in 8 until 40) {
            check(cover[i] == 0xFF000000.toInt())
        } else {
            check(cover[i] == before[i] && blur[i] == before[i]) { "outside must stay the same at $x,$y" }
        }
    }
    // Few enough blocks that letters cannot be read back: at most 6 across the longer side.
    val colours = HashSet<Int>()
    for (y in 8 until 40) for (x in 16 until 48) colours += blur[y * w + x]
    check(colours.size <= 36) { "${colours.size} blocks" }
    check(colours.none { it == 0xFFFFFFFF.toInt() }) { "a block still shows a source pixel" }

    // A wide thin strip (a number plate) must not get more blocks than that either.
    val strip = IntArray(600 * 20) { if (it % 7 < 3) -1 else 0xFF000000.toInt() }
    Redact.apply(strip, 600, 20, RedactArea(0, 0, 600, 20), RedactStyle.BLUR)
    var changes = 0
    for (x in 1 until 600) if (strip[x] != strip[x - 1]) changes++
    check(changes <= 5) { "$changes edges in the strip" }
}
