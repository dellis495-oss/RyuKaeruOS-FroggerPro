// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass

import android.app.Service
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PersistableBundle
import org.froggerpro.pass.core.PassVaultCodec

/** Copies a secret, marks it sensitive, and removes it again after 45 seconds. */
fun copySecretToClipboard(context: Context, label: String, secret: String) {
    val clip = ClipData.newPlainText(label, secret).apply {
        description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    context.startService(Intent(context, ClipboardClearService::class.java))
}

/**
 * Android freezes a hidden app within seconds, and then its timers stand still. A started service
 * keeps it running for up to a minute, which is long enough. A hidden app cannot read the clipboard
 * to compare it, so this clears whatever is there: a lost copy is better than a password left behind.
 */
class ClipboardClearService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private val clear = Runnable {
        clearNow()
        stopSelf()
    }

    private fun clearNow() {
        if (!pending) return
        pending = false
        val clipboard = getSystemService(ClipboardManager::class.java)
        if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
        else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        pending = true
        handler.removeCallbacks(clear)
        handler.postDelayed(clear, PassVaultCodec.CLIPBOARD_CLEAR_SECONDS * 1000L)
        return START_NOT_STICKY
    }

    /** Also when Android ends the service early. */
    override fun onDestroy() {
        handler.removeCallbacks(clear)
        clearNow()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
