// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import androidx.compose.runtime.Composable
import org.froggerpro.launcher.core.HomePanel

/** Panel contents by slot. kaeru-home provides the drawer; kaeru-panel and kaeru-terminal register theirs. */
object KaeruPanels {
    val content: MutableMap<HomePanel, @Composable (close: () -> Unit) -> Unit> = mutableMapOf(
        HomePanel.DRAWER_LEFT to { close -> KaeruDrawer(close) },
    )
}
