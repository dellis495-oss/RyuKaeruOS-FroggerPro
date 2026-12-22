// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class PrivacyToolsTest {

    /** Builds a minimal valid DEX with both type descriptors and extra string constants. */
    private fun fakeDexWithStrings(types: List<String>, extraStrings: List<String>): ByteArray {
        val allStrings = types + extraStrings
        val sCount = allStrings.size
        val tCount = types.size
        val stringIdsOff = 0x70
        val typeIdsOff = stringIdsOff + sCount * 4
        val dataOff = typeIdsOff + tCount * 4
        val data = java.io.ByteArrayOutputStream()
        val offsets = IntArray(sCount)
        allStrings.forEachIndexed { i, str ->
            offsets[i] = dataOff + data.size()
            val bytes = str.toByteArray(Charsets.US_ASCII)
            // Encode ULEB128 length (supports strings >= 128 bytes too).
            var v = bytes.size
            while (v >= 0x80) {
                data.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            data.write(v)
            data.write(bytes)
            data.write(0)
        }
        val buf = ByteBuffer.allocate(dataOff + data.size()).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("dex\n035\u0000".toByteArray(Charsets.US_ASCII))
        buf.putInt(0x38, sCount)
        buf.putInt(0x3C, stringIdsOff)
        buf.putInt(0x40, tCount)
        buf.putInt(0x44, typeIdsOff)
        for (i in 0 until sCount) buf.putInt(stringIdsOff + i * 4, offsets[i])
        for (i in 0 until tCount) buf.putInt(typeIdsOff + i * 4, i)
        buf.position(dataOff)
        buf.put(data.toByteArray())
        return buf.array()
    }

    @Test fun riskPoliciesWeightThreatModelsDifferently() {
        val trackerApp = PrivacyAuditEngine.AppAudit(
            label = "AdApp",
            pkg = "com.example.adapp",
            isSystem = false,
            hasInternet = true,
            trackers = listOf("AppsFlyer", "Meta Audience Network"),
            grantedSensitivePerms = emptyList(),
            unprotectedExported = 0,
            flags = emptyList(),
            targetSdk = 34,
            certSha256 = "abcd",
            riskScore = 40,
            nativeTrackers = listOf("AppsFlyer (Native)"),
        )
        val surfaceApp = PrivacyAuditEngine.AppAudit(
            label = "LegacyDebug",
            pkg = "com.example.legacy",
            isSystem = false,
            hasInternet = false,
            trackers = emptyList(),
            grantedSensitivePerms = emptyList(),
            unprotectedExported = 6,
            flags = listOf("debuggable", "cleartext"),
            targetSdk = 28,
            certSha256 = "1234",
            riskScore = 50,
            isSideloaded = true,
        )
        val permApp = PrivacyAuditEngine.AppAudit(
            label = "PermHeavy",
            pkg = "com.example.permheavy",
            isSystem = false,
            hasInternet = true,
            trackers = emptyList(),
            grantedSensitivePerms = listOf("Camera", "Microphone", "Precise Location", "Read Contacts"),
            unprotectedExported = 0,
            flags = emptyList(),
            targetSdk = 34,
            certSha256 = "5678",
            riskScore = 42,
        )

        val strictScore = PrivacyAuditEngine.scoreApp(trackerApp, PrivacyAuditEngine.RiskPolicy.STRICT_ANTI_TRACKER)
        val balancedScore = PrivacyAuditEngine.scoreApp(trackerApp, PrivacyAuditEngine.RiskPolicy.BALANCED)
        assertTrue("Strict Anti-Tracker should penalize trackers more ($strictScore vs $balancedScore)", strictScore > balancedScore)

        val surfaceScore = PrivacyAuditEngine.scoreApp(surfaceApp, PrivacyAuditEngine.RiskPolicy.ATTACK_SURFACE)
        val surfaceBalanced = PrivacyAuditEngine.scoreApp(surfaceApp, PrivacyAuditEngine.RiskPolicy.BALANCED)
        assertTrue("Attack Surface should score higher on debug/cleartext/exported/oldSDK", surfaceScore > surfaceBalanced)

        val permScore = PrivacyAuditEngine.scoreApp(permApp, PrivacyAuditEngine.RiskPolicy.PERMISSIONS_HEAVY)
        val permBalanced = PrivacyAuditEngine.scoreApp(permApp, PrivacyAuditEngine.RiskPolicy.BALANCED)
        assertTrue("Permissions Heavy should score higher on granted perms + INTERNET", permScore > permBalanced)
    }

    @Test fun installerProvenanceClassification() {
        assertEquals("Google Play" to false, PrivacyAuditEngine.classifyInstaller("com.android.vending", false))
        assertEquals("F-Droid" to false, PrivacyAuditEngine.classifyInstaller("org.fdroid.fdroid", false))
        assertEquals("Sideloaded (ADB)" to true, PrivacyAuditEngine.classifyInstaller("com.android.shell", false))
        assertEquals("System / Preinstalled" to false, PrivacyAuditEngine.classifyInstaller(null, true))
        assertEquals("Sideloaded (Unknown / Local)" to true, PrivacyAuditEngine.classifyInstaller(null, false))
    }

    @Test fun nativeSoTrackerDetection() {
        val libs = DexScanner.scanNativeLibNames(
            listOf(
                "lib/arm64-v8a/libappsflyer.so",
                "lib/armeabi-v7a/libappsflyer.so",
                "lib/arm64-v8a/libcrashlytics.so",
                "lib/arm64-v8a/libsqlite_custom.so",
                "assets/ignored.so",
            ),
        )
        assertEquals(3, libs.size)
        val af = libs.first { it.name == "libappsflyer.so" }
        assertEquals(listOf("arm64-v8a", "armeabi-v7a"), af.abis)
        assertNotNull(af.trackerMatch)
        val sqlite = libs.first { it.name == "libsqlite_custom.so" }
        assertEquals(null, sqlite.trackerMatch)
    }

    @Test fun dexStringAndApkArtifactExtraction() {
        val apk = Files.createTempFile("artifacts", ".apk").toFile()
        try {
            val dex = fakeDexWithStrings(
                types = listOf("Lcom/appsflyer/AppsFlyerLib;"),
                extraStrings = listOf(
                    "http://insecure-telemetry.example.org/upload",
                    "http://schemas.android.com/apk/res/android",
                    "https://events.appsflyer.com/v2/track",
                    "AKIAIOSFODNN7EXAMPLE",
                    "https://my-app-prod.firebaseio.com/users.json",
                ),
            )
            ZipOutputStream(apk.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("classes.dex"))
                z.write(dex)
                z.putNextEntry(ZipEntry("lib/arm64-v8a/libadjust_sdk.so"))
                z.write(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            }
            val art = DexScanner.scanApkArtifacts(listOf(apk.path), PrivacyAuditEngine.TRACKER_SIGNATURES)
            assertTrue("AppsFlyer" in art.trackers)
            assertTrue(art.cleartextUrls.any { it.contains("insecure-telemetry.example.org") })
            assertFalse(art.cleartextUrls.any { it.contains("schemas.android.com") })
            assertTrue("events.appsflyer.com" in art.trackerDomains)
            assertTrue(art.suspiciousSecrets.any { it.kind == "AWS Access Key" })
            assertTrue(art.suspiciousSecrets.any { it.kind == "Firebase RTDB URL" })
            assertTrue(art.nativeLibs.any { it.name == "libadjust_sdk.so" && it.trackerMatch != null })
        } finally {
            apk.delete()
        }
    }

    @Test fun auditSnapshotRoundTripAndDiffing() {
        val baseApps = listOf(
            PrivacyAuditEngine.AppAudit("Alpha", "com.a", false, true, listOf("Sentry"), listOf("Camera"), 0, emptyList(), 34, "aaaa", 28, versionCode = 10L),
            PrivacyAuditEngine.AppAudit("Beta", "com.b", false, false, emptyList(), emptyList(), 0, emptyList(), 34, "bbbb", 0, versionCode = 1L),
        )
        val snap = PrivacyAuditEngine.snapshotFromApps(baseApps, timestampMs = 1700000000000L)
        val parsed = PrivacyAuditEngine.parseSnapshot(PrivacyAuditEngine.serializeSnapshot(snap))
        assertNotNull(parsed)
        assertEquals(2, parsed!!.entries.size)

        val currentApps = listOf(
            // Alpha gained a tracker, a permission, version bump, and higher risk
            PrivacyAuditEngine.AppAudit("Alpha", "com.a", false, true, listOf("AppsFlyer", "Sentry"), listOf("Camera", "Microphone"), 0, emptyList(), 34, "aaaa", 56, versionCode = 11L),
            // Beta removed, Gamma newly installed
            PrivacyAuditEngine.AppAudit("Gamma", "com.c", false, true, listOf("Mixpanel"), emptyList(), 0, emptyList(), 34, "cccc", 20, versionCode = 3L),
        )
        val diff = PrivacyAuditEngine.diffSnapshot(parsed, currentApps)
        assertEquals(1, diff.newApps.size)
        assertEquals("com.c", diff.newApps[0].pkg)
        assertEquals(1, diff.removedApps.size)
        assertEquals("com.b", diff.removedApps[0].pkg)
        assertEquals(1, diff.changedApps.size)
        assertEquals(listOf("AppsFlyer"), diff.changedApps[0].addedTrackers)
        assertEquals(listOf("Microphone"), diff.changedApps[0].addedPerms)
        assertTrue(diff.changedApps[0].versionChanged)
    }

    @Test fun posturePureHelpersWork() {
        val pkgs = PrivacyAuditEngine.parseColonComponentPackages("com.spy.a/.Svc:org.good.b/org.good.b.MySvc:com.spy.a/.Svc2")
        assertEquals(listOf("com.spy.a", "org.good.b"), pkgs)

        val now = LocalDate.of(2026, 6, 1).toEpochDay()
        val (freshAge, freshWarn) = PrivacyAuditEngine.evaluateSecurityPatchAge("2026-05-05", now)
        assertEquals(27L, freshAge)
        assertFalse(freshWarn)
        val (staleAge, staleWarn) = PrivacyAuditEngine.evaluateSecurityPatchAge("2025-11-05", now)
        assertTrue((staleAge ?: 0L) > 90L)
        assertTrue(staleWarn)

        assertFalse(PrivacyAuditEngine.classifyVerifiedBoot("green").second)
        assertTrue(PrivacyAuditEngine.classifyVerifiedBoot("orange").second)
        assertTrue(PrivacyAuditEngine.classifyVerifiedBoot("red").second)
    }

    @Test fun urlTrackerScrubberAndUnwrapper() {
        // SafeLinks unwrap + UTM/fbclid stripping while keeping legitimate query params
        val safeLink = "https://nam01.safelinks.protection.outlook.com/?url=https%3A%2F%2Fexample.org%2Farticle%3Fid%3D42%26utm_source%3Dnewsletter%26fbclid%3Dabc123&data=05"
        val res = PrivacyTools.cleanUrl(safeLink, PrivacyTools.UrlCleanMode.STANDARD)
        assertEquals("Microsoft SafeLinks", res.unwrappedFrom)
        assertEquals("https://example.org/article?id=42", res.cleaned)
        assertTrue("utm_source" in res.removedParams)
        assertTrue("fbclid" in res.removedParams)

        // Aggressive mode strips ref / tag
        val agg = PrivacyTools.cleanUrl("https://shop.example.org/item?id=7&ref=nav&tag=aff-20", PrivacyTools.UrlCleanMode.AGGRESSIVE)
        assertEquals("https://shop.example.org/item?id=7", agg.cleaned)

        // Strip All removes all query parameters
        val stripped = PrivacyTools.cleanUrl("https://example.org/page?a=1&b=2", PrivacyTools.UrlCleanMode.STRIP_ALL)
        assertEquals("https://example.org/page", stripped.cleaned)

        // Google redirect unwrap
        val gRes = PrivacyTools.cleanUrl("https://www.google.com/url?q=https%3A%2F%2Ffsf.org%2F%3Fgclid%3D999&sa=U", PrivacyTools.UrlCleanMode.STANDARD)
        assertEquals("Google Redirect", gRes.unwrappedFrom)
        assertEquals("https://fsf.org/", gRes.cleaned)

        // Punycode & cleartext http warning
        val puny = PrivacyTools.cleanUrl("http://xn--pple-43d.com/login", PrivacyTools.UrlCleanMode.STANDARD)
        assertTrue(puny.punycodeWarning)
        assertTrue(puny.homographWarning)
        assertTrue(puny.isCleartextHttp)
    }

    @Test fun secretStudioGenerators() {
        val (pw, bits) = PrivacyTools.generateCustomPassword(
            PrivacyTools.PasswordOptions(length = 24, useLower = true, useUpper = true, useDigits = true, useSymbols = false, excludeAmbiguous = true),
        )
        assertEquals(24, pw.length)
        assertTrue(bits > 100.0)
        assertFalse(pw.any { it in setOf('0', 'O', 'o', '1', 'l', 'I', '|') })

        val (phrase, pBits) = PrivacyTools.generateCustomPassphrase(
            PrivacyTools.PassphraseOptions(words = 5, separator = "_", capitalize = true, appendDigit = true),
            listOf("anchor", "beacon", "cipher", "falcon", "granite", "lotus", "quartz", "zephyr"),
        )
        val parts = phrase.split('_')
        assertEquals(5, parts.size)
        assertTrue(parts.all { it[0].isUpperCase() })
        assertTrue(phrase.any { it.isDigit() })
        assertTrue(pBits > 15.0)

        val (hex128, h128Bits) = PrivacyTools.generateHexToken(128)
        assertEquals(32, hex128.length)
        assertEquals(128.0, h128Bits, 0.01)

        val (b64, b64Bits) = PrivacyTools.generateBase64UrlSecret(32)
        assertFalse('=' in b64)
        assertEquals(256.0, b64Bits, 0.01)

        val (uuid, uBits) = PrivacyTools.generateUuidV4()
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(uuid))
        assertEquals(122.0, uBits, 0.01)
    }

    @Test fun offlinePasswordAuditorDetectsPatterns() {
        val weak = PrivacyTools.auditPassword("P@ssw0rd2024qwerty")
        assertTrue(weak.warnings.any { it.contains("Keyboard walk", true) })
        assertTrue(weak.warnings.any { it.contains("year", true) })
        assertTrue(weak.warnings.any { it.contains("weak word", true) })
        assertTrue(weak.effectiveEntropyBits < weak.rawEntropyBits)

        val strong = PrivacyTools.auditPassword("k9#Vx!mP2\$qL8@nR4%tZ7^wB")
        assertTrue(strong.warnings.isEmpty())
        assertTrue(strong.effectiveEntropyBits > 100.0)
        assertEquals(4, strong.tierIndex)
    }

    @Test fun deepUnicodeTrojanSourceTagStegoAndHomoglyphs() {
        // Hidden Tag watermark spelling "SECRET" (U+E0053 etc.) + RLO U+202E + ZWSP U+200B + Cyrillic 'а' U+0430
        val tagPayload = "SECRET".map { Character.toChars(0xE0000 + it.code).concatToString() }.joinToString("")
        val poisoned = "p\u0430ypal.com\u202E\u200B$tagPayload"
        val report = PrivacyTools.inspectUnicodeDeep(poisoned)

        assertEquals(1, report.trojanBidiCount)
        assertEquals(6, report.tagStegoCount)
        assertEquals("SECRET", report.hiddenTagPayload)
        assertEquals(1, report.zeroWidthCount)
        assertEquals(1, report.homoglyphCount)
        assertTrue(report.mixedScriptWarning)
        assertEquals("p\u0430ypal.com", report.cleaned)
        assertEquals("paypal.com", report.deconfusable)
    }

    @Test fun appControlComponentSafetyAndAppOpsParser() {
        assertTrue(AppControlEngine.isSafeComponentName("com.example.app", "com.example.app.MySvc\$Inner"))
        assertFalse(AppControlEngine.isSafeComponentName("com.example;rm -rf /", "com.example.Svc"))
        assertFalse(AppControlEngine.isSafeComponentName("com.example.app", "../evil"))
        assertTrue(AppControlEngine.isTrackerComponentName("com.google.android.gms.measurement.AppMeasurementReceiver"))
        assertTrue(AppControlEngine.isTrackerComponentName("com.appsflyer.SingleInstallBroadcastReceiver"))
        assertFalse(AppControlEngine.isTrackerComponentName("org.froggerpro.files.MainActivity"))

        val ops = AppControlEngine.parseAppOpsOutput(
            "Uid mode: COARSE_LOCATION: ignore\nREAD_CLIPBOARD: ignore; time=+2m ago\nWAKE_LOCK: allow; duration=+1s\nRUN_IN_BACKGROUND: deny\n",
        )
        assertEquals("ignore", ops["COARSE_LOCATION"])
        assertEquals("ignore", ops["READ_CLIPBOARD"])
        assertEquals("allow", ops["WAKE_LOCK"])
        assertEquals("deny", ops["RUN_IN_BACKGROUND"])
    }
}
