// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqP(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object PrefsCodecTest {
    fun defaults() {
        val s = PrefsCodec.decode(emptyMap())
        eqP(5, s.gridCols, "grid_cols"); eqP(5, s.gridRows, "grid_rows"); eqP(5, s.dockSize, "dock_size")
        eqP(1.0f, s.iconScale, "icon_scale"); eqP(true, s.showLabels, "show_labels"); eqP(null, s.iconPack, "icon_pack")
        eqP("squircle", s.iconShape, "icon_shape"); eqP(emptySet<String>(), s.hiddenApps, "hidden_apps")
        eqP("az", s.drawerSort, "drawer_sort"); eqP(emptyMap<String, List<String>>(), s.drawerFolders, "drawer_folders")
        eqP(true, s.showClock, "show_clock"); eqP("lock", s.doubleTap, "double_tap")
        eqP(emptySet<String>(), s.panelHiddenWidgets, "panel_hidden_widgets")
        eqP("android", s.terminalDefaultTab, "terminal_default_tab")
        eqP(14, s.terminalFontSp, "terminal_font_sp")
        eqP(true, s.edgeHandleEnabled, "edge_handle_enabled")
        eqP("right", s.edgeHandleSide, "edge_handle_side")
        eqP(LauncherSettings(), s, "data class defaults match")
    }

    fun clampsAndUnknowns() {
        eqP(0.8f, PrefsCodec.decode(mapOf("icon_scale" to "0.2")).iconScale, "scale low")
        eqP(1.2f, PrefsCodec.decode(mapOf("icon_scale" to "9")).iconScale, "scale high")
        eqP(1.0f, PrefsCodec.decode(mapOf("icon_scale" to "abc")).iconScale, "scale junk")
        eqP("lock", PrefsCodec.decode(mapOf("double_tap" to "explode")).doubleTap, "unknown double_tap")
        eqP("terminal", PrefsCodec.decode(mapOf("double_tap" to "terminal")).doubleTap, "terminal kept")
        eqP("az", PrefsCodec.decode(mapOf("drawer_sort" to "random")).drawerSort, "unknown sort")
        eqP("squircle", PrefsCodec.decode(mapOf("icon_shape" to "star")).iconShape, "unknown shape")
        eqP(5, PrefsCodec.decode(mapOf("grid_cols" to "x")).gridCols, "junk cols → default")
        eqP(8, PrefsCodec.decode(mapOf("grid_cols" to "99")).gridCols, "cols clamped to 8")
        eqP(false, PrefsCodec.decode(mapOf("show_labels" to "false")).showLabels, "labels off")
        eqP("android", PrefsCodec.decode(mapOf("terminal_default_tab" to "bogus")).terminalDefaultTab, "unknown term tab")
        eqP("cli", PrefsCodec.decode(mapOf("terminal_default_tab" to "cli")).terminalDefaultTab, "cli term tab")
        eqP(10, PrefsCodec.decode(mapOf("terminal_font_sp" to "4")).terminalFontSp, "term font min clamp")
        eqP(24, PrefsCodec.decode(mapOf("terminal_font_sp" to "99")).terminalFontSp, "term font max clamp")
        eqP("right", PrefsCodec.decode(mapOf("edge_handle_side" to "top")).edgeHandleSide, "unknown edge side")
        eqP("left", PrefsCodec.decode(mapOf("edge_handle_side" to "left")).edgeHandleSide, "left edge side")
    }

    fun roundTrip() {
        val s = LauncherSettings(
            gridCols = 4, iconScale = 0.9f, iconPack = "com.pack", hiddenApps = setOf("a/b.C", "x/y"),
            drawerSort = "usage", doubleTap = "none",
            drawerFolders = mapOf("Tools\tweird\nname" to listOf("a/b.C", "d/e.F"), "Empty" to emptyList()),
            panelHiddenWidgets = setOf("Clock", "Glyph"),
            terminalDefaultTab = "termux",
            terminalFontSp = 18,
            edgeHandleEnabled = false,
            edgeHandleSide = "left",
        )
        eqP(s, PrefsCodec.decode(PrefsCodec.encode(s)), "full round trip incl. folders and terminal")
    }

    fun changedKeys() {
        val a = LauncherSettings()
        eqP(emptySet<String>(), PrefsCodec.changed(a, a), "no change")
        eqP(setOf("hidden_apps"), PrefsCodec.changed(a, a.copy(hiddenApps = setOf("x/y"))), "hide app touches only hidden_apps")
        eqP(setOf("icon_scale", "dock_size"), PrefsCodec.changed(a, a.copy(iconScale = 1.1f, dockSize = 4)), "two fields")
    }
}

fun main() {
    PrefsCodecTest.defaults()
    PrefsCodecTest.clampsAndUnknowns()
    PrefsCodecTest.roundTrip()
    PrefsCodecTest.changedKeys()
}
