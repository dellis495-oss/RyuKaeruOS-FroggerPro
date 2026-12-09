// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.view.MotionEvent
import android.view.WindowInsets
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.util.TouchController
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.home.HomeGestureController

/** Launcher3 [TouchController] that feeds home-page swipes to Kaeru's [HomeGestureController]. */
class KaeruTouchController(launcher: Launcher) : TouchController {
    private val fallbackInset = (48 * launcher.resources.displayMetrics.density).toInt()
    private val gestures = HomeGestureController(
        launcher,
        KaeruLauncherHost.panels,
        isHomeIdle = {
            launcher.isInState(LauncherState.NORMAL) &&
                AbstractFloatingView.getTopOpenView(launcher) == null &&
                !launcher.dragController.isDragging
        },
        inBottomGestureArea = { rawY ->
            // No window yet: treat every touch as system-gesture area (never take it).
            val decor = launcher.window?.decorView
            val inset = decor?.rootWindowInsets?.getInsets(WindowInsets.Type.mandatorySystemGestures())?.bottom ?: fallbackInset
            decor == null || rawY >= decor.height - maxOf(inset, fallbackInset)
        },
    )

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean = gestures.onIntercept(ev)

    override fun onControllerTouchEvent(ev: MotionEvent): Boolean = gestures.onTouch(ev)

    override fun dump(): String = "KaeruTouchController"

    companion object {
        @JvmStatic
        fun create(launcher: Launcher): TouchController = KaeruTouchController(launcher)
    }
}
