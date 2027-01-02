// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Shared zero-network suite helpers for Kaeru apps: explicit Glyph Matrix cue broadcasts
// and explicit text/plain handoffs between Kaeru apps (never implicit broadcast leaks).
package org.froggerpro.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

object KaeruSuite {
    const val PKG_RYUHEART = "org.froggerpro.ryuheart"
    const val PKG_OSINT = "org.froggerpro.osint"
    const val PKG_RECON = "org.froggerpro.recon"
    const val PKG_DOLPHY = "org.froggerpro.dolphy"
    const val PKG_PRIVACY = "org.froggerpro.privacyaudit"
    const val PKG_FILES = "org.froggerpro.files"
    const val PKG_GLYPH = "org.froggerpro.glyph"
    const val PKG_ASSISTANT = "org.froggerpro.assistant"
    const val PKG_KEYBOARD = "org.froggerpro.keyboard"
    const val PKG_LAUNCHER = "org.froggerpro.launcher"
    const val PKG_CAMERA = "org.froggerpro.camera"
    const val PKG_QR = "org.froggerpro.qr"
    const val PKG_PASS = "org.froggerpro.pass"
    const val PKG_NOTES = "org.froggerpro.notes"
    const val PKG_NET = "org.froggerpro.net"
    const val PKG_DROP = "org.froggerpro.drop"
    const val PKG_VOICE = "org.froggerpro.voice"
    const val PKG_SDR = "org.froggerpro.sdr"
    const val PKG_BROWSER = "org.froggerpro.browser"
    const val PKG_CALCULATOR = "org.froggerpro.calculator"
    const val PKG_GALLERY = "org.froggerpro.gallery"
    const val PKG_VEIL = "org.froggerpro.veil"

    /** Tab to show, as set by [KaeruShortcuts]. */
    const val EXTRA_TAB = "kaeru_open_tab"

    const val ACTION_GLYPH_CUE = "org.froggerpro.glyph.ACTION_CUE"
    const val ACTION_GLYPH_SHOW_PRESET = "org.froggerpro.glyph.ACTION_SHOW_PRESET"
    const val ACTION_GLYPH_CLEAR = "org.froggerpro.glyph.ACTION_CLEAR"

    /**
     * ROM and standalone IDs of [basePkg], the caller's own flavour first, so standalone apps
     * hand off to each other and ROM apps do the same.
     */
    fun candidates(ctx: Context, basePkg: String): List<String> {
        val both = listOf(basePkg, basePkg + SuiteApp.SUFFIX)
        return if (ctx.packageName.endsWith(SuiteApp.SUFFIX)) both.reversed() else both
    }

    /** The installed package that has a launcher screen, or null. */
    fun resolvePackage(ctx: Context, basePkg: String): String? =
        candidates(ctx, basePkg).firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null }

    /** Which suite app is calling, or null for an app outside the catalogue. */
    fun self(ctx: Context): SuiteApp? = SuiteApp.fromPackage(ctx.packageName)

    /** Suite apps that can be opened now, without the caller. Does package lookups: call off the main thread. */
    fun installedApps(ctx: Context): List<SuiteApp> {
        val self = self(ctx)
        return SuiteApp.entries.filter { it != self && resolvePackage(ctx, it.pkg) != null }
    }

    /** Open another suite app at its start screen. */
    fun launch(ctx: Context, app: SuiteApp): Boolean {
        val pkg = resolvePackage(ctx, app.pkg) ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching {
            ctx.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Broadcast a one-shot hardware Glyph Matrix cue to KaeruGlyph (e.g. "ops", "frog",
     * "rf", "warn", "burn", "vault", "hardened"). Callers declare
     * `org.froggerpro.glyph.permission.SEND_CUE`. Returns false when KaeruGlyph is absent.
     */
    fun sendGlyphCue(ctx: Context, cue: String): Boolean {
        val clean = cue.trim().lowercase()
        if (clean.isEmpty() || resolvePackage(ctx, PKG_GLYPH) == null) return false
        val intent = when (clean) {
            "clear", "off" -> Intent(ACTION_GLYPH_CLEAR)
            else -> Intent(ACTION_GLYPH_CUE).putExtra("cue", clean)
        }.setPackage(PKG_GLYPH)
        return runCatching {
            ctx.applicationContext.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Explicitly hand off plain text (target, redacted audit summary, extracted strings, or
     * evidence report) to another Kaeru app's ACTION_SEND receiver. Never uses an implicit
     * chooser and caps payload length so binder transactions stay bounded.
     */
    fun sendTextToApp(
        ctx: Context,
        targetPkg: String,
        text: String,
        subject: String? = null,
        maxChars: Int = 8000,
        tab: String? = null,
    ): Boolean {
        val clean = text.trim().take(maxChars)
        if (clean.isEmpty()) return false
        for (pkg in candidates(ctx, targetPkg)) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(pkg)
                putExtra(Intent.EXTRA_TEXT, clean)
                if (!subject.isNullOrBlank()) {
                    putExtra(Intent.EXTRA_SUBJECT, subject.trim().take(120))
                }
                if (tab != null) putExtra(EXTRA_TAB, tab)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                ctx.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        return false
    }
}
