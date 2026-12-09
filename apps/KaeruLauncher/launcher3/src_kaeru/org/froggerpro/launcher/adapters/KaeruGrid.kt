// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import org.froggerpro.launcher.core.LauncherSettings
import org.froggerpro.launcher.settings.Prefs
import kotlin.math.abs

/** Reads Kaeru settings for Launcher3's device profile and applies settings changes to Launcher3 state. */
object KaeruGrid {
    @JvmStatic
    fun scaledIconSizes(ctx: Context, sizes: FloatArray): FloatArray {
        val scale = Prefs.get(ctx).iconScale
        return FloatArray(sizes.size) { sizes[it] * scale }
    }

    /** Shown dock icons: the user's choice, never more than the grid's database hotseat size. */
    @JvmStatic
    fun dockSize(ctx: Context, gridDefault: Int, databaseMax: Int): Int =
        Prefs.get(ctx).dockSize.coerceAtMost(databaseMax).takeIf { it > 0 } ?: gridDefault

    @JvmStatic
    fun doubleTap(ctx: Context): String = Prefs.get(ctx).doubleTap

    /** Installed as [Prefs.Applier.apply]. */
    fun apply(ctx: Context, s: LauncherSettings) {
        val prefs = LauncherPrefs.get(ctx)
        prefs.put(LauncherPrefs.SHOW_DESKTOP_LABELS to s.showLabels, LauncherPrefs.SHOW_DRAWER_LABELS to s.showLabels)
        prefs.put(ThemeManager.PREF_ICON_SHAPE to s.iconShape)
        prefs.put(ThemeManager.KAERU_ICON_PACK to (s.iconPack ?: ""))
        MAIN_EXECUTOR.execute {
            val idp = InvariantDeviceProfile.INSTANCE.get(ctx)
            closestGrid(idp, ctx, s.gridCols, s.gridRows)?.let { idp.setCurrentGrid(it) }
        }
    }

    /** The fork's defined grid option nearest to cols×rows (Launcher3 migrates items between grids). */
    private fun closestGrid(idp: InvariantDeviceProfile, ctx: Context, cols: Int, rows: Int): String? =
        idp.parseAllGridOptions(ctx)
            .filter { !it.name.startsWith("desktop") && it.name != "fixed_landscape_mode" }
            .minByOrNull { abs(it.numColumns - cols) * 10 + abs(it.numRows - rows) }
            ?.name
}
