// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import androidx.compose.runtime.Composable
import org.froggerpro.launcher.core.HomePanel
import org.froggerpro.launcher.home.KaeruPanels

/** Puts the Kaeru panel in the right-hand slot. */
object KaeruPanelRegistration {
    @JvmStatic
    fun register() {
        KaeruPanels.content[HomePanel.KAERU_RIGHT] = @Composable { close: () -> Unit -> KaeruPanel(close) }
    }
}
