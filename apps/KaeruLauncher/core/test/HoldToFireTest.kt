// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqH(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object HoldToFireTest {
    fun firesAtThreshold() {
        val h = HoldToFire(1500)
        h.down(0)
        val p = h.tick(1499)
        if (p >= 1f) throw AssertionError("progress at 1499 should be < 1, was $p")
        eqH(false, h.fired, "not fired at 1499")
        eqH(1f, h.tick(1500), "progress at 1500")
        eqH(true, h.fired, "fired at 1500")
        eqH(true, h.up(1600), "up after fire reports fired")
    }

    fun cancelPaths() {
        val a = HoldToFire(1500)
        a.down(0)
        eqH(false, a.up(1499), "early release")
        eqH(false, a.fired, "early release not fired")

        val b = HoldToFire(1500)
        b.down(0); b.cancel()
        b.tick(2000)
        eqH(false, b.fired, "cancel then tick")

        val c = HoldToFire(1500)
        c.down(0); c.tick(1500)
        eqH(true, c.fired, "first hold fires")
        c.down(3000)
        eqH(false, c.up(3100), "second short hold does not fire")

        val d = HoldToFire(1500)
        eqH(false, d.up(5000), "up without down")
        eqH(0f, d.tick(5000), "tick without down")
    }

    fun firesOnlyOnce() {
        val h = HoldToFire(1500)
        var fires = 0
        h.down(0)
        for (t in listOf(1500L, 1600L, 2000L)) { val before = h.fired; h.tick(t); if (!before && h.fired) fires++ }
        eqH(1, fires, "single fire")
    }

    fun dragCancels() {
        val h = HoldToFire(1500)
        h.down(0)
        h.move(movedPx = 5f, slopPx = 8f)
        h.tick(800)
        h.move(movedPx = 9f, slopPx = 8f) // scroll took the drag
        eqH(0f, h.tick(1600), "drag past slop cancels")
        eqH(false, h.fired, "never fires after drag")
        eqH(false, h.isHeld, "drag ends the hold")
        h.down(2000)
        h.move(movedPx = 3f, slopPx = 8f)
        h.tick(3500)
        eqH(true, h.fired, "jitter within slop still fires")
    }
}

fun main() {
    HoldToFireTest.firesAtThreshold()
    HoldToFireTest.cancelPaths()
    HoldToFireTest.firesOnlyOnce()
    HoldToFireTest.dragCancels()
}
