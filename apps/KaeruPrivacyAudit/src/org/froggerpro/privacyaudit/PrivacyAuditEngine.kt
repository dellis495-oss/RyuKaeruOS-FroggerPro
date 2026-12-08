// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline Privacy Audit Engine (zero INTERNET permission):
// Inspects installed packages for embedded tracker/ad SDK components, risky permissions,
// unprotected exported components, cleartext/debug/backup flags, and signing cert SHA-256;
// checks device privacy posture; provides CSPRNG password/passphrase generator & text sanitizer.
package org.froggerpro.privacyaudit

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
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

    private val HIGH_RISK_PERMS = mapOf(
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
    )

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
            PackageManager.GET_SIGNING_CERTIFICATES

        val pkgs = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        pkgs.mapNotNull { pi ->
            val ai = pi.applicationInfo ?: return@mapNotNull null
            val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSys && !includeSystem) return@mapNotNull null
            val dexTrackers = if (deepScan) {
                val apks = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty()
                DexScanner.findTrackers(apks, TRACKER_SIGNATURES)
            } else emptySet()
            auditPackage(pm, pi, ai, isSys, dexTrackers)
        }.sortedWith(compareByDescending<AppAudit> { it.riskScore }.thenBy { it.label.lowercase(Locale.US) })
    }

    private fun auditPackage(pm: PackageManager, pi: PackageInfo, ai: ApplicationInfo, isSys: Boolean, dexTrackers: Set<String> = emptySet()): AppAudit {
        val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pi.packageName)
        val reqPerms = pi.requestedPermissions.orEmpty()
        val reqFlags = pi.requestedPermissionsFlags
        val hasInternet = "android.permission.INTERNET" in reqPerms

        val grantedSensitive = mutableListOf<String>()
        for (i in reqPerms.indices) {
            val p = reqPerms[i]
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

        val trackers = linkedSetOf<String>()
        trackers += matchTrackers(componentNames)
        trackers += dexTrackers

        val appFlags = mutableListOf<String>()
        if ((ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) appFlags += "debuggable"
        if ((ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0) appFlags += "allowBackup"
        if ((ai.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0) appFlags += "cleartext"

        val certSha = runCatching {
            val sig = pi.signingInfo?.apkContentsSigners?.firstOrNull()
                ?: pi.signingInfo?.signingCertificateHistory?.firstOrNull()
            if (sig != null) {
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(it) }.take(16)
            } else "?"
        }.getOrDefault("?")

        var score = 0
        score += trackers.size * 20
        score += grantedSensitive.size * 8
        if (hasInternet && grantedSensitive.isNotEmpty()) score += 10
        if ("cleartext" in appFlags) score += 15
        if ("debuggable" in appFlags) score += 25
        if ("allowBackup" in appFlags) score += 5
        score += minOf(unprotectedExported, 5) * 2

        return AppAudit(
            label = label,
            pkg = pi.packageName,
            isSystem = isSys,
            hasInternet = hasInternet,
            trackers = trackers.toList().sorted(),
            grantedSensitivePerms = grantedSensitive.distinct().sorted(),
            unprotectedExported = unprotectedExported,
            flags = appFlags,
            targetSdk = ai.targetSdkVersion,
            certSha256 = certSha,
            riskScore = minOf(score, 100),
        )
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

    // ----------------------------- Device Privacy Posture -----------------------------

    data class PostureItem(val label: String, val value: String, val warn: Boolean)

    fun readPosture(ctx: Context): List<PostureItem> {
        val cr = ctx.contentResolver
        val items = mutableListOf<PostureItem>()

        val dnsMode = runCatching { Settings.Global.getString(cr, "private_dns_mode") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "opportunistic (default)"
        val dnsHost = runCatching { Settings.Global.getString(cr, "private_dns_specifier") }.getOrNull().orEmpty()
        items += PostureItem(
            "Private DNS",
            if (dnsHost.isNotBlank()) "$dnsMode ($dnsHost)" else "$dnsMode, falls back to plaintext DNS",
            // Only strict mode ("hostname") guarantees encrypted DNS; opportunistic silently
            // downgrades to the network's plaintext resolver.
            dnsMode != "hostname",
        )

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
        )

        val adb = runCatching { Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1 }.getOrDefault(false)
        items += PostureItem("USB Debugging (ADB)", if (adb) "ENABLED" else "Off", adb)

        val devOpts = runCatching { Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 }.getOrDefault(false)
        items += PostureItem("Developer Options", if (devOpts) "Enabled" else "Off", false)

        val wifiScan = runCatching { Settings.Global.getInt(cr, "wifi_scan_always_enabled", 0) == 1 }.getOrDefault(false)
        items += PostureItem("Background Wi-Fi Scanning", if (wifiScan) "ENABLED (location tracking surface)" else "Off", wifiScan)

        val bleScan = runCatching { Settings.Global.getInt(cr, "ble_scan_always_enabled", 0) == 1 }.getOrDefault(false)
        items += PostureItem("Background BLE Scanning", if (bleScan) "ENABLED" else "Off", bleScan)

        items += PostureItem("App Network Isolation", "Kaeru Privacy holds ZERO INTERNET permission", false)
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
            if (cp in INVISIBLE_CODEPOINTS) {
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

    private fun runRoot(cmd: String, timeoutSec: Long = 15): Pair<Boolean, String> = runCatching {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        runCatching { p.outputStream.close() }
        val buf = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader().use { r ->
                    val chunk = CharArray(4096)
                    while (buf.length < 262_144) {
                        val n = r.read(chunk)
                        if (n <= 0) break
                        buf.append(chunk, 0, n)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            p.destroyForcibly()
            reader.join(500)
            return@runCatching false to (buf.toString().ifBlank { "Root command timed out" })
        }
        reader.join(1000)
        (p.exitValue() == 0) to buf.toString()
    }.getOrDefault(false to "")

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
