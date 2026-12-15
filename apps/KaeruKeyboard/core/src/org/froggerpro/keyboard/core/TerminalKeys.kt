// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

enum class TermKey(val label: String, val longLabel: String?) {
    CTRL("Ctrl", null),
    ALT("Alt", null),
    ESC("Esc", null),
    TAB("Tab", null),
    LEFT("←", "Home"),
    DOWN("↓", "PgDn"),
    UP("↑", "PgUp"),
    RIGHT("→", "End"),
    PIPE("|", "&"),
    TILDE("~", "`"),
    SLASH("/", "\\"),
    DASH("-", "_"),

    // CODE profile keys
    BRACE("{", "}"),
    BRACKET("[", "]"),
    PAREN("(", ")"),
    ANGLE("<", ">"),
    DOLLAR("$", "@"),
    QUOTE("\"", "'"),
    SEMI(";", ":"),
    EQUAL("=", "+"),
    BANG("!", "#"),

    // TMUX / FN profile keys
    F1("F1", "F7"),
    F2("F2", "F8"),
    F3("F3", "F9"),
    F4("F4", "F10"),
    F5("F5", "F11"),
    F6("F6", "F12"),
    CHORD_CD("^C", "^D"),
    CHORD_ZR("^Z", "^R"),
    CHORD_BA("^B", "^A"),
}

enum class TermProfile(val label: String, val badge: String) {
    SHELL("SHELL", "SH"),
    CODE("CODE", "CODE"),
    TMUX_FN("TMUX / FN", "FN");

    fun next(): TermProfile = when (this) {
        SHELL -> CODE
        CODE -> TMUX_FN
        TMUX_FN -> SHELL
    }

    fun keys(): List<TermKey> = when (this) {
        SHELL -> listOf(
            TermKey.CTRL, TermKey.ALT, TermKey.ESC, TermKey.TAB,
            TermKey.LEFT, TermKey.DOWN, TermKey.UP, TermKey.RIGHT,
            TermKey.PIPE, TermKey.TILDE, TermKey.SLASH, TermKey.DASH,
        )
        CODE -> listOf(
            TermKey.CTRL, TermKey.ESC, TermKey.TAB,
            TermKey.BRACE, TermKey.BRACKET, TermKey.PAREN, TermKey.ANGLE,
            TermKey.DOLLAR, TermKey.QUOTE, TermKey.SEMI, TermKey.EQUAL, TermKey.BANG,
        )
        TMUX_FN -> listOf(
            TermKey.CTRL, TermKey.ALT, TermKey.ESC,
            TermKey.F1, TermKey.F2, TermKey.F3, TermKey.F4, TermKey.F5, TermKey.F6,
            TermKey.CHORD_CD, TermKey.CHORD_ZR, TermKey.CHORD_BA,
        )
    }
}

sealed class Output {
    data class Text(val s: String) : Output()
    data class Key(val keyCode: Int, val meta: Int) : Output()
}
