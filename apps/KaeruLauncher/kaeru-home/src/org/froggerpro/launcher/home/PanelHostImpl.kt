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

/**
 * Hosts the home panels in a full-screen Compose overlay above the launcher's content view.
 * Closes everything when the screen turns off, then runs [onScreenOff] callbacks.
 */
class PanelHostImpl(private val activity: Activity) : PanelHost {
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
        state = panel
    }

    override fun close() {
        state = HomePanel.NONE
    }

    /** Call from the activity's onDestroy. */
    fun destroy() {
        runCatching { activity.unregisterReceiver(screenOff) }
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null
    }

    private fun ensureOverlay() {
        if (overlay != null) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        overlay = ComposeView(activity).apply {
            setContent { MaterialTheme(colorScheme = KaeruColors) { Panels() } }
            root.addView(this, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    @androidx.compose.runtime.Composable
    private fun Panels() {
        Box(Modifier.fillMaxSize()) {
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
}
