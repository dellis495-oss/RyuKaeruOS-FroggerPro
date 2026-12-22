// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

/**
 * Decoupled hook allowing KaeruPanel quick-command shortcuts (`cmd:...`) to invoke the
 * Launcher CLI terminal without introducing a circular dependency on kaeru-terminal.
 */
object TerminalCommandBus {
    var onRunCommand: ((String) -> Unit)? = null

    fun run(command: String): Boolean {
        val handler = onRunCommand ?: return false
        handler(command)
        return true
    }
}
