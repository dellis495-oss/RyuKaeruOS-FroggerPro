// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import org.froggerpro.launcher.core.TouchGate.Action

private fun eqG(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object TouchGateTest {
    fun clearTouchesPass() {
        val g = TouchGate()
        eqG(Action.PASS, g.next(isDown = true, covered = false), "down")
        eqG(Action.PASS, g.next(isDown = false, covered = false), "move")
    }

    fun coveredFromTheStartIsDropped() {
        val g = TouchGate()
        eqG(Action.DROP, g.next(isDown = true, covered = true), "covered down")
        eqG(Action.DROP, g.next(isDown = false, covered = false), "the rest of that gesture")
        eqG(Action.PASS, g.next(isDown = true, covered = false), "next clear down")
    }

    fun coveredMidwayCancelsOnce() {
        val g = TouchGate()
        val hold = HoldToFire(1500)
        g.next(isDown = true, covered = false)
        hold.down(0)
        hold.tick(700)
        eqG(Action.CANCEL, g.next(isDown = false, covered = true), "covered while held")
        hold.cancel()
        eqG(Action.DROP, g.next(isDown = false, covered = true), "one cancel only")
        eqG(Action.DROP, g.next(isDown = false, covered = false), "uncovering does not resume the gesture")
        hold.tick(5000)
        eqG(false, hold.fired, "a cancelled hold never fires")
    }
}

fun main() {
    TouchGateTest.clearTouchesPass()
    TouchGateTest.coveredFromTheStartIsDropped()
    TouchGateTest.coveredMidwayCancelsOnce()
}
