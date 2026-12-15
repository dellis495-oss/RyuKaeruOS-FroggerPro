// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Reads the class names (type_ids), string constants (string_ids), and native libraries
// (lib/*/*.so) inside an APK completely offline. Finds tracker SDKs even when they declare no
// manifest component, flags native tracker/ad .so binaries, and extracts cleartext HTTP endpoints,
// tracker domains, and hardcoded secret-like tokens directly from DEX bytecode.
// Read-only and offline: other apps' APKs under /data/app are world-readable.
package org.froggerpro.privacyaudit

import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile

object DexScanner {
    /** Skip absurdly large dex entries rather than risk running out of memory. */
    private const val MAX_DEX_BYTES = 96 * 1024 * 1024
    private val dexName = Regex("classes\\d*\\.dex")
    private val nativeLibPath = Regex("^lib/([^/]+)/([^/]+\\.so)$")
    private const val MAX_DESCRIPTOR_CHARS = 4096
    private const val MAX_STRING_CHARS = 512
    private const val MAX_URL_FINDINGS = 40
    private const val MAX_DOMAIN_FINDINGS = 40
    private const val MAX_SECRET_FINDINGS = 24

    data class NativeLibInfo(
        val name: String,
        val abis: List<String>,
        val trackerMatch: String? = null,
    )

    data class SecretFinding(
        val kind: String,
        val redacted: String,
    )

    data class DexStringFindings(
        val cleartextUrls: List<String> = emptyList(),
        val trackerDomains: List<String> = emptyList(),
        val suspiciousSecrets: List<SecretFinding> = emptyList(),
    )

    data class ApkCodeArtifacts(
        val trackers: Set<String> = emptySet(),
        val nativeLibs: List<NativeLibInfo> = emptyList(),
        val cleartextUrls: List<String> = emptyList(),
        val trackerDomains: List<String> = emptyList(),
        val suspiciousSecrets: List<SecretFinding> = emptyList(),
    )

    private val NATIVE_TRACKER_PREFIXES: List<Pair<String, String>> = listOf(
        "libappsflyer" to "AppsFlyer (Native)",
        "libadjust" to "Adjust (Native)",
        "libbugsnag" to "Bugsnag (Native)",
        "libcrashlytics" to "Google Crashlytics (Native)",
        "libfirebase" to "Google Firebase (Native)",
        "libflurry" to "Flurry Analytics (Native)",
        "libunityads" to "Unity Ads (Native)",
        "libapplovin" to "AppLovin (Native)",
        "libironsource" to "IronSource (Native)",
        "libpangle" to "ByteDance Pangle (Native)",
        "libbytedance" to "ByteDance SDK (Native)",
        "libttboringssl" to "ByteDance / TikTok Net (Native)",
        "libtiktok" to "TikTok SDK (Native)",
        "libsentry" to "Sentry (Native)",
        "libdatadog" to "Datadog (Native)",
        "libnewrelic" to "New Relic (Native)",
        "libdynatrace" to "Dynatrace (Native)",
        "libbraze" to "Braze (Native)",
        "libclevertap" to "CleverTap (Native)",
        "libkochava" to "Kochava (Native)",
        "libmbridge" to "Mintegral (Native)",
        "libvungle" to "Vungle/Liftoff (Native)",
        "libinmobi" to "InMobi (Native)",
        "libchartboost" to "Chartboost (Native)",
        "libtapjoy" to "Tapjoy (Native)",
        "libstartapp" to "Start.io (Native)",
        "libappmetrica" to "Yandex AppMetrica (Native)",
        "libyandex" to "Yandex SDK (Native)",
        "libumeng" to "Umeng Analytics (Native)",
        "libjpush" to "JPush / Aurora (Native)",
        "libjcore" to "JPush JCore (Native)",
        "libgetui" to "GeTui Push/Track (Native)",
        "libbaidu" to "Baidu SDK (Native)",
        "libamap" to "AMap / AutoNavi (Native)",
        "libbugly" to "Tencent Bugly (Native)",
        "libbranch" to "Branch.io (Native)",
        "libmixpanel" to "Mixpanel (Native)",
        "libamplitude" to "Amplitude (Native)",
        "libonesignal" to "OneSignal (Native)",
        "libsegment" to "Segment (Native)",
        "libsingular" to "Singular (Native)",
        "libtaboola" to "Taboola (Native)",
        "liboutbrain" to "Outbrain (Native)",
        "libcriteo" to "Criteo (Native)",
        "libairship" to "Airship (Native)",
        "libmoengage" to "MoEngage (Native)",
        "libpushwoosh" to "Pushwoosh (Native)",
        "libhms" to "Huawei HMS (Native)",
        "libfb_sqlite" to "Meta / Facebook (Native)",
        "libfacebook" to "Meta / Facebook (Native)",
    )

    private val TRACKER_DOMAIN_SUFFIXES: List<String> = listOf(
        "appsflyer.com",
        "appsflyersdk.com",
        "adjust.com",
        "branch.io",
        "app.link",
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "app-measurement.com",
        "crashlytics.com",
        "firebaseio.com",
        "graph.facebook.com",
        "analytics.facebook.com",
        "mixpanel.com",
        "amplitude.com",
        "segment.io",
        "segment.com",
        "flurry.com",
        "onesignal.com",
        "sentry.io",
        "bugsnag.com",
        "applovin.com",
        "unityads.unity3d.com",
        "ironsrc.com",
        "supersonicads.com",
        "vungle.com",
        "inmobi.com",
        "chartboost.com",
        "mbridge.com",
        "rayjump.com",
        "kochava.com",
        "singular.net",
        "clevertap-prod.com",
        "braze.com",
        "braze.eu",
        "appboy.com",
        "datadoghq.com",
        "newrelic.com",
        "dynatrace.com",
        "appmetrica.yandex.net",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "pubmatic.com",
        "openx.net",
        "rubiconproject.com",
        "adnxs.com",
        "pangle.io",
        "byteoversea.com",
        "ibytedtos.com",
        "tiktokv.com",
        "umeng.com",
        "jpush.cn",
    )

    private val IGNORED_HTTP_HOSTS = setOf(
        "schemas.android.com",
        "www.w3.org",
        "w3.org",
        "ns.adobe.com",
        "www.apache.org",
        "apache.org",
        "xml.org",
        "www.xml.org",
        "xmlpull.org",
        "purl.org",
        "java.sun.com",
        "jcp.org",
        "localhost",
        "127.0.0.1",
        "0.0.0.0",
        "example.com",
        "example.org",
        "example.net",
        "schemas.xmlsoap.org",
        "schemas.openxmlformats.org",
        "schemas.microsoft.com",
        "www.gnu.org",
        "creativecommons.org",
        "opensource.org",
    )

    private val RE_HTTP_URL = Regex("""^http://([A-Za-z0-9.-]+(?::\d{1,5})?)(/.*)?$""")
    private val RE_ANY_URL_HOST = Regex("""^https?://([A-Za-z0-9.-]+)(?::\d{1,5})?(/.*)?$""")
    private val RE_HOST_ONLY = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$""")
    private val RE_AWS_KEY = Regex("""\b(?:AKIA|ASIA|AGPA|AIDA|AROA)[A-Z0-9]{16}\b""")
    private val RE_GOOGLE_API_KEY = Regex("""\bAIza[0-9A-Za-z_-]{35}\b""")
    private val RE_FIREBASE_DB = Regex("""https?://[a-z0-9-]+\.firebaseio\.com\b""", RegexOption.IGNORE_CASE)
    private val RE_SLACK_TOKEN = Regex("""\bxox[baprs]-[0-9A-Za-z-]{10,48}\b""")
    private val RE_GITHUB_TOKEN = Regex("""\bgh[pousr]_[A-Za-z0-9_]{30,}\b""")
    private val RE_STRIPE_LIVE = Regex("""\bsk_live_[0-9A-Za-z]{20,}\b""")
    private val RE_PRIVATE_KEY_HEADER = Regex("""-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----""")

    /**
     * Returns the tracker names (values of [signatures]) whose package prefix matches a class
     * in any classes*.dex of the APKs at [apkPaths].
     */
    fun findTrackers(
        apkPaths: List<String>,
        signatures: List<Pair<String, String>>,
        isCancelled: () -> Boolean = { false },
    ): Set<String> {
        // Dex descriptors use slashes: "Lcom/appsflyer/AppsFlyerLib;".
        val prefixes = signatures.map { (sig, name) -> "L" + sig.trimEnd('.').replace('.', '/') to name }
        val targetCount = prefixes.map { it.second }.toSet().size
        val found = linkedSetOf<String>()
        for (path in apkPaths) {
            if (isCancelled() || Thread.currentThread().isInterrupted) return found
            if (!File(path).canRead()) continue
            runCatching {
                ZipFile(path).use { zip ->
                    val dexes = zip.entries().asSequence()
                        .filter { !it.isDirectory && dexName.matches(it.name) }
                    for (e in dexes) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) return found
                        if (e.size > MAX_DEX_BYTES) continue
                        val bytes = zip.getInputStream(e).use { readAll(it, e.size) } ?: continue
                        forEachTypeDescriptor(bytes) { desc ->
                            for ((p, name) in prefixes) {
                                if (name !in found && desc.startsWith(p) &&
                                    (desc.length == p.length || desc[p.length] == '/' || desc[p.length] == ';')
                                ) found += name
                            }
                        }
                        if (found.size == targetCount) return found
                    }
                }
            }
        }
        return found
    }

    /**
     * Quick offline native-library scan across [apkPaths]: lists native .so entries under lib/
     * without parsing DEX bytecode. Fast enough to run during batch installed-app scans.
     */
    fun scanNativeLibs(apkPaths: List<String>, isCancelled: () -> Boolean = { false }): List<NativeLibInfo> {
        val entries = mutableListOf<String>()
        for (path in apkPaths) {
            if (isCancelled() || Thread.currentThread().isInterrupted) break
            if (!File(path).canRead()) continue
            runCatching {
                ZipFile(path).use { zip ->
                    val enum = zip.entries()
                    while (enum.hasMoreElements()) {
                        val e = enum.nextElement()
                        if (!e.isDirectory && e.name.startsWith("lib/") && e.name.endsWith(".so")) {
                            entries += e.name
                        }
                    }
                }
            }
        }
        return scanNativeLibNames(entries)
    }

    /** Classifies APK zip entry names like `lib/arm64-v8a/libappsflyer.so`. Pure, for tests. */
    fun scanNativeLibNames(entryNames: Iterable<String>): List<NativeLibInfo> {
        val byName = linkedMapOf<String, LinkedHashSet<String>>()
        for (entry in entryNames) {
            val m = nativeLibPath.matchEntire(entry) ?: continue
            val abi = m.groupValues[1]
            val lib = m.groupValues[2]
            byName.getOrPut(lib) { linkedSetOf() } += abi
        }
        return byName.entries.map { (lib, abis) ->
            val lower = lib.lowercase(Locale.US)
            val match = NATIVE_TRACKER_PREFIXES.firstOrNull { (prefix, _) -> lower.startsWith(prefix) }?.second
            NativeLibInfo(
                name = lib,
                abis = abis.sorted(),
                trackerMatch = match,
            )
        }.sortedWith(compareByDescending<NativeLibInfo> { it.trackerMatch != null }.thenBy { it.name.lowercase(Locale.US) })
    }

    /**
     * Scans a sequence of DEX string constants for cleartext `http://` URLs (ignoring XML schemas
     * and loopback hosts), tracker/telemetry domains, and hardcoded secret-like tokens. Pure, for tests.
     */
    fun scanDexStrings(strings: Iterable<String>): DexStringFindings {
        val httpUrls = linkedSetOf<String>()
        val domains = linkedSetOf<String>()
        val secrets = linkedMapOf<String, SecretFinding>()
        for (raw in strings) {
            val s = raw.trim()
            if (s.length < 7 || s.length > MAX_STRING_CHARS) continue
            inspectStringCandidate(s, httpUrls, domains, secrets)
        }
        return DexStringFindings(
            cleartextUrls = httpUrls.toList().sorted(),
            trackerDomains = domains.toList().sorted(),
            suspiciousSecrets = secrets.values.toList(),
        )
    }

    private fun inspectStringCandidate(
        s: String,
        httpUrls: MutableSet<String>,
        domains: MutableSet<String>,
        secrets: MutableMap<String, SecretFinding>,
    ) {
        if (s.startsWith("http://", ignoreCase = true) && httpUrls.size < MAX_URL_FINDINGS) {
            val m = RE_HTTP_URL.matchEntire(s)
            if (m != null) {
                val hostPort = m.groupValues[1].lowercase(Locale.US)
                val host = hostPort.substringBefore(':')
                if ('.' in host && host !in IGNORED_HTTP_HOSTS && !host.endsWith(".local")) {
                    httpUrls += s.take(160)
                }
            }
        }
        if (domains.size < MAX_DOMAIN_FINDINGS) {
            val lower = s.lowercase(Locale.US)
            val host = when {
                lower.startsWith("http://") || lower.startsWith("https://") ->
                    RE_ANY_URL_HOST.matchEntire(lower)?.groupValues?.get(1)
                '.' in lower && ' ' !in lower && '/' !in lower && RE_HOST_ONLY.matches(lower) -> lower
                else -> null
            }
            if (host != null) {
                if (TRACKER_DOMAIN_SUFFIXES.any { suf -> host == suf || host.endsWith(".$suf") }) {
                    domains += host
                }
            }
        }
        if (secrets.size < MAX_SECRET_FINDINGS) {
            if ("AKIA" in s || "ASIA" in s || "AGPA" in s || "AIDA" in s || "AROA" in s) {
                RE_AWS_KEY.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("AWS:$v", SecretFinding("AWS Access Key", redactSecret(v)))
                }
            }
            if ("AIza" in s) {
                RE_GOOGLE_API_KEY.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("GAPI:$v", SecretFinding("Google API Key", redactSecret(v)))
                }
            }
            if ("firebaseio.com" in s.lowercase(Locale.US)) {
                RE_FIREBASE_DB.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("FBDB:${v.lowercase(Locale.US)}", SecretFinding("Firebase RTDB URL", v))
                }
            }
            if ("xox" in s) {
                RE_SLACK_TOKEN.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("SLACK:$v", SecretFinding("Slack Token", redactSecret(v)))
                }
            }
            if ("gh" in s && "_" in s) {
                RE_GITHUB_TOKEN.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("GH:$v", SecretFinding("GitHub Token", redactSecret(v)))
                }
            }
            if ("sk_live_" in s) {
                RE_STRIPE_LIVE.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("STRIPE:$v", SecretFinding("Stripe Live Key", redactSecret(v)))
                }
            }
            if ("PRIVATE KEY-----" in s) {
                RE_PRIVATE_KEY_HEADER.find(s)?.value?.let { v ->
                    secrets.putIfAbsent("PRIVKEY:$v", SecretFinding("Embedded Private Key", v))
                }
            }
        }
    }

    private fun redactSecret(raw: String): String {
        if (raw.length <= 10) return raw.take(3) + "…" + raw.takeLast(2)
        return raw.take(6) + "••••" + raw.takeLast(4)
    }

    /**
     * Full single-pass static APK artifact inspector: extracts DEX tracker SDKs, native `.so`
     * libraries (with tracker classification), cleartext `http://` endpoints, tracker/telemetry
     * domains, and hardcoded secret-like tokens directly from the APK(s) completely offline.
     */
    fun scanApkArtifacts(
        apkPaths: List<String>,
        signatures: List<Pair<String, String>>,
        isCancelled: () -> Boolean = { false },
    ): ApkCodeArtifacts {
        val prefixes = signatures.map { (sig, name) -> "L" + sig.trimEnd('.').replace('.', '/') to name }
        val foundTrackers = linkedSetOf<String>()
        val nativeEntries = mutableListOf<String>()
        val httpUrls = linkedSetOf<String>()
        val domains = linkedSetOf<String>()
        val secrets = linkedMapOf<String, SecretFinding>()

        for (path in apkPaths) {
            if (isCancelled() || Thread.currentThread().isInterrupted) break
            if (!File(path).canRead()) continue
            runCatching {
                ZipFile(path).use { zip ->
                    val enum = zip.entries()
                    while (enum.hasMoreElements()) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) break
                        val e = enum.nextElement()
                        if (e.isDirectory) continue
                        val name = e.name
                        if (name.startsWith("lib/") && name.endsWith(".so")) {
                            nativeEntries += name
                            continue
                        }
                        if (!dexName.matches(name) || e.size > MAX_DEX_BYTES) continue
                        val bytes = zip.getInputStream(e).use { readAll(it, e.size) } ?: continue
                        forEachTypeDescriptor(bytes) { desc ->
                            for ((p, tName) in prefixes) {
                                if (tName !in foundTrackers && desc.startsWith(p) &&
                                    (desc.length == p.length || desc[p.length] == '/' || desc[p.length] == ';')
                                ) foundTrackers += tName
                            }
                        }
                        forEachString(bytes, MAX_STRING_CHARS) { str ->
                            if (str.length >= 7) {
                                inspectStringCandidate(str.trim(), httpUrls, domains, secrets)
                            }
                        }
                    }
                }
            }
        }

        val nativeLibs = scanNativeLibNames(nativeEntries)
        return ApkCodeArtifacts(
            trackers = foundTrackers,
            nativeLibs = nativeLibs,
            cleartextUrls = httpUrls.toList().sorted(),
            trackerDomains = domains.toList().sorted(),
            suspiciousSecrets = secrets.values.toList(),
        )
    }

    private fun readAll(input: InputStream, size: Long): ByteArray? {
        if (size > MAX_DEX_BYTES) return null
        if (size >= 0) {
            val bytes = ByteArray(size.toInt())
            java.io.DataInputStream(input).readFully(bytes)
            return bytes.takeIf { input.read() == -1 }
        }
        val out = java.io.ByteArrayOutputStream(64 * 1024)
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            if (n > MAX_DEX_BYTES - total) return null
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun u32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    /**
     * Calls [block] with every type descriptor in the dex type_ids table, e.g.
     * "Lcom/example/Foo;". Descriptors are ASCII in practice; non-ASCII MUTF-8 bytes are kept
     * as Latin-1 chars, which never match a tracker prefix anyway. Exposed for tests.
     */
    fun forEachTypeDescriptor(dex: ByteArray, block: (String) -> Unit) {
        if (dex.size < 0x70) return
        val magic = String(dex, 0, 4, Charsets.US_ASCII)
        if (magic != "dex\n") return
        val stringIdsSize = u32(dex, 0x38)
        val stringIdsOff = u32(dex, 0x3C)
        val typeIdsSize = u32(dex, 0x40)
        val typeIdsOff = u32(dex, 0x44)
        if (typeIdsSize < 0 || typeIdsOff < 0 || typeIdsOff.toLong() + typeIdsSize * 4L > dex.size) return
        if (stringIdsSize < 0 || stringIdsOff < 0 || stringIdsOff.toLong() + stringIdsSize * 4L > dex.size) return
        val sb = StringBuilder(96)
        for (i in 0 until typeIdsSize) {
            val strIdx = u32(dex, typeIdsOff + i * 4)
            if (strIdx < 0 || strIdx >= stringIdsSize) continue
            var p = u32(dex, stringIdsOff + strIdx * 4)
            if (p < 0 || p >= dex.size) continue
            // Skip the ULEB128 utf16 length.
            while (p < dex.size && (dex[p].toInt() and 0x80) != 0) p++
            p++
            sb.setLength(0)
            while (p < dex.size && sb.length < MAX_DESCRIPTOR_CHARS) {
                val c = dex[p].toInt() and 0xFF
                if (c == 0) break
                sb.append(c.toChar())
                p++
            }
            if (p < dex.size && dex[p] == 0.toByte()) block(sb.toString())
        }
    }

    /**
     * Calls [block] with each ASCII/Latin-1 string up to [maxLen] chars in the DEX `string_ids`
     * table. Exposed for offline endpoint/URL/secret extraction and tests.
     */
    fun forEachString(dex: ByteArray, maxLen: Int = MAX_STRING_CHARS, block: (String) -> Unit) {
        if (dex.size < 0x70) return
        val magic = String(dex, 0, 4, Charsets.US_ASCII)
        if (magic != "dex\n") return
        val stringIdsSize = u32(dex, 0x38)
        val stringIdsOff = u32(dex, 0x3C)
        if (stringIdsSize < 0 || stringIdsOff < 0 || stringIdsOff.toLong() + stringIdsSize * 4L > dex.size) return
        val sb = StringBuilder(128)
        for (i in 0 until stringIdsSize) {
            var p = u32(dex, stringIdsOff + i * 4)
            if (p < 0 || p >= dex.size) continue
            // Skip ULEB128 utf16_size.
            while (p < dex.size && (dex[p].toInt() and 0x80) != 0) p++
            p++
            sb.setLength(0)
            var printable = true
            while (p < dex.size && sb.length < maxLen) {
                val c = dex[p].toInt() and 0xFF
                if (c == 0) break
                if (c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0D) {
                    printable = false
                    break
                }
                sb.append(c.toChar())
                p++
            }
            if (printable && p < dex.size && dex[p] == 0.toByte() && sb.isNotEmpty()) {
                block(sb.toString())
            }
        }
    }
}
