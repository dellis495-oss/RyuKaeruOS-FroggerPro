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

    fun configurableTtlAndUntilLock() {
        var t = 0L
        val h = ClipHistory(now = { t }, initialTtl = ClipTtl.ONE_MIN)
        h.offer("a", false, false, false)
        t = 59_000_000_000L
        assertClipEq(listOf("a"), h.items(), "alive before 1m")
        t = 60_000_000_000L
        assertClipEq(emptyList<String>(), h.items(), "expired at 1m")

        h.setTtl(ClipTtl.UNTIL_LOCK)
        h.offer("stay", false, false, false)
        t += 3_600_000_000_000L
        assertClipEq(listOf("stay"), h.items(), "until lock does not time-expire")
        assertClipEq(null, h.nextExpiryMs(), "until lock has null expiry")
        h.clear()
        assertClipEq(emptyList<String>(), h.items(), "clear still wipes until-lock")
    }

    fun pinSurvivesTtlAndEvictionButWipedOnClear() {
        var t = 0L
        val h = ClipHistory(max = 3, now = { t }, initialTtl = ClipTtl.ONE_MIN)
        h.offer("keep", false, false, false)
        assertClipEq(true, h.togglePin("keep"), "pin keep")
        h.offer("ephem1", false, false, false)
        h.offer("ephem2", false, false, false)
        h.offer("ephem3", false, false, false)
        assertClipEq(listOf("keep", "ephem3", "ephem2"), h.items(), "pinned stays first & survives eviction")

        t = 120_000_000_000L
        assertClipEq(listOf("keep"), h.items(), "pinned survives TTL expiry")
        assertClipEq(null, h.nextExpiryMs(), "no unpinned entries left to expire")

        h.clear()
        assertClipEq(emptyList<String>(), h.items(), "clear wipes pinned too (screen lock)")
    }

    fun perItemRemoveAndFiltersAndSingleLine() {
        val h = ClipHistory()
        h.offer("plain note", false, false, false)
        h.offer("https://example.org/test?x=1", false, false, false)
        h.offer("git status -sb", false, false, false)
        h.togglePin("plain note")

        assertClipEq(listOf("https://example.org/test?x=1"), h.filteredEntries(ClipFilter.URLS).map { it.text }, "url filter")
        assertClipEq(listOf("git status -sb"), h.filteredEntries(ClipFilter.CODE).map { it.text }, "code filter")
        assertClipEq(listOf("plain note"), h.filteredEntries(ClipFilter.PINNED).map { it.text }, "pinned filter")

        assertClipEq(true, h.remove("git status -sb"), "remove item")
        assertClipEq(false, h.remove("nonexistent"), "remove missing returns false")
        assertClipEq(listOf("plain note", "https://example.org/test?x=1"), h.items(), "remaining items")

        assertClipEq("line one line two", ClipHistory.toSingleLine("  line one\n  line two\r\n "), "single line")
    }
}

fun main() {
    var time = 0L
    val history = ClipHistory(now = { time })
    history.offer("old", false, false, false)
    time = 299_000_000_000L
    history.offer("new", false, false, false)
    time += 1_000_000_000L
    assertClipEq(listOf("new"), history.items(), "only expired entries removed")
    ClipHistoryTest.keepsNewestFirst()
    ClipHistoryTest.dedupesMovesToTop()
    ClipHistoryTest.capsAt20()
    ClipHistoryTest.sensitiveAndLockedIgnored()
    ClipHistoryTest.blankIgnored()
    ClipHistoryTest.clearEmpties()
    ClipHistoryTest.configurableTtlAndUntilLock()
    ClipHistoryTest.pinSurvivesTtlAndEvictionButWipedOnClear()
    ClipHistoryTest.perItemRemoveAndFiltersAndSingleLine()
}
