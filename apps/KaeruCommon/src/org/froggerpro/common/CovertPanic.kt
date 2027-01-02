// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build

/**
 * What happens silently when a decoy vault is opened. The clipboard is cleared here; closing the
 * vaults and the shared folder needs root, which this app does not have, so RyuHeart is asked to
 * run kaeru-panic. The app must declare KAERU_BRIDGE (see [SavedTargetChip]).
 */
object CovertPanic {
    const val METHOD = "panic"

    /** Does not wait for the cleanup. Nothing tells the person at the screen whether it ran. */
    fun trigger(context: Context) {
        val app = context.applicationContext
        runCatching {
            val clip = app.getSystemService(ClipboardManager::class.java)
            if (Build.VERSION.SDK_INT >= 28) clip?.clearPrimaryClip()
            else clip?.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        Thread {
            for (pkg in KaeruSuite.candidates(app, KaeruSuite.PKG_RYUHEART)) {
                val taken = runCatching {
                    app.contentResolver.call(Uri.parse("content://$pkg.favorites"), METHOD, null, null) != null
                }.getOrDefault(false)
                if (taken) break
            }
        }.start()
    }
}
