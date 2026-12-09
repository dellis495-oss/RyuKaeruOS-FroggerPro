// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

import org.froggerpro.launcher.core.HomePanel

/** Opens and closes the home page's side/bottom panels. */
interface PanelHost {
    fun open(panel: HomePanel)
    fun close()
    val current: HomePanel
    /** Run (on the main thread) after the screen turns off and panels have closed. */
    val onScreenOff: MutableList<() -> Unit>
}
