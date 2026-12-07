// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertModEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object ModifierStateTest {
    fun tapOnceIsOneShot() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = false)
        assertModEq(ModLevel.ONE_SHOT, m.ctrl, "ctrl one-shot")
        assertModEq(ModifierState.META_CTRL_ON, m.metaState(), "meta ctrl")
    }

    fun doubleTapLocks() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = true)
        assertModEq(ModLevel.LOCKED, m.ctrl, "ctrl locked")
    }

    fun tapLockedTurnsOff() {
        val m = ModifierState()
        m.tap(Mod.ALT, doubleTap = true)
        assertModEq(ModLevel.LOCKED, m.alt, "alt locked")
        m.tap(Mod.ALT, doubleTap = false)
        assertModEq(ModLevel.OFF, m.alt, "alt off after tap")
    }

    fun oneShotClearsAfterArrow() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = false)
        val out = KeyEncoder.encode(TermKey.LEFT, longPress = false, mods = m)
        assertModEq(Output.Key(KeyEncoder.KEYCODE_DPAD_LEFT, ModifierState.META_CTRL_ON), out, "ctrl+left")
        assertModEq(ModLevel.OFF, m.ctrl, "ctrl cleared after arrow")
    }

    fun lockedSurvivesThreeKeys() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = true)
        repeat(3) {
            KeyEncoder.encodeChar('c', m)
            assertModEq(ModLevel.LOCKED, m.ctrl, "ctrl stays locked #$it")
        }
    }
}

fun main() {
    ModifierStateTest.tapOnceIsOneShot()
    ModifierStateTest.doubleTapLocks()
    ModifierStateTest.tapLockedTurnsOff()
    ModifierStateTest.oneShotClearsAfterArrow()
    ModifierStateTest.lockedSurvivesThreeKeys()
}
