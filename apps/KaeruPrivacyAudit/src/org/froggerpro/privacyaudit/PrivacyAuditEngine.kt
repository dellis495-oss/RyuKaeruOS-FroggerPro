// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline Privacy Audit Engine (zero INTERNET permission):
// Inspects installed packages and pre-install APKs for embedded tracker/ad SDKs, native .so
// tracker libraries, DEX cleartext endpoints/secrets, risky permissions, unprotected exported
// components, cleartext/debug/backup flags, installer provenance, and signing cert SHA-256;
// supports selectable Risk Policies, Baseline Snapshot diffs, 16 offline device posture checks,
// CSPRNG password/passphrase generator & text sanitizer.
package org.froggerpro.privacyaudit

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Locale
import kotlin.math.log2

object PrivacyAuditEngine {

    internal val TRACKER_SIGNATURES: List<Pair<String, String>> = listOf(
        "com.google.firebase.analytics" to "Google Firebase Analytics",
        "com.google.firebase.crashlytics" to "Google Crashlytics",
        "com.google.android.gms.ads" to "Google AdMob",
        "com.google.android.gms.measurement" to "Google Measurement",
        "com.google.android.gms.analytics" to "Google Analytics",
        "com.facebook.ads" to "Meta Audience Network",
        "com.facebook.appevents" to "Meta App Events",
        "com.facebook.analytics" to "Meta Analytics",
        "com.appsflyer." to "AppsFlyer",
        "com.adjust.sdk" to "Adjust",
        "io.branch." to "Branch.io",
        "com.flurry." to "Flurry Analytics",
        "com.mixpanel." to "Mixpanel",
        "com.amplitude." to "Amplitude",
        "com.onesignal." to "OneSignal",
        "io.sentry." to "Sentry",
        "com.bugsnag." to "Bugsnag",
        "com.unity3d.ads" to "Unity Ads",
        "com.applovin." to "AppLovin",
        "com.ironsource." to "IronSource",
        "com.bytedance.sdk.openadsdk" to "ByteDance Pangle",
        "com.clevertap." to "CleverTap",
        "com.braze." to "Braze",
        "com.appboy." to "Braze (Appboy)",
        "com.segment.analytics" to "Segment",
        "com.singular.sdk" to "Singular",
        "com.kochava." to "Kochava",
        "com.huawei.hms.analytics" to "Huawei HMS Analytics",
        "com.yandex.metrica" to "Yandex AppMetrica",
        "io.appmetrica." to "AppMetrica",
        "com.microsoft.appcenter" to "Microsoft AppCenter",
        "com.datadog." to "Datadog",
        "com.newrelic." to "New Relic",
        "com.dynatrace." to "Dynatrace",
        "com.inmobi." to "InMobi",
        "com.vungle." to "Vungle/Liftoff",
        "com.chartboost." to "Chartboost",
        "com.mbridge." to "Mintegral",
        "com.startapp." to "Start.io",
        "com.tapjoy." to "Tapjoy",
        "com.urbanairship." to "Airship",
        "com.leanplum." to "Leanplum",
        "com.localytics." to "Localytics",
        "com.moengage." to "MoEngage",
        "com.swrve." to "Swrve",
        "com.batch.android" to "Batch",
        "com.pushwoosh." to "Pushwoosh",
        "com.taboola." to "Taboola",
        "com.outbrain." to "Outbrain",
        "com.criteo." to "Criteo",
        "com.amazon.device.ads" to "Amazon Ads",
        "com.tiktok." to "TikTok SDK",
    )

    internal val HIGH_RISK_PERMS = mapOf(
        "android.permission.CAMERA" to "Camera",
        "android.permission.RECORD_AUDIO" to "Microphone",
        "android.permission.ACCESS_FINE_LOCATION" to "Precise Location",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "Background Location",
        "android.permission.READ_CONTACTS" to "Read Contacts",
        "android.permission.READ_SMS" to "Read SMS",
        "android.permission.RECEIVE_SMS" to "Receive SMS",
        "android.permission.READ_CALL_LOG" to "Call Log",
        "android.permission.READ_PHONE_STATE" to "Phone State",
        "android.permission.SYSTEM_ALERT_WINDOW" to "Overlay",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "Install APKs",
        "android.permission.QUERY_ALL_PACKAGES" to "Query All Apps",
        "android.permission.MANAGE_EXTERNAL_STORAGE" to "All Files",
    )

    // ----------------------------- Selectable Risk Policy Presets -----------------------------

    enum class RiskPolicy(val title: String, val subtitle: String) {
        BALANCED("Balanced", "Trackers, permissions, flags & surface"),
        STRICT_ANTI_TRACKER("Strict Anti-Tracker", "Heavy weight on ad/analytics SDKs & native tracker libs"),
        ATTACK_SURFACE("Attack Surface", "Focuses on exported IPC, debuggable, cleartext & stale SDK"),
        PERMISSIONS_HEAVY("Permissions Heavy", "Prioritizes granted sensitive perms + INTERNET egress"),
    }

    data class AppAudit(
        val label: String,
        val pkg: String,
        val isSystem: Boolean,
        val hasInternet: Boolean,
        val trackers: List<String>,
        val grantedSensitivePerms: List<String>,
        val unprotectedExported: Int,
        val flags: List<String>,
        val targetSdk: Int,
        val certSha256: String,
        val riskScore: Int,
        val versionName: String = "",
        val versionCode: Long = 0L,
        val installerSource: String = "Unknown",
        val isSideloaded: Boolean = false,
        val fullCertSha256: String = "?",
        val sharedUserId: String? = null,
        val apkPaths: List<String> = emptyList(),
        val nativeLibCount: Int = 0,
        val nativeTrackers: List<String> = emptyList(),
        val requestedSensitiveCount: Int = 0,
        val allPermissionsCount: Int = 0,
    )

    /** Dynamically re-weights an [AppAudit] score under a chosen [RiskPolicy]. Pure, for tests. */
    fun scoreApp(app: AppAudit, policy: RiskPolicy = RiskPolicy.BALANCED): Int {
        val raw = when (policy) {
            RiskPolicy.BALANCED -> {
                var s = 0
                s += app.trackers.size * 20
                s += app.grantedSensitivePerms.size * 8
                if (app.hasInternet && app.grantedSensitivePerms.isNotEmpty()) s += 10
                if ("cleartext" in app.flags) s += 15
                if ("debuggable" in app.flags) s += 25
                if ("allowBackup" in app.flags) s += 5
                s += minOf(app.unprotectedExported, 5) * 2
                s
            }
            RiskPolicy.STRICT_ANTI_TRACKER -> {
                var s = 0
                s += app.trackers.size * 35
                s += app.nativeTrackers.size * 20
                if ((app.trackers.isNotEmpty() || app.nativeTrackers.isNotEmpty()) && app.hasInternet) s += 15
                s += app.grantedSensitivePerms.size * 4
                if ("cleartext" in app.flags) s += 10
                if ("debuggable" in app.flags) s += 15
                s += minOf(app.unprotectedExported, 5)
                s
            }
            RiskPolicy.ATTACK_SURFACE -> {
                var s = 0
                if ("debuggable" in app.flags) s += 35
                if ("cleartext" in app.flags) s += 25
                s += minOf(app.unprotectedExported, 8) * 6
                if (app.targetSdk in 1..29) s += 15 else if (app.targetSdk in 30..32) s += 6
                if ("allowBackup" in app.flags) s += 10
                if (app.isSideloaded) s += 8
                if (!app.sharedUserId.isNullOrBlank()) s += 8
                s += app.trackers.size * 5
                s
            }
            RiskPolicy.PERMISSIONS_HEAVY -> {
                var s = 0
                s += app.grantedSensitivePerms.size * 16
                if (app.hasInternet && app.grantedSensitivePerms.isNotEmpty()) s += 20
                else if (app.hasInternet) s += 5
                s += app.trackers.size * 10
                if ("allowBackup" in app.flags) s += 8
                if ("cleartext" in app.flags) s += 8
                if ("debuggable" in app.flags) s += 10
                s
            }
        }
        return raw.coerceIn(0, 100)
    }

    /** Classifies Android installer package provenance into (humanLabel, isSideloaded). Pure, for tests. */
    fun classifyInstaller(installerPkg: String?, isSystem: Boolean): Pair<String, Boolean> {
        val pkg = installerPkg?.trim().orEmpty()
        return when {
            pkg == "com.android.vending" -> "Google Play" to false
            pkg == "org.fdroid.fdroid" || pkg == "org.fdroid.basic" || pkg == "org.fdroid.fdroid.privileged" -> "F-Droid" to false
            pkg == "com.aurora.store" -> "Aurora Store" to false
            pkg == "dev.imranr.obtainium" || pkg == "dev.imranr.obtainium.fdroid" -> "Obtainium" to false
            pkg == "com.sec.android.app.samsungapps" -> "Galaxy Store" to false
            pkg == "com.amazon.venezia" -> "Amazon Appstore" to false
            pkg == "com.looker.droidify" || pkg == "com.machiav3lli.fdroid" -> "Neo / Droid-ify" to false
            pkg == "com.android.packageinstaller" || pkg == "com.google.android.packageinstaller" ->
                "Sideloaded (Package Installer)" to !isSystem
            pkg == "com.android.shell" -> "Sideloaded (ADB)" to !isSystem
            pkg.isEmpty() && isSystem -> "System / Preinstalled" to false
            pkg.isEmpty() -> "Sideloaded (Unknown / Local)" to true
            else -> "Installer: $pkg" to !isSystem
        }
    }

    private fun signingFlag(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    private fun readFullCertSha256(pi: PackageInfo): String = runCatching {
        val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= 28) {
            val sig = pi.signingInfo?.apkContentsSigners?.firstOrNull()
                ?: pi.signingInfo?.signingCertificateHistory?.firstOrNull()
            sig?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pi.signatures?.firstOrNull()?.toByteArray()
        }
        if (sigBytes != null) {
            MessageDigest.getInstance("SHA-256").digest(sigBytes)
                .joinToString("") { "%02x".format(it) }
        } else "?"
    }.getOrDefault("?")

    private fun readInstallerPackage(pm: PackageManager, pkg: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) {
            pm.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(pkg)
        }
    }.getOrNull()

    private fun readVersionCode(pi: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()

    /**
     * Audits installed apps. With [deepScan], tracker SDKs are also matched against the class
     * names inside each APK's dex code (slower: reads every APK), which finds SDKs that declare
     * no manifest component.
     */
    suspend fun scanInstalledApps(ctx: Context, includeSystem: Boolean, deepScan: Boolean = false): List<AppAudit> = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            signingFlag()

        val pkgs = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        pkgs.mapNotNull { pi ->
            currentCoroutineContext().ensureActive()
            val ai = pi.applicationInfo ?: return@mapNotNull null
            val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSys && !includeSystem) return@mapNotNull null
            val apks = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty()
            val ctxJob = currentCoroutineContext()
            val nativeLibs = DexScanner.scanNativeLibs(apks, isCancelled = { !ctxJob.isActive })
            val dexTrackers = if (deepScan) {
                DexScanner.findTrackers(apks, TRACKER_SIGNATURES, isCancelled = { !ctxJob.isActive })
            } else emptySet()
            auditPackage(pm, pi, ai, isSys, dexTrackers, apks, nativeLibs)
        }.sortedWith(compareByDescending<AppAudit> { it.riskScore }.thenBy { it.label.lowercase(Locale.US) })
    }

    private fun auditPackage(
        pm: PackageManager,
        pi: PackageInfo,
        ai: ApplicationInfo,
        isSys: Boolean,
        dexTrackers: Set<String> = emptySet(),
        apkPaths: List<String> = emptyList(),
        nativeLibs: List<DexScanner.NativeLibInfo> = emptyList(),
    ): AppAudit {
        val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pi.packageName)
        val reqPerms = pi.requestedPermissions.orEmpty()
        val reqFlags = pi.requestedPermissionsFlags
        val hasInternet = "android.permission.INTERNET" in reqPerms

        val grantedSensitive = mutableListOf<String>()
        var requestedSensitiveCount = 0
        for (i in reqPerms.indices) {
            val p = reqPerms[i]
            if (p in HIGH_RISK_PERMS) requestedSensitiveCount++
            val granted = reqFlags != null && i < reqFlags.size &&
                (reqFlags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            if (granted && p in HIGH_RISK_PERMS) {
                grantedSensitive += HIGH_RISK_PERMS[p]!!
            }
        }

        val componentNames = mutableListOf<String>()
        var unprotectedExported = 0
        pi.activities.orEmpty().forEach {
            componentNames += it.name.orEmpty()
            if (it.exported && it.permission == null) unprotectedExported++
        }
        pi.services.orEmpty().forEach {
            componentNames += it.name.orEmpty()
            if (it.exported && it.permission == null) unprotectedExported++
        }
        pi.receivers.orEmpty().forEach {
            componentNames += it.name.orEmpty()
            if (it.exported && it.permission == null) unprotectedExported++
        }
        pi.providers.orEmpty().forEach {
            componentNames += it.name.orEmpty()
            if (it.exported && it.readPermission == null && it.writePermission == null) unprotectedExported++
        }

        val nativeTrackers = nativeLibs.mapNotNull { it.trackerMatch }.distinct().sorted()
        val trackers = linkedSetOf<String>()
        trackers += matchTrackers(componentNames)
        trackers += dexTrackers

        val appFlags = mutableListOf<String>()
        if ((ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) appFlags += "debuggable"
        if ((ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0) appFlags += "allowBackup"
        if ((ai.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0) appFlags += "cleartext"

        val fullCert = readFullCertSha256(pi)
        val certShort = if (fullCert == "?") "?" else fullCert.take(16)
        val (installerLabel, isSideloaded) = classifyInstaller(readInstallerPackage(pm, pi.packageName), isSys)

        val base = AppAudit(
            label = label,
            pkg = pi.packageName,
            isSystem = isSys,
            hasInternet = hasInternet,
            trackers = trackers.toList().sorted(),
            grantedSensitivePerms = grantedSensitive.distinct().sorted(),
            unprotectedExported = unprotectedExported,
            flags = appFlags,
            targetSdk = ai.targetSdkVersion,
            certSha256 = certShort,
            riskScore = 0,
            versionName = pi.versionName.orEmpty(),
            versionCode = readVersionCode(pi),
            installerSource = installerLabel,
            isSideloaded = isSideloaded,
            fullCertSha256 = fullCert,
            sharedUserId = pi.sharedUserId,
            apkPaths = apkPaths,
            nativeLibCount = nativeLibs.size,
            nativeTrackers = nativeTrackers,
            requestedSensitiveCount = requestedSensitiveCount,
            allPermissionsCount = reqPerms.size,
        )
        return base.copy(riskScore = scoreApp(base, RiskPolicy.BALANCED))
    }

    /** Tracker names whose package prefix matches one of [classNames] (dotted). Pure, for tests. */
    fun matchTrackers(classNames: List<String>): Set<String> {
        val out = linkedSetOf<String>()
        for (cname in classNames) {
            for ((sig, name) in TRACKER_SIGNATURES) {
                val s = sig.trimEnd('.')
                // Match on package boundaries so "com.amplitude" does not hit "com.amplitudes";
                // the contains() form also catches SDKs shaded under another package.
                if (cname == s || cname.startsWith("$s.") || cname.contains(".$s.")) out += name
            }
        }
        return out
    }

    // ----------------------------- Deep Per-App Static Inspector (No Root) -----------------------------

    data class ExportedComponent(
        val kind: String,
        val name: String,
        val permission: String?,
        val unprotected: Boolean,
    )

    data class PermissionDetail(
        val name: String,
        val shortName: String,
        val highRiskLabel: String?,
        val granted: Boolean,
    )

    data class AppDeepDetails(
        val pkg: String,
        val label: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val installerPackage: String?,
        val installerLabel: String,
        val isSideloaded: Boolean,
        val sharedUserId: String?,
        val fullCertSha256: String,
        val apkPaths: List<String>,
        val totalApkBytes: Long,
        val exportedComponents: List<ExportedComponent>,
        val permissions: List<PermissionDetail>,
        val codeArtifacts: DexScanner.ApkCodeArtifacts,
    )

    private fun extractExportedComponents(pi: PackageInfo): List<ExportedComponent> {
        val out = mutableListOf<ExportedComponent>()
        pi.activities.orEmpty().filter { it.exported }.forEach {
            out += ExportedComponent("Activity", it.name.orEmpty(), it.permission, it.permission == null)
        }
        pi.services.orEmpty().filter { it.exported }.forEach {
            out += ExportedComponent("Service", it.name.orEmpty(), it.permission, it.permission == null)
        }
        pi.receivers.orEmpty().filter { it.exported }.forEach {
            out += ExportedComponent("Receiver", it.name.orEmpty(), it.permission, it.permission == null)
        }
        pi.providers.orEmpty().filter { it.exported }.forEach {
            val perm = listOfNotNull(it.readPermission, it.writePermission).distinct().joinToString(" / ").ifEmpty { null }
            out += ExportedComponent("Provider", it.name.orEmpty(), perm, it.readPermission == null && it.writePermission == null)
        }
        return out.sortedWith(compareByDescending<ExportedComponent> { it.unprotected }.thenBy { it.kind }.thenBy { it.name })
    }

    private fun extractPermissionDetails(pi: PackageInfo): List<PermissionDetail> {
        val reqPerms = pi.requestedPermissions.orEmpty()
        val reqFlags = pi.requestedPermissionsFlags
        return reqPerms.mapIndexed { idx, p ->
            val granted = reqFlags != null && idx < reqFlags.size &&
                (reqFlags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            PermissionDetail(
                name = p,
                shortName = p.substringAfterLast('.'),
                highRiskLabel = HIGH_RISK_PERMS[p],
                granted = granted,
            )
        }.sortedWith(
            compareByDescending<PermissionDetail> { it.highRiskLabel != null && it.granted }
                .thenByDescending { it.highRiskLabel != null }
                .thenByDescending { it.name == "android.permission.INTERNET" }
                .thenByDescending { it.granted }
                .thenBy { it.shortName },
        )
    }

    /** Deep static inspection for a single installed package. Works 100% offline without root. */
    suspend fun inspectAppDeep(ctx: Context, pkg: String): AppDeepDetails? = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            signingFlag()
        val pi = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, flags)
            }
        }.getOrNull() ?: return@withContext null
        val ai = pi.applicationInfo ?: return@withContext null
        val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val apks = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty()
        val totalBytes = apks.sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
        val installerPkg = readInstallerPackage(pm, pkg)
        val (installerLabel, isSideloaded) = classifyInstaller(installerPkg, isSys)
        val ctxJob = currentCoroutineContext()
        val artifacts = DexScanner.scanApkArtifacts(apks, TRACKER_SIGNATURES, isCancelled = { !ctxJob.isActive })

        AppDeepDetails(
            pkg = pkg,
            label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg),
            versionName = pi.versionName.orEmpty(),
            versionCode = readVersionCode(pi),
            minSdk = ai.minSdkVersion,
            targetSdk = ai.targetSdkVersion,
            installerPackage = installerPkg,
            installerLabel = installerLabel,
            isSideloaded = isSideloaded,
            sharedUserId = pi.sharedUserId,
            fullCertSha256 = readFullCertSha256(pi),
            apkPaths = apks,
            totalApkBytes = totalBytes,
            exportedComponents = extractExportedComponents(pi),
            permissions = extractPermissionDetails(pi),
            codeArtifacts = artifacts,
        )
    }

    // ----------------------------- Pre-Install APK Archive Auditor -----------------------------

    data class ApkArchiveAudit(
        val packageName: String = "",
        val label: String = "",
        val versionName: String = "",
        val versionCode: Long = 0L,
        val minSdk: Int = 0,
        val targetSdk: Int = 0,
        val fullCertSha256: String = "?",
        val flags: List<String> = emptyList(),
        val hasInternet: Boolean = false,
        val requestedHighRiskPerms: List<String> = emptyList(),
        val allPermissions: List<String> = emptyList(),
        val exportedComponents: List<ExportedComponent> = emptyList(),
        val manifestTrackers: List<String> = emptyList(),
        val codeArtifacts: DexScanner.ApkCodeArtifacts = DexScanner.ApkCodeArtifacts(),
        val riskScore: Int = 0,
        val apkSizeBytes: Long = 0L,
        val error: String? = null,
    )

    /** Runs a full offline static audit (manifest + cert + components + DEX + .so) on an APK file. */
    suspend fun inspectApkArchive(ctx: Context, apkFile: File): ApkArchiveAudit = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            signingFlag()
        val pi = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(apkFile.path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.path, flags)
            }
        }.getOrNull()

        val ctxJob = currentCoroutineContext()
        val artifacts = DexScanner.scanApkArtifacts(listOf(apkFile.path), TRACKER_SIGNATURES, isCancelled = { !ctxJob.isActive })

        if (pi == null) {
            return@withContext ApkArchiveAudit(
                packageName = apkFile.name,
                label = apkFile.name,
                codeArtifacts = artifacts,
                apkSizeBytes = apkFile.length(),
                riskScore = minOf(artifacts.trackers.size * 20, 100),
            )
        }

        val ai = pi.applicationInfo
        if (ai != null) {
            ai.sourceDir = apkFile.path
            ai.publicSourceDir = apkFile.path
        }
        val label = if (ai != null) {
            runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pi.packageName)
        } else pi.packageName

        val reqPerms = pi.requestedPermissions.orEmpty().toList()
        val hasInternet = "android.permission.INTERNET" in reqPerms
        val highRisk = reqPerms.mapNotNull { HIGH_RISK_PERMS[it] }.distinct().sorted()
        val exported = extractExportedComponents(pi)
        val unprotectedCount = exported.count { it.unprotected }

        val componentNames = mutableListOf<String>()
        pi.activities.orEmpty().forEach { componentNames += it.name.orEmpty() }
        pi.services.orEmpty().forEach { componentNames += it.name.orEmpty() }
        pi.receivers.orEmpty().forEach { componentNames += it.name.orEmpty() }
        pi.providers.orEmpty().forEach { componentNames += it.name.orEmpty() }
        val manifestTrackers = matchTrackers(componentNames).toList().sorted()

        val appFlags = mutableListOf<String>()
        if (ai != null) {
            if ((ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) appFlags += "debuggable"
            if ((ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0) appFlags += "allowBackup"
            if ((ai.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0) appFlags += "cleartext"
        }

        val allTrackers = (manifestTrackers + artifacts.trackers).distinct().sorted()
        val nativeTrackers = artifacts.nativeLibs.mapNotNull { it.trackerMatch }.distinct()
        val synthetic = AppAudit(
            label = label,
            pkg = pi.packageName,
            isSystem = false,
            hasInternet = hasInternet,
            trackers = allTrackers,
            grantedSensitivePerms = highRisk,
            unprotectedExported = unprotectedCount,
            flags = appFlags,
            targetSdk = ai?.targetSdkVersion ?: 0,
            certSha256 = readFullCertSha256(pi).take(16),
            riskScore = 0,
            nativeTrackers = nativeTrackers,
        )

        ApkArchiveAudit(
            packageName = pi.packageName,
            label = label,
            versionName = pi.versionName.orEmpty(),
            versionCode = readVersionCode(pi),
            minSdk = ai?.minSdkVersion ?: 0,
            targetSdk = ai?.targetSdkVersion ?: 0,
            fullCertSha256 = readFullCertSha256(pi),
            flags = appFlags,
            hasInternet = hasInternet,
            requestedHighRiskPerms = highRisk,
            allPermissions = reqPerms.sorted(),
            exportedComponents = exported,
            manifestTrackers = manifestTrackers,
            codeArtifacts = artifacts.copy(trackers = allTrackers.toSet()),
            riskScore = scoreApp(synthetic, RiskPolicy.BALANCED),
            apkSizeBytes = apkFile.length(),
        )
    }

    // ----------------------------- Audit Baseline Snapshot & Diff -----------------------------

    data class SnapshotEntry(
        val pkg: String,
        val label: String,
        val versionCode: Long,
        val riskScore: Int,
        val trackers: List<String>,
        val grantedSensitivePerms: List<String>,
    )

    data class AuditSnapshot(
        val timestampMs: Long,
        val entries: List<SnapshotEntry>,
    )

    data class AppDiffItem(
        val pkg: String,
        val label: String,
        val kind: String, // "NEW" | "REMOVED" | "CHANGED"
        val oldRisk: Int? = null,
        val newRisk: Int? = null,
        val addedTrackers: List<String> = emptyList(),
        val removedTrackers: List<String> = emptyList(),
        val addedPerms: List<String> = emptyList(),
        val removedPerms: List<String> = emptyList(),
        val versionChanged: Boolean = false,
    )

    data class SnapshotDiff(
        val baselineTimestampMs: Long,
        val newApps: List<AppDiffItem>,
        val removedApps: List<AppDiffItem>,
        val changedApps: List<AppDiffItem>,
    ) {
        val totalChanges: Int get() = newApps.size + removedApps.size + changedApps.size
    }

    private const val SNAPSHOT_FILE = "audit_baseline_v1.json"

    fun snapshotFromApps(apps: List<AppAudit>, timestampMs: Long = System.currentTimeMillis()): AuditSnapshot =
        AuditSnapshot(
            timestampMs = timestampMs,
            entries = apps.map { a ->
                SnapshotEntry(
                    pkg = a.pkg,
                    label = a.label,
                    versionCode = a.versionCode,
                    riskScore = a.riskScore,
                    trackers = a.trackers,
                    grantedSensitivePerms = a.grantedSensitivePerms,
                )
            }.sortedBy { it.pkg },
        )

    fun serializeSnapshot(snapshot: AuditSnapshot): String {
        val root = JSONObject()
        root.put("ts", snapshot.timestampMs)
        val arr = JSONArray()
        for (e in snapshot.entries) {
            val o = JSONObject()
            o.put("pkg", e.pkg)
            o.put("label", e.label)
            o.put("vc", e.versionCode)
            o.put("risk", e.riskScore)
            o.put("trackers", JSONArray(e.trackers))
            o.put("perms", JSONArray(e.grantedSensitivePerms))
            arr.put(o)
        }
        root.put("entries", arr)
        return root.toString()
    }

    fun parseSnapshot(json: String): AuditSnapshot? = runCatching {
        val root = JSONObject(json)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val entries = mutableListOf<SnapshotEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val tArr = o.optJSONArray("trackers")
            val trackers = buildList {
                if (tArr != null) for (j in 0 until tArr.length()) add(tArr.optString(j))
            }.filter { it.isNotEmpty() }
            val pArr = o.optJSONArray("perms")
            val perms = buildList {
                if (pArr != null) for (j in 0 until pArr.length()) add(pArr.optString(j))
            }.filter { it.isNotEmpty() }
            entries += SnapshotEntry(
                pkg = o.getString("pkg"),
                label = o.optString("label", o.getString("pkg")),
                versionCode = o.optLong("vc", 0L),
                riskScore = o.optInt("risk", 0),
                trackers = trackers,
                grantedSensitivePerms = perms,
            )
        }
        AuditSnapshot(ts, entries)
    }.getOrNull()

    fun diffSnapshot(baseline: AuditSnapshot, current: List<AppAudit>): SnapshotDiff {
        val baseByPkg = baseline.entries.associateBy { it.pkg }
        val curByPkg = current.associateBy { it.pkg }

        val newApps = mutableListOf<AppDiffItem>()
        val removedApps = mutableListOf<AppDiffItem>()
        val changedApps = mutableListOf<AppDiffItem>()

        for ((pkg, app) in curByPkg) {
            val prev = baseByPkg[pkg]
            if (prev == null) {
                newApps += AppDiffItem(
                    pkg = pkg,
                    label = app.label,
                    kind = "NEW",
                    newRisk = app.riskScore,
                    addedTrackers = app.trackers,
                    addedPerms = app.grantedSensitivePerms,
                )
            } else {
                val addedTrackers = app.trackers.filterNot { it in prev.trackers }
                val removedTrackers = prev.trackers.filterNot { it in app.trackers }
                val addedPerms = app.grantedSensitivePerms.filterNot { it in prev.grantedSensitivePerms }
                val removedPerms = prev.grantedSensitivePerms.filterNot { it in app.grantedSensitivePerms }
                val riskChanged = app.riskScore != prev.riskScore
                val versionChanged = app.versionCode != 0L && prev.versionCode != 0L && app.versionCode != prev.versionCode
                if (addedTrackers.isNotEmpty() || removedTrackers.isNotEmpty() ||
                    addedPerms.isNotEmpty() || removedPerms.isNotEmpty() ||
                    riskChanged || versionChanged
                ) {
                    changedApps += AppDiffItem(
                        pkg = pkg,
                        label = app.label,
                        kind = "CHANGED",
                        oldRisk = prev.riskScore,
                        newRisk = app.riskScore,
                        addedTrackers = addedTrackers,
                        removedTrackers = removedTrackers,
                        addedPerms = addedPerms,
                        removedPerms = removedPerms,
                        versionChanged = versionChanged,
                    )
                }
            }
        }

        for ((pkg, prev) in baseByPkg) {
            if (pkg !in curByPkg) {
                removedApps += AppDiffItem(
                    pkg = pkg,
                    label = prev.label,
                    kind = "REMOVED",
                    oldRisk = prev.riskScore,
                )
            }
        }

        return SnapshotDiff(
            baselineTimestampMs = baseline.timestampMs,
            newApps = newApps.sortedByDescending { it.newRisk ?: 0 },
            removedApps = removedApps.sortedBy { it.label.lowercase(Locale.US) },
            changedApps = changedApps.sortedByDescending { (it.newRisk ?: 0) - (it.oldRisk ?: 0) },
        )
    }

    suspend fun saveBaselineSnapshot(ctx: Context, apps: List<AppAudit>): AuditSnapshot = withContext(Dispatchers.IO) {
        val snap = snapshotFromApps(apps)
        File(ctx.filesDir, SNAPSHOT_FILE).writeText(serializeSnapshot(snap))
        snap
    }

    suspend fun loadBaselineSnapshot(ctx: Context): AuditSnapshot? = withContext(Dispatchers.IO) {
        val file = File(ctx.filesDir, SNAPSHOT_FILE)
        if (!file.isFile) return@withContext null
        runCatching { parseSnapshot(file.readText()) }.getOrNull()
    }

    suspend fun clearBaselineSnapshot(ctx: Context) = withContext(Dispatchers.IO) {
        File(ctx.filesDir, SNAPSHOT_FILE).delete()
    }

    /** Captures a canonical KPA1 posture snapshot of installed user apps and user CA certificates. */
    suspend fun capturePostureSnapshot(ctx: Context): PostureSnapshot = withContext(Dispatchers.IO) {
        val apps = scanInstalledApps(ctx, includeSystem = false, deepScan = false)
        val permsMap = LinkedHashMap<String, List<String>>()
        val trackersMap = LinkedHashMap<String, Int>()
        val flagsList = ArrayList<AppPostureFlags>()
        for (a in apps) {
            if (a.grantedSensitivePerms.isNotEmpty()) permsMap[a.pkg] = a.grantedSensitivePerms
            val tCount = (a.trackers + a.nativeTrackers).distinct().size
            if (tCount > 0) trackersMap[a.pkg] = tCount
            val clear = "cleartext" in a.flags
            val dbg = "debuggable" in a.flags
            if (clear || dbg || a.isSideloaded) {
                flagsList += AppPostureFlags(a.pkg, cleartext = clear, debuggable = dbg, sideloaded = a.isSideloaded)
            }
        }
        // An unreadable store must not be saved or scored as "no added certificates".
        val certs = CertAudit.review(CertAudit.read(), System.currentTimeMillis())
        check(!certs.unreadable) { "Could not read the certificate store" }
        val userCerts = certs.added.map { it.sha256 }
        PostureBaseline.buildSnapshot(permsMap, trackersMap, flagsList, userCerts)
    }

    // ----------------------------- Device Privacy & Security Posture -----------------------------

    enum class PostureCategory(val title: String) {
        ALL("All"),
        SYSTEM_BOOT("System & Boot"),
        SERVICES_SPYWARE("Services & Spyware"),
        NETWORK_RADIO("Network & Radio"),
        APP_HYGIENE("App Hygiene"),
    }

    data class PostureItem(
        val label: String,
        val value: String,
        val warn: Boolean,
        val category: PostureCategory = PostureCategory.NETWORK_RADIO,
        val detail: String = "",
    )

    /** Extracts unique package names from colon-separated Android component strings. Pure, for tests. */
    fun parseColonComponentPackages(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.substringBefore('/') }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    /** Evaluates Android security patch date (`YYYY-MM-DD`) age in days; warns if >90 days stale. Pure, for tests. */
    fun evaluateSecurityPatchAge(
        patchDate: String,
        nowEpochDays: Long = LocalDate.now().toEpochDay(),
    ): Pair<Long?, Boolean> {
        val parsed = runCatching { LocalDate.parse(patchDate.trim()) }.getOrNull() ?: return null to false
        val age = (nowEpochDays - parsed.toEpochDay()).coerceAtLeast(0L)
        return age to (age > 90L)
    }

    /** Classifies `ro.boot.verifiedbootstate`. Pure, for tests. */
    fun classifyVerifiedBoot(state: String?): Pair<String, Boolean> {
        return when (state?.trim()?.lowercase(Locale.US)) {
            "green" -> "Green (Locked & Verified)" to false
            "yellow" -> "Yellow (Custom Key / Self-Signed)" to false
            "orange" -> "ORANGE (Unlocked Bootloader)" to true
            "red" -> "RED (Verification Failed)" to true
            else -> "Unknown / Restricted" to false
        }
    }

    private fun readSystemProperty(key: String): String? = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun readPosture(ctx: Context): List<PostureItem> {
        val cr = ctx.contentResolver
        val pm = ctx.packageManager
        val items = mutableListOf<PostureItem>()

        // 1. Private DNS (Network & Radio)
        val dnsMode = runCatching { Settings.Global.getString(cr, "private_dns_mode") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "opportunistic (default)"
        val dnsHost = runCatching { Settings.Global.getString(cr, "private_dns_specifier") }.getOrNull().orEmpty()
        items += PostureItem(
            "Private DNS",
            if (dnsHost.isNotBlank()) "$dnsMode ($dnsHost)" else "$dnsMode, falls back to plaintext DNS",
            dnsMode != "hostname",
            PostureCategory.NETWORK_RADIO,
        )

        // 2. VPN / Tor Tunnel (Network & Radio)
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeCaps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val vpnActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
            cm?.allNetworks?.any { n ->
                cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            } == true
        val tunIfaces = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && (it.name.startsWith("tun") || it.name.startsWith("wg")) }
                .map { it.name }
        }.getOrDefault(emptyList())
        items += PostureItem(
            "VPN / Tor Tunnel",
            if (vpnActive || tunIfaces.isNotEmpty()) "Active (${tunIfaces.ifEmpty { listOf("VPN") }.joinToString(", ")})" else "None active",
            !(vpnActive || tunIfaces.isNotEmpty()),
            PostureCategory.NETWORK_RADIO,
        )

        // 3. Background Wi-Fi Scanning (Network & Radio)
        val wifiScan = runCatching { Settings.Global.getInt(cr, "wifi_scan_always_enabled", 0) == 1 }.getOrDefault(false)
        items += PostureItem(
            "Background Wi-Fi Scanning",
            if (wifiScan) "ENABLED (location tracking surface)" else "Off",
            wifiScan,
            PostureCategory.NETWORK_RADIO,
        )

        // 4. Background BLE Scanning (Network & Radio)
        val bleScan = runCatching { Settings.Global.getInt(cr, "ble_scan_always_enabled", 0) == 1 }.getOrDefault(false)
        items += PostureItem(
            "Background BLE Scanning",
            if (bleScan) "ENABLED" else "Off",
            bleScan,
            PostureCategory.NETWORK_RADIO,
        )

        // 5. App Network Isolation (Network & Radio)
        items += PostureItem(
            "App Network Isolation",
            "Kaeru Privacy holds ZERO INTERNET permission",
            false,
            PostureCategory.NETWORK_RADIO,
        )

        // 6. Lock-screen / Keyguard security (System & Boot)
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val deviceSecure = km?.isDeviceSecure == true
        items += PostureItem(
            "Lock Screen Security",
            if (deviceSecure) "Protected (PIN / Pattern / Password)" else "NONE — Device Unlocked!",
            !deviceSecure,
            PostureCategory.SYSTEM_BOOT,
        )

        // 7. SELinux Enforcement (System & Boot)
        val selinuxRaw = runCatching { File("/sys/fs/selinux/enforce").readText().trim() }.getOrNull()
        val selinuxProp = readSystemProperty("ro.boot.selinux")
        val (selinuxVal, selinuxWarn) = when {
            selinuxRaw == "1" -> "Enforcing (1)" to false
            selinuxRaw == "0" -> "PERMISSIVE (0) — MAC Disabled!" to true
            selinuxProp.equals("permissive", true) -> "PERMISSIVE (boot prop)" to true
            selinuxProp.equals("enforcing", true) -> "Enforcing" to false
            else -> "Enforcing (sysfs restricted)" to false
        }
        items += PostureItem("SELinux Enforcement", selinuxVal, selinuxWarn, PostureCategory.SYSTEM_BOOT)

        // 8. Verified Boot State (System & Boot)
        val vbState = readSystemProperty("ro.boot.verifiedbootstate")
        val (vbText, vbWarn) = classifyVerifiedBoot(vbState)
        items += PostureItem("Verified Boot State", vbText, vbWarn, PostureCategory.SYSTEM_BOOT)

        // 9. Android Security Patch Age (System & Boot)
        val patchStr = Build.VERSION.SECURITY_PATCH.orEmpty()
        val (patchAge, patchStale) = evaluateSecurityPatchAge(patchStr)
        val patchVal = when {
            patchStr.isBlank() -> "Unknown"
            patchAge != null -> "$patchStr (${patchAge}d ago)"
            else -> patchStr
        }
        items += PostureItem("Security Patch Level", patchVal, patchStale, PostureCategory.SYSTEM_BOOT)

        // 10. USB Debugging (ADB) (System & Boot)
        val adb = runCatching { Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1 }.getOrDefault(false)
        items += PostureItem("USB Debugging (ADB)", if (adb) "ENABLED" else "Off", adb, PostureCategory.SYSTEM_BOOT)

        // 11. Developer Options (System & Boot)
        val devOpts = runCatching { Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 }.getOrDefault(false)
        items += PostureItem("Developer Options", if (devOpts) "Enabled" else "Off", false, PostureCategory.SYSTEM_BOOT)

        // 12. Active Accessibility Services (Services & Spyware)
        val a11yRaw = runCatching { Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull()
        val a11yPkgs = parseColonComponentPackages(a11yRaw)
        items += PostureItem(
            "Active Accessibility Services",
            if (a11yPkgs.isEmpty()) "None enabled" else "${a11yPkgs.size} active: ${a11yPkgs.joinToString(", ")}",
            a11yPkgs.isNotEmpty(),
            PostureCategory.SERVICES_SPYWARE,
        )

        // 13. Active Notification Listeners (Services & Spyware)
        val nlRaw = runCatching { Settings.Secure.getString(cr, "enabled_notification_listeners") }.getOrNull()
        val nlPkgs = parseColonComponentPackages(nlRaw)
        val nlThirdParty = nlPkgs.filterNot { pkg ->
            runCatching {
                val ai = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
                (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            }.getOrDefault(false)
        }
        items += PostureItem(
            "Notification Listeners",
            if (nlPkgs.isEmpty()) "None active" else "${nlPkgs.size} active (${nlThirdParty.size} user): ${nlPkgs.joinToString(", ")}",
            nlThirdParty.isNotEmpty(),
            PostureCategory.SERVICES_SPYWARE,
        )

        // 14. Active Device Administrators (Services & Spyware)
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val adminPkgs = runCatching { dpm?.activeAdmins.orEmpty().map { it.packageName }.distinct().sorted() }
            .getOrDefault(emptyList())
        items += PostureItem(
            "Active Device Admins",
            if (adminPkgs.isEmpty()) "None active" else "${adminPkgs.size} active: ${adminPkgs.joinToString(", ")}",
            adminPkgs.isNotEmpty(),
            PostureCategory.SERVICES_SPYWARE,
        )

        // 15. Active Keyboard / IME Network Audit (Services & Spyware)
        val imeRaw = runCatching { Settings.Secure.getString(cr, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull().orEmpty()
        val imePkg = imeRaw.substringBefore('/').trim()
        val imeHasInternet = if (imePkg.isNotEmpty()) {
            runCatching {
                val pi = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(imePkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(imePkg, PackageManager.GET_PERMISSIONS)
                }
                "android.permission.INTERNET" in pi.requestedPermissions.orEmpty()
            }.getOrDefault(false)
        } else false
        items += PostureItem(
            "Active Keyboard (IME) Audit",
            when {
                imePkg.isEmpty() -> "Unknown"
                imeHasInternet -> "$imePkg holds INTERNET permission!"
                else -> "$imePkg (Offline — no INTERNET)"
            },
            imeHasInternet,
            PostureCategory.SERVICES_SPYWARE,
        )

        // 16. User App Flag Hygiene: cleartext / debuggable / allowBackup counts (App Hygiene)
        var cleartextCount = 0
        var debuggableCount = 0
        var backupCount = 0
        runCatching {
            val installed = if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
            for (ai in installed) {
                if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
                if ((ai.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0) cleartextCount++
                if ((ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) debuggableCount++
                if ((ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0) backupCount++
            }
        }
        items += PostureItem(
            "User App Flag Hygiene",
            "Cleartext: $cleartextCount · Debuggable: $debuggableCount · Backup: $backupCount",
            debuggableCount > 0 || cleartextCount > 0,
            PostureCategory.APP_HYGIENE,
        )

        // Certificates added on top of the built-in ones (Network & Radio)
        val now = System.currentTimeMillis()
        val certs = CertAudit.review(CertAudit.read(), now)
        val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        items += PostureItem(
            "Added Certificates",
            (listOf(certs.summary) + certs.added.map { c ->
                "${c.name} (${if (c.expired(now)) "expired" else "until"} ${day.format(java.util.Date(c.notAfterMs))}, SHA-256 ${c.sha256.take(16)})"
            }).joinToString("\n"),
            certs.warn,
            PostureCategory.NETWORK_RADIO,
        )

        return items
    }

    // ----------------------------- Offline CSPRNG Password / Passphrase -----------------------------

    private val RNG = SecureRandom()
    private val WORDS = listOf(
        "anchor", "badger", "basalt", "beacon", "birch", "canyon", "carbon", "cedar",
        "cipher", "cobalt", "comet", "copper", "coral", "crane", "dagger", "delta",
        "dragon", "ember", "falcon", "ferret", "flint", "forest", "forge", "frost",
        "garnet", "glacier", "granite", "harbor", "hazel", "horizon", "indigo", "iron",
        "ivory", "jade", "jasper", "kestrel", "lantern", "larch", "laurel", "lotus",
        "lynx", "maple", "marble", "meadow", "mercury", "meteor", "mist", "nebula",
        "nickel", "obsidian", "onyx", "orchid", "osprey", "otter", "pebble", "phoenix",
        "pine", "pluto", "prism", "quartz", "raven", "reef", "ridge", "river",
        "ruby", "saffron", "sage", "sapphire", "shadow", "shield", "silver", "slate",
        "solar", "spruce", "steel", "storm", "summit", "tempest", "thistle", "timber",
        "titan", "topaz", "tundra", "umbra", "valkyrie", "vapor", "vector", "velvet",
        "vertex", "viper", "vortex", "walnut", "warden", "willow", "winter", "zephyr",
    )

    fun generatePassword(length: Int, useSymbols: Boolean): Pair<String, Double> {
        val base = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val syms = "!@#\$%^&*()-_=+[]{}:;,.?"
        val pool = if (useSymbols) base + syms else base
        val chars = CharArray(length) { pool[RNG.nextInt(pool.length)] }
        val entropy = length * log2(pool.length.toDouble())
        return String(chars) to entropy
    }

    @Volatile private var cachedWordlist: List<String>? = null

    /**
     * Diceware wordlist: assets/wordlist.txt if present (EFF large list, "11111<TAB>word" or one
     * word per line, at least 1024 unique words), else the built-in fallback.
     */
    fun wordlist(ctx: Context): List<String> {
        cachedWordlist?.let { return it }
        val loaded = runCatching {
            ctx.assets.open("wordlist.txt").bufferedReader().useLines { parseWordlist(it.toList()) }
        }.getOrNull()
        val list = if (loaded != null && loaded.size >= 1024) loaded else WORDS
        cachedWordlist = list
        return list
    }

    /** Parses "11111\tword" or "word" lines; keeps unique lowercase a-z words. Pure, for tests. */
    fun parseWordlist(lines: List<String>): List<String> =
        lines.mapNotNull { line ->
            val w = line.trim().substringAfterLast('\t').substringAfterLast(' ').lowercase(Locale.US)
            w.takeIf { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c == '-' } }
        }.distinct()

    /** Number of words from a list of [size] needed for at least [bits] of entropy. */
    fun wordsFor(bits: Double, size: Int): Int = kotlin.math.ceil(bits / log2(size.toDouble())).toInt().coerceAtLeast(1)

    fun generatePassphrase(words: Int, list: List<String> = WORDS): Pair<String, Double> {
        val picked = List(words) { list[RNG.nextInt(list.size)] }
        val entropy = words * log2(list.size.toDouble())
        return picked.joinToString("-") to entropy
    }

    /** A passphrase of at least ~77 bits (6 EFF words), using more words if only the fallback list exists. */
    fun generateStrongPassphrase(ctx: Context): Pair<String, Double> {
        val list = wordlist(ctx)
        return generatePassphrase(wordsFor(77.0, list.size), list)
    }

    // ----------------------------- Invisible Unicode & Tracking Cleaner -----------------------------

    data class SanitizeResult(val cleaned: String, val removedInvisible: Int, val mixedScriptWarning: Boolean)

    private val INVISIBLE_CODEPOINTS = setOf(
        0x200B, 0x200C, 0x200D, 0x200E, 0x200F,
        0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
        0x2060, 0x2061, 0x2062, 0x2063, 0x2064,
        0x2066, 0x2067, 0x2068, 0x2069, 0xFEFF, 0x00AD,
    )

    fun sanitizeText(input: String): SanitizeResult {
        val sb = StringBuilder(input.length)
        var removed = 0
        var hasLatin = false
        var hasCyrillic = false
        var hasGreek = false
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in INVISIBLE_CODEPOINTS || cp in 0xE0000..0xE007F) {
                removed++
                continue
            }
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.LATIN -> hasLatin = true
                Character.UnicodeScript.CYRILLIC -> hasCyrillic = true
                Character.UnicodeScript.GREEK -> hasGreek = true
                else -> {}
            }
            sb.appendCodePoint(cp)
        }
        val mixed = hasLatin && (hasCyrillic || hasGreek)
        return SanitizeResult(sb.toString(), removed, mixed)
    }

    // ----------------------------- Per-App Network, Sensor & Exploit Sandbox -----------------------------

    data class AppSandboxState(
        val rootAvailable: Boolean = false,
        val netBlocked: Boolean = false,
        val sensorsBlocked: Boolean = false,
        val exploitOverride: String = "",
    )

    private val SAFE_PKG = Regex("^[A-Za-z0-9._]+$")

    private fun runRoot(cmd: String, timeoutSec: Long = 15): Pair<Boolean, String> =
        org.froggerpro.common.KaeruRoot.exec(cmd, timeoutSec, maxOut = 262_144).let { it.ok to it.text }

    suspend fun readAppSandbox(pkg: String): AppSandboxState = withContext(Dispatchers.IO) {
        if (!SAFE_PKG.matches(pkg)) return@withContext AppSandboxState()
        val (ok, out) = runRoot("/system_ext/bin/kaeru-mode app-sandbox status $pkg")
        if (!ok) return@withContext AppSandboxState(rootAvailable = false)
        val kv = out.lines().mapNotNull { l ->
            val i = l.indexOf('=')
            if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else null
        }.toMap()
        AppSandboxState(
            rootAvailable = true,
            netBlocked = kv["net_blocked"] == "1",
            sensorsBlocked = kv["sensors_blocked"] == "1",
            exploitOverride = kv["exploit_override"].orEmpty(),
        )
    }

    suspend fun setAppNetBlock(pkg: String, block: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!SAFE_PKG.matches(pkg)) return@withContext false to "Invalid package"
        runRoot("/system_ext/bin/kaeru-mode app-sandbox net $pkg ${if (block) "block" else "allow"}")
    }

    suspend fun setAppSensorsBlock(pkg: String, block: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!SAFE_PKG.matches(pkg)) return@withContext false to "Invalid package"
        runRoot("/system_ext/bin/kaeru-mode app-sandbox sensors $pkg ${if (block) "block" else "allow"}")
    }

    suspend fun setAppExploitProt(pkg: String, opt: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!SAFE_PKG.matches(pkg)) return@withContext false to "Invalid package"
        if (opt !in setOf("jit-off", "jit-on", "dcl-strict", "dcl-normal", "clear")) {
            return@withContext false to "Invalid option"
        }
        runRoot("/system_ext/bin/kaeru-mode exploit-prot app $pkg $opt")
    }
}
