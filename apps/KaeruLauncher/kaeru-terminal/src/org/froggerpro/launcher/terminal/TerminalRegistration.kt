// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import androidx.compose.runtime.Composable
import org.froggerpro.launcher.api.PanelHost
import org.froggerpro.launcher.api.SessionWipe
import org.froggerpro.launcher.core.HomePanel
import org.froggerpro.launcher.home.KaeruPanels
import org.froggerpro.launcher.panel.TerminalCommandBus

/** Puts the terminal in the bottom slot; Burn (SessionWipe) and screen-off clear its scrollback & history. */
object TerminalRegistration {
    private var wiped = false

    @JvmStatic
    fun register(panels: PanelHost) {
        panels.onScreenOff += TerminalSession::wipe
        panels.onScreenOff += HomeShell::clear
        panels.onScreenOff += TermuxShell::clear
        panels.onScreenOff += TermuxBridge::wipe
        KaeruPanels.content[HomePanel.TERMINAL_BOTTOM] = @Composable { close: () -> Unit -> TerminalPanel(close) }
        TerminalCommandBus.onRunCommand = { cmd ->
            TerminalSession.pendingCommand = cmd
            panels.open(HomePanel.TERMINAL_BOTTOM)
        }
        if (!wiped) {
            wiped = true
            SessionWipe.listeners += TerminalSession::wipe
            SessionWipe.listeners += HomeShell::clear
            SessionWipe.listeners += TermuxShell::clear
            SessionWipe.listeners += TermuxBridge::wipe
        }
    }
}
