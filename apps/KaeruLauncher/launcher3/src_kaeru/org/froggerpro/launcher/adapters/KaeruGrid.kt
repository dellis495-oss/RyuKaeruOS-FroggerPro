// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.Context
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import org.froggerpro.launcher.core.LauncherSettings
import org.froggerpro.launcher.core.PrefsCodec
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

    /** Installed as [Prefs.Applier.apply]: pushes only the settings that changed into Launcher3. */
    fun apply(ctx: Context, old: LauncherSettings, s: LauncherSettings) {
        val changed = PrefsCodec.changed(old, s)
        val prefs = LauncherPrefs.get(ctx)
        if ("show_labels" in changed) {
            prefs.put(LauncherPrefs.SHOW_DESKTOP_LABELS to s.showLabels, LauncherPrefs.SHOW_DRAWER_LABELS to s.showLabels)
        }
        if ("icon_shape" in changed) prefs.put(ThemeManager.PREF_ICON_SHAPE to s.iconShape)
        if ("icon_pack" in changed) prefs.put(ThemeManager.KAERU_ICON_PACK to (s.iconPack ?: ""))
        val grid = "grid_cols" in changed || "grid_rows" in changed
        val profile = "icon_scale" in changed || "dock_size" in changed
        if (!grid && !profile) return
        MAIN_EXECUTOR.execute {
            val idp = InvariantDeviceProfile.INSTANCE.get(ctx)
            val name = if (grid) closestGrid(idp, ctx, s.gridCols, s.gridRows) else null
            if (name != null && name != LauncherPrefs.get(ctx).get(LauncherPrefs.GRID_NAME)) idp.setCurrentGrid(name)
            else idp.kaeruReload()
        }
    }

    /** What home shows now, for [Prefs.seedIfEmpty]. */
    fun current(ctx: Context): LauncherSettings {
        val idp = InvariantDeviceProfile.INSTANCE.get(ctx)
        val shape = LauncherPrefs.get(ctx).get(ThemeManager.PREF_ICON_SHAPE)
        val d = LauncherSettings()
        return d.copy(
            gridCols = idp.numColumns.coerceIn(PrefsCodec.GRID_RANGE),
            gridRows = idp.numRows.coerceIn(PrefsCodec.GRID_RANGE),
            dockSize = idp.numShownHotseatIcons.coerceIn(PrefsCodec.DOCK_RANGE),
            iconShape = shape.takeIf { it in PrefsCodec.SHAPES } ?: d.iconShape,
        )
    }

    /** The fork's defined grid option nearest to cols×rows (Launcher3 migrates items between grids). */
    private fun closestGrid(idp: InvariantDeviceProfile, ctx: Context, cols: Int, rows: Int): String? =
        idp.parseAllGridOptions(ctx)
            .filter { !it.name.startsWith("desktop") && it.name != "fixed_landscape_mode" }
            .minByOrNull { abs(it.numColumns - cols) * 10 + abs(it.numRows - rows) }
            ?.name
}
