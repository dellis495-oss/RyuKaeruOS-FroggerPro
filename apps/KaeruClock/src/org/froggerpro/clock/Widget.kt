// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.dreams.DreamService
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
import java.util.Date
import java.util.Locale

/** Time, date and the next alarm on the home screen. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = update(c)
    override fun onReceive(c: Context, i: Intent) { super.onReceive(c, i); if (i.action == AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED || i.action == Intent.ACTION_LOCALE_CHANGED) update(c) }

    companion object {
        fun dateFormat(): String = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd")
        /** The next alarm of any app, as the lock screen shows it. */
        fun next(c: Context): String? = c.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.takeIf { it - System.currentTimeMillis() < 7 * 86_400_000L }
            ?.let { DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), if (DateFormat.is24HourFormat(c)) "EEEHm" else "EEEhm"), Date(it)).toString() }

        fun update(c: Context) {
            val m = runCatching { AppWidgetManager.getInstance(c) }.getOrNull() ?: return
            val me = ComponentName(c, Widget::class.java)
            if (runCatching { m.getAppWidgetIds(me) }.getOrDefault(IntArray(0)).isEmpty()) return
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setCharSequence(R.id.date, "setFormat12Hour", dateFormat()); v.setCharSequence(R.id.date, "setFormat24Hour", dateFormat())
            val next = next(c)
            v.setViewVisibility(R.id.next, if (next == null) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.next, "  ·  ⏰ $next")
            v.setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            m.updateAppWidget(me, v)
        }
    }
}

/** The screensaver: a dim clock that moves, so nothing burns into the screen. */
class Dream : DreamService() {
    private lateinit var box: LinearLayout
    private lateinit var next: TextView

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        fun text(v: TextView, size: Float) = v.apply { textSize = size; setTextColor(0xFF8A8A8A.toInt()); gravity = Gravity.CENTER }
        next = text(TextView(this), 18f)
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(TextClock(context).apply { format12Hour = "h:mm"; format24Hour = "HH:mm" }, 80f))
            addView(text(TextClock(context).apply { format12Hour = Widget.dateFormat(); format24Hour = Widget.dateFormat() }, 20f))
            addView(next)
        }
        setContentView(FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) })
    }

    private val move = object : Runnable {
        override fun run() {
            next.text = Widget.next(this@Dream)?.let { "⏰ $it" }.orEmpty()
            val room = box.parent as View
            val x = (room.width - box.width) / 2f * 0.9f; val y = (room.height - box.height) / 2f * 0.8f
            box.animate().translationX((Math.random() * 2 - 1).toFloat() * x).translationY((Math.random() * 2 - 1).toFloat() * y).setDuration(3000)
            box.postDelayed(this, 60_000)
        }
    }

    override fun onDreamingStarted() { super.onDreamingStarted(); box.post(move) }
    override fun onDreamingStopped() { box.removeCallbacks(move); super.onDreamingStopped() }
}
