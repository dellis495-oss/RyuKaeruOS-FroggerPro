// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Root-backed AppManager replacement engine inside KaeruPrivacyAudit (ZERO INTERNET permission):
// Per-component blocker (Activities/Services/Receivers/Providers + 1-tap tracker blocker),
// App Ops manager (background, clipboard, wake lock, sensors, overlay), Freeze/Force-Stop/Clear,
// and offline APK extractor.
package org.froggerpro.privacyaudit

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import java.io.File

object AppControlEngine {
    data class ManagedComponent(
        val kind: String, // Activity | Service | Receiver | Provider
        val className: String,
        val exported: Boolean,
        val enabled: Boolean,
        val isTracker: Boolean,
    )

    data class AppOpSpec(
        val op: String,
        val label: String,
        val description: String,
    )

    data class AppOpState(
        val spec: AppOpSpec,
        val mode: String, // allow | ignore | deny | default | unknown
    )

    val CURATED_APP_OPS: List<AppOpSpec> = listOf(
        AppOpSpec("RUN_IN_BACKGROUND", "Run in background", "Legacy background execution"),
        AppOpSpec("RUN_ANY_IN_BACKGROUND", "Unrestricted background", "Doze / standby background work"),
        AppOpSpec("WAKE_LOCK", "Keep device awake", "Prevent CPU sleep via wakelocks"),
        AppOpSpec("READ_CLIPBOARD", "Read clipboard", "Access copied text/passwords"),
        AppOpSpec("WRITE_CLIPBOARD", "Write clipboard", "Modify system clipboard"),
        AppOpSpec("COARSE_LOCATION", "Approximate location", "Network/Wi-Fi location"),
        AppOpSpec("FINE_LOCATION", "Precise location", "GPS/GNSS location"),
        AppOpSpec("CAMERA", "Camera access", "Take photos or video"),
        AppOpSpec("RECORD_AUDIO", "Microphone access", "Record audio"),
        AppOpSpec("SYSTEM_ALERT_WINDOW", "Draw over apps", "Screen overlay windows"),
        AppOpSpec("POST_NOTIFICATION", "Post notifications", "Show notifications"),
    )

    private val TRACKER_COMPONENT_PREFIXES = listOf(
        "com.google.firebase.analytics",
        "com.google.firebase.crashlytics",
        "com.google.firebase.iid",
        "com.google.firebase.messaging",
        "com.google.android.gms.measurement",
        "com.google.android.gms.ads",
        "com.google.android.gms.analytics",
        "com.google.android.datatransport",
        "com.facebook.appevents",
        "com.facebook.ads",
        "com.facebook.internal.FacebookInitProvider",
        "com.appsflyer",
        "com.adjust.sdk",
        "io.branch",
        "com.mixpanel",
        "com.amplitude",
        "com.onesignal",
        "com.braze",
        "com.appboy",
        "com.flurry",
        "com.crashlytics",
        "io.sentry",
        "com.bugsnag",
        "com.unity3d.ads",
        "com.applovin",
        "com.ironsource",
        "com.vungle",
        "com.bytedance.sdk",
        "com.chartboost",
        "com.inmobi",
        "com.startapp",
        "com.yandex.metrica",
        "com.huawei.hms.analytics",
    )

    private val SAFE_PKG = Regex("^[A-Za-z0-9._]+$")
    private val SAFE_COMP = Regex("^[A-Za-z0-9._$]+$")

    /** Pure check for safe package identifiers before passing to shell or filesystem paths. */
    fun isSafePackageName(pkg: String): Boolean =
        SAFE_PKG.matches(pkg) && ".." !in pkg && !pkg.startsWith('.') && !pkg.endsWith('.')

    /** Pure check for safe package & component identifiers before passing to shell commands. */
    fun isSafeComponentName(pkg: String, className: String): Boolean =
        isSafePackageName(pkg) && SAFE_COMP.matches(className) && !className.contains("..")

    /** Pure heuristic matching known analytics, ad, and telemetry component class prefixes. */
    fun isTrackerComponentName(className: String): Boolean {
        val lower = className.lowercase()
        return TRACKER_COMPONENT_PREFIXES.any { lower.startsWith(it.lowercase()) } ||
            lower.contains("appmeasurement") ||
            lower.contains("firebaseanalytics") ||
            lower.contains("adactivity")
    }

    /** Parses `appops get <pkg>` output lines (e.g. `READ_CLIPBOARD: ignore; time=...`) into op -> mode map. */
    fun parseAppOpsOutput(output: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (rawLine in output.lines()) {
            var line = rawLine.trim()
            if (line.startsWith("Uid mode:", ignoreCase = true)) {
                line = line.substringAfter(':').trim()
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val op = line.substring(0, colon).trim().uppercase()
            if (!op.all { it.isLetterOrDigit() || it == '_' }) continue
            val rhs = line.substring(colon + 1).trim()
            val mode = rhs.substringBefore(';').substringBefore(' ').trim().lowercase()
            if (mode.isNotEmpty()) out[op] = mode
        }
        return out
    }

    /** Enumerates all components (enabled + disabled) for [pkg] without needing root. */
    suspend fun listComponents(ctx: Context, pkg: String): List<ManagedComponent> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext emptyList()
        val pm = ctx.packageManager
        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_UNINSTALLED_PACKAGES
        val pi = runCatching { pm.getPackageInfo(pkg, flags) }.getOrNull() ?: return@withContext emptyList()

        fun isEnabled(name: String, defaultEnabled: Boolean): Boolean {
            val state = runCatching { pm.getComponentEnabledSetting(ComponentName(pkg, name)) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            return when (state) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                else -> defaultEnabled
            }
        }

        val out = mutableListOf<ManagedComponent>()
        pi.receivers.orEmpty().forEach { c ->
            val n = c.name.orEmpty()
            if (n.isNotEmpty()) out += ManagedComponent("Receiver", n, c.exported, isEnabled(n, c.enabled), isTrackerComponentName(n))
        }
        pi.services.orEmpty().forEach { c ->
            val n = c.name.orEmpty()
            if (n.isNotEmpty()) out += ManagedComponent("Service", n, c.exported, isEnabled(n, c.enabled), isTrackerComponentName(n))
        }
        pi.providers.orEmpty().forEach { c ->
            val n = c.name.orEmpty()
            if (n.isNotEmpty()) out += ManagedComponent("Provider", n, c.exported, isEnabled(n, c.enabled), isTrackerComponentName(n))
        }
        pi.activities.orEmpty().forEach { c ->
            val n = c.name.orEmpty()
            if (n.isNotEmpty()) out += ManagedComponent("Activity", n, c.exported, isEnabled(n, c.enabled), isTrackerComponentName(n))
        }
        out.sortedWith(compareByDescending<ManagedComponent> { it.isTracker }.thenByDescending { !it.enabled }.thenBy { it.kind }.thenBy { it.className })
    }

    suspend fun setComponentEnabled(pkg: String, className: String, enabled: Boolean): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (!isSafeComponentName(pkg, className)) return@withContext false to "Invalid component name"
            val verb = if (enabled) "enable" else "disable"
            val r = KaeruRoot.exec("pm $verb '$pkg/$className'", 15)
            r.ok to r.text
        }

    suspend fun blockAllTrackerComponents(pkg: String, components: List<ManagedComponent>): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            if (!isSafePackageName(pkg)) return@withContext 0 to "Invalid package"
            val targets = components.filter { it.isTracker && it.enabled && isSafeComponentName(pkg, it.className) }
            if (targets.isEmpty()) return@withContext 0 to "No enabled tracker components found."
            val script = "n=0\n" + targets.joinToString("\n") {
                "pm disable ${KaeruRoot.q("$pkg/${it.className}")} >/dev/null 2>&1 && n=\$((n+1))"
            } + "\nprintf '%d\\n' \"\$n\""
            val r = KaeruRoot.exec(script, 30)
            if (r.code == KaeruRoot.EXIT_NO_ROOT || r.code == KaeruRoot.EXIT_TIMEOUT) {
                return@withContext 0 to (r.text.ifBlank { "Root access required to disable components." })
            }
            val disabled = r.text.lineSequence().lastOrNull()?.trim()?.toIntOrNull()
            when {
                disabled != null && disabled > 0 ->
                    disabled to "Disabled $disabled/${targets.size} tracker component(s)."
                r.ok -> 0 to "Disabled 0/${targets.size} tracker component(s)."
                else -> 0 to (r.text.ifBlank { "Root access required to disable components." })
            }
        }

    suspend fun readAppOps(pkg: String): Pair<Boolean, List<AppOpState>> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to emptyList()
        val r = KaeruAccess.exec("appops get $pkg", 15)
        if (!r.ok) return@withContext false to CURATED_APP_OPS.map { AppOpState(it, "unknown") }
        val parsed = parseAppOpsOutput(r.text)
        true to CURATED_APP_OPS.map { spec -> AppOpState(spec, parsed[spec.op] ?: "default") }
    }

    suspend fun setAppOp(pkg: String, op: String, mode: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to "Invalid package"
        if (CURATED_APP_OPS.none { it.op == op }) return@withContext false to "Unsupported op"
        if (mode !in setOf("allow", "ignore", "deny", "default")) return@withContext false to "Invalid mode"
        val r = KaeruAccess.exec("appops set --user 0 $pkg $op $mode", 15)
        r.ok to r.text
    }

    fun isAppEnabled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).enabled }.getOrDefault(true)

    suspend fun setAppFrozen(pkg: String, freeze: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to "Invalid package"
        val cmd = if (freeze) "pm disable-user --user 0 $pkg" else "pm enable --user 0 $pkg"
        val r = KaeruAccess.exec(cmd, 15)
        r.ok to r.text
    }

    suspend fun forceStop(pkg: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to "Invalid package"
        val r = KaeruAccess.exec("am force-stop $pkg", 15)
        r.ok to (r.text.ifBlank { "Force-stopped $pkg" })
    }

    suspend fun clearCache(pkg: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to "Invalid package"
        val r = KaeruRoot.exec("rm -rf /data/user/0/$pkg/cache/* /data/user/0/$pkg/code_cache/*", 15)
        r.ok to (if (r.ok) "Cleared cache for $pkg" else r.text.ifBlank { "Root required" })
    }

    suspend fun clearData(pkg: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isSafePackageName(pkg)) return@withContext false to "Invalid package"
        val r = KaeruAccess.exec("pm clear --user 0 $pkg", 20)
        r.ok to (r.text.ifBlank { if (r.ok) "Wiped app data" else "pm clear failed" })
    }

    /** Exports base APK (and split APKs) into Downloads/KaeruAudit/ via MediaStore without extra storage perms. */
    suspend fun exportApksToDownloads(ctx: Context, pkg: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(isSafePackageName(pkg)) { "Invalid package" }
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            val files = buildList {
                ai.sourceDir?.let { add(File(it)) }
                ai.splitSourceDirs?.forEach { add(File(it)) }
            }.filter { it.isFile && it.canRead() }
            require(files.isNotEmpty()) { "No readable APK files found" }
            val resolver = ctx.contentResolver
            var count = 0
            for (src in files) {
                val outName = "${pkg}_${src.name}"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, outName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/KaeruAudit")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore insert failed for $outName")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    } ?: error("Could not open download stream")
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    }
                    count++
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            }
            count
        }
    }
}
