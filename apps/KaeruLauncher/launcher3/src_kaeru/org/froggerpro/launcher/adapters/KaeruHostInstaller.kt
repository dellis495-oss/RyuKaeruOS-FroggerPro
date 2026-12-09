// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SystemAppCatalog

/** Wires [KaeruLauncherHost] to its implementations; called from Launcher.onCreate. */
object KaeruHostInstaller {
    @JvmStatic
    fun install(context: Context) {
        val app = context.applicationContext
        KaeruLauncherHost.apps = SystemAppCatalog(app)
        KaeruLauncherHost.layout = L3HomeLayoutStore(app)
        KaeruLauncherHost.icons = L3IconProvider(app)
    }
}
