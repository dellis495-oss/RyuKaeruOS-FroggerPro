// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import org.froggerpro.launcher.settings.Prefs

/**
 * A thin handle on the left or right edge, over every app: swipe in from it to drop the terminal
 * down. Needs "Display over other apps" for the launcher (asked for from the drop-down's header);
 * without it nothing is shown. Ignored while the device is locked. Its touch area is excluded from
 * the system back gesture so the swipe reaches it.
 */
object TerminalEdgeHandle {
    private const val WIDTH_DP = 18
    private const val HEIGHT_DP = 120
    private const val TRIGGER_DP = 36

    private var view: View? = null
    private var attachedSide: String? = null

    fun isEnabled(context: Context): Boolean = Prefs.get(context).edgeHandleEnabled

    fun setEnabled(context: Context, on: Boolean) {
        Prefs.update(context) { it.copy(edgeHandleEnabled = on) }
        ensure(context)
    }

    /** Adds, moves, or removes the handle to match permission and user settings. Idempotent. */
    fun ensure(context: Context) {
        val app = context.applicationContext
        val s = Prefs.get(app)
        val want = s.edgeHandleEnabled && Settings.canDrawOverlays(app)
        val side = s.edgeHandleSide
        val wm = app.getSystemService(WindowManager::class.java) ?: return
        if (!want) {
            removeView(wm)
            return
        }
        if (view != null && attachedSide == side) return
        removeView(wm)
        val handle = makeHandle(app, side)
        runCatching { wm.addView(handle, params(app, side)) }.onSuccess {
            view = handle
            attachedSide = side
        }
    }

    private fun removeView(wm: WindowManager) {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        attachedSide = null
    }

    private fun dp(context: Context, v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun params(context: Context, side: String) = WindowManager.LayoutParams(
        dp(context, WIDTH_DP),
        dp(context, HEIGHT_DP),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = (if (side == "left") Gravity.START else Gravity.END) or Gravity.TOP
        y = context.resources.displayMetrics.heightPixels / 4
        title = "KaeruTerminalEdge"
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeHandle(context: Context, side: String): View {
        val trigger = dp(context, TRIGGER_DP).toFloat()
        val isLeft = side == "left"
        return object : View(context) {
            private var startX = 0f
            private var fired = false

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
            }

            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startX = e.rawX; fired = false }
                    MotionEvent.ACTION_MOVE -> {
                        val delta = if (isLeft) e.rawX - startX else startX - e.rawX
                        if (!fired && delta > trigger) {
                            fired = true
                            val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
                            if (!locked) DropDownTerminalActivity.open(context)
                        }
                    }
                }
                return true
            }
        }.apply {
            contentDescription = context.getString(R.string.kaeru_dropdown_edge_description)
            // A faint strip on the very edge so the handle can be found; the touch area is wider.
            val strip = GradientDrawable().apply {
                setColor(Color.argb(90, 0x3D, 0xDC, 0x97))
                cornerRadius = dp(context, 3).toFloat()
            }
            background = if (isLeft) {
                InsetDrawable(strip, 0, 0, dp(context, WIDTH_DP - 4), 0)
            } else {
                InsetDrawable(strip, dp(context, WIDTH_DP - 4), 0, 0, 0)
            }
        }
    }
}
