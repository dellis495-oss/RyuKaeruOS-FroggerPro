// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import com.android.launcher3.util.BackPressHandler
import org.froggerpro.launcher.api.PanelHost
import org.froggerpro.launcher.core.HomePanel

/** Back closes an open Kaeru panel before Launcher3 handles it. */
class KaeruBackHandler(private val panels: PanelHost) : BackPressHandler {
    override fun canHandleBack(): Boolean = panels.current != HomePanel.NONE

    override fun onBackInvoked() = panels.close()
}
