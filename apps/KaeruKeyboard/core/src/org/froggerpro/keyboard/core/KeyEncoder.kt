// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

object KeyEncoder {
    const val KEYCODE_ESC = 111
    const val KEYCODE_TAB = 61
    const val KEYCODE_DPAD_UP = 19
    const val KEYCODE_DPAD_DOWN = 20
    const val KEYCODE_DPAD_LEFT = 21
    const val KEYCODE_DPAD_RIGHT = 22
    const val KEYCODE_MOVE_HOME = 122
    const val KEYCODE_MOVE_END = 123
    const val KEYCODE_PAGE_UP = 92
    const val KEYCODE_PAGE_DOWN = 93
    const val KEYCODE_0 = 7
    const val KEYCODE_A = 29

    fun encode(key: TermKey, longPress: Boolean, mods: ModifierState): Output? {
        if (key == TermKey.CTRL || key == TermKey.ALT) return null
        return when (key) {
            TermKey.ESC -> keyOut(KEYCODE_ESC, mods)
            TermKey.TAB -> keyOut(KEYCODE_TAB, mods)
            TermKey.LEFT -> keyOut(if (longPress) KEYCODE_MOVE_HOME else KEYCODE_DPAD_LEFT, mods)
            TermKey.RIGHT -> keyOut(if (longPress) KEYCODE_MOVE_END else KEYCODE_DPAD_RIGHT, mods)
            TermKey.UP -> keyOut(if (longPress) KEYCODE_PAGE_UP else KEYCODE_DPAD_UP, mods)
            TermKey.DOWN -> keyOut(if (longPress) KEYCODE_PAGE_DOWN else KEYCODE_DPAD_DOWN, mods)
            TermKey.PIPE -> encodeChar(if (longPress) '&' else '|', mods)
            TermKey.TILDE -> encodeChar(if (longPress) '`' else '~', mods)
            TermKey.SLASH -> encodeChar(if (longPress) '\\' else '/', mods)
            TermKey.DASH -> encodeChar(if (longPress) '_' else '-', mods)
            TermKey.BRACE -> encodeChar(if (longPress) '}' else '{', mods)
            TermKey.BRACKET -> encodeChar(if (longPress) ']' else '[', mods)
            TermKey.PAREN -> encodeChar(if (longPress) ')' else '(', mods)
            TermKey.ANGLE -> encodeChar(if (longPress) '>' else '<', mods)
            TermKey.DOLLAR -> encodeChar(if (longPress) '@' else '$', mods)
            TermKey.QUOTE -> encodeChar(if (longPress) '\'' else '"', mods)
            TermKey.SEMI -> encodeChar(if (longPress) ':' else ';', mods)
            TermKey.EQUAL -> encodeChar(if (longPress) '+' else '=', mods)
            TermKey.BANG -> encodeChar(if (longPress) '#' else '!', mods)
            TermKey.F1 -> encodeFunctionKey(if (longPress) 7 else 1, mods)
            TermKey.F2 -> encodeFunctionKey(if (longPress) 8 else 2, mods)
            TermKey.F3 -> encodeFunctionKey(if (longPress) 9 else 3, mods)
            TermKey.F4 -> encodeFunctionKey(if (longPress) 10 else 4, mods)
            TermKey.F5 -> encodeFunctionKey(if (longPress) 11 else 5, mods)
            TermKey.F6 -> encodeFunctionKey(if (longPress) 12 else 6, mods)
            TermKey.CHORD_CD -> encodeControlChord(if (longPress) 'd' else 'c', mods)
            TermKey.CHORD_ZR -> encodeControlChord(if (longPress) 'r' else 'z', mods)
            TermKey.CHORD_BA -> encodeControlChord(if (longPress) 'a' else 'b', mods)
            TermKey.CTRL, TermKey.ALT -> null
        }
    }

    /** Encodes VT100/xterm ANSI escape sequences for F1..F12, respecting active Alt/Ctrl modifiers. */
    fun encodeFunctionKey(n: Int, mods: ModifierState): Output.Text {
        require(n in 1..12) { "Function key out of range: F$n" }
        val hasCtrl = mods.ctrl != ModLevel.OFF
        val hasAlt = mods.alt != ModLevel.OFF
        mods.consume()

        val modParam = 1 + (if (hasAlt) 2 else 0) + (if (hasCtrl) 4 else 0)
        val seq = if (modParam == 1) {
            when (n) {
                1 -> "\u001bOP"
                2 -> "\u001bOQ"
                3 -> "\u001bOR"
                4 -> "\u001bOS"
                5 -> "\u001b[15~"
                6 -> "\u001b[17~"
                7 -> "\u001b[18~"
                8 -> "\u001b[19~"
                9 -> "\u001b[20~"
                10 -> "\u001b[21~"
                11 -> "\u001b[23~"
                12 -> "\u001b[24~"
                else -> ""
            }
        } else {
            when (n) {
                1 -> "\u001b[1;${modParam}P"
                2 -> "\u001b[1;${modParam}Q"
                3 -> "\u001b[1;${modParam}R"
                4 -> "\u001b[1;${modParam}S"
                5 -> "\u001b[15;${modParam}~"
                6 -> "\u001b[17;${modParam}~"
                7 -> "\u001b[18;${modParam}~"
                8 -> "\u001b[19;${modParam}~"
                9 -> "\u001b[20;${modParam}~"
                10 -> "\u001b[21;${modParam}~"
                11 -> "\u001b[23;${modParam}~"
                12 -> "\u001b[24;${modParam}~"
                else -> ""
            }
        }
        return Output.Text(seq)
    }

    /** Encodes a direct ASCII control chord (e.g. 'c' -> ^C / 0x03, 'b' -> ^B / 0x02). */
    fun encodeControlChord(letter: Char, mods: ModifierState): Output.Text {
        val lower = letter.lowercaseChar()
        require(lower in 'a'..'z') { "Control chord requires ASCII letter: $letter" }
        val hasAlt = mods.alt != ModLevel.OFF
        mods.consume()
        val ctrlChar = (lower.code - 96).toChar()
        return Output.Text(if (hasAlt) "\u001b$ctrlChar" else ctrlChar.toString())
    }

    fun encodeChar(c: Char, mods: ModifierState): Output {
        val hasCtrl = mods.ctrl != ModLevel.OFF
        val hasAlt = mods.alt != ModLevel.OFF
        val meta = mods.metaState()
        mods.consume()

        if (hasCtrl) {
            val ctrlChar: Char? = when (c) {
                in 'a'..'z' -> (c.code - 96).toChar()
                in 'A'..'Z' -> (c.lowercaseChar().code - 96).toChar()
                '[', '`' -> '\u001b'
                '\\' -> '\u001c'
                ']' -> '\u001d'
                '^' -> '\u001e'
                '_' -> '\u001f'
                ' ', '@' -> '\u0000'
                else -> null
            }
            if (ctrlChar != null) {
                val payload = if (hasAlt) "\u001b$ctrlChar" else ctrlChar.toString()
                return Output.Text(payload)
            }
            return Output.Key(charToKeyCode(c), meta)
        }

        if (hasAlt) {
            return Output.Text("\u001b$c")
        }
        return Output.Text(c.toString())
    }

    private fun keyOut(keyCode: Int, mods: ModifierState): Output.Key {
        val meta = mods.metaState()
        mods.consume()
        return Output.Key(keyCode, meta)
    }

    private fun charToKeyCode(c: Char): Int = when (c) {
        in '0'..'9' -> KEYCODE_0 + (c - '0')
        in 'a'..'z' -> KEYCODE_A + (c - 'a')
        in 'A'..'Z' -> KEYCODE_A + (c - 'A')
        '-' -> 69
        '=' -> 70
        '[' -> 71
        ']' -> 72
        '\\' -> 73
        ';' -> 74
        '\'' -> 75
        '/' -> 76
        ',' -> 55
        '.' -> 56
        '`' -> 68
        ' ' -> 62
        else -> 0
    }
}
