// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray

/**
 * Shared local scratchpad notes persisted in launcher-private SharedPreferences.
 * Used by both the T-UI `note` command and the Swipe-Left KaeruPanel Scratchpad widget.
 */
object NotesStore {
    private const val FILE = "kaeru_launcher_notes"
    private const val KEY = "notes_json"
    private const val MAX_NOTES = 50

    /** Increments on every mutation so Compose surfaces re-read immediately. */
    var version by mutableIntStateOf(0)
        private set

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun add(ctx: Context, note: String): List<String> {
        val clean = note.trim()
        if (clean.isEmpty()) return load(ctx)
        val next = (load(ctx) + clean).takeLast(MAX_NOTES)
        save(ctx, next)
        return next
    }

    fun removeAt(ctx: Context, index: Int): List<String> {
        val cur = load(ctx).toMutableList()
        if (index !in cur.indices) return cur
        cur.removeAt(index)
        save(ctx, cur)
        return cur
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
        version++
    }

    private fun save(ctx: Context, notes: List<String>) {
        val arr = JSONArray()
        for (n in notes) arr.put(n)
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
        version++
    }
}
