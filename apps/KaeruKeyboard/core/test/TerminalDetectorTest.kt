// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object TerminalDetectorTest {
    fun nullTypeIsTerminal() {
        assertEq(true, TerminalDetector.isTerminal(0, "com.example", TerminalOverride.AUTO), "TYPE_NULL")
    }

    fun termuxStyleVisiblePasswordNoSuggestions() {
        val t = TerminalDetector.TYPE_CLASS_TEXT or
            TerminalDetector.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            TerminalDetector.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertEq(true, TerminalDetector.isTerminal(t, "x", TerminalOverride.AUTO), "Termux style")
    }

    fun visiblePasswordWithoutNoSuggestionsIsNot() {
        val t = TerminalDetector.TYPE_CLASS_TEXT or TerminalDetector.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        assertEq(false, TerminalDetector.isTerminal(t, "x", TerminalOverride.AUTO), "Visible password alone")
    }

    fun knownPackagePlainText() {
        assertEq(true, TerminalDetector.isTerminal(0x1, "org.connectbot", TerminalOverride.AUTO), "ConnectBot plain")
        assertEq(true, TerminalDetector.isTerminal(0x1, "org.froggerpro.ryuheart", TerminalOverride.AUTO), "RyuHeart plain")
    }

    fun passwordInTerminalAppStaysPassword() {
        val textPw = TerminalDetector.TYPE_CLASS_TEXT or TerminalDetector.TYPE_TEXT_VARIATION_PASSWORD
        val webPw = TerminalDetector.TYPE_CLASS_TEXT or TerminalDetector.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val numPw = TerminalDetector.TYPE_CLASS_NUMBER or TerminalDetector.TYPE_NUMBER_VARIATION_PASSWORD
        for (pw in listOf(textPw, webPw, numPw)) {
            assertEq(false, TerminalDetector.isTerminal(pw, "com.termux", TerminalOverride.AUTO), "pw auto $pw")
            assertEq(false, TerminalDetector.isTerminal(pw, "com.termux", TerminalOverride.FORCE_ON), "pw force $pw")
        }
    }

    fun overrides() {
        assertEq(true, TerminalDetector.isTerminal(0x1, "x", TerminalOverride.FORCE_ON), "FORCE_ON")
        assertEq(false, TerminalDetector.isTerminal(0, "com.termux", TerminalOverride.FORCE_OFF), "FORCE_OFF")
        assertEq(false, TerminalDetector.isTerminal(0, "com.termux", TerminalOverride.AUTO, autoDetect = false), "autodetect off")
        assertEq(true, TerminalDetector.isTerminal(0x1, "x", TerminalOverride.FORCE_ON, autoDetect = false), "force_on wins over autodetect off")
    }
}

fun main() {
    TerminalDetectorTest.nullTypeIsTerminal()
    TerminalDetectorTest.termuxStyleVisiblePasswordNoSuggestions()
    TerminalDetectorTest.visiblePasswordWithoutNoSuggestionsIsNot()
    TerminalDetectorTest.knownPackagePlainText()
    TerminalDetectorTest.passwordInTerminalAppStaysPassword()
    TerminalDetectorTest.overrides()
}
