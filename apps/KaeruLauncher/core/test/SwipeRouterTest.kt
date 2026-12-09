// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqS(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object SwipeRouterTest {
    private val r = SwipeRouter(touchSlopPx = 24f, minFlingPx = 100f)

    fun directions() {
        eqS(HomePanel.DRAWER_LEFT, r.route(200f, 0f, startedOnItem = false, panelOpen = false), "right")
        eqS(HomePanel.KAERU_RIGHT, r.route(-200f, 0f, startedOnItem = false, panelOpen = false), "left")
        eqS(HomePanel.TERMINAL_BOTTOM, r.route(0f, -200f, startedOnItem = false, panelOpen = false), "up")
        eqS(HomePanel.NOTIFICATIONS, r.route(0f, 200f, startedOnItem = false, panelOpen = false), "down")
    }

    fun ambiguousAndIconDrags() {
        eqS(HomePanel.NONE, r.route(150f, 100f, startedOnItem = false, panelOpen = false), "diagonal")
        eqS(HomePanel.NONE, r.route(50f, 0f, startedOnItem = false, panelOpen = false), "short")
        eqS(HomePanel.NONE, r.route(200f, 0f, startedOnItem = true, panelOpen = false), "icon drag")
        eqS(HomePanel.NONE, r.route(200f, 0f, startedOnItem = false, panelOpen = true), "panel open")
        eqS(HomePanel.DRAWER_LEFT, r.route(200f, 100f, startedOnItem = false, panelOpen = false), "exactly 2:1 is horizontal")
    }

    fun slopFromViewConfig() {
        val slop = 24f
        val r = SwipeRouter(touchSlopPx = slop, minFlingPx = slop * SwipeRouter.DEFAULT_FLING_MULTIPLIER)
        eqS(HomePanel.DRAWER_LEFT, r.route(100f, 0f, startedOnItem = false, panelOpen = false), "100px > 96px")
        eqS(HomePanel.NONE, r.route(90f, 0f, startedOnItem = false, panelOpen = false), "90px < 96px")
    }

    fun oppositeSwipeCloses() {
        val r = SwipeRouter(touchSlopPx = 8f, minFlingPx = 32f)
        eqS(true, r.closes(HomePanel.DRAWER_LEFT, -100f, 0f), "drawer (from left) closes on swipe left")
        eqS(false, r.closes(HomePanel.DRAWER_LEFT, 100f, 0f), "drawer: same direction does not close")
        eqS(true, r.closes(HomePanel.KAERU_RIGHT, 100f, 0f), "kaeru panel closes on swipe right")
        eqS(true, r.closes(HomePanel.TERMINAL_BOTTOM, 0f, 100f), "terminal closes on swipe down")
        eqS(false, r.closes(HomePanel.TERMINAL_BOTTOM, 0f, -100f), "terminal: swipe up does not close")
        eqS(false, r.closes(HomePanel.KAERU_RIGHT, 20f, 0f), "under min fling")
        eqS(false, r.closes(HomePanel.KAERU_RIGHT, 100f, 80f), "diagonal")
        eqS(false, r.closes(HomePanel.NONE, 100f, 0f), "nothing open")
    }
}

fun main() {
    SwipeRouterTest.directions()
    SwipeRouterTest.ambiguousAndIconDrags()
    SwipeRouterTest.slopFromViewConfig()
    SwipeRouterTest.oppositeSwipeCloses()
}
