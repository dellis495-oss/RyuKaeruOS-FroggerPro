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

    fun profilesHaveTwelveKeysAndCycle() {
        assertKeyEq(12, TermProfile.SHELL.keys().size, "SHELL 12 keys")
        assertKeyEq(12, TermProfile.CODE.keys().size, "CODE 12 keys")
        assertKeyEq(12, TermProfile.TMUX_FN.keys().size, "TMUX_FN 12 keys")
        assertKeyEq(TermProfile.CODE, TermProfile.SHELL.next(), "SHELL -> CODE")
        assertKeyEq(TermProfile.TMUX_FN, TermProfile.CODE.next(), "CODE -> TMUX_FN")
        assertKeyEq(TermProfile.SHELL, TermProfile.TMUX_FN.next(), "TMUX_FN -> SHELL")
    }

    fun codeProfileKeys() {
        val m = ModifierState()
        assertKeyEq(Output.Text("{"), KeyEncoder.encode(TermKey.BRACE, false, m), "brace tap")
        assertKeyEq(Output.Text("}"), KeyEncoder.encode(TermKey.BRACE, true, m), "brace long")
        assertKeyEq(Output.Text("["), KeyEncoder.encode(TermKey.BRACKET, false, m), "bracket tap")
        assertKeyEq(Output.Text("]"), KeyEncoder.encode(TermKey.BRACKET, true, m), "bracket long")
        assertKeyEq(Output.Text("("), KeyEncoder.encode(TermKey.PAREN, false, m), "paren tap")
        assertKeyEq(Output.Text(")"), KeyEncoder.encode(TermKey.PAREN, true, m), "paren long")
        assertKeyEq(Output.Text("<"), KeyEncoder.encode(TermKey.ANGLE, false, m), "angle tap")
        assertKeyEq(Output.Text(">"), KeyEncoder.encode(TermKey.ANGLE, true, m), "angle long")
        assertKeyEq(Output.Text("$"), KeyEncoder.encode(TermKey.DOLLAR, false, m), "dollar tap")
        assertKeyEq(Output.Text("@"), KeyEncoder.encode(TermKey.DOLLAR, true, m), "dollar long")
        assertKeyEq(Output.Text("\""), KeyEncoder.encode(TermKey.QUOTE, false, m), "quote tap")
        assertKeyEq(Output.Text("'"), KeyEncoder.encode(TermKey.QUOTE, true, m), "quote long")
        assertKeyEq(Output.Text(";"), KeyEncoder.encode(TermKey.SEMI, false, m), "semi tap")
        assertKeyEq(Output.Text(":"), KeyEncoder.encode(TermKey.SEMI, true, m), "semi long")
        assertKeyEq(Output.Text("="), KeyEncoder.encode(TermKey.EQUAL, false, m), "equal tap")
        assertKeyEq(Output.Text("+"), KeyEncoder.encode(TermKey.EQUAL, true, m), "equal long")
        assertKeyEq(Output.Text("!"), KeyEncoder.encode(TermKey.BANG, false, m), "bang tap")
        assertKeyEq(Output.Text("#"), KeyEncoder.encode(TermKey.BANG, true, m), "bang long")
    }

    fun functionKeysVt100AndModified() {
        val m = ModifierState()
        assertKeyEq(Output.Text("\u001bOP"), KeyEncoder.encode(TermKey.F1, false, m), "F1")
        assertKeyEq(Output.Text("\u001bOQ"), KeyEncoder.encode(TermKey.F2, false, m), "F2")
        assertKeyEq(Output.Text("\u001bOR"), KeyEncoder.encode(TermKey.F3, false, m), "F3")
        assertKeyEq(Output.Text("\u001bOS"), KeyEncoder.encode(TermKey.F4, false, m), "F4")
        assertKeyEq(Output.Text("\u001b[15~"), KeyEncoder.encode(TermKey.F5, false, m), "F5")
        assertKeyEq(Output.Text("\u001b[17~"), KeyEncoder.encode(TermKey.F6, false, m), "F6")
        assertKeyEq(Output.Text("\u001b[18~"), KeyEncoder.encode(TermKey.F1, true, m), "F7")
        assertKeyEq(Output.Text("\u001b[19~"), KeyEncoder.encode(TermKey.F2, true, m), "F8")
        assertKeyEq(Output.Text("\u001b[20~"), KeyEncoder.encode(TermKey.F3, true, m), "F9")
        assertKeyEq(Output.Text("\u001b[21~"), KeyEncoder.encode(TermKey.F4, true, m), "F10")
        assertKeyEq(Output.Text("\u001b[23~"), KeyEncoder.encode(TermKey.F5, true, m), "F11")
        assertKeyEq(Output.Text("\u001b[24~"), KeyEncoder.encode(TermKey.F6, true, m), "F12")

        m.tap(Mod.CTRL, doubleTap = false)
        assertKeyEq(Output.Text("\u001b[1;5P"), KeyEncoder.encode(TermKey.F1, false, m), "Ctrl+F1")
        assertKeyEq(ModLevel.OFF, m.ctrl, "Ctrl consumed on F1")

        m.tap(Mod.ALT, doubleTap = false)
        assertKeyEq(Output.Text("\u001b[15;3~"), KeyEncoder.encode(TermKey.F5, false, m), "Alt+F5")
        assertKeyEq(ModLevel.OFF, m.alt, "Alt consumed on F5")
    }

    fun directControlChords() {
        val m = ModifierState()
        assertKeyEq(Output.Text("\u0003"), KeyEncoder.encode(TermKey.CHORD_CD, false, m), "^C")
        assertKeyEq(Output.Text("\u0004"), KeyEncoder.encode(TermKey.CHORD_CD, true, m), "^D")
        assertKeyEq(Output.Text("\u001a"), KeyEncoder.encode(TermKey.CHORD_ZR, false, m), "^Z")
        assertKeyEq(Output.Text("\u0012"), KeyEncoder.encode(TermKey.CHORD_ZR, true, m), "^R")
        assertKeyEq(Output.Text("\u0002"), KeyEncoder.encode(TermKey.CHORD_BA, false, m), "^B")
        assertKeyEq(Output.Text("\u0001"), KeyEncoder.encode(TermKey.CHORD_BA, true, m), "^A")
    }
}

fun main() {
    KeyEncoderTest.ctrlLetter()
    KeyEncoderTest.ctrlUpperSameAsLower()
    KeyEncoderTest.altLetterEscPrefix()
    KeyEncoderTest.ctrlDigitUsesMetaState()
    KeyEncoderTest.longPressMap()
    KeyEncoderTest.plainCharNoMods()
    KeyEncoderTest.profilesHaveTwelveKeysAndCycle()
    KeyEncoderTest.codeProfileKeys()
    KeyEncoderTest.functionKeysVt100AndModified()
    KeyEncoderTest.directControlChords()
}
