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
import org.froggerpro.keyboard.core.ClipEntry
import org.froggerpro.keyboard.core.ClipHistory
import org.froggerpro.keyboard.core.ClipTtl

class ClipWatcher(
    private val ctx: Context,
    private val callback: Callback,
) {
    interface Callback {
        fun onHistoryExpired()
        fun onHistoryChanged()
        fun isPasswordActive(): Boolean
        fun onLockStateChanged(locked: Boolean)
    }

    val history = ClipHistory(
        20,
        android.os.SystemClock::elapsedRealtimeNanos,
        TerminalPrefs.clipTtl(ctx),
    )
    private val timer = android.os.Handler(android.os.Looper.getMainLooper())
    private val expiry = object : Runnable {
        override fun run() {
            val next = history.nextExpiryMs()
            callback.onHistoryExpired()
            if (next != null) timer.postDelayed(this, next)
        }
    }
    private val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private var started = false

    private fun rescheduleExpiry() {
        timer.removeCallbacks(expiry)
        history.nextExpiryMs()?.let { timer.postDelayed(expiry, it) }
    }

    private fun readNonSensitivePrimaryClip(): String? {
        if (LockGate.isLocked(ctx) || callback.isPasswordActive()) return null
        val clip = runCatching { clipboard?.primaryClip }.getOrNull() ?: return null
        val desc = clip.description
        val sensitive = if (Build.VERSION.SDK_INT >= 33) {
            desc?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        } else {
            desc?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        }
        if (sensitive || clip.itemCount <= 0) return null
        val text = runCatching { clip.getItemAt(0).text?.toString() }.getOrNull() ?: return null
        if (text.isBlank() || text.length > 16384) return null
        return text
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!TerminalPrefs.isClipHistoryEnabled(ctx)) return@OnPrimaryClipChangedListener
        val locked = LockGate.isLocked(ctx)
        if (locked || callback.isPasswordActive()) return@OnPrimaryClipChangedListener
        val text = readNonSensitivePrimaryClip() ?: return@OnPrimaryClipChangedListener
        history.setTtl(TerminalPrefs.clipTtl(ctx))
        history.offer(text, sensitive = false, locked = locked, passwordField = callback.isPasswordActive())
        rescheduleExpiry()
        callback.onHistoryChanged()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    timer.removeCallbacks(expiry)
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
        history.setTtl(TerminalPrefs.clipTtl(ctx))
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

    fun syncTtl() {
        history.setTtl(TerminalPrefs.clipTtl(ctx))
        rescheduleExpiry()
    }

    fun setTtl(ttl: ClipTtl) {
        TerminalPrefs.setClipTtl(ctx, ttl)
        history.setTtl(ttl)
        rescheduleExpiry()
        callback.onHistoryChanged()
    }

    fun cycleTtl(): ClipTtl {
        val next = TerminalPrefs.cycleClipTtl(ctx)
        history.setTtl(next)
        rescheduleExpiry()
        callback.onHistoryChanged()
        return next
    }

    fun togglePin(text: String) {
        history.togglePin(text)
        rescheduleExpiry()
        callback.onHistoryChanged()
    }

    fun remove(text: String) {
        history.remove(text)
        rescheduleExpiry()
        callback.onHistoryChanged()
    }

    fun entries(): List<ClipEntry> = history.entries()

    fun currentClipText(): String? {
        if (LockGate.isLocked(ctx)) return null
        return history.items().firstOrNull() ?: readNonSensitivePrimaryClip()
    }

    fun clear() {
        timer.removeCallbacks(expiry)
        history.clear()
        callback.onHistoryChanged()
    }

    fun stop() {
        if (!started) return
        started = false
        timer.removeCallbacks(expiry)
        runCatching { clipboard?.removePrimaryClipChangedListener(clipListener) }
        runCatching { ctx.unregisterReceiver(screenReceiver) }
        history.clear()
    }
}
