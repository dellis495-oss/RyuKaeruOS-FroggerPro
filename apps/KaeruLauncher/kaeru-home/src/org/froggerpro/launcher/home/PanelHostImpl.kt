// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.ViewGroup
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruWindow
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
class PanelHostImpl(
    private val activity: Activity,
    private val homeView: () -> View?,
    private val onChanged: () -> Unit = {},
) : PanelHost {
    private var state by mutableStateOf(HomePanel.NONE)
    private var overlay: ComposeView? = null
    private var background: View? = null
    private var backgroundVisibility = View.VISIBLE
    private var terminalWindowState: TerminalWindowState? = null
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
        val title = panelTitle(panel) ?: return
        if (KaeruPanels.content[panel] == null) return
        ensureOverlay()
        val view = overlay ?: return
        view.removeCallbacks(hideOverlay)
        if (panel == HomePanel.TERMINAL_BOTTOM) protectTerminalWindow() else restoreTerminalWindow()
        blockBackground()
        view.accessibilityPaneTitle = activity.getString(title)
        view.visibility = View.VISIBLE
        state = panel
        onChanged()
    }

    override fun close() {
        if (state == HomePanel.NONE) return
        overlay?.windowInsetsController?.hide(WindowInsets.Type.ime())
        state = HomePanel.NONE
        onChanged()
        // After the exit animation, take the overlay out of touch dispatch so home gets every touch again.
        overlay?.postDelayed(hideOverlay, HIDE_AFTER_MS)
    }

    private val hideOverlay = Runnable {
        if (state == HomePanel.NONE) {
            overlay?.visibility = View.GONE
            restoreBackground()
            restoreTerminalWindow()
        }
    }

    private fun protectTerminalWindow() {
        if (terminalWindowState != null) return
        val window = activity.window
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        terminalWindowState = TerminalWindowState(
            wasSecure = (window.attributes.flags and secure) != 0,
            filteredObscuredTouches = window.decorView.filterTouchesWhenObscured,
        )
        KaeruWindow.hardenWindow(window)
        window.addFlags(secure)
    }

    private fun restoreTerminalWindow() {
        val previous = terminalWindowState ?: return
        val window = activity.window
        if (!previous.wasSecure) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = previous.filteredObscuredTouches
        window.setHideOverlayWindows(false)
        terminalWindowState = null
    }

    private data class TerminalWindowState(val wasSecure: Boolean, val filteredObscuredTouches: Boolean)

    private fun blockBackground() {
        if (background != null) return
        val content = homeView() ?: return
        background = content
        backgroundVisibility = content.visibility
        content.visibility = View.INVISIBLE
    }

    private fun restoreBackground() {
        background?.visibility = backgroundVisibility
        background = null
    }

    /** Call from the activity's onDestroy. */
    fun destroy() {
        runCatching { activity.unregisterReceiver(screenOff) }
        overlay?.let {
            it.removeCallbacks(hideOverlay)
            (it.parent as? ViewGroup)?.removeView(it)
        }
        restoreBackground()
        restoreTerminalWindow()
        overlay = null
    }

    private fun ensureOverlay() {
        if (overlay != null) return
        // Keep the panel separate from the content frame so Home can be hidden from accessibility.
        val root = activity.window?.decorView as? ViewGroup ?: return
        overlay = ComposeView(activity).apply {
            isClickable = true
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
                ) {
                    val title = panelTitle(slot) ?: return@AnimatedVisibility
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                            .statusBarsPadding().navigationBarsPadding(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(title),
                                color = MaterialTheme.colorScheme.onBackground,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            TextButton(onClick = ::close) { Text(stringResource(R.string.kaeru_panel_close)) }
                        }
                        body(::close)
                    }
                }
            }
        }
    }

    private fun panelTitle(panel: HomePanel): Int? = when (panel) {
        HomePanel.DRAWER_LEFT -> R.string.kaeru_panel_apps
        HomePanel.KAERU_RIGHT -> R.string.kaeru_panel_suite
        HomePanel.TERMINAL_BOTTOM -> R.string.kaeru_panel_terminal
        HomePanel.NONE, HomePanel.NOTIFICATIONS -> null
    }

    private companion object {
        const val HIDE_AFTER_MS = 400L
    }
}
