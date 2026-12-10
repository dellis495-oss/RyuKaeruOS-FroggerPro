// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import java.text.Normalizer

/** An installed app as the terminal sees it; [key] is the flattened component name. */
data class AppEntry(val label: String, val key: String)

/** Ranks apps for a typed query: prefix > word starts > subsequence (tighter first); ties by label, then key. */
object FuzzyMatcher {
    private val MARKS = Regex("\\p{M}+")

    fun rank(query: String, apps: List<AppEntry>, limit: Int = 4): List<AppEntry> {
        val q = fold(query.trim())
        if (q.isEmpty() || apps.isEmpty()) return emptyList()
        return apps.mapNotNull { a -> score(q, fold(a.label))?.let { s -> Triple(s, a.label, a) } }
            .sortedWith(compareBy<Triple<Int, String, AppEntry>> { it.first }.thenBy { it.second }.thenBy { it.third.key })
            .take(limit)
            .map { it.third }
    }

    internal fun fold(s: String): String =
        MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

    /** Lower is better; null = no match. */
    private fun score(q: String, label: String): Int? {
        if (label.startsWith(q)) return 0
        if (matchesWordStarts(q, label)) return 1
        val span = subsequenceSpan(q, label) ?: return null
        return 2 + span
    }

    private fun matchesWordStarts(q: String, label: String): Boolean {
        val starts = label.split(' ', '-', '_', '.').filter { it.isNotEmpty() }.map { it[0] }
        var i = 0
        for (c in starts) if (i < q.length && q[i] == c) i++
        return i == q.length
    }

    /** Length of the shortest window of [label] containing [q] in order, or null. */
    private fun subsequenceSpan(q: String, label: String): Int? {
        var best: Int? = null
        for (start in label.indices) {
            if (label[start] != q[0]) continue
            var qi = 0
            var i = start
            while (i < label.length && qi < q.length) { if (label[i] == q[qi]) qi++; i++ }
            if (qi == q.length) { val span = i - start; if (best == null || span < best) best = span }
        }
        return best
    }
}
