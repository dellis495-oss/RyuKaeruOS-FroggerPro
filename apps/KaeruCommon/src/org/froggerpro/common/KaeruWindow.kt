// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.Activity
import android.os.Build
import android.view.Window

/** Window hardening for Kaeru activities (several of them trigger root or destructive actions). */
object KaeruWindow {
    /**
     * Tapjacking defence. On Android 12+ other apps' overlay windows are hidden while this
     * window is visible (needs HIDE_OVERLAY_WINDOWS, merged from this library's manifest).
     * On every version, touches that arrive through a fully obscuring window are dropped.
     * Note: Compose AlertDialog creates its own Dialog Window; call [hardenWindow] on dialog
     * windows that confirm destructive actions.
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
