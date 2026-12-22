// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** Kaeru Launcher settings with their defaults. Component keys are flattened ComponentNames. */
data class LauncherSettings(
    val gridCols: Int = 5,
    val gridRows: Int = 5,
    val dockSize: Int = 5,
    val iconScale: Float = 1.0f,
    val showLabels: Boolean = true,
    val iconPack: String? = null,
    val iconShape: String = "squircle",
    val hiddenApps: Set<String> = emptySet(),
    val drawerSort: String = "az",
    val drawerFolders: Map<String, List<String>> = emptyMap(),
    val showClock: Boolean = true,
    val doubleTap: String = "lock",
    val panelHiddenWidgets: Set<String> = emptySet(),
    val terminalDefaultTab: String = "android",
    val terminalFontSp: Int = 14,
    val edgeHandleEnabled: Boolean = true,
    val edgeHandleSide: String = "right",
)

/** Settings ↔ string map (stored as SharedPreferences strings). Out-of-range or unknown values fall back. */
object PrefsCodec {
    val SHAPES = listOf("circle", "squircle", "square", "teardrop")
    val SORTS = listOf("az", "usage")
    val DOUBLE_TAP = listOf("lock", "terminal", "none")
    val TERMINAL_TABS = listOf("android", "termux", "cli")
    val EDGE_SIDES = listOf("left", "right")
    val GRID_RANGE = 3..8
    val DOCK_RANGE = 3..7
    val TERM_FONT_RANGE = 10..24
    const val SCALE_MIN = 0.8f
    const val SCALE_MAX = 1.2f

    fun decode(raw: Map<String, String?>): LauncherSettings {
        val d = LauncherSettings()
        fun int(k: String, def: Int, r: IntRange) = raw[k]?.toIntOrNull()?.coerceIn(r) ?: def
        fun bool(k: String, def: Boolean) = raw[k]?.toBooleanStrictOrNull() ?: def
        fun pick(k: String, def: String, ok: List<String>) = raw[k]?.takeIf { it in ok } ?: def
        return LauncherSettings(
            gridCols = int("grid_cols", d.gridCols, GRID_RANGE),
            gridRows = int("grid_rows", d.gridRows, GRID_RANGE),
            dockSize = int("dock_size", d.dockSize, DOCK_RANGE),
            iconScale = raw["icon_scale"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(SCALE_MIN, SCALE_MAX) ?: d.iconScale,
            showLabels = bool("show_labels", d.showLabels),
            iconPack = raw["icon_pack"]?.takeIf { it.isNotBlank() },
            iconShape = pick("icon_shape", d.iconShape, SHAPES),
            hiddenApps = raw["hidden_apps"]?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: d.hiddenApps,
            drawerSort = pick("drawer_sort", d.drawerSort, SORTS),
            drawerFolders = raw["drawer_folders"]?.let(::decodeFolders) ?: d.drawerFolders,
            showClock = bool("show_clock", d.showClock),
            doubleTap = pick("double_tap", d.doubleTap, DOUBLE_TAP),
            panelHiddenWidgets = raw["panel_hidden_widgets"]?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: d.panelHiddenWidgets,
            terminalDefaultTab = pick("terminal_default_tab", d.terminalDefaultTab, TERMINAL_TABS),
            terminalFontSp = int("terminal_font_sp", d.terminalFontSp, TERM_FONT_RANGE),
            edgeHandleEnabled = bool("edge_handle_enabled", d.edgeHandleEnabled),
            edgeHandleSide = pick("edge_handle_side", d.edgeHandleSide, EDGE_SIDES),
        )
    }

    fun encode(s: LauncherSettings): Map<String, String?> = mapOf(
        "grid_cols" to s.gridCols.toString(),
        "grid_rows" to s.gridRows.toString(),
        "dock_size" to s.dockSize.toString(),
        "icon_scale" to s.iconScale.toString(),
        "show_labels" to s.showLabels.toString(),
        "icon_pack" to s.iconPack,
        "icon_shape" to s.iconShape,
        "hidden_apps" to s.hiddenApps.sorted().joinToString("\n"),
        "drawer_sort" to s.drawerSort,
        "drawer_folders" to encodeFolders(s.drawerFolders),
        "show_clock" to s.showClock.toString(),
        "double_tap" to s.doubleTap,
        "panel_hidden_widgets" to s.panelHiddenWidgets.sorted().joinToString("\n"),
        "terminal_default_tab" to s.terminalDefaultTab,
        "terminal_font_sp" to s.terminalFontSp.toString(),
        "edge_handle_enabled" to s.edgeHandleEnabled.toString(),
        "edge_handle_side" to s.edgeHandleSide,
    )

    /** Storage keys whose values differ between [a] and [b]. */
    fun changed(a: LauncherSettings, b: LauncherSettings): Set<String> {
        val ea = encode(a)
        return encode(b).filter { (k, v) -> ea[k] != v }.keys
    }

    /** One folder per line: name<TAB>key<TAB>key…, fields escaped. */
    fun encodeFolders(m: Map<String, List<String>>): String =
        m.entries.joinToString("\n") { (name, keys) -> (listOf(name) + keys).joinToString("\t") { Tsv.esc(it) } }

    fun decodeFolders(s: String): Map<String, List<String>> =
        s.split('\n').filter { it.isNotEmpty() }.associate { line ->
            val f = line.split('\t').map { Tsv.unesc(it) }
            f[0] to f.drop(1).filter { it.isNotEmpty() }
        }.filterKeys { it.isNotEmpty() }
}
