// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/**
 * Decides what happens to a touch while another app's window may lie over ours. A gesture that
 * becomes covered is cancelled once and stays dead until the next finger down, so a hold (Burn)
 * cannot run on after the events that would have ended it were thrown away.
 */
class TouchGate {
    enum class Action { PASS, CANCEL, DROP }

    private var blocked = false

    fun next(isDown: Boolean, covered: Boolean): Action {
        if (isDown) blocked = false
        if (blocked) return Action.DROP
        if (!covered) return Action.PASS
        blocked = true
        return if (isDown) Action.DROP else Action.CANCEL
    }
}
