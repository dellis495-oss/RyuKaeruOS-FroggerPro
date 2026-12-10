// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

/** The launcher's services for Kaeru modules; set once from Launcher.onCreate (KAERU hook). */
object KaeruLauncherHost {
    lateinit var apps: AppCatalog
    lateinit var layout: HomeLayoutStore
    lateinit var icons: IconProvider
    lateinit var panels: PanelHost
}
