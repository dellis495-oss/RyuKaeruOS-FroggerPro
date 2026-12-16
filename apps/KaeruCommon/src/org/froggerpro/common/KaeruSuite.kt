// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Shared zero-network suite helpers for Kaeru apps: explicit Glyph Matrix cue broadcasts
// and explicit text/plain handoffs between Kaeru apps (never implicit broadcast leaks).
package org.froggerpro.common

import android.app.Activity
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

    const val ACTION_GLYPH_CUE = "org.froggerpro.glyph.ACTION_CUE"
    const val ACTION_GLYPH_SHOW_PRESET = "org.froggerpro.glyph.ACTION_SHOW_PRESET"
    const val ACTION_GLYPH_CLEAR = "org.froggerpro.glyph.ACTION_CLEAR"

    /**
     * Broadcast a one-shot hardware Glyph Matrix cue to KaeruGlyph (e.g. "ops", "frog",
     * "rf", "warn", "burn", "vault", "hardened"). Callers declare
     * `org.froggerpro.glyph.permission.SEND_CUE`. Silently no-ops if KaeruGlyph is absent.
     */
    fun sendGlyphCue(ctx: Context, cue: String): Boolean {
        val clean = cue.trim().lowercase()
        if (clean.isEmpty()) return false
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
    ): Boolean {
        val clean = text.trim().take(maxChars)
        if (clean.isEmpty()) return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage(targetPkg)
            putExtra(Intent.EXTRA_TEXT, clean)
            if (!subject.isNullOrBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, subject.trim().take(120))
            }
            if (ctx !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            ctx.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
