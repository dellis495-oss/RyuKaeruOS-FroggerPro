// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.graphics.ThemeManager
import org.froggerpro.launcher.api.IconProvider

/** [IconProvider] over Launcher3's theme prefs. Icon packs are stored here and applied by Task 10's icon loader. */
class L3IconProvider(private val context: Context) : IconProvider {
    override fun setIconPack(pkg: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ICON_PACK, pkg).apply()
    }

    override fun setShape(shape: String) {
        require(shape in IconProvider.SHAPES) { "unknown shape $shape" }
        LauncherPrefs.get(context).put(ThemeManager.PREF_ICON_SHAPE to shape)
    }

    companion object {
        const val PREFS = "kaeru_launcher"
        const val KEY_ICON_PACK = "icon_pack"
    }
}
