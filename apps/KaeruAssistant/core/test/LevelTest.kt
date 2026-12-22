// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertLevelEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object LevelTest {
    fun homesFollowLevel() {
        assertLevelEq("/var/lib/kaeru-ai/observer", Level.OBSERVER.home, "observer home")
        assertLevelEq("/var/lib/kaeru-ai/operator", Level.OPERATOR.home, "operator home")
        assertLevelEq("/var/lib/kaeru-ai/admin", Level.CHROOT_ADMIN.home, "chroot admin home")
        assertLevelEq(Level.CHROOT_ADMIN.home, Level.PHONE_ADMIN.home, "admin levels share home")
    }

    fun raisingNeedsAuthLoweringDoesNot() {
        assertLevelEq(true, Level.OPERATOR.needsAuthToReach(Level.OBSERVER), "operator from observer")
        assertLevelEq(true, Level.PHONE_ADMIN.needsAuthToReach(Level.CHROOT_ADMIN), "phone from chroot")
        assertLevelEq(false, Level.OBSERVER.needsAuthToReach(Level.PHONE_ADMIN), "observer from phone")
        assertLevelEq(false, Level.OPERATOR.needsAuthToReach(Level.OPERATOR), "same level")
    }

    fun onlyAdminLevelsRunAsRoot() {
        assertLevelEq(false, Level.OBSERVER.runsAsRoot, "observer root")
        assertLevelEq(false, Level.OPERATOR.runsAsRoot, "operator root")
        assertLevelEq(true, Level.CHROOT_ADMIN.runsAsRoot, "chroot admin root")
        assertLevelEq(true, Level.PHONE_ADMIN.runsAsRoot, "phone admin root")
    }

    fun levelsAreOrdered() {
        assertLevelEq(
            listOf("OBSERVER", "OPERATOR", "CHROOT_ADMIN", "PHONE_ADMIN"),
            Level.values().map { it.name },
            "order",
        )
    }
}

fun main() {
    LevelTest.homesFollowLevel()
    LevelTest.raisingNeedsAuthLoweringDoesNot()
    LevelTest.onlyAdminLevelsRunAsRoot()
    LevelTest.levelsAreOrdered()
}
