// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.Context
import android.content.SharedPreferences
import android.preference.PreferenceManager
import org.froggerpro.keyboard.core.ClipTtl
import org.froggerpro.keyboard.core.Snippet
import org.froggerpro.keyboard.core.SnippetBank
import org.froggerpro.keyboard.core.SnippetCategory
import org.froggerpro.keyboard.core.TerminalOverride
import org.froggerpro.keyboard.core.TermProfile
import java.util.UUID

object TerminalPrefs {
    private const val OVERRIDES_FILE = "kaeru_terminal_overrides"
    private const val SNIPPETS_FILE = "kaeru_user_snippets"
    private const val PREFIX = "pkg_"
    private const val KEY_TERM_PROFILE = "term_profile"
    private const val KEY_CLIP_TTL = "clip_ttl"
    private const val KEY_USER_SNIPPETS = "snippets_v1"
    private const val MAX_USER_SNIPPETS = 64

    const val PREF_AUTODETECT = "kaeru_terminal_autodetect"
    const val PREF_CLIP_HISTORY = "kaeru_clip_history"
    const val PREF_TERMINAL_HAPTICS = "kaeru_terminal_haptics"
    const val PREF_TERMINAL_PROFILE = "kaeru_terminal_profile"
    const val PREF_CLIP_TTL = "kaeru_clip_ttl"

    private fun overridePrefs(ctx: Context): SharedPreferences =
        ctx.createDeviceProtectedStorageContext()
            .getSharedPreferences(OVERRIDES_FILE, Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private fun defaultPrefs(ctx: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(ctx)

    private fun userSnippetPrefs(ctx: Context): SharedPreferences? =
        runCatching { ctx.getSharedPreferences(SNIPPETS_FILE, Context.MODE_PRIVATE) }.getOrNull()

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
    fun terminalProfile(ctx: Context): TermProfile {
        val raw = overridePrefs(ctx).getString(KEY_TERM_PROFILE, null)
            ?: runCatching { defaultPrefs(ctx).getString(PREF_TERMINAL_PROFILE, null) }.getOrNull()
            ?: return TermProfile.SHELL
        return runCatching { TermProfile.valueOf(raw) }.getOrDefault(TermProfile.SHELL)
    }

    @JvmStatic
    fun setTerminalProfile(ctx: Context, profile: TermProfile) {
        overridePrefs(ctx).edit().putString(KEY_TERM_PROFILE, profile.name).apply()
        runCatching {
            defaultPrefs(ctx).edit().putString(PREF_TERMINAL_PROFILE, profile.name).apply()
        }
    }

    @JvmStatic
    fun cycleTerminalProfile(ctx: Context): TermProfile {
        val next = terminalProfile(ctx).next()
        setTerminalProfile(ctx, next)
        return next
    }

    @JvmStatic
    fun clipTtl(ctx: Context): ClipTtl {
        val raw = runCatching { defaultPrefs(ctx).getString(PREF_CLIP_TTL, null) }.getOrNull()
            ?: overridePrefs(ctx).getString(KEY_CLIP_TTL, null)
            ?: return ClipTtl.FIVE_MIN
        return runCatching { ClipTtl.valueOf(raw) }.getOrDefault(ClipTtl.FIVE_MIN)
    }

    @JvmStatic
    fun setClipTtl(ctx: Context, ttl: ClipTtl) {
        overridePrefs(ctx).edit().putString(KEY_CLIP_TTL, ttl.name).apply()
        runCatching {
            defaultPrefs(ctx).edit().putString(PREF_CLIP_TTL, ttl.name).apply()
        }
    }

    @JvmStatic
    fun cycleClipTtl(ctx: Context): ClipTtl {
        val next = clipTtl(ctx).next()
        setClipTtl(ctx, next)
        return next
    }

    @JvmStatic
    fun userSnippets(ctx: Context): List<Snippet> {
        if (LockGate.isLocked(ctx)) return emptyList()
        val raw = userSnippetPrefs(ctx)?.getString(KEY_USER_SNIPPETS, null) ?: return emptyList()
        return SnippetBank.decodeUserSnippets(raw)
    }

    @JvmStatic
    fun addUserSnippet(ctx: Context, title: String, body: String): Snippet? {
        if (LockGate.isLocked(ctx)) return null
        val trimmedBody = body.trimEnd('\r', '\n')
        if (trimmedBody.isBlank()) return null
        val prefs = userSnippetPrefs(ctx) ?: return null
        val existing = SnippetBank.decodeUserSnippets(prefs.getString(KEY_USER_SNIPPETS, null))
            .toMutableList()
        val cleanTitle = title.trim().ifBlank { SnippetBank.deriveTitle(trimmedBody) }
        val snippet = Snippet(
            title = cleanTitle,
            body = trimmedBody,
            category = SnippetCategory.MY_SNIPPETS,
            id = UUID.randomUUID().toString(),
        )
        existing.removeAll { it.body == trimmedBody }
        existing.add(0, snippet)
        while (existing.size > MAX_USER_SNIPPETS) {
            existing.removeAt(existing.lastIndex)
        }
        prefs.edit().putString(KEY_USER_SNIPPETS, SnippetBank.encodeUserSnippets(existing)).apply()
        return snippet
    }

    @JvmStatic
    fun deleteUserSnippet(ctx: Context, id: String): Boolean {
        if (LockGate.isLocked(ctx) || id.isBlank()) return false
        val prefs = userSnippetPrefs(ctx) ?: return false
        val existing = SnippetBank.decodeUserSnippets(prefs.getString(KEY_USER_SNIPPETS, null))
            .toMutableList()
        val removed = existing.removeAll { it.id == id }
        if (removed) {
            prefs.edit().putString(KEY_USER_SNIPPETS, SnippetBank.encodeUserSnippets(existing)).apply()
        }
        return removed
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
