// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.ZoneId
import org.froggerpro.clock.core.Alarm
import org.froggerpro.clock.core.Late
import org.froggerpro.clock.core.Plan
import org.froggerpro.clock.core.Run
import org.froggerpro.clock.core.Timer
import org.froggerpro.clock.core.Times
import org.froggerpro.clock.core.Watch

/**
 * Everything the clock knows. It lives in the part of the storage that is readable right after the phone starts,
 * so alarms ring before the first unlock too. Used on the main thread only.
 */
object Clock {
    private var loaded = false
    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences

    var alarms by mutableStateOf<List<Alarm>>(emptyList()); private set
    var timers by mutableStateOf<List<Timer>>(emptyList()); private set
    var watch by mutableStateOf(Watch()); private set
    var zones by mutableStateOf<List<String>>(emptyList()); private set

    fun times() = Times(SystemClock.elapsedRealtime(), System.currentTimeMillis(), Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0))

    fun load(c: Context): Clock {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (loaded) return this
        app = c.applicationContext
        prefs = app.createDeviceProtectedStorageContext().getSharedPreferences("clock", Context.MODE_PRIVATE)
        fun lines(key: String) = prefs.getString(key, "").orEmpty().split('\n').filter { it.isNotEmpty() }
        alarms = lines("alarms").mapNotNull(Alarm::of)
        timers = lines("timers").mapNotNull(Timer::of)
        watch = Watch.of(prefs.getString("watch", "").orEmpty())
        zones = lines("zones")
        loaded = true
        return this
    }

    // ---- settings ----

    var snooze: Int get() = prefs.getInt("snooze", 10); set(v) = prefs.edit().putInt("snooze", v).apply()
    /** Minutes until an alarm nobody stops falls silent. */
    var silence: Int get() = prefs.getInt("silence", 10); set(v) = prefs.edit().putInt("silence", v).apply()
    var rise: Boolean get() = prefs.getBoolean("rise", true); set(v) = prefs.edit().putBoolean("rise", v).apply()
    var timerSound: String get() = prefs.getString("timerSound", "").orEmpty(); set(v) = prefs.edit().putString("timerSound", v).apply()
    fun first(what: String): Boolean = !prefs.getBoolean(what, false).also { prefs.edit().putBoolean(what, true).apply() }

    // ---- alarms ----

    private val zone get() = ZoneId.systemDefault()
    private val now get() = System.currentTimeMillis()

    private fun keep(list: List<Alarm>) {
        val before = alarms
        alarms = list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
        // Written before anything else happens: a lost alarm is the one fault a clock must not have.
        if (!prefs.edit().putString("alarms", alarms.joinToString("\n", transform = Alarm::line)).commit()) Log.e("Clock", "Alarms could not be saved")
        plan(before)
    }

    fun newId() = prefs.getInt("id", 1).also { prefs.edit().putInt("id", it + 1).apply() }

    /** Keeps an alarm as its owner wants it and switches it on. Returns it with its time. */
    fun set(a: Alarm): Alarm { Ring.forget(app, a.id); return Plan.start(a, now, zone).also { n -> keep(alarms.filter { it.id != a.id } + n) } }
    fun off(a: Alarm) { Ring.forget(app, a.id); keep(alarms.map { if (it.id == a.id) it.copy(on = false, next = 0, snooze = 0, skip = 0) else it }) }
    fun delete(a: Alarm) { Ring.forget(app, a.id); keep(alarms.filter { it.id != a.id }) }
    fun skip(a: Alarm) = keep(alarms.map { if (it.id == a.id) Plan.skip(it, now, zone) else it })
    fun done(id: Int) = keep(alarms.mapNotNull { if (it.id == id) Plan.done(it, now, zone) else it })
    fun snooze(id: Int): Long { val at = now + snooze * 60_000L; keep(alarms.map { if (it.id == id) it.copy(snooze = at) else it }); return at }

    private fun ring(what: String, id: Int) = PendingIntent.getBroadcast(app, id, Intent(what, Uri.fromParts(what, "$id", null), app, Due::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun plan(before: List<Alarm>) {
        val m = app.getSystemService(AlarmManager::class.java)
        for (a in before) if (alarms.none { it.id == a.id && it.due > 0 }) m.cancel(ring("alarm", a.id))
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java).setAction("alarms"), PendingIntent.FLAG_IMMUTABLE)
        for (a in alarms) if (a.due > 0 && a.id !in Ring.ringing("alarm")) m.setAlarmClock(AlarmManager.AlarmClockInfo(a.due, open), ring("alarm", a.id))
        powerOff(before.filter { it.due > 0 }.map { it.due }.toSet(), alarms.filter { it.due > now }.map { it.due }.toSet())
        Widget.update(app)
    }

    /** Qualcomm's helper switches the phone on for an alarm. It is not on every phone. */
    private fun powerOff(old: Set<Long>, new: Set<Long>) {
        fun tell(what: String, at: Long) = app.sendBroadcast(Intent("org.codeaurora.poweroffalarm.action.$what").setPackage("com.qualcomm.qti.poweroffalarm").addFlags(Intent.FLAG_RECEIVER_FOREGROUND).putExtra("time", at))
        runCatching { for (t in old - new) tell("CANCEL_ALARM", t); for (t in new) tell("SET_ALARM", t) }
    }

    /** After a start of the phone, an update, or a change of its clock or time zone. */
    fun again(zoneChanged: Boolean) {
        val t = now
        val late = if (zoneChanged) emptyMap() else alarms.associate { it.id to Plan.late(it, t) }.filterValues { it != Late.NO }
        val missed = alarms.filter { late[it.id] == Late.MISSED }
        keep(alarms.mapNotNull { a -> when (late[a.id]) { Late.RING -> a; Late.MISSED -> Plan.done(a, t, zone); else -> Plan.moved(a, t, zone, snooze) } })
        for (a in missed) Ring.missed(app, a)
        for (a in alarms) if (late[a.id] == Late.RING) Ring.start(app, "alarm", a.id)
        keepTimers(timers.map { if (it.run == Run.RUNNING || it.run == Run.RINGING) it.copy(run = Run.RUNNING).let { r -> if (r.left(times()) > 0) r.start(times()) else r } else it })
        keepWatch(if (watch.run) watch.stop(times()).start(times()) else watch)
    }

    // ---- timers ----

    private fun keepTimers(list: List<Timer>) {
        val before = timers
        timers = list
        prefs.edit().putString("timers", list.joinToString("\n", transform = Timer::line)).commit()
        val m = app.getSystemService(AlarmManager::class.java)
        for (t in before) if (list.none { it.id == t.id && it.run == Run.RUNNING }) m.cancel(ring("timer", t.id))
        for (t in list) if (t.run == Run.RUNNING) m.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + maxOf(0, t.left(times())), ring("timer", t.id))
        Notices.timers(app, before)
    }

    fun timer(id: Int) = timers.firstOrNull { it.id == id }
    fun addTimer(total: Long, label: String, once: Boolean = false): Timer = Timer(newId(), total.coerceIn(1000, Timer.MAX), label, deleteAfter = once).start(times()).also { keepTimers(timers + it) }
    fun change(id: Int, how: (Timer) -> Timer?) = keepTimers(timers.mapNotNull { if (it.id == id) how(it) else it }).also { if (timer(id)?.run != Run.RINGING) Ring.forget(app, id, "timer") }
    fun rings(id: Int) = keepTimers(timers.map { if (it.id == id) it.copy(run = Run.RINGING) else it })
    fun stopTimer(id: Int) = change(id) { if (it.deleteAfter) null else it.reset() }

    // ---- stopwatch and cities ----

    fun keepWatch(w: Watch) { watch = w; prefs.edit().putString("watch", w.line()).apply(); Notices.watch(app) }
    fun keepZones(z: List<String>) { zones = z; prefs.edit().putString("zones", z.joinToString("\n")).apply() }
}
