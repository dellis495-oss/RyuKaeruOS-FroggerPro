// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

/** Memory-only clipboard history ring, capped at [max] entries (newest first). */
class ClipHistory(val max: Int = 20) {
    private val entries = ArrayList<String>(max)

    @Synchronized
    fun offer(text: String, sensitive: Boolean, locked: Boolean, passwordField: Boolean) {
        if (sensitive || locked || passwordField || text.isBlank()) return
        entries.remove(text)
        entries.add(0, text)
        while (entries.size > max) {
            entries.removeAt(entries.lastIndex)
        }
    }

    @Synchronized
    fun items(): List<String> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
