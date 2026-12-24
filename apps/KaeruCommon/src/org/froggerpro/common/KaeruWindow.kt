// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewParent
import android.view.Window
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/** Window hardening for Kaeru activities (several of them trigger root or destructive actions). */
object KaeruWindow {
    /**
     * Tapjacking defence. On Android 12+ other apps' overlay windows are hidden while this
     * window is visible (needs HIDE_OVERLAY_WINDOWS, merged from this library's manifest).
     * On every version, touches that arrive through a fully obscuring window are dropped.
     * Note: Compose AlertDialog creates its own Dialog Window; use [KaeruAlertDialog] or call
     * [hardenWindow] on dialog windows that confirm destructive actions.
     */
    fun harden(activity: Activity) {
        hardenWindow(activity.window)
        KaeruRender.attach(activity)
    }

    fun hardenWindow(window: Window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        window.decorView.filterTouchesWhenObscured = true
    }
}

private fun findDialogWindow(view: View): Window? {
    if (view is DialogWindowProvider) return view.window
    var parent: ViewParent? = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = parent.parent
    }
    return null
}

/**
 * Material 3 [AlertDialog] whose underlying Dialog [Window] is hardened via
 * [KaeruWindow.hardenWindow] (hides overlays on Android 12+ and drops obscured touches).
 * Use for destructive or security-sensitive confirmations.
 */
@Composable
fun KaeruAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            val view = LocalView.current
            SideEffect {
                findDialogWindow(view)?.let(KaeruWindow::hardenWindow)
            }
            confirmButton()
        },
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        properties = properties,
    )
}
