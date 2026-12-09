// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** A Kaeru-panel shortcut: [action] is a bridge action string or "app:<component>". */
data class Shortcut(val label: String, val action: String)

/** Line-based storage format ("v1" header, then label<TAB>action per line, with \\ \t \n escapes). */
object ShortcutCodec {
    val DEFAULTS = listOf(
        Shortcut("$ kali", "shell:kali"),
        Shortcut("$ blackarch", "shell:blackarch"),
        Shortcut("$ alpine", "shell:alpine"),
    )
    private const val HEADER = "v1"

    fun encode(list: List<Shortcut>): String =
        (listOf(HEADER) + list.map { esc(it.label) + "\t" + esc(it.action) }).joinToString("\n")

    fun decode(s: String?): List<Shortcut> {
        val lines = s?.split('\n') ?: return DEFAULTS
        if (lines.firstOrNull() != HEADER) return DEFAULTS
        return lines.drop(1).mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 2) return@mapNotNull null
            val label = unesc(f[0])
            val action = unesc(f[1])
            if (label.isEmpty() || action.isEmpty()) null else Shortcut(label, action)
        }
    }

    private fun esc(s: String) = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '\t' -> append("\\t")
            '\n' -> append("\\n")
            else -> append(c)
        }
    }

    private fun unesc(s: String) = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 't' -> append('\t'); 'n' -> append('\n'); else -> append(s[i + 1]) }
                i += 2
            } else { append(c); i++ }
        }
    }
}
