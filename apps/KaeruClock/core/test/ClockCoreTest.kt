// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

private var wrong = 0
private fun same(what: String, got: Any?, want: Any?) { if (got != want) { println("WRONG $what: got <$got>, want <$want>"); wrong++ } }

fun main() {
    val berlin = ZoneId.of("Europe/Berlin"); val ny = ZoneId.of("America/New_York")
    fun at(s: String, z: ZoneId = berlin) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    fun next(a: Alarm, now: String, z: ZoneId = berlin) = Plan.next(a, at(now, z), z)
    val seven = Alarm(1, 7, 0)
    same("today", next(seven, "2027-01-01T06:59"), at("2027-01-01T07:00"))
    same("exactly now is tomorrow", next(seven, "2027-01-01T07:00"), at("2027-01-02T07:00"))
    same("weekday over the weekend", next(seven.copy(days = 31), "2027-01-01T07:00"), at("2027-01-04T07:00")) // 2027-01-01 is a Friday
    same("only Fridays", next(seven.copy(days = 16), "2027-01-01T08:00"), at("2027-01-08T07:00"))
    same("new year", next(seven, "2026-12-31T23:59"), at("2027-01-01T07:00"))
    // Summer time: in Berlin 02:30 does not exist on 2027-03-28 and comes twice on 2027-10-31.
    val half = Alarm(2, 2, 30)
    same("left out hour", next(half, "2027-03-28T01:59"), at("2027-03-28T03:30"))
    val first = next(half, "2027-10-31T01:00")
    same("twice, rings once", Plan.next(half, first, berlin), at("2027-11-01T02:30"))
    same("same hour after the change", next(seven, "2027-03-27T08:00"), at("2027-03-28T07:00"))
    same("23 hours", (next(seven, "2027-03-27T07:00") - at("2027-03-27T07:00")) / 3_600_000, 23L)
    same("New York", next(seven, "2027-03-14T00:00", ny), at("2027-03-14T07:00", ny))

    val daily = Plan.start(seven.copy(days = 127), at("2027-01-01T06:00"), berlin)
    same("rang", Plan.done(daily, at("2027-01-01T07:00"), berlin)?.next, at("2027-01-02T07:00"))
    same("stopped a little early", Plan.done(daily, at("2027-01-01T07:00") - 500, berlin)?.next, at("2027-01-02T07:00"))
    same("stopped after a snooze", Plan.done(daily.copy(snooze = at("2027-01-01T07:10")), at("2027-01-01T07:10"), berlin)?.run { listOf(next, snooze) }, listOf(at("2027-01-02T07:00"), 0L))
    same("once goes off", Plan.done(Plan.start(seven, at("2027-01-01T06:00"), berlin), at("2027-01-01T07:00"), berlin)?.run { listOf(on, due) }, listOf(false, 0L))
    same("once and away", Plan.done(seven.copy(deleteAfter = true), 0, berlin), null)
    val skipped = Plan.skip(daily, at("2027-01-01T06:00"), berlin)
    same("skip", skipped.next, at("2027-01-02T07:00")); same("skip taken back", Plan.skip(skipped, at("2027-01-01T06:01"), berlin).next, at("2027-01-01T07:00"))
    same("skip is over", Plan.done(skipped, at("2027-01-02T07:00"), berlin)?.run { listOf(next, skip) }, listOf(at("2027-01-03T07:00"), 0L))
    same("skip a weekly one", Plan.skip(Plan.start(seven.copy(days = 16), at("2027-01-01T06:00"), berlin), at("2027-01-01T06:00"), berlin).next, at("2027-01-08T07:00"))
    same("late", listOf("06:59", "07:00", "07:10", "07:11").map { Plan.late(daily, at("2027-01-01T$it")) }, listOf(Late.NO, Late.RING, Late.RING, Late.MISSED))
    same("off is never late", Plan.late(daily.copy(on = false), Long.MAX_VALUE), Late.NO)
    same("flown to New York", Plan.moved(daily, at("2027-01-01T06:00"), ny, 10).next, at("2027-01-01T07:00", ny))
    same("snooze after the clock went back", Plan.moved(daily.copy(snooze = at("2027-01-01T07:10")), at("2027-01-01T05:00"), berlin, 10).due, at("2027-01-01T05:10"))

    // Every alarm in every zone: in the future, within a week and a day, at the right hour unless that was left out.
    val r = Random(1)
    val zones = ZoneId.getAvailableZoneIds().sorted().map(ZoneId::of)
    repeat(60_000) {
        val z = zones[it % zones.size]; val a = Alarm(1, r.nextInt(24), r.nextInt(60), r.nextInt(128)); val now = 1_700_000_000_000 + r.nextLong(200_000_000_000)
        val n = Plan.next(a, now, z); val t = java.time.Instant.ofEpochMilli(n).atZone(z)
        val ok = n > now && n - now <= 8 * 86_400_000L && (a.days == 0 || a.days shr (t.dayOfWeek.value - 1) and 1 == 1)
        val exact = t.hour == a.hour && t.minute == a.minute || t.minusHours(3).offset != t.offset
        if (!ok || !exact) same("zone $z $a from $now", t, "right time")
    }

    for (a in listOf(daily.copy(label = "tab\tline\nback\\slash \\n ü", sound = "content://x", deleteAfter = true), seven)) same("kept", Alarm.of(a.line()), a)
    same("damaged", listOf("", "1\t25\t0", "x", seven.line().dropLast(3)).map(Alarm::of), listOf(null, null, null, null))

    fun t(running: Long, wall: Long = running + 1_000_000, boot: Int = 1) = Times(running, wall, boot)
    val egg = Timer(1, 300_000)
    val run = egg.start(t(1000))
    same("timer", listOf(egg.left(t(0)), run.left(t(1000)), run.left(t(61_000)), run.left(t(302_000))), listOf(300_000L, 300_000L, 240_000L, -1000L))
    same("clock changed", run.left(t(61_000, 5)), 240_000L)
    same("after a restart", run.left(Times(10, 1_001_000 + 100_000, 2)), 200_000L)
    val paused = run.pause(t(61_000))
    same("paused", listOf(paused.left(t(900_000)), paused.start(t(900_000)).left(t(900_000)), paused.more(t(0)).left(t(0))), listOf(240_000L, 240_000L, 300_000L))
    same("more while running", run.more(t(61_000)).left(t(61_000)), 300_000L); same("more while ringing", run.copy(run = Run.RINGING).more(t(400_000)).let { it.run to it.left(t(400_000)) }, Run.RUNNING to 60_000L)
    same("timer kept", Timer.of(run.copy(label = "a\tb").line()), run.copy(label = "a\tb")); same("timer damaged", Timer.of("1\t-5\t\tSTOPPED\t0\t0\t0\t0\tfalse"), null)
    val w = Watch().start(t(1000)).lap(t(2000)).stop(t(4000)).start(t(10_000))
    same("watch", listOf(w.shown(t(11_000)), w.laps, w.shown(Times(1, 1_010_000 + 7000, 2))), listOf(4000L, listOf(1000L), 10_000L)); same("watch kept", Watch.of(w.line()), w); same("watch damaged", Watch.of("?"), Watch())
    same("words", listOf(1L, 60_000, 60_001, 7 * 3_600_000 + 300_000, 86_400_000).map(Say::until), listOf("1 min", "1 min", "2 min", "7 h 5 min", "1 d"))
    same("shown", listOf(300_000L, 299_001, 1, 0, -500, -61_000, 3_600_000).map(Say::left), listOf("5:00", "5:00", "0:01", "0:00", "0:00", "-1:01", "1:00:00")); same("hundredths", Say.watch(61_239), "1:01.23")
    if (wrong > 0) { println("$wrong wrong"); kotlin.system.exitProcess(1) }
    println("OK: clock core")
}
