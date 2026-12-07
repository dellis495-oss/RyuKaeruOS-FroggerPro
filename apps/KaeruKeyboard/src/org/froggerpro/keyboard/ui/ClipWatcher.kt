// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import org.froggerpro.keyboard.core.ClipHistory

class ClipWatcher(
    private val ctx: Context,
    private val callback: Callback,
) {
    interface Callback {
        fun isPasswordActive(): Boolean
        fun onLockStateChanged(locked: Boolean)
    }

    val history = ClipHistory(20)
    private val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private var started = false

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!TerminalPrefs.isClipHistoryEnabled(ctx)) return@OnPrimaryClipChangedListener
        val locked = LockGate.isLocked(ctx)
        if (locked) return@OnPrimaryClipChangedListener
        val clip = runCatching { clipboard?.primaryClip }.getOrNull() ?: return@OnPrimaryClipChangedListener
        val desc = clip.description
        val sensitive = if (Build.VERSION.SDK_INT >= 33) {
            desc?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        } else {
            desc?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        }
        if (clip.itemCount <= 0) return@OnPrimaryClipChangedListener
        val text = runCatching { clip.getItemAt(0).coerceToText(ctx)?.toString() }.getOrNull() ?: return@OnPrimaryClipChangedListener
        history.offer(text, sensitive = sensitive, locked = locked, passwordField = callback.isPasswordActive())
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    history.clear()
                    callback.onLockStateChanged(true)
                }
                Intent.ACTION_USER_PRESENT -> {
                    callback.onLockStateChanged(false)
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        runCatching { clipboard?.addPrimaryClipChangedListener(clipListener) }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(screenReceiver, filter)
            }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { clipboard?.removePrimaryClipChangedListener(clipListener) }
        runCatching { ctx.unregisterReceiver(screenReceiver) }
        history.clear()
    }
}
