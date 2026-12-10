// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs
import org.froggerpro.launcher.api.PanelHost
import org.froggerpro.launcher.core.HomePanel
import org.froggerpro.launcher.core.SwipeRouter

/**
 * Home-page swipes: right → drawer, left → Kaeru panel, up → terminal. Downward swipes are left to
 * Launcher3's status-bar controller (notifications). Touches that start in the bottom system-gesture
 * area, or while home isn't idle (other state, popup open, drag), are never taken.
 */
class HomeGestureController(
    context: Context,
    private val panels: PanelHost,
    private val isHomeIdle: () -> Boolean,
    private val inBottomGestureArea: (rawY: Float) -> Boolean,
) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val router = SwipeRouter(slop, slop * SwipeRouter.DEFAULT_FLING_MULTIPLIER)
    private var downX = 0f
    private var downY = 0f
    private var tracking = false

    /** Launcher3 TouchController.onControllerInterceptTouchEvent. */
    fun onIntercept(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                tracking = isHomeIdle() && panels.current == HomePanel.NONE && !inBottomGestureArea(ev.rawY)
            }
            MotionEvent.ACTION_POINTER_DOWN -> tracking = false
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) < slop && abs(dy) < slop) return false
                val horizontal = abs(dx) >= 2 * abs(dy)
                val up = dy < 0 && abs(dy) >= 2 * abs(dx)
                if (!horizontal && !up) tracking = false
                return tracking
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    /** Launcher3 TouchController.onControllerTouchEvent (called after [onIntercept] returned true). */
    fun onTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_UP -> {
                if (tracking) {
                    val p = router.route(ev.x - downX, ev.y - downY, startedOnItem = false, panelOpen = panels.current != HomePanel.NONE)
                    if (p != HomePanel.NONE && p != HomePanel.NOTIFICATIONS) panels.open(p)
                }
                tracking = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return true
    }
}
