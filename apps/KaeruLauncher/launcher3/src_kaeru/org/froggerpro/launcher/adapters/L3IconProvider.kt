// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import org.froggerpro.launcher.settings.Prefs
import org.froggerpro.launcher.api.IconProvider

/** Icon pack and shape changes go through Kaeru [Prefs] so settings, the icon loader and Launcher3 agree. */
class L3IconProvider(private val context: Context) : IconProvider {
    override fun setIconPack(pkg: String?) {
        Prefs.update(context) { it.copy(iconPack = pkg) }
    }

    override fun setShape(shape: String) {
        require(shape in IconProvider.SHAPES) { "unknown shape $shape" }
        Prefs.update(context) { it.copy(iconShape = shape) }
    }
}
