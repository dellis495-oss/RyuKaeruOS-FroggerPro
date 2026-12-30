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
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One terminal tab: a root shell (or command) inside a chroot, run through su on a pty. */
class TermSession(initialTitle: String, val session: TerminalSession, val isRoot: Boolean = false) {
    val titleState = mutableStateOf(initialTitle)
    val title: String get() = titleState.value
    val finished = mutableStateOf(false)
    val exitCode = mutableStateOf<Int?>(null)

    /** Suspends until the session has ended, without waking the CPU to check. */
    suspend fun awaitFinished() {
        snapshotFlow { finished.value }.first { it }
    }

    fun rename(newTitle: String) {
        val clean = newTitle.trim().take(48)
        if (clean.isNotEmpty()) titleState.value = clean
    }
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
                it.exitCode.value = finishedSession.exitStatus
                it.finished.value = true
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
        // Terminal callbacks can contain private input, output and paths. Keep them out of logcat.
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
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
        val t = TermSession(title, ts, isRoot = true)
        sessions.add(t)
        current.value = t
        SessionService.update(app)
        return t
    }

    /** Start a non-root local shell (e.g. PRoot Linux or rootless bootstrap) in a new terminal tab. */
    fun openLocal(title: String, command: String, more: List<String> = emptyList()): TermSession {
        val home = app.filesDir.absolutePath
        val env = arrayOf(
            "TERM=xterm-256color",
            "PATH=/product/bin:/apex/com.android.runtime/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin",
            "HOME=$home",
            "LANG=C.UTF-8",
        ) + more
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

    /** A live shell with ADB rights, through App access. */
    fun openAdb(): TermSession =
        openLocal("ADB shell", AccessCommand.shell(app.applicationInfo.sourceDir, app.packageName), androidEnvironment())

    /** The phone's own shell, as this app's user. */
    fun openAndroid(): TermSession = openLocal("Android shell", "exec /system/bin/sh", androidEnvironment())

    /** Without these, app_process and so every Android command written in Java ends without a word. */
    private fun androidEnvironment(): List<String> = System.getenv()
        .filterKeys { it.startsWith("ANDROID_") && !it.startsWith("ANDROID_SOCKET_") || it.endsWith("CLASSPATH") && it != "CLASSPATH" || it == "EXTERNAL_STORAGE" }
        .map { "${it.key}=${it.value}" }

    fun close(t: TermSession) {
        finish(t)
        sessions.remove(t)
        if (current.value === t) current.value = sessions.lastOrNull()
        if (::app.isInitialized) SessionService.update(app)
    }

    /** Close every active terminal session (used by Burn / Panic lockdown). */
    fun closeAll() {
        sessions.toList().forEach(::finish)
        sessions.clear()
        current.value = null
        if (::app.isInitialized) SessionService.update(app)
    }

    private fun finish(t: TermSession) {
        if (t.finished.value) return
        // A dismissed session may never deliver an exit callback after it leaves the tab list.
        t.finished.value = true
        val pid = t.session.pid
        if (pid > 1) {
            if (t.isRoot) {
                killRootProcessTree(pid)
                runCatching { t.session.finishIfRunning() }
                return
            }
            // The terminal's native PTY launcher calls setsid(), making pid the process-group ID.
            runCatching { Os.kill(-pid, OsConstants.SIGKILL) }
        }
        runCatching { t.session.finishIfRunning() }
    }

    /**
     * TerminalSession.finishIfRunning() signals the child as the app UID, which gets EPERM on
     * uid-0 `su` / `nsenter` / chroot children and leaks orphaned pacman/apt/bash processes.
     * Terminate the process group and descendant tree via root.
     */
    private fun killRootProcessTree(pid: Int) {
        Thread {
            runCatching {
                val cmd = """
                    kill_tree() {
                        local p=${'$'}1 sig=${'$'}2 c
                        for c in ${'$'}(ps -o PID= --ppid "${'$'}p" 2>/dev/null); do
                            kill_tree "${'$'}c" "${'$'}sig"
                        done
                        kill -"${'$'}sig" "${'$'}p" 2>/dev/null || true
                    }
                    kill -HUP -"$pid" 2>/dev/null || true
                    kill_tree "$pid" TERM
                    sleep 0.2
                    kill -KILL -"$pid" 2>/dev/null || true
                    kill_tree "$pid" KILL
                """.trimIndent()
                val devNull = java.io.File("/dev/null")
                val proc = ProcessBuilder("su", "-c", Root.global(cmd))
                    .redirectOutput(ProcessBuilder.Redirect.to(devNull))
                    .redirectError(ProcessBuilder.Redirect.to(devNull))
                    .start()
                try {
                    runCatching { proc.outputStream.close() }
                    proc.waitFor(5, TimeUnit.SECONDS)
                } finally {
                    if (proc.isAlive) proc.destroyForcibly()
                }
            }
        }.apply { isDaemon = true; start() }
    }

    val running get() = sessions.count { !it.finished.value }
}

/** Foreground service: keeps root sessions (long package installs) alive in the background. */
class SessionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val dnsExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var lastDnsServers: List<String>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        registerDnsSync()
    }

    /**
     * Keep mounted chroots' /etc/resolv.conf in sync whenever the phone switches networks
     * (e.g. cellular <-> Wi-Fi <-> VPN) so long-running chroot sessions never get stuck on
     * an unreachable carrier/LAN DNS IP.
     */
    private fun registerDnsSync() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                val servers = lp.dnsServers
                    .mapNotNull { it.hostAddress?.substringBefore('%') }
                    .filter { it.matches(DNS_ADDR_RE) }
                    .distinct()
                    .ifEmpty { listOf("1.1.1.1", "9.9.9.9") }
                if (servers == lastDnsServers) return
                lastDnsServers = servers
                dnsExecutor.execute { syncMountedChrootDns(servers) }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        }.onFailure { e ->
            Log.w("RyuHeart", "Could not register chroot DNS network callback")
        }
    }

    private fun syncMountedChrootDns(servers: List<String>) {
        if (!Root.isRootCached() && Sessions.sessions.none { it.isRoot }) return
        val content = buildString {
            append("# Written by RyuHeart on network change\n")
            for (s in servers) append("nameserver ").append(s).append('\n')
        }
        val cmd = """
            for m in /data/local/chroots/blackarch /data/local/nhsystem/kali-arm64 /data/local/chroots/alpine /data/local/chroots/parrot; do
                if awk -v p="${'$'}m/proc" '${'$'}2 == p { found = 1 } END { exit !found }' /proc/mounts 2>/dev/null && [ -d "${'$'}m/etc" ]; then
                    r="${'$'}m/etc/resolv.conf"
                    [ -L "${'$'}r" ] && rm -f "${'$'}r"
                    printf '%s' ${Root.q(content)} > "${'$'}r" 2>/dev/null || true
                fi
            done
        """.trimIndent()
        runCatching {
            val devNull = java.io.File("/dev/null")
            val proc = ProcessBuilder("su", "-c", Root.global(cmd))
                .redirectOutput(ProcessBuilder.Redirect.to(devNull))
                .redirectError(ProcessBuilder.Redirect.to(devNull))
                .start()
            try {
                runCatching { proc.outputStream.close() }
                proc.waitFor(10, TimeUnit.SECONDS)
            } finally {
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
    }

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
        netCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        netCallback = null
        dnsExecutor.shutdownNow()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIF_ID = 1
        private const val WAKE_LOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L
        private val DNS_ADDR_RE = Regex("^[0-9a-fA-F.:]+$")

        fun update(context: Context) {
            val i = Intent(context, SessionService::class.java)
            if (Sessions.sessions.isEmpty()) {
                runCatching { context.stopService(i) }
            } else {
                runCatching { context.startForegroundService(i) }.onFailure { e ->
                    Log.w("RyuHeart", "SessionService.startForegroundService deferred")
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
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("RyuHeart")
                .setContentText("$running running, $total open terminal session" + if (total == 1) "" else "s")
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }
    }
}
