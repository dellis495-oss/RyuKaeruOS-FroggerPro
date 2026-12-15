// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.content.Context
import android.content.Intent

/** Sends cue, preset, torch, or clear broadcasts directly to KaeruGlyph (org.froggerpro.glyph). */
object GlyphBridge {
    const val GLYPH_PACKAGE = "org.froggerpro.glyph"
    private const val ACTION_CUE = "org.froggerpro.glyph.ACTION_CUE"
    private const val ACTION_SHOW_PRESET = "org.froggerpro.glyph.ACTION_SHOW_PRESET"
    private const val ACTION_CLEAR = "org.froggerpro.glyph.ACTION_CLEAR"

    private val PRESET_IDS = setOf(
        "shield", "dragon_ring", "rf_radar", "dark_eye", "tor_onion",
        "vault", "clock", "battery", "custom_1", "custom_2", "custom_3",
    )

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(GLYPH_PACKAGE, 0); true }.getOrDefault(false)

    fun send(context: Context, rawCue: String): Boolean {
        val app = context.applicationContext
        if (!isInstalled(app)) return false
        val cue = rawCue.trim().lowercase()
        if (cue.isEmpty()) return false
        val intent = when {
            cue == "off" || cue == "clear" -> Intent(ACTION_CLEAR)
            cue == "torch" -> Intent(ACTION_SHOW_PRESET)
                .putExtra("preset", "torch")
                .putExtra("duration_ms", 0L)
            cue in PRESET_IDS -> Intent(ACTION_SHOW_PRESET)
                .putExtra("preset", cue)
                .putExtra("duration_ms", 4000L)
            else -> Intent(ACTION_CUE).putExtra("cue", cue)
        }.setPackage(GLYPH_PACKAGE)
        return runCatching {
            app.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }
}
