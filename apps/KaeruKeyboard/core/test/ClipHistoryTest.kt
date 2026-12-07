// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun assertClipEq(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object ClipHistoryTest {
    fun keepsNewestFirst() {
        val h = ClipHistory()
        h.offer("one", false, false, false)
        h.offer("two", false, false, false)
        assertClipEq(listOf("two", "one"), h.items(), "newest first")
    }

    fun dedupesMovesToTop() {
        val h = ClipHistory()
        h.offer("a", false, false, false)
        h.offer("b", false, false, false)
        h.offer("a", false, false, false)
        assertClipEq(listOf("a", "b"), h.items(), "dedup to top")
    }

    fun capsAt20() {
        val h = ClipHistory()
        for (i in 1..25) h.offer("item-$i", false, false, false)
        val items = h.items()
        assertClipEq(20, items.size, "cap 20")
        assertClipEq("item-25", items.first(), "newest")
        assertClipEq("item-6", items.last(), "oldest kept")
    }

    fun sensitiveAndLockedIgnored() {
        val h = ClipHistory()
        h.offer("secret1", sensitive = true, locked = false, passwordField = false)
        h.offer("secret2", sensitive = false, locked = true, passwordField = false)
        h.offer("secret3", sensitive = false, locked = false, passwordField = true)
        assertClipEq(emptyList<String>(), h.items(), "ignored sensitive/locked/pw")
    }

    fun blankIgnored() {
        val h = ClipHistory()
        h.offer("   \n\t ", false, false, false)
        assertClipEq(emptyList<String>(), h.items(), "blank ignored")
    }

    fun clearEmpties() {
        val h = ClipHistory()
        h.offer("hello", false, false, false)
        h.clear()
        assertClipEq(emptyList<String>(), h.items(), "cleared")
    }
}

fun main() {
    ClipHistoryTest.keepsNewestFirst()
    ClipHistoryTest.dedupesMovesToTop()
    ClipHistoryTest.capsAt20()
    ClipHistoryTest.sensitiveAndLockedIgnored()
    ClipHistoryTest.blankIgnored()
    ClipHistoryTest.clearEmpties()
}
