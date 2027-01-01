// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import android.widget.Toast
import java.util.Calendar
import org.froggerpro.clock.core.Alarm
import org.froggerpro.clock.core.Run
import org.froggerpro.clock.core.Say

/** Alarms and timers set by other apps, such as an assistant. Android lets in only apps with the alarm permission. */
class Requests : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) runCatching { answer(intent, Clock.load(this)) }.onFailure { say("This did not work", false) }
        finish()
    }

    private fun say(text: String, good: Boolean = true) {
        if (isVoiceInteraction) android.app.VoiceInteractor.Prompt(text).let { if (good) voiceInteractor.submitRequest(android.app.VoiceInteractor.CompleteVoiceRequest(it, null)) else voiceInteractor.submitRequest(android.app.VoiceInteractor.AbortVoiceRequest(it, null)) }
        else Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }

    private fun show(tab: String, fill: Intent.() -> Unit = {}) = startActivity(Intent(this, MainActivity::class.java).setAction(tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(fill))

    private fun answer(i: Intent, k: Clock) {
        val label = i.getStringExtra(AlarmClock.EXTRA_MESSAGE).orEmpty().take(200)
        val quietly = i.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)
        when (i.action) {
            AlarmClock.ACTION_SHOW_ALARMS -> show("alarms")
            AlarmClock.ACTION_SHOW_TIMERS -> show("timers")
            AlarmClock.ACTION_SET_ALARM -> {
                val hour = i.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
                val minute = i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0)
                if (!i.hasExtra(AlarmClock.EXTRA_HOUR)) return show("new")
                if (hour !in 0..23 || minute !in 0..59) return say("There is no such time", false)
                val days = i.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS).orEmpty().filter { it in 1..7 }.fold(0) { d, c -> d or (1 shl (if (c == Calendar.SUNDAY) 6 else c - 2)) }
                val sound = i.getStringExtra(AlarmClock.EXTRA_RINGTONE)?.let { if (it == AlarmClock.VALUE_RINGTONE_SILENT) "-" else it.takeIf { s -> s.startsWith("content://") && s.length < 500 } }.orEmpty()
                // Asked twice for the same, one alarm is enough.
                val old = k.alarms.firstOrNull { it.hour == hour && it.minute == minute && it.days == days && it.label == label }
                if (old == null && k.alarms.size >= 200) return say("There are too many alarms", false)
                val a = k.set(old ?: Alarm(k.newId(), hour, minute, days, label = label, sound = sound, vibrate = i.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, true), deleteAfter = quietly && days == 0))
                say("Alarm at ${Notices.time(this, a.next)}, in ${Say.until(a.next - System.currentTimeMillis())}")
                if (!quietly) show("alarms")
            }
            AlarmClock.ACTION_SET_TIMER -> {
                val s = i.getIntExtra(AlarmClock.EXTRA_LENGTH, 0)
                if (s !in 1..86_400) return if (i.hasExtra(AlarmClock.EXTRA_LENGTH)) say("A timer can run from a second to a day", false) else show("timers")
                if (k.timers.size >= 50) return say("There are too many timers", false)
                val old = k.timers.firstOrNull { it.run == Run.STOPPED && it.total == s * 1000L && it.label == label }
                if (old != null) k.change(old.id) { it.start(k.times()) } else k.addTimer(s * 1000L, label, quietly)
                say("Timer for ${Say.left(s * 1000L)}")
                if (!quietly) show("timers")
            }
            AlarmClock.ACTION_SNOOZE_ALARM -> if (Ring.ringing("alarm").isEmpty()) say("No alarm is ringing", false) else { Ring.snooze(this); say("Rings again in ${k.snooze} min") }
            AlarmClock.ACTION_DISMISS_TIMER -> {
                val one = i.data?.lastPathSegment?.toIntOrNull()
                val ids = Ring.ringing("timer").filter { one == null || it == one }
                if (ids.isEmpty()) say("No timer is ringing", false) else { ids.forEach(k::stopTimer); say("Timer stopped") }
            }
            AlarmClock.ACTION_DISMISS_ALARM -> {
                val ringing = Ring.ringing("alarm")
                if (ringing.isNotEmpty()) { Ring.stop(this); return say("Alarm stopped") }
                val on = k.alarms.filter { it.due > 0 }.sortedBy { it.due }
                val wanted = when (i.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE)) {
                    AlarmClock.ALARM_SEARCH_MODE_ALL -> on
                    AlarmClock.ALARM_SEARCH_MODE_NEXT -> on.take(1)
                    AlarmClock.ALARM_SEARCH_MODE_LABEL -> on.filter { label.isNotBlank() && it.label.contains(label, true) }
                    AlarmClock.ALARM_SEARCH_MODE_TIME -> {
                        val h = i.getIntExtra(AlarmClock.EXTRA_HOUR, -1); val pm = if (i.hasExtra(AlarmClock.EXTRA_IS_PM)) i.getBooleanExtra(AlarmClock.EXTRA_IS_PM, false) else null
                        val hour = if (pm == null || h !in 0..12) h else h % 12 + if (pm) 12 else 0
                        on.filter { it.hour == hour && it.minute == i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0) }
                    }
                    else -> if (on.size == 1) on else return show("alarms")
                }
                if (wanted.isEmpty()) return say("No such alarm is set", false)
                if (wanted.size > 1 && i.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE) != AlarmClock.ALARM_SEARCH_MODE_ALL) return show("alarms")
                // A repeated alarm only leaves out its next time.
                for (a in wanted) if (a.days == 0) k.off(a) else k.skip(a)
                say(if (wanted.size == 1) "Alarm at ${Notices.time(this, wanted[0].due)} is off" else "${wanted.size} alarms are off")
            }
        }
    }
}
