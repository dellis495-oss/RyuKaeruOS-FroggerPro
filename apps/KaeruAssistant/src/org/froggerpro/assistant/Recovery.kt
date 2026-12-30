// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.froggerpro.assistant.core.PerformancePolicy
import org.froggerpro.assistant.core.ReportRedactor
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.text.DateFormat
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local encrypted Last-Known-Good (LKG) configuration recovery and PII-redacted crash report export.
 * Excludes accounts, credentials, lock state and Wi-Fi secrets.
 */
internal object Recovery {
    private const val ALIAS = "kaeru.lkg.v1"
    private const val FILE_NAME = "lkg-config.gcm"

    private val SAFE_GLOBAL_KEYS = listOf(
        "kaeru_perf_profile",
        "kaeru_fps_overrides",
        "animator_duration_scale",
        "transition_animation_scale",
        "window_animation_scale",
    )

    private val SAFE_SYSTEM_KEYS = listOf(
        "screen_off_timeout",
    )

    data class Snapshot(
        val savedAtMs: Long,
        val model: String,
        val profile: String,
        val fpsOverrides: String,
        val monitor: Boolean,
        val cue: Boolean,
        val romGlobal: Map<String, String> = emptyMap(),
        val romSystem: Map<String, String> = emptyMap(),
    )

    private fun file(ctx: Context) = AtomicFile(File(ctx.applicationContext.noBackupFilesDir, FILE_NAME))

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private fun readRomSettings(namespace: String, keys: List<String>): Map<String, String> {
        val cmd = keys.joinToString("\n") { k ->
            "v=\$(settings get $namespace $k 2>/dev/null); [ -n \"\$v\" ] && [ \"\$v\" != \"null\" ] && printf '%s=%s\\n' '$k' \"\$v\""
        }
        val res = KaeruRoot.exec(cmd, timeoutSec = 8, maxOut = 4096)
        if (!res.ok) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in res.text.lines()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim()
            val v = line.substring(eq + 1).trim()
            if (k in keys && v.length <= 512 && !v.contains('\n')) out[k] = v
        }
        return out
    }

    private fun writeRomSettings(namespace: String, values: Map<String, String>, allowed: List<String>): Boolean {
        val filtered = values.filterKeys { it in allowed }
        if (filtered.isEmpty()) return true
        if (!filtered.all { (k, v) ->
            v.length <= 512 && when (k) {
                "kaeru_perf_profile" -> v == "Auto" || PerformancePolicy.SystemProfile.fromId(v) != null
                "kaeru_fps_overrides" -> PerformancePolicy.encodeOverrides(PerformancePolicy.decodeOverrides(v)) == v
                "screen_off_timeout" -> v.toIntOrNull()?.let { it >= 1000 } == true
                else -> v.toFloatOrNull()?.let { it in 0f..10f } == true
            }
        }) return false
        val cmd = filtered.entries.joinToString(" && ") { (k, v) ->
            "settings put $namespace $k ${KaeruRoot.q(v)}"
        }
        return KaeruRoot.exec(cmd, timeoutSec = 8, maxOut = 512).ok
    }

    /** Captures the current Assistant + optional allowlisted ROM config as an encrypted LKG baseline. */
    suspend fun saveLastKnownGood(ctx: Context, includeRomSettings: Boolean = true): Snapshot =
        runInterruptible(Dispatchers.IO) {
            val appCtx = ctx.applicationContext
            val prefs = appCtx.getSharedPreferences("assistant", Context.MODE_PRIVATE)
            val snap = Snapshot(
                savedAtMs = System.currentTimeMillis(),
                model = prefs.getString("model", null) ?: "default",
                profile = prefs.getString("profile", null) ?: "Auto",
                fpsOverrides = prefs.getString("fps_overrides", null).orEmpty(),
                monitor = prefs.getBoolean("monitor", false),
                cue = prefs.getBoolean("cue", false),
                romGlobal = if (includeRomSettings) readRomSettings("global", SAFE_GLOBAL_KEYS) else emptyMap(),
                romSystem = if (includeRomSettings) readRomSettings("system", SAFE_SYSTEM_KEYS) else emptyMap(),
            )
            writeSnapshot(appCtx, snap)
            snap
        }

    @Synchronized
    private fun writeSnapshot(appCtx: Context, snap: Snapshot) {
        val doc = JSONObject()
            .put("savedAtMs", snap.savedAtMs)
            .put("model", snap.model)
            .put("profile", snap.profile)
            .put("fpsOverrides", snap.fpsOverrides)
            .put("monitor", snap.monitor)
            .put("cue", snap.cue)
            .put("romGlobal", JSONObject(snap.romGlobal))
            .put("romSystem", JSONObject(snap.romSystem))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(doc.toString().toByteArray(Charsets.UTF_8))
        val out = file(appCtx)
        val stream = out.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(encrypted)
            out.finishWrite(stream)
        } catch (e: Exception) {
            out.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    fun readLastKnownGood(ctx: Context): Snapshot? {
        val input = file(ctx)
        if (!input.baseFile.exists()) return null
        return runCatching {
            require(input.baseFile.length() in 28L..1_048_576L)
            val bytes = input.readFully()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(12)))
            val doc = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            fun mapObj(name: String): Map<String, String> {
                val obj = doc.optJSONObject(name) ?: return emptyMap()
                val out = LinkedHashMap<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    out[k] = obj.optString(k, "")
                }
                return out
            }
            Snapshot(
                savedAtMs = doc.optLong("savedAtMs", 0L),
                model = doc.optString("model", "default"),
                profile = doc.optString("profile", "Auto"),
                fpsOverrides = doc.optString("fpsOverrides", ""),
                monitor = doc.optBoolean("monitor", false),
                cue = doc.optBoolean("cue", false),
                romGlobal = mapObj("romGlobal"),
                romSystem = mapObj("romSystem"),
            )
        }.getOrNull()
    }

    suspend fun describeLastKnownGood(ctx: Context): String = withContext(Dispatchers.IO) {
        val snap = readLastKnownGood(ctx) ?: return@withContext "No last-known-good snapshot saved yet."
        val whenStr = if (snap.savedAtMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(snap.savedAtMs))
        } else "Unknown time"
        val overridesCount = PerformancePolicy.decodeOverrides(snap.fpsOverrides).size
        val romCount = snap.romGlobal.size + snap.romSystem.size
        "Last-known-good saved $whenStr · profile ${snap.profile} · model ${snap.model} · $overridesCount app hint(s) · $romCount ROM setting(s)"
    }

    /** Only restore ROM values that were captured in the snapshot. */
    suspend fun restoreLastKnownGood(ctx: Context): String = runInterruptible(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        val snap = readLastKnownGood(appCtx) ?: return@runInterruptible "No last-known-good snapshot available."
        val safeModel = if (snap.model in listOf("default", "sonnet", "opus", "haiku")) snap.model else "default"
        val safeProfile = if (snap.profile == "Auto" || PerformancePolicy.SystemProfile.fromId(snap.profile) != null) {
            snap.profile
        } else "Auto"
        val safeOverrides = PerformancePolicy.encodeOverrides(PerformancePolicy.decodeOverrides(snap.fpsOverrides))
        appCtx.getSharedPreferences("assistant", Context.MODE_PRIVATE).edit()
            .putString("model", safeModel)
            .putString("profile", safeProfile)
            .putString("fps_overrides", safeOverrides)
            .putBoolean("monitor", snap.monitor)
            .putBoolean("cue", snap.cue)
            .apply()
        if (snap.romGlobal.isEmpty() && snap.romSystem.isEmpty()) {
            return@runInterruptible "Restored Crybaby settings. No ROM settings were saved."
        }
        val romOkGlobal = writeRomSettings("global", snap.romGlobal, SAFE_GLOBAL_KEYS)
        val romOkSystem = writeRomSettings("system", snap.romSystem, SAFE_SYSTEM_KEYS)
        if (romOkGlobal && romOkSystem) {
            "Restored last-known-good Crybaby and ROM settings."
        } else {
            "Restored last-known-good Crybaby settings (root unavailable for ROM settings)."
        }
    }

    /** Collects non-secret Kaeru suite + allowlisted ROM configs for portable encrypted backup. */
    fun collectSuiteRomConfigs(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        readRomSettings("global", SAFE_GLOBAL_KEYS).forEach { (k, v) -> out["global:$k"] = v }
        readRomSettings("system", SAFE_SYSTEM_KEYS).forEach { (k, v) -> out["system:$k"] = v }
        return out
    }

    /** Applies allowlisted ROM configs from a portable backup (never restores secrets or lock state). */
    fun applySuiteRomConfigs(configs: Map<String, String>): Int {
        val globalMap = LinkedHashMap<String, String>()
        val systemMap = LinkedHashMap<String, String>()
        for ((k, v) in configs) {
            when {
                k.startsWith("global:") -> globalMap[k.removePrefix("global:")] = v
                k.startsWith("system:") -> systemMap[k.removePrefix("system:")] = v
            }
        }
        var applied = 0
        if (globalMap.isNotEmpty() && writeRomSettings("global", globalMap, SAFE_GLOBAL_KEYS)) {
            applied += globalMap.keys.count { it in SAFE_GLOBAL_KEYS }
        }
        if (systemMap.isNotEmpty() && writeRomSettings("system", systemMap, SAFE_SYSTEM_KEYS)) {
            applied += systemMap.keys.count { it in SAFE_SYSTEM_KEYS }
        }
        return applied
    }

    /** Builds a PII-redacted diagnostic & crash report and writes it to the chosen SAF document URI. */
    suspend fun exportRedactedCrashReport(ctx: Context, uri: Uri): String = runInterruptible(Dispatchers.IO) {
        require(uri.scheme == "content")
        val appCtx = ctx.applicationContext
        val raw = buildString {
            appendLine("# Ryū KaeruOS Redacted Diagnostic & Crash Report")
            appendLine("Generated: ${DateFormat.getDateTimeInstance().format(Date())}")
            appendLine("Device: ${Build.DEVICE} (${Build.MODEL})")
            appendLine("Build: ${Build.DISPLAY} · SDK ${Build.VERSION.SDK_INT} · Patch ${Build.VERSION.SECURITY_PATCH}")
            appendLine()
            appendLine("## Device Health")
            appendLine(health(appCtx))
            appendLine()
            appendLine("## Crybaby Recent Exits")
            appendLine(exits(appCtx))
            appendLine()
            appendLine("## Kaeru Suite Crash & Exit Summary (App access or root)")
            val rootDiag = KaeruAccess.exec(
                """
                echo "--- kaeru exit-info ---"
                for p in ${packages.joinToString(" ") { appCtx.suitePackage(it) }}; do
                    out=${'$'}(dumpsys activity exit-info "${'$'}p" 2>/dev/null | grep -E 'reason=[0-9]+[(](CRASH|CRASH_NATIVE|ANR|LOW_MEMORY)[)]' | head -5)
                    [ -n "${'$'}out" ] && { echo "[${'$'}p]"; printf '%s\n' "${'$'}out"; }
                done
                echo "--- recent crash buffer (filtered) ---"
                logcat -b crash -d -t 120 2>/dev/null | grep -E '(FATAL EXCEPTION|Process: org\.froggerpro\.|Build fingerprint|signal [0-9]+|backtrace:|#[0-9]{2} pc )' | tail -80
                """.trimIndent(),
                timeoutSec = 12,
                maxOut = 32768,
            )
            if (rootDiag.ok && rootDiag.text.isNotBlank()) {
                appendLine(rootDiag.text.trim())
            } else {
                appendLine("(No App access or root, or no crash buffer entries for org.froggerpro.*)")
            }
        }
        val redacted = ReportRedactor.redact(raw)
        requireNotNull(appCtx.contentResolver.openOutputStream(uri, "wt")).use { out ->
            out.write(redacted.toByteArray(Charsets.UTF_8))
            out.flush()
        }
        "Exported redacted report (${redacted.length} chars)"
    }
}
