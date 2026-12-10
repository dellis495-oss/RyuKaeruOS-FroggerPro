// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

/** Home-screen layout writes Kaeru features need. Grid/dock storage stays in Launcher3 until roadmap step 2. */
interface HomeLayoutStore {
    fun pinToHome(key: String)
}
