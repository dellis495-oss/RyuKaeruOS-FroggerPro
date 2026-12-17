// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common.bridge

private fun assertSnapEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object StatusSnapshotTest {
    fun roundTrip() {
        val snap = StatusSnapshot(mapOf("kali" to "up", "blackarch" to "idle"), "hardened", false)
        assertSnapEq(snap, StatusSnapshot.fromRows(snap.toRows()), "round trip")
    }

    fun parsesMissingAndGarbage() {
        assertSnapEq(StatusSnapshot(emptyMap(), "unknown", null), StatusSnapshot.fromRows(emptyList()), "empty")
        val s = StatusSnapshot.fromRows(listOf("tor" to "maybe", "chroot." to "up", "zzz" to "1"))
        assertSnapEq(null, s.tor, "tor garbage")
        assertSnapEq(emptyMap<String, String>(), s.chroots, "chroots garbage")
    }
}

fun main() {
    StatusSnapshotTest.roundTrip()
    StatusSnapshotTest.parsesMissingAndGarbage()
}
