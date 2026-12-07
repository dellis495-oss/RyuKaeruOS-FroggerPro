// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertBridgeEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object BridgeActionTest {
    private val roles = setOf("BLUE", "OSINT", "MOBILE", "DARK", "WIRELESS")
    private val modes = setOf("ops", "dark", "hardened", "lab", "rf")

    fun parsesShell() {
        assertBridgeEq(BridgeAction.Shell, BridgeAction.Parser.parse("shell", roles, modes), "shell")
    }

    fun parsesRole() {
        assertBridgeEq(BridgeAction.Role("BLUE"), BridgeAction.Parser.parse("role:BLUE", roles, modes), "role:BLUE")
    }

    fun parsesOsMode() {
        assertBridgeEq(BridgeAction.OsMode("hardened"), BridgeAction.Parser.parse("osmode:hardened", roles, modes), "osmode:hardened")
    }

    fun rejectsGarbage() {
        val bad = listOf(null, "", "role:", "role:blue", "role:../../x", " shell", "shell ", "osmode:", "osmode:root", "shell;rm")
        for (s in bad) {
            assertBridgeEq(null, BridgeAction.Parser.parse(s, roles, modes), "reject '$s'")
        }
    }
}

fun main() {
    BridgeActionTest.parsesShell()
    BridgeActionTest.parsesRole()
    BridgeActionTest.parsesOsMode()
    BridgeActionTest.rejectsGarbage()
}
