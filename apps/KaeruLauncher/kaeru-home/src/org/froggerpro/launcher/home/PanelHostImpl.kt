// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import org.froggerpro.common.KaeruTokens
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruTheme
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
 *
 * The panels live in the launcher's own window and can erase the phone, run commands and change
 * the security posture, so while one is open other apps' overlays are hidden and touches that
 * arrive through a covering window are cancelled ([ObscuredTouchGuard]).
 */
class PanelHostImpl(
    private val activity: Activity,
    private val homeView: () -> View?,
    private val onChanged: () -> Unit = {},
) : PanelHost {
    private var state by mutableStateOf(HomePanel.NONE)
    private var overlay: View? = null
    private var background: View? = null
    private var backgroundVisibility = View.VISIBLE
    private var overlaysHidden = false
    private var secureAdded = false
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
        protectWindow(secure = panel == HomePanel.TERMINAL_BOTTOM)
        blockBackground()
        view.accessibilityPaneTitle = activity.getString(title)
        view.visibility = View.VISIBLE
        state = panel
        onChanged()
    }

    override fun close() {
        if (state == HomePanel.NONE) return
        overlay?.windowInsetsController?.hide(WindowInsets.Type.ime())
        // Reveal home underneath before the slide-out begins so closing glides over the wallpaper
        // instead of flashing black.
        restoreBackground()
        state = HomePanel.NONE
        onChanged()
        // After the exit animation, take the overlay out of touch dispatch so home gets every touch again.
        overlay?.postDelayed(hideOverlay, HIDE_AFTER_MS)
    }

    private val hideOverlay = Runnable {
        if (state == HomePanel.NONE) {
            overlay?.visibility = View.GONE
            restoreBackground()
            restoreWindow()
        }
    }

    /** Every panel hides other apps' overlays; the terminal also blocks screenshots. */
    private fun protectWindow(secure: Boolean) {
        val window = activity.window
        if (!overlaysHidden) {
            window.setHideOverlayWindows(true)
            overlaysHidden = true
        }
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (!secure) {
            clearSecure()
        } else if (window.attributes.flags and flag == 0) {
            window.addFlags(flag)
            secureAdded = true
        }
    }

    private fun clearSecure() {
        if (secureAdded) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        secureAdded = false
    }

    private fun restoreWindow() {
        clearSecure()
        if (overlaysHidden) activity.window.setHideOverlayWindows(false)
        overlaysHidden = false
    }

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
        restoreWindow()
        overlay = null
    }

    private fun ensureOverlay() {
        if (overlay != null) return
        // Keep the panel separate from the content frame so Home can be hidden from accessibility.
        val root = activity.window?.decorView as? ViewGroup ?: return
        val fill = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        overlay = GuardedFrame(activity).apply {
            isClickable = true
            addView(ComposeView(activity).apply { setContent { KaeruTheme { Panels() } } }, fill)
            root.addView(this, FrameLayout.LayoutParams(fill))
        }
    }

    private class GuardedFrame(context: Context) : FrameLayout(context) {
        private val guard = ObscuredTouchGuard { super.dispatchTouchEvent(it) }
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean = guard.onTouch(ev)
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
        val enterAnim = tween<androidx.compose.ui.unit.IntOffset>(ENTER_MS, easing = FastOutSlowInEasing)
        val exitAnim = tween<androidx.compose.ui.unit.IntOffset>(EXIT_MS, easing = FastOutSlowInEasing)
        val enterFade = tween<Float>(ENTER_MS, easing = FastOutSlowInEasing)
        val exitFade = tween<Float>(EXIT_MS, easing = FastOutSlowInEasing)
        Box(Modifier.fillMaxSize().swipeToClose()) {
            for ((slot, body) in KaeruPanels.content) {
                AnimatedVisibility(
                    visible = state == slot,
                    enter = fadeIn(enterFade) + when (slot) {
                        HomePanel.DRAWER_LEFT -> slideInHorizontally(enterAnim) { -it }
                        HomePanel.KAERU_RIGHT -> slideInHorizontally(enterAnim) { it }
                        else -> slideInVertically(enterAnim) { it }
                    },
                    exit = fadeOut(exitFade) + when (slot) {
                        HomePanel.DRAWER_LEFT -> slideOutHorizontally(exitAnim) { -it }
                        HomePanel.KAERU_RIGHT -> slideOutHorizontally(exitAnim) { it }
                        else -> slideOutVertically(exitAnim) { it }
                    },
                ) {
                    val title = panelTitle(slot) ?: return@AnimatedVisibility
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                            .statusBarsPadding().navigationBarsPadding(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(KaeruTokens.TopBarBgBrush)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(width = 3.dp, height = 16.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(KaeruTokens.EmeraldGlow),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    stringResource(title).uppercase(),
                                    color = KaeruTokens.TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    letterSpacing = 1.0.sp,
                                )
                            }
                            Text(
                                stringResource(R.string.kaeru_panel_close),
                                color = KaeruTokens.EmeraldGlow,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(KaeruTokens.ActivePill)
                                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.50f), RoundedCornerShape(999.dp))
                                    .clickable(onClick = ::close)
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        0f to Color.Transparent,
                                        0.3f to KaeruTokens.Emerald.copy(alpha = 0.45f),
                                        0.7f to KaeruTokens.Emerald.copy(alpha = 0.45f),
                                        1f to Color.Transparent,
                                    ),
                                ),
                        )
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
        const val ENTER_MS = 220
        const val EXIT_MS = 180
        const val HIDE_AFTER_MS = 220L
    }
}
