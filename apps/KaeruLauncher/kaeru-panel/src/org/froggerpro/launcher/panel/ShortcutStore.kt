// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.content.Context
import org.froggerpro.launcher.core.Shortcut
import org.froggerpro.launcher.core.ShortcutCodec

/** Kaeru-panel shortcuts in launcher-private prefs. */
class ShortcutStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kaeru_launcher", Context.MODE_PRIVATE)

    fun load(): List<Shortcut> = ShortcutCodec.decode(prefs.getString(KEY, null))

    fun save(list: List<Shortcut>) = prefs.edit().putString(KEY, ShortcutCodec.encode(list)).apply()

    private companion object { const val KEY = "shortcuts" }
}
