// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import org.froggerpro.common.KaeruColors
import org.froggerpro.launcher.api.PanelHost
import org.froggerpro.launcher.core.HomePanel
import org.froggerpro.launcher.core.SwipeRouter
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Hosts the home panels in a full-screen Compose overlay above the launcher's content view.
 * Closes everything when the screen turns off, then runs [onScreenOff] callbacks.
 */
class PanelHostImpl(private val activity: Activity, private val onChanged: () -> Unit = {}) : PanelHost {
    private var state by mutableStateOf(HomePanel.NONE)
    private var overlay: ComposeView? = null
    override val current: HomePanel get() = state
    override val onScreenOff: MutableList<() -> Unit> = mutableListOf()

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            close()
            onScreenOff.forEach { it() }
        }
    }

    init {
        activity.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun open(panel: HomePanel) {
        if (panel == HomePanel.NONE || panel == HomePanel.NOTIFICATIONS || KaeruPanels.content[panel] == null) return
        ensureOverlay()
        val view = overlay ?: return
        view.removeCallbacks(hideOverlay)
        view.visibility = android.view.View.VISIBLE
        state = panel
        onChanged()
    }

    override fun close() {
        if (state == HomePanel.NONE) return
        state = HomePanel.NONE
        onChanged()
        // After the exit animation, take the overlay out of touch dispatch so home gets every touch again.
        overlay?.postDelayed(hideOverlay, HIDE_AFTER_MS)
    }

    private val hideOverlay = Runnable { if (state == HomePanel.NONE) overlay?.visibility = android.view.View.GONE }

    /** Call from the activity's onDestroy. */
    fun destroy() {
        runCatching { activity.unregisterReceiver(screenOff) }
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null
    }

    private fun ensureOverlay() {
        if (overlay != null) return
        // Launcher3's window has no android.R.id.content frame; the decor view (a FrameLayout) always exists.
        val root = activity.window?.decorView as? ViewGroup ?: return
        overlay = ComposeView(activity).apply {
            setContent { MaterialTheme(colorScheme = KaeruColors) { Panels() } }
            root.addView(this, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    private val slop = android.view.ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
    private val router = SwipeRouter(slop, slop * SwipeRouter.DEFAULT_FLING_MULTIPLIER)

    /**
     * Opposite swipe closes the open panel. Observes the Initial pass without consuming, so panel
     * content still scrolls; the terminal only closes on a downward swipe starting in its top fifth
     * (elsewhere a downward drag scrolls the log).
     */
    private fun Modifier.swipeToClose(): Modifier = pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val start = down.position
            var last = start
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                last = c.position
                if (!c.pressed) break
            }
            val open = state
            if (open == HomePanel.TERMINAL_BOTTOM && start.y > size.height / 5f) return@awaitEachGesture
            if (router.closes(open, last.x - start.x, last.y - start.y)) close()
        }
    }

    @androidx.compose.runtime.Composable
    private fun Panels() {
        Box(Modifier.fillMaxSize().swipeToClose()) {
            for ((slot, body) in KaeruPanels.content) {
                AnimatedVisibility(
                    visible = state == slot,
                    enter = fadeIn() + when (slot) {
                        HomePanel.DRAWER_LEFT -> slideInHorizontally { -it }
                        HomePanel.KAERU_RIGHT -> slideInHorizontally { it }
                        else -> slideInVertically { it }
                    },
                    exit = fadeOut() + when (slot) {
                        HomePanel.DRAWER_LEFT -> slideOutHorizontally { -it }
                        HomePanel.KAERU_RIGHT -> slideOutHorizontally { it }
                        else -> slideOutVertically { it }
                    },
                ) { body { close() } }
            }
        }
    }

    private companion object {
        const val HIDE_AFTER_MS = 400L
    }
}
