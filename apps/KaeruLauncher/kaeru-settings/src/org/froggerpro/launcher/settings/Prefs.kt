// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.froggerpro.launcher.core.LauncherSettings
import org.froggerpro.launcher.core.PrefsCodec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/** Kaeru Launcher settings in launcher-private prefs ("kaeru_launcher"), decoded through [PrefsCodec]. */
object Prefs {
    const val FILE = "kaeru_launcher"
    private val KEYS = PrefsCodec.encode(LauncherSettings()).keys

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * True once [get] has answered with defaults because the user had not unlocked yet (Direct Boot:
     * Quickstep's gesture service builds the device profile before first unlock, when this storage is
     * locked). The launcher reloads its profile on start so real settings apply.
     */
    @Volatile
    @JvmStatic
    var servedLockedDefaults = false

    fun get(ctx: Context): LauncherSettings {
        if (!unlocked(ctx)) {
            servedLockedDefaults = true
            return LauncherSettings()
        }
        val p = prefs(ctx)
        return PrefsCodec.decode(KEYS.associateWith { k -> runCatching { p.getString(k, null) }.getOrNull() })
    }

    fun update(ctx: Context, change: (LauncherSettings) -> LauncherSettings): LauncherSettings {
        val prev = get(ctx)
        val next = change(prev)
        val e = prefs(ctx).edit()
        for ((k, v) in PrefsCodec.encode(next)) if (v == null) e.remove(k) else e.putString(k, v)
        e.apply()
        Applier.apply(ctx, prev, next)
        return next
    }

    /** First run: store the device's current values so settings start from what home shows. */
    fun seedIfEmpty(ctx: Context, current: LauncherSettings) {
        val p = prefs(ctx)
        if (p.contains("grid_cols")) return
        val e = p.edit()
        for ((k, v) in PrefsCodec.encode(current)) if (v != null && !p.contains(k)) e.putString(k, v)
        e.apply()
    }

    private fun unlocked(ctx: Context): Boolean =
        ctx.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked ?: true

    /** Launcher-side side effects of a settings change (grid, labels, shape, icon pack, edge handle); set by adapters. */
    object Applier {
        var apply: (Context, LauncherSettings, LauncherSettings) -> Unit = { _, _, _ -> }
    }

    /** Backup export/import hook wired by launcher adapters to KaeruLauncherBackup, with Prefs JSON fallback. */
    object Backup {
        var exportToUri: (Context, Uri) -> String = ::exportPrefsJson
        /** Reads and checks a backup; writes nothing until the result is applied. */
        var prepareImport: (Context, Uri) -> PendingImport = ::prepareImportJson
    }

    /** Encodes current Kaeru [LauncherSettings] into a JSON object for backup inclusion. */
    @JvmStatic
    fun exportKaeruSettingsJson(ctx: Context): JSONObject {
        val obj = JSONObject()
        for ((k, v) in PrefsCodec.encode(get(ctx))) {
            if (v != null) obj.put(k, v)
        }
        return obj
    }

    /** Reads a backup file as text, at most [MAX_IMPORT_CHARS], and checks that it is a launcher backup. */
    @JvmStatic
    fun readBackup(ctx: Context, uri: Uri): JSONObject {
        val text = StringBuilder()
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val reader = ins.bufferedReader(StandardCharsets.UTF_8)
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                require(text.length + n <= MAX_IMPORT_CHARS) { "the file is larger than 2 MiB" }
                text.append(buf, 0, n)
            }
        } ?: throw IllegalStateException("could not open the file")
        val root = try {
            JSONObject(text.toString())
        } catch (e: JSONException) {
            throw IllegalArgumentException("this is not a launcher backup", e)
        }
        require(root.opt("version") == 1) { "this is not a launcher backup, or it is from a newer version" }
        return root
    }

    /** The object called [name], or null when the backup has none. Anything else there is an error. */
    @JvmStatic
    fun section(root: JSONObject, name: String): JSONObject? {
        if (!root.has(name)) return null
        return root.opt(name) as? JSONObject ?: throw IllegalArgumentException("\"$name\" is damaged")
    }

    /** Checks the Kaeru settings of a backup and returns how many of them this version knows. */
    @JvmStatic
    fun checkKaeruSettings(obj: JSONObject): Int {
        val known = KEYS.filter { !obj.isNull(it) }
        for (k in known) {
            val v = obj.opt(k)
            require(v !is JSONObject && v !is JSONArray) { "the setting \"$k\" is damaged" }
        }
        return known.size
    }

    @JvmStatic
    fun kaeruSettingsLine(count: Int): String =
        "All Kaeru Launcher settings (grid, dock, icons, drawer, terminal), with $count from the file and defaults for the rest"

    /** Restores Kaeru [LauncherSettings] from a JSON object, applying changes via [update]. */
    @JvmStatic
    fun importKaeruSettingsJson(ctx: Context, obj: JSONObject): Int {
        val raw = HashMap<String, String?>()
        val it = obj.keys()
        var count = 0
        while (it.hasNext()) {
            val k = it.next()
            if (k in KEYS && !obj.isNull(k)) {
                raw[k] = obj.optString(k, null)
                count++
            }
        }
        if (count > 0) {
            val decoded = PrefsCodec.decode(raw)
            update(ctx) { decoded }
        }
        return count
    }

    private fun exportPrefsJson(ctx: Context, uri: Uri): String {
        val root = JSONObject().apply {
            put("version", 1)
            put("rom", "Ryū KaeruOS")
            put("timestamp", System.currentTimeMillis())
            put("kaeru_settings", exportKaeruSettingsJson(ctx))
        }
        ctx.contentResolver.openOutputStream(uri)?.use { os ->
            os.write(root.toString(2).toByteArray(StandardCharsets.UTF_8))
            os.flush()
        } ?: throw IllegalStateException("Could not open output stream")
        return "Exported ${KEYS.size} Kaeru settings"
    }

    private fun prepareImportJson(ctx: Context, uri: Uri): PendingImport {
        val obj = section(readBackup(ctx, uri), "kaeru_settings")
        val count = obj?.let(::checkKaeruSettings) ?: 0
        require(obj != null && count > 0) { "the backup has no settings to restore" }
        return PendingImport(listOf(kaeruSettingsLine(count))) {
            "Restored ${importKaeruSettingsJson(ctx, obj)} Kaeru settings"
        }
    }

    /** Most-used sort: launch counts recorded by Kaeru surfaces (drawer, terminal, panel). */
    fun recordLaunch(ctx: Context, key: String) {
        val p = ctx.applicationContext.getSharedPreferences(USAGE_FILE, Context.MODE_PRIVATE)
        p.edit().putInt(key, p.getInt(key, 0) + 1).apply()
    }

    fun launchCounts(ctx: Context): Map<String, Int> =
        ctx.applicationContext.getSharedPreferences(USAGE_FILE, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()

    private const val USAGE_FILE = "kaeru_launcher_usage"
    private const val MAX_IMPORT_CHARS = 2 * 1024 * 1024
}
