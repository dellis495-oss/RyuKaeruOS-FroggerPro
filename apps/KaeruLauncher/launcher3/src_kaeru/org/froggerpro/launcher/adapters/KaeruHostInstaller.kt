// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import com.android.launcher3.Launcher
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SystemAppCatalog
import org.froggerpro.launcher.home.PanelHostImpl
import org.froggerpro.launcher.panel.KaeruPanelRegistration

/** Wires [KaeruLauncherHost] to its implementations; called from Launcher.onCreate / onDestroy. */
object KaeruHostInstaller {
    private var panels: PanelHostImpl? = null

    @JvmStatic
    fun install(launcher: Launcher) {
        val app: Context = launcher.applicationContext
        KaeruLauncherHost.apps = SystemAppCatalog(app)
        KaeruLauncherHost.layout = L3HomeLayoutStore(app)
        KaeruLauncherHost.icons = L3IconProvider(app)
        panels?.destroy()
        val host = PanelHostImpl(launcher)
        panels = host
        KaeruLauncherHost.panels = host
        launcher.addBackAnimationCallback(KaeruBackHandler(host))
        KaeruPanelRegistration.register()
    }

    @JvmStatic
    fun uninstall() {
        panels?.destroy()
        panels = null
    }
}
