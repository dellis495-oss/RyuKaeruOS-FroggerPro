// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.SystemClock
import org.froggerpro.echo.core.Kind

/** Keeps our address reachable while the app is closed. The owner decides. */
class EchoService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, Notices.running(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        if (!wanted(this)) { stopSelf(); return START_NOT_STICKY }
        Echo.of(this).start("service")
        Wake.next(this)
        return START_STICKY
    }

    override fun onDestroy() { Echo.of(this).stop("service"); super.onDestroy() }

    companion object {
        fun wanted(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).run { getBoolean("stay", false) && !getString("name", "").isNullOrEmpty() }
        fun update(c: Context) {
            val i = Intent(c, EchoService::class.java)
            if (wanted(c)) runCatching { c.startForegroundService(i) } else { c.stopService(i); Wake.stop(c) }
        }
    }
}

/** After a restart of the phone, after an update, and every quarter of an hour while the phone sleeps. */
class Wake : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!EchoService.wanted(c)) return
        if (intent.action == NEXT) { next(c); Echo.of(c).run { if (running("service")) { nudge(); return } } }
        EchoService.update(c)
    }

    companion object {
        private const val NEXT = "next"
        private fun intent(c: Context) = PendingIntent.getBroadcast(c, 0, Intent(c, Wake::class.java).setAction(NEXT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun next(c: Context) = c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000, intent(c))
        fun stop(c: Context) = c.getSystemService(AlarmManager::class.java).cancel(intent(c))
    }
}

internal object Notices {
    private const val GREEN = 0xFF17C27B.toInt()
    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel("new", "New messages", NotificationManager.IMPORTANCE_HIGH))
        it.createNotificationChannel(NotificationChannel("running", "Stays reachable", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
    }
    private fun open(c: Context, who: String?) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).setAction("open").setData(who?.let { Uri.parse("echo-chat:$it") }), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun plain(c: Context, channel: String, title: String, who: String?) = Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_notice).setColor(GREEN).setContentTitle(title).setContentIntent(open(c, who))

    fun running(c: Context): Notification { manager(c); return plain(c, "running", "Reachable for your contacts", null).setOngoing(true).build() }

    private fun event(c: Context, tag: String, title: String, who: String?) =
        manager(c).notify(tag, 2, plain(c, "new", title, who).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE).build())

    fun wants(c: Context) = event(c, "wants", "Someone used your code", null)
    fun joined(c: Context, who: String) = event(c, who, "You were added", who)

    fun show(c: Context, who: String) {
        val e = Echo.of(c)
        val f = e.store.person(who) ?: return
        if (e.open == who || f.muted) return
        val last = e.store.last(who)?.takeIf { !it.mine } ?: return
        val n = plain(c, "new", "New message", who).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE)
        if (e.prefs.getBoolean("words", false)) {
            n.setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(plain(c, "new", "New message", who).build())
            n.setContentTitle(f.name).setContentText(when (last.kind) { null -> last.text.take(500); Kind.PHOTO -> "Photo"; Kind.VOICE -> "Voice note" })
        }
        manager(c).notify(who, 2, n.build())
    }

    fun clear(c: Context, who: String) = manager(c).run { cancel(who, 2); if (Echo.of(c).store.people().none { it.bond == Bond.WANTS }) cancel("wants", 2) }
    fun clearAll(c: Context) = manager(c).run { activeNotifications.filter { it.id == 2 }.forEach { cancel(it.tag, 2) } }
}
