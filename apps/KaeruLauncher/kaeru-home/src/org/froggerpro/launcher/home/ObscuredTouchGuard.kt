// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.view.MotionEvent
import org.froggerpro.launcher.core.TouchGate

/**
 * Tapjacking filter to call from dispatchTouchEvent. Unlike View.filterTouchesWhenObscured, which
 * silently drops covered events (the finger-up too), this ends the gesture with one ACTION_CANCEL.
 */
class ObscuredTouchGuard(private val dispatch: (MotionEvent) -> Boolean) {
    private val gate = TouchGate()

    fun onTouch(ev: MotionEvent): Boolean {
        val covered = ev.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0
        return when (gate.next(ev.actionMasked == MotionEvent.ACTION_DOWN, covered)) {
            TouchGate.Action.PASS -> dispatch(ev)
            TouchGate.Action.DROP -> true
            TouchGate.Action.CANCEL -> {
                // A fresh event: a copy would keep the obscured flag and be filtered further down.
                val cancel = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_CANCEL, ev.x, ev.y, 0)
                dispatch(cancel)
                cancel.recycle()
                true
            }
        }
    }
}
