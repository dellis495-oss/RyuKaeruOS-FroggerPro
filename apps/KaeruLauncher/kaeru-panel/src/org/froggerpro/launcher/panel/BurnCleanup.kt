// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import org.froggerpro.launcher.api.SessionWipe
import org.froggerpro.launcher.settings.NotesStore

/**
 * Unified local Burn/Panic cleanup shared by the Swipe-Left BurnTile and T-UI `burn` command:
 * clears scratchpad notes, wipes Android clipboard, clears terminal/shell session logs & history,
 * and pulses the hardware Glyph Matrix `"burn"` cue.
 */
object BurnCleanup {
    fun wipeLocalTraces(context: Context) {
        val app = context.applicationContext
        runCatching { NotesStore.clear(app) }
        runCatching {
            val cm = app.getSystemService(ClipboardManager::class.java)
            if (Build.VERSION.SDK_INT >= 28) cm?.clearPrimaryClip()
            else cm?.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        SessionWipe.wipe()
        GlyphBridge.send(app, "burn")
    }
}
