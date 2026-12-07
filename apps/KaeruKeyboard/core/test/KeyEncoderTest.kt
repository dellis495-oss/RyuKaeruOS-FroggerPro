// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertKeyEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object KeyEncoderTest {
    fun ctrlLetter() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = false)
        assertKeyEq(Output.Text("\u0003"), KeyEncoder.encodeChar('c', m), "ctrl+c")
        assertKeyEq(ModLevel.OFF, m.ctrl, "ctrl consumed")
    }

    fun ctrlUpperSameAsLower() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = false)
        assertKeyEq(Output.Text("\u0003"), KeyEncoder.encodeChar('C', m), "ctrl+C")
    }

    fun altLetterEscPrefix() {
        val m = ModifierState()
        m.tap(Mod.ALT, doubleTap = false)
        assertKeyEq(Output.Text("\u001bx"), KeyEncoder.encodeChar('x', m), "alt+x")
        assertKeyEq(ModLevel.OFF, m.alt, "alt consumed")
    }

    fun ctrlDigitUsesMetaState() {
        val m = ModifierState()
        m.tap(Mod.CTRL, doubleTap = false)
        assertKeyEq(Output.Key(8, ModifierState.META_CTRL_ON), KeyEncoder.encodeChar('1', m), "ctrl+1")
        assertKeyEq(ModLevel.OFF, m.ctrl, "ctrl consumed after digit")
    }

    fun longPressMap() {
        val m = ModifierState()
        assertKeyEq(Output.Key(KeyEncoder.KEYCODE_MOVE_HOME, 0), KeyEncoder.encode(TermKey.LEFT, true, m), "long left")
        assertKeyEq(Output.Key(KeyEncoder.KEYCODE_MOVE_END, 0), KeyEncoder.encode(TermKey.RIGHT, true, m), "long right")
        assertKeyEq(Output.Key(KeyEncoder.KEYCODE_PAGE_UP, 0), KeyEncoder.encode(TermKey.UP, true, m), "long up")
        assertKeyEq(Output.Key(KeyEncoder.KEYCODE_PAGE_DOWN, 0), KeyEncoder.encode(TermKey.DOWN, true, m), "long down")
        assertKeyEq(Output.Text("_"), KeyEncoder.encode(TermKey.DASH, true, m), "long dash")
        assertKeyEq(Output.Text("\\"), KeyEncoder.encode(TermKey.SLASH, true, m), "long slash")
        assertKeyEq(Output.Text("&"), KeyEncoder.encode(TermKey.PIPE, true, m), "long pipe")
        assertKeyEq(Output.Text("`"), KeyEncoder.encode(TermKey.TILDE, true, m), "long tilde")
    }

    fun plainCharNoMods() {
        val m = ModifierState()
        assertKeyEq(Output.Text("a"), KeyEncoder.encodeChar('a', m), "plain a")
    }
}

fun main() {
    KeyEncoderTest.ctrlLetter()
    KeyEncoderTest.ctrlUpperSameAsLower()
    KeyEncoderTest.altLetterEscPrefix()
    KeyEncoderTest.ctrlDigitUsesMetaState()
    KeyEncoderTest.longPressMap()
    KeyEncoderTest.plainCharNoMods()
}
