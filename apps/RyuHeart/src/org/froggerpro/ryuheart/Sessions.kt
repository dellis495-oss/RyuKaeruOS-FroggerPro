// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

/** One terminal tab: a root shell (or command) inside a chroot, run through su on a pty. */
class TermSession(val title: String, val session: TerminalSession) {
    val finished = mutableStateOf(false)
    val exitCode = mutableStateOf<Int?>(null)
}

/**
 * Holds every terminal session for the life of the process. The UI observes [sessions] and
 * [current]; [SessionService] keeps the process alive while any session exists.
 */
object Sessions {
    val sessions = mutableStateListOf<TermSession>()
    val current = mutableStateOf<TermSession?>(null)

    /** Called by the terminal view to redraw when the shown session's text changes. */
    var onScreenUpdate: (() -> Unit)? = null

    private lateinit var app: Context

    fun init(context: Context) { app = context.applicationContext }

    private val client = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            if (current.value?.session === changedSession) onScreenUpdate?.invoke()
        }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            sessions.firstOrNull { it.session === finishedSession }?.let {
                it.finished.value = true
                it.exitCode.value = finishedSession.exitStatus
            }
            if (current.value?.session === finishedSession) onScreenUpdate?.invoke()
            SessionService.update(app)
        }
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            val cm = app.getSystemService(ClipboardManager::class.java) ?: return
            val clip = ClipData.newPlainText("terminal", text ?: "")
            if (Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm.setPrimaryClip(clip)
        }
        override fun onPasteTextFromClipboard(session: TerminalSession?) {
            val cm = app.getSystemService(ClipboardManager::class.java) ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            val text = clip.getItemAt(0)?.coerceToText(app)?.toString() ?: return
            session?.emulator?.paste(text)
        }
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) { Log.e(tag, message ?: "") }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message ?: "") }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message ?: "") }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    }

    /**
     * Start a root shell running [command] (already wrapped for the chroot) in a new tab.
     * The process starts when the terminal view first lays the session out.
     */
    fun open(title: String, command: String): TermSession {
        val env = arrayOf(
            "TERM=xterm-256color",
            "PATH=/product/bin:/apex/com.android.runtime/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin",
            "HOME=/",
            "LANG=C.UTF-8",
        )
        val ts = TerminalSession(
            "/system/bin/su", "/",
            arrayOf("su", "-c", Root.global(command)),
            env, 4000, client,
        )
        val t = TermSession(title, ts)
        sessions.add(t)
        current.value = t
        SessionService.update(app)
        return t
    }

    /** Start a non-root local shell (e.g. PRoot Linux or rootless bootstrap) in a new terminal tab. */
    fun openLocal(title: String, command: String): TermSession {
        val home = app.filesDir.absolutePath
        val env = arrayOf(
            "TERM=xterm-256color",
            "PATH=/product/bin:/apex/com.android.runtime/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin",
            "HOME=$home",
            "LANG=C.UTF-8",
        )
        val ts = TerminalSession(
            "/system/bin/sh", home,
            arrayOf("sh", "-c", command),
            env, 4000, client,
        )
        val t = TermSession(title, ts)
        sessions.add(t)
        current.value = t
        SessionService.update(app)
        return t
    }

    fun close(t: TermSession) {
        t.session.finishIfRunning()
        sessions.remove(t)
        if (current.value === t) current.value = sessions.lastOrNull()
        if (::app.isInitialized) SessionService.update(app)
    }

    /** Close every active terminal session (used by Burn / Panic lockdown). */
    fun closeAll() {
        val list = sessions.toList()
        for (t in list) {
            runCatching { t.session.finishIfRunning() }
        }
        sessions.clear()
        current.value = null
        if (::app.isInitialized) SessionService.update(app)
    }

    val running get() = sessions.count { !it.finished.value }
}

/** Foreground service: keeps root sessions (long package installs) alive in the background. */
class SessionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always call startForeground() first: startForegroundService() obliges us to do so within
        // ~5 s, even when the last session closed between the start request and this call.
        val n = notification(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        if (Sessions.sessions.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (Sessions.running > 0) {
            val wl = wakeLock ?: getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ryuheart:sessions")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            // Safety ceiling (4h, renewed on session state changes) so an abandoned shell cannot hold a wake lock indefinitely.
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIF_ID = 1
        private const val WAKE_LOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L

        fun update(context: Context) {
            val i = Intent(context, SessionService::class.java)
            if (Sessions.sessions.isEmpty()) {
                runCatching { context.stopService(i) }
            } else {
                runCatching { context.startForegroundService(i) }.onFailure { e ->
                    Log.w("RyuHeart", "SessionService.startForegroundService deferred: ${e.message}")
                    runCatching {
                        context.getSystemService(NotificationManager::class.java)
                            ?.notify(NOTIF_ID, notification(context))
                    }
                }
            }
        }

        private fun notification(context: Context): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val total = Sessions.sessions.size
            val running = Sessions.running
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("RyuHeart")
                .setContentText("$running running, $total open terminal session" + if (total == 1) "" else "s")
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }
    }
}
