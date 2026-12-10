// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

import android.graphics.drawable.Drawable
import org.froggerpro.launcher.core.AppEntry

/** Installed launchable apps. [AppEntry.key] is the flattened component name. */
interface AppCatalog {
    fun apps(): List<AppEntry>
    fun launch(key: String): Boolean
    fun icon(key: String): Drawable?
    fun addListener(l: () -> Unit)
    fun removeListener(l: () -> Unit)
}
