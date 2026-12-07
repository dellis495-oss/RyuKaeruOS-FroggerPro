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
            TermKey.CTRL, TermKey.ALT -> null
        }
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
