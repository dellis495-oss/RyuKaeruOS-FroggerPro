// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

data class AppEntry(val label: String, val pkg: String)
data class FavEntry(val title: String, val command: String)
data class TargetVarEntry(val key: String, val value: String)

object KaeruLauncher {
    private val SUITE_APPS = listOf(
        AppEntry("Assistant", "org.froggerpro.assistant"),
        AppEntry("RyuHeart", "org.froggerpro.ryuheart"),
        AppEntry("Files", "org.froggerpro.files"),
        AppEntry("Dolphy", "org.froggerpro.dolphy"),
        AppEntry("OSINT", "org.froggerpro.osint"),
        AppEntry("Privacy", "org.froggerpro.privacyaudit"),
        AppEntry("Recon", "org.froggerpro.recon"),
        AppEntry("Glyph", "org.froggerpro.glyph"),
        AppEntry("Camera", "org.froggerpro.camera"),
        AppEntry("QR", "org.froggerpro.qr"),
    )

    @JvmStatic
    fun apps(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val standalone = isStandalone(ctx)
        return SUITE_APPS.mapNotNull { entry ->
            // The caller's own flavour first, as KaeruSuite.candidates does for the other apps.
            val both = listOf(entry.pkg, "${entry.pkg}.standalone")
            (if (standalone) both.reversed() else both)
                .firstOrNull { pm.getLaunchIntentForPackage(it) != null }
                ?.let { AppEntry(entry.label, it) }
        }
    }

    @JvmStatic
    fun launchApp(ctx: Context, pkg: String): Boolean {
        if (LockGate.isLocked(ctx)) return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    private fun isStandalone(ctx: Context): Boolean = ctx.packageName.endsWith(".standalone")

    private fun ryuheartPkg(ctx: Context): String =
        if (isStandalone(ctx)) "org.froggerpro.ryuheart.standalone"
        else "org.froggerpro.ryuheart"

    @JvmStatic
    fun bridge(ctx: Context, action: String): Boolean {
        if (LockGate.isLocked(ctx)) return false
        val intent = Intent().apply {
            component = ComponentName(ryuheartPkg(ctx), "org.froggerpro.ryuheart.KeyboardBridgeActivity")
            putExtra("action", action)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    @JvmStatic
    fun favorites(ctx: Context): List<FavEntry> {
        if (LockGate.isLocked(ctx)) return emptyList()
        val uri = Uri.parse("content://${ryuheartPkg(ctx)}.favorites/favorites")
        return runCatching {
            val out = mutableListOf<FavEntry>()
            ctx.contentResolver.query(
                uri,
                arrayOf("title", "command"),
                null,
                null,
                null,
            )?.use { c ->
                val titleIdx = c.getColumnIndex("title")
                val cmdIdx = c.getColumnIndex("command")
                while (c.moveToNext()) {
                    val title = if (titleIdx >= 0) c.getString(titleIdx) ?: "" else ""
                    val cmd = if (cmdIdx >= 0) c.getString(cmdIdx) ?: "" else ""
                    if (cmd.isNotBlank()) out.add(FavEntry(title.ifBlank { cmd.take(24) }, cmd))
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    @JvmStatic
    fun activeTargets(ctx: Context): List<TargetVarEntry> {
        if (LockGate.isLocked(ctx)) return emptyList()
        val uri = Uri.parse("content://${ryuheartPkg(ctx)}.favorites/vars")
        return runCatching {
            val out = mutableListOf<TargetVarEntry>()
            ctx.contentResolver.query(
                uri,
                arrayOf("key", "value"),
                null,
                null,
                null,
            )?.use { c ->
                val keyIdx = c.getColumnIndex("key")
                val valIdx = c.getColumnIndex("value")
                while (c.moveToNext()) {
                    val key = if (keyIdx >= 0) c.getString(keyIdx) ?: "" else ""
                    val value = if (valIdx >= 0) c.getString(valIdx) ?: "" else ""
                    if (key.isNotBlank() && value.isNotBlank()) out.add(TargetVarEntry(key, value))
                }
            }
            out
        }.getOrDefault(emptyList())
    }
}
