// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.Activity
import android.os.Build

/** Window hardening for Kaeru activities (several of them trigger root or destructive actions). */
object KaeruWindow {
    /**
     * Tapjacking defence. On Android 12+ other apps' overlay windows are hidden while this
     * activity (and its dialogs) is visible (needs HIDE_OVERLAY_WINDOWS, merged from this
     * library's manifest). On every version, touches that arrive through a fully obscuring
     * window are dropped. Call in onCreate, before setContent.
     */
    fun harden(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.window.setHideOverlayWindows(true)
        }
        activity.window.decorView.filterTouchesWhenObscured = true
    }
}
