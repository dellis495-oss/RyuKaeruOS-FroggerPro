// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Date
import org.froggerpro.clock.core.Alarm
import org.froggerpro.clock.core.Run

/** Something that rings now: an "alarm" or a "timer". */
data class Ringing(val what: String, val id: Int)

object Ring {
    var now by mutableStateOf<List<Ringing>>(emptyList())
    fun ringing(what: String) = now.filter { it.what == what }.map { it.id }

    fun start(c: Context, what: String, id: Int) { runCatching { c.startForegroundService(Intent(what, null, c, RingService::class.java).putExtra("id", id)) }.onFailure { Log.e("Clock", "Could not ring: ${it.javaClass.name}"); Notices.fallback(c) } }

    /** The owner changed or stopped it elsewhere. */
    fun forget(c: Context, id: Int, what: String = "alarm") { if (Ringing(what, id) in now) { now = now - Ringing(what, id); RingService.it?.follow() } }

    fun snooze(c: Context) {
        val all = ringing("alarm")
        now = now.filter { it.what != "alarm" } // first, because a ringing alarm is not planned again
        for (id in all) Notices.snoozed(c, id, Clock.load(c).snooze(id))
        RingService.it?.follow()
    }

    fun stop(c: Context) {
        val all = now
        now = emptyList()
        for (r in all) if (r.what == "alarm") Clock.load(c).done(r.id) else Clock.load(c).stopTimer(r.id)
        RingService.it?.follow()
    }

    fun missed(c: Context, a: Alarm) = Notices.missed(c, a)
}

/** The planned time has come. */
class Due : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.data?.schemeSpecificPart?.toIntOrNull() ?: return
        val k = Clock.load(c)
        // An old plan that could not be taken back in time must not ring.
        val right = if (i.action == "alarm") k.alarms.firstOrNull { it.id == id }?.let { it.due in 1..System.currentTimeMillis() + 2000 } else k.timer(id)?.let { it.run == Run.RUNNING && it.left(k.times()) < 2000 }
        if (right == true) Ring.start(c, i.action!!, id)
    }
}

/** The buttons of the notices. */
class Buttons : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val k = Clock.load(c)
        val id = i.data?.schemeSpecificPart?.toIntOrNull() ?: 0
        when (i.action) {
            "snooze" -> Ring.snooze(c)
            "stop" -> Ring.stop(c)
            "unsnooze" -> { k.done(id); Notices.clear(c, "snooze", id) }
            "pause" -> k.change(id) { it.pause(k.times()) }
            "resume" -> k.change(id) { it.start(k.times()) }
            "more" -> k.change(id) { it.more(k.times()) }
            "reset" -> k.stopTimer(id)
            "watch-stop" -> k.keepWatch(k.watch.stop(k.times()))
            "watch-start" -> k.keepWatch(k.watch.start(k.times()))
            "watch-lap" -> k.keepWatch(k.watch.lap(k.times()))
        }
    }
}

class SystemChanges : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val k = Clock.load(c)
        when (i.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED -> k.again(false)
            Intent.ACTION_TIMEZONE_CHANGED -> k.again(true)
            Intent.ACTION_BOOT_COMPLETED -> {
                if (Ring.now.isEmpty()) k.again(false) // once more, in case the phone did not let us run before the unlock
                // The system's old clock took its alarms with it. Somebody relies on them tomorrow morning.
                val system = c.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
                // A wiped phone never had one: only the first start after a system update counts. (Android can deliver this
                // after the first setup, so "is the phone set up" does not tell.)
                if (k.first("started") && system && k.alarms.isEmpty() && c.packageManager.isDeviceUpgrading) Notices.newClock(c)
            }
        }
        Widget.update(c)
    }
}

class RingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var tones: ToneGenerator? = null
    private var playing: String? = null
    private var awake: PowerManager.WakeLock? = null
    private val silence = Runnable { giveUp() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        it = this
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clock:ring").apply { acquire(65 * 60_000L) }
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val k = Clock.load(this)
        val id = i?.getIntExtra("id", -1) ?: -1
        val what = i?.action
        if (what == "timer" && k.timer(id) != null) { k.rings(id); add(Ringing(what, id)) } else if (what == "alarm" && k.alarms.any { it.id == id }) { Notices.clear(this, "snooze", id); add(Ringing(what, id)) }
        show() // Android wants to see a notice at once, even when there is nothing to do after all
        follow()
        return START_REDELIVER_INTENT // if Android ends the app while it rings, it must ring again
    }

    private fun add(r: Ringing) {
        if (r !in Ring.now) Ring.now += r
        main.removeCallbacks(silence)
        main.postDelayed(silence, Clock.silence * 60_000L)
    }

    private fun show() = runCatching { startForeground(1, Notices.ringing(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) }
        .onFailure { Log.w("Clock", "No notice of this kind: ${it.javaClass.name}"); runCatching { startForeground(1, Notices.ringing(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } }

    /** Plays what rings now, or ends. */
    fun follow() {
        val top = Ring.now.lastOrNull()
        if (top == null) { quiet(); main.removeCallbacks(silence); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        show()
        val a = if (top.what == "alarm") Clock.alarms.firstOrNull { it.id == top.id } else null
        val sound = if (top.what == "alarm") a?.sound.orEmpty() else Clock.timerSound
        val key = "$sound ${a?.vibrate != false}"
        if (key == playing) return
        quiet()
        playing = key
        if (a?.vibrate != false) vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(500, 500), 0), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        if (sound != "-") play(sound)
    }

    private fun vibrator(): Vibrator = getSystemService(VibratorManager::class.java).defaultVibrator

    private val usage get() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /** The chosen sound; if it can't be read, the phone's own; and if that fails too, a beep that needs no file. */
    private fun play(sound: String) {
        val audio = getSystemService(AudioManager::class.java)
        if (audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION) { beep(AudioManager.STREAM_VOICE_CALL, 30); return } // not into the ear during a call
        val own = sound.takeIf { it.isNotEmpty() }?.let(Uri::parse)
        val usual = Settings.System.DEFAULT_ALARM_ALERT_URI
        if (own != null && file(own)) return
        if (own != null && tone(own)) return
        if (file(usual) || tone(usual)) return
        beep(AudioManager.STREAM_ALARM, 100)
    }

    private fun file(uri: Uri): Boolean {
        val p = MediaPlayer()
        return runCatching {
            p.setAudioAttributes(usage)
            p.setDataSource(this, uri)
            p.isLooping = true
            p.setOnErrorListener { _, _, _ -> if (player === p) { player = null; p.release(); beep(AudioManager.STREAM_ALARM, 100) }; true }
            p.prepare()
            p.start()
            player = p
            rise { p.setVolume(it, it) }
        }.onFailure { p.release() }.isSuccess
    }

    private fun tone(uri: Uri): Boolean = runCatching {
        val r = RingtoneManager.getRingtone(this, uri) ?: return false
        r.audioAttributes = usage
        r.isLooping = true
        r.play()
        ringtone = r
        rise { r.volume = it }
        main.postDelayed({ if (ringtone === r && !r.isPlaying) beep(AudioManager.STREAM_ALARM, 100) }, 2000)
        true
    }.getOrDefault(false)

    private fun beep(stream: Int, volume: Int) {
        val t = tones ?: runCatching { ToneGenerator(stream, volume) }.getOrNull() ?: return
        tones = t
        main.postDelayed(object : Runnable { override fun run() { if (tones !== t) return; t.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700); main.postDelayed(this, 1500) } }, 0)
    }

    /** Louder over half a minute. */
    private fun rise(set: (Float) -> Unit) {
        if (!Clock.rise) return
        val key = playing
        var step = 2
        set(step / 30f)
        main.postDelayed(object : Runnable { override fun run() { if (playing !== key || step >= 30) return; step++; runCatching { set(step / 30f) }; main.postDelayed(this, 1000) } }, 1000)
    }

    private fun quiet() {
        playing = null
        runCatching { player?.stop() }; player?.release(); player = null
        runCatching { ringtone?.stop() }; ringtone = null
        tones?.release(); tones = null
        vibrator().cancel()
    }

    private fun giveUp() {
        for (r in Ring.now) if (r.what == "alarm") Clock.alarms.firstOrNull { it.id == r.id }?.let { Notices.missed(this, it) }
        Ring.stop(this)
    }

    override fun onDestroy() { it = null; main.removeCallbacksAndMessages(null); quiet(); runCatching { awake?.release() }; super.onDestroy() }

    companion object { var it: RingService? = null }
}

object Notices {
    private const val RINGING = "ringing"; private const val MISSED = "missed"; private const val TIMERS = "timers"; private const val WATCH = "watch"

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java).also { m ->
        if (m.getNotificationChannel(WATCH) == null) m.createNotificationChannels(listOf(
            NotificationChannel(RINGING, "Ringing alarms and timers", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC },
            NotificationChannel(MISSED, "Missed and snoozed alarms", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
            NotificationChannel(TIMERS, "Running timers", NotificationManager.IMPORTANCE_LOW), NotificationChannel(WATCH, "Stopwatch", NotificationManager.IMPORTANCE_LOW),
        ))
    }

    fun time(c: Context, at: Long): String = DateFormat.getTimeFormat(c).format(Date(at))
    private fun open(c: Context, tab: String) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).setAction(tab), PendingIntent.FLAG_IMMUTABLE)
    private fun press(c: Context, what: String, id: Int, text: String) = Notification.Action.Builder(null, text, PendingIntent.getBroadcast(c, id, Intent(what, Uri.fromParts("n", "$id", null), c, Buttons::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
    private fun base(c: Context, channel: String, tab: String) = manager(c).let { Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_notice).setContentIntent(open(c, tab)).setShowWhen(false) }

    fun title(c: Context, r: Ringing?): Pair<String, String> {
        if (r == null) return "Clock" to ""
        if (r.what == "timer") return (Clock.timer(r.id)?.label?.ifBlank { null } ?: "Timer") to "Time is up"
        val a = Clock.alarms.firstOrNull { it.id == r.id }
        return (a?.label?.ifBlank { null } ?: "Alarm") to time(c, a?.next?.takeIf { it > 0 } ?: System.currentTimeMillis())
    }

    fun ringing(c: Context): Notification {
        val (title, text) = title(c, Ring.now.lastOrNull())
        val screen = PendingIntent.getActivity(c, 1, Intent(c, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION), PendingIntent.FLAG_IMMUTABLE)
        return base(c, RINGING, "alarms").setContentTitle(title).setContentText(text).setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setContentIntent(screen).setFullScreenIntent(screen, true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply { if (Ring.ringing("alarm").isNotEmpty()) addAction(press(c, "snooze", 0, "Snooze")) }.addAction(press(c, "stop", 0, "Stop")).build()
    }

    private fun post(c: Context, tag: String, id: Int, n: Notification) { runCatching { manager(c).notify(tag, id, n) } }
    fun clear(c: Context, tag: String, id: Int) = manager(c).cancel(tag, id)

    fun missed(c: Context, a: Alarm) = post(c, "missed", a.id, base(c, MISSED, "alarms").setContentTitle("Missed alarm").setContentText(listOf(time(c, a.next), a.label).filter { it.isNotBlank() }.joinToString(", ")).setAutoCancel(true).build())
    fun snoozed(c: Context, id: Int, at: Long) = post(c, "snooze", id, base(c, MISSED, "alarms").setContentTitle("Rings again at ${time(c, at)}").setContentText(Clock.alarms.firstOrNull { it.id == id }?.label.orEmpty()).setOngoing(true).addAction(press(c, "unsnooze", id, "Stop for today")).build())
    fun newClock(c: Context) = post(c, "new", 0, base(c, MISSED, "alarms").setContentTitle("Please set your alarms again").setContentText("This is the new clock. Alarms of the old one could not be taken over.").setStyle(Notification.BigTextStyle()).setAutoCancel(true).build())
    fun fallback(c: Context) = post(c, "fallback", 0, ringing(c))

    fun timers(c: Context, before: List<org.froggerpro.clock.core.Timer>) {
        for (t in before) if (Clock.timers.none { it.id == t.id && (it.run == Run.RUNNING || it.run == Run.PAUSED) }) clear(c, "timer", t.id)
        for (t in Clock.timers) if (t.run == Run.RUNNING || t.run == Run.PAUSED) {
            if (t in before) continue
            val left = t.left(Clock.times())
            val b = base(c, TIMERS, "timers").setContentTitle(t.label.ifBlank { "Timer" }).setOngoing(t.run == Run.RUNNING).setOnlyAlertOnce(true)
            if (t.run == Run.RUNNING) b.setWhen(System.currentTimeMillis() + left).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true).addAction(press(c, "pause", t.id, "Pause")).addAction(press(c, "more", t.id, "+1 min"))
            else b.setContentText("Paused, ${org.froggerpro.clock.core.Say.left(left)} left").addAction(press(c, "resume", t.id, "Go on")).addAction(press(c, "reset", t.id, "Stop"))
            post(c, "timer", t.id, b.build())
        }
    }

    fun watch(c: Context) {
        val w = Clock.watch
        if (!w.run) { clear(c, "watch", 0); return }
        post(c, "watch", 0, base(c, WATCH, "watch").setContentTitle("Stopwatch").setContentText(if (w.laps.isEmpty()) "" else "Lap ${w.laps.size + 1}").setOngoing(true).setOnlyAlertOnce(true).setWhen(System.currentTimeMillis() - w.shown(Clock.times())).setShowWhen(true).setUsesChronometer(true)
            .addAction(press(c, "watch-stop", 0, "Stop")).addAction(press(c, "watch-lap", 0, "Lap")).build())
    }
}
