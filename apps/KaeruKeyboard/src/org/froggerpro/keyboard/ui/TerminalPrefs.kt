// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.Context
import android.content.SharedPreferences
import android.preference.PreferenceManager
import org.froggerpro.keyboard.core.TerminalOverride

object TerminalPrefs {
    private const val OVERRIDES_FILE = "kaeru_terminal_overrides"
    private const val PREFIX = "pkg_"

    const val PREF_AUTODETECT = "kaeru_terminal_autodetect"
    const val PREF_CLIP_HISTORY = "kaeru_clip_history"
    const val PREF_TERMINAL_HAPTICS = "kaeru_terminal_haptics"

    private fun overridePrefs(ctx: Context): SharedPreferences =
        ctx.createDeviceProtectedStorageContext()
            .getSharedPreferences(OVERRIDES_FILE, Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private fun defaultPrefs(ctx: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(ctx)

    @JvmStatic
    fun override(ctx: Context, pkg: String?): TerminalOverride {
        if (pkg.isNullOrEmpty()) return TerminalOverride.AUTO
        val raw = overridePrefs(ctx).getString(PREFIX + pkg, null) ?: return TerminalOverride.AUTO
        return runCatching { TerminalOverride.valueOf(raw) }.getOrDefault(TerminalOverride.AUTO)
    }

    @JvmStatic
    fun setOverride(ctx: Context, pkg: String?, value: TerminalOverride) {
        if (pkg.isNullOrEmpty()) return
        val ed = overridePrefs(ctx).edit()
        if (value == TerminalOverride.AUTO) ed.remove(PREFIX + pkg)
        else ed.putString(PREFIX + pkg, value.name)
        ed.apply()
    }

    @JvmStatic
    fun cycleOverride(ctx: Context, pkg: String?): TerminalOverride {
        val next = when (override(ctx, pkg)) {
            TerminalOverride.AUTO -> TerminalOverride.FORCE_ON
            TerminalOverride.FORCE_ON -> TerminalOverride.FORCE_OFF
            TerminalOverride.FORCE_OFF -> TerminalOverride.AUTO
        }
        setOverride(ctx, pkg, next)
        return next
    }

    @JvmStatic
    fun allOverrides(ctx: Context): Map<String, TerminalOverride> {
        val out = linkedMapOf<String, TerminalOverride>()
        for ((k, v) in overridePrefs(ctx).all) {
            if (!k.startsWith(PREFIX)) continue
            val ov = runCatching { TerminalOverride.valueOf(v.toString()) }.getOrNull() ?: continue
            if (ov != TerminalOverride.AUTO) out[k.removePrefix(PREFIX)] = ov
        }
        return out
    }

    @JvmStatic
    fun isAutoDetectEnabled(ctx: Context): Boolean =
        defaultPrefs(ctx).getBoolean(PREF_AUTODETECT, true)

    @JvmStatic
    fun isClipHistoryEnabled(ctx: Context): Boolean =
        defaultPrefs(ctx).getBoolean(PREF_CLIP_HISTORY, true)

    @JvmStatic
    fun isTerminalHapticsEnabled(ctx: Context): Boolean =
        defaultPrefs(ctx).getBoolean(PREF_TERMINAL_HAPTICS, true)
}
