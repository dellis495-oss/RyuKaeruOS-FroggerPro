// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import kotlin.math.abs
import kotlin.math.hypot

/** What a swipe on the home page opens. */
enum class HomePanel { NONE, DRAWER_LEFT, KAERU_RIGHT, TERMINAL_BOTTOM, NOTIFICATIONS }

/**
 * Maps a finished home-page swipe to the panel it opens. [dx] > 0 is right, [dy] < 0 is up.
 * A direction wins only when it is at least twice the other axis; drags that start on an icon or
 * happen while a panel is open are never routed.
 */
class SwipeRouter(private val touchSlopPx: Float, private val minFlingPx: Float) {
    /** Whether a swipe opposite to the open panel's entry direction closes it. */
    fun closes(open: HomePanel, dx: Float, dy: Float): Boolean {
        if (kotlin.math.hypot(dx, dy) < maxOf(touchSlopPx, minFlingPx)) return false
        val horizontal = kotlin.math.abs(dx) >= 2 * kotlin.math.abs(dy)
        val vertical = kotlin.math.abs(dy) >= 2 * kotlin.math.abs(dx)
        return when (open) {
            HomePanel.DRAWER_LEFT -> horizontal && dx < 0
            HomePanel.KAERU_RIGHT -> horizontal && dx > 0
            HomePanel.TERMINAL_BOTTOM -> vertical && dy > 0
            else -> false
        }
    }

    companion object {
        /** Home swipes must travel this many touch slops to open a panel. */
        const val DEFAULT_FLING_MULTIPLIER = 4
    }

    fun route(dx: Float, dy: Float, startedOnItem: Boolean, panelOpen: Boolean): HomePanel {
        if (startedOnItem || panelOpen) return HomePanel.NONE
        val ax = abs(dx)
        val ay = abs(dy)
        if (hypot(ax, ay) < maxOf(touchSlopPx, minFlingPx)) return HomePanel.NONE
        return when {
            ax >= 2 * ay -> if (dx > 0) HomePanel.DRAWER_LEFT else HomePanel.KAERU_RIGHT
            ay >= 2 * ax -> if (dy < 0) HomePanel.TERMINAL_BOTTOM else HomePanel.NOTIFICATIONS
            else -> HomePanel.NONE
        }
    }
}
