// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.content.Context

/** Terminal aliases in launcher-private prefs (one "alias.<name>" key each). */
class AliasStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kaeru_launcher", Context.MODE_PRIVATE)

    fun all(): Map<String, String> =
        prefs.all.filterKeys { it.startsWith(PREFIX) }
            .mapNotNull { (k, v) -> (v as? String)?.let { k.removePrefix(PREFIX) to it } }
            .toMap()

    fun set(name: String, target: String) = prefs.edit().putString(PREFIX + name, target).apply()

    fun remove(name: String): Boolean {
        if (!prefs.contains(PREFIX + name)) return false
        prefs.edit().remove(PREFIX + name).apply()
        return true
    }

    private companion object { const val PREFIX = "alias." }
}
