// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqF(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object FuzzyMatcherTest {
    private val apps = listOf("Signal", "Settings", "Firefox", "Files").map { AppEntry(it, "pkg/$it") }
    private fun labels(q: String, a: List<AppEntry> = apps) = FuzzyMatcher.rank(q, a).map { it.label }

    fun ranking() {
        eqF(listOf("Files", "Firefox"), labels("fi"), "prefix, then label")
        eqF(listOf("Signal", "Settings"), labels("sg"), "subsequence, tighter span first")
        eqF(listOf("Rhythm", "Ryū Heart"), labels("rh", listOf(AppEntry("Ryū Heart", "a"), AppEntry("Rhythm", "b"))), "prefix beats word start")
        eqF(listOf("Ryū Heart", "Orchard"), labels("rh", listOf(AppEntry("Orchard", "b"), AppEntry("Ryū Heart", "a"))), "word start beats subsequence")
    }

    fun edgeCases() {
        eqF(emptyList<String>(), labels("x", emptyList()), "no apps")
        eqF(emptyList<String>(), labels("", apps), "empty query")
        eqF(emptyList<String>(), labels("   ", apps), "blank query")
        eqF(listOf("Ryū Heart"), labels("ryu", listOf(AppEntry("Ryū Heart", "a"))), "accent-insensitive")
        eqF(listOf("日本語"), labels("日本", listOf(AppEntry("日本語", "b"))), "non-ASCII prefix")
        val twins = listOf(AppEntry("Notes", "z/2"), AppEntry("Notes", "a/1"))
        eqF(listOf("a/1", "z/2"), FuzzyMatcher.rank("no", twins).map { it.key }, "ties by key")
        eqF(4, FuzzyMatcher.rank("s", (1..10).map { AppEntry("S$it", "k$it") }).size, "default limit 4")
    }
}

fun main() {
    FuzzyMatcherTest.ranking()
    FuzzyMatcherTest.edgeCases()
}
