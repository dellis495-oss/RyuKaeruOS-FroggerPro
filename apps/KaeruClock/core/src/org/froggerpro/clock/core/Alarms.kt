// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Lines of fields, kept in the settings. A damaged line is skipped and never stops the others. */
internal object Lines {
    fun put(vararg fields: Any): String = fields.joinToString("\t") { it.toString().replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n") }
    fun get(line: String): List<String> = line.split('\t').map { f ->
        buildString { var i = 0; while (i < f.length) { if (f[i] == '\\' && i + 1 < f.length) { append(when (f[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> f[i + 1] }); i += 2 } else { append(f[i]); i++ } } }
    }
}

/**
 * [days] has one bit a day, Monday first; 0 means once. [next] is the next planned time and [snooze] the time it comes back after a snooze, 0 for none.
 * [skip] is a planned time that is left out. An empty [sound] is the phone's own alarm sound, "-" is silence.
 */
data class Alarm(
    val id: Int, val hour: Int, val minute: Int, val days: Int = 0, val on: Boolean = true, val label: String = "", val sound: String = "", val vibrate: Boolean = true,
    val next: Long = 0, val snooze: Long = 0, val skip: Long = 0, val deleteAfter: Boolean = false,
) {
    val due: Long get() = if (!on) 0 else if (snooze > 0) snooze else next
    fun line() = Lines.put(id, hour, minute, days, on, label, sound, vibrate, next, snooze, skip, deleteAfter)

    companion object {
        fun of(line: String): Alarm? = runCatching {
            val f = Lines.get(line)
            Alarm(f[0].toInt(), f[1].toInt().also { require(it in 0..23) }, f[2].toInt().also { require(it in 0..59) }, f[3].toInt() and 127, f[4].toBooleanStrict(), f[5], f[6], f[7].toBooleanStrict(), f[8].toLong(), f[9].toLong(), f[10].toLong(), f[11].toBooleanStrict())
        }.getOrNull()
    }
}

/** What to do with an alarm whose time went by while the phone was off or the clock was changed. */
enum class Late { NO, RING, MISSED }

object Plan {
    /** Somebody who switches the phone on within this time still wants to be woken. */
    const val STILL = 10 * 60_000L

    /** The first time after [now] at which it is that hour and minute there. Summer time is taken care of: a time that is left out comes as much later. */
    fun next(a: Alarm, now: Long, zone: ZoneId): Long {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (d in 0L..15L) {
            val date = today.plusDays(d)
            if (a.days != 0 && a.days and (1 shl (date.dayOfWeek.value - 1)) == 0) continue
            val at = ZonedDateTime.of(date, LocalTime.of(a.hour, a.minute), zone).toInstant().toEpochMilli()
            if (at > now && at != a.skip) return at
        }
        return 0
    }

    /** Switched on, or changed by its owner. */
    fun start(a: Alarm, now: Long, zone: ZoneId): Alarm = a.copy(on = true, snooze = 0, skip = 0).let { it.copy(next = next(it, now, zone)) }

    /** Stopped after ringing, or before. Null when it was meant for one time and goes away. */
    fun done(a: Alarm, now: Long, zone: ZoneId): Alarm? = when {
        a.days != 0 -> a.copy(snooze = 0).let { it.copy(next = next(it, maxOf(now, if (it.next <= now + 60_000) it.next else 0), zone), skip = if (it.skip > now) it.skip else 0) }
        a.deleteAfter -> null
        else -> a.copy(on = false, next = 0, snooze = 0, skip = 0)
    }

    /** Leaves out the coming time of a repeated alarm, or takes that back. */
    fun skip(a: Alarm, now: Long, zone: ZoneId): Alarm = if (a.skip > now) a.copy(skip = 0).let { it.copy(next = next(it, now, zone)) } else a.copy(skip = a.next, snooze = 0).let { it.copy(next = next(it, now, zone)) }

    /** After a start of the phone or a change of its clock. */
    fun late(a: Alarm, now: Long): Late = if (a.due == 0L || a.due > now) Late.NO else if (now - a.due <= STILL) Late.RING else Late.MISSED

    /** The clock or the time zone changed: the same hour on the new clock. */
    fun moved(a: Alarm, now: Long, zone: ZoneId, snoozeMinutes: Int): Alarm = if (!a.on) a else a.copy(next = next(a, now, zone), snooze = if (a.snooze > 0) minOf(a.snooze, now + snoozeMinutes * 60_000L) else 0)
}

enum class Run { STOPPED, RUNNING, PAUSED, RINGING }

/** Counts on the phone's own running clock, which nobody can change; after a restart on the wall clock. */
data class Timer(val id: Int, val total: Long, val label: String = "", val run: Run = Run.STOPPED, val left: Long = 0, val end: Long = 0, val endWall: Long = 0, val boot: Int = 0, val deleteAfter: Boolean = false) {
    fun left(t: Times): Long = when (run) { Run.STOPPED -> total; Run.PAUSED -> left; else -> if (boot == t.boot) end - t.running else endWall - t.wall }
    fun start(t: Times): Timer = left(t).let { l -> copy(run = Run.RUNNING, left = 0, end = t.running + l, endWall = t.wall + l, boot = t.boot) }
    fun pause(t: Times): Timer = if (run != Run.RUNNING) this else copy(run = Run.PAUSED, left = maxOf(0, left(t)))
    fun reset(): Timer = copy(run = Run.STOPPED, left = 0, end = 0, endWall = 0)
    /** One more minute, also when it is ringing already. */
    fun more(t: Times): Timer = when (run) {
        Run.STOPPED -> copy(total = total + 60_000)
        Run.PAUSED -> copy(left = left + 60_000)
        Run.RUNNING -> maxOf(0, left(t)).plus(60_000).let { copy(end = t.running + it, endWall = t.wall + it, boot = t.boot) }
        Run.RINGING -> copy(run = Run.RUNNING, end = t.running + 60_000, endWall = t.wall + 60_000, boot = t.boot)
    }
    fun line() = Lines.put(id, total, label, run, left, end, endWall, boot, deleteAfter)

    companion object {
        fun of(line: String): Timer? = runCatching { val f = Lines.get(line); Timer(f[0].toInt(), f[1].toLong().also { require(it in 1..MAX) }, f[2], Run.valueOf(f[3]), f[4].toLong(), f[5].toLong(), f[6].toLong(), f[7].toInt(), f[8].toBooleanStrict()) }.getOrNull()
        const val MAX = 360_000_000L
    }
}

/** The running clock, the wall clock, and how often the phone was started. */
class Times(val running: Long, val wall: Long, val boot: Int)

data class Watch(val run: Boolean = false, val before: Long = 0, val start: Long = 0, val startWall: Long = 0, val boot: Int = 0, val laps: List<Long> = emptyList()) {
    fun shown(t: Times): Long = if (!run) before else before + maxOf(0, if (boot == t.boot) t.running - start else t.wall - startWall)
    fun start(t: Times) = if (run) this else copy(run = true, start = t.running, startWall = t.wall, boot = t.boot)
    fun stop(t: Times) = if (!run) this else copy(run = false, before = shown(t))
    fun lap(t: Times) = if (run && laps.size < 999) copy(laps = laps + shown(t)) else this
    fun line() = Lines.put(run, before, start, startWall, boot, laps.joinToString(","))

    companion object {
        fun of(line: String): Watch = runCatching { val f = Lines.get(line); Watch(f[0].toBooleanStrict(), f[1].toLong(), f[2].toLong(), f[3].toLong(), f[4].toInt(), f[5].split(',').filter { it.isNotEmpty() }.map { it.toLong() }) }.getOrDefault(Watch())
    }
}

object Say {
    /** "7 h 5 min", rounded up, so an alarm in 30 seconds is "1 min". */
    fun until(ms: Long): String {
        val m = maxOf(1, (ms + 59_999) / 60_000)
        return listOfNotNull((m / 1440).takeIf { it > 0 }?.let { "$it d" }, (m / 60 % 24).takeIf { it > 0 }?.let { "$it h" }, (m % 60).takeIf { it > 0 }?.let { "$it min" }).joinToString(" ")
    }
    /** What is left, rounded up, as a timer shows it. Below zero it counts up again. */
    fun left(ms: Long): String { val s = if (ms >= 0) (ms + 999) / 1000 else -ms / 1000; return (if (ms < 0 && s > 0) "-" else "") + clock(s) }
    fun watch(ms: Long): String = clock(ms / 1000) + "." + "%02d".format(ms / 10 % 100)
    private fun clock(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
