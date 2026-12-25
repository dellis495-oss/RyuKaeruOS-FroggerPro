// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SuiteRootAccessTest {
    @Test fun catalogCoversRootSuiteAndExcludesNonRootApps() {
        for (pkg in listOf(
            "org.froggerpro.ryuheart",
            "org.froggerpro.files",
            "org.froggerpro.dolphy",
            "org.froggerpro.privacyaudit",
            "org.froggerpro.assistant",
            "org.froggerpro.recon",
        )) {
            assertTrue("expected $pkg in allowlist", SuiteRootAccess.isKnownSuitePackage(pkg))
        }
        for (pkg in listOf(
            "org.froggerpro.camera",
            "org.froggerpro.qr",
            "org.froggerpro.keyboard",
            "org.froggerpro.osint",
            "org.froggerpro.launcher",
            "org.froggerpro.glyph",
            "com.evil.spoof",
        )) {
            assertFalse("did not expect $pkg in allowlist", SuiteRootAccess.isKnownSuitePackage(pkg))
        }
    }

    @Test fun parseAllowSuHandlesKernelSuJson() {
        assertTrue(SuiteRootAccess.parseAllowSu("""{"key":"org.froggerpro.files","allow_su": true}"""))
        assertFalse(SuiteRootAccess.parseAllowSu("""{"key":"org.froggerpro.files","allow_su": false}"""))
        assertFalse(SuiteRootAccess.parseAllowSu(""))
    }

    @Test fun buildProfileJsonEmitsValidAllowAndRevokePayloads() {
        val allowJson = SuiteRootAccess.buildProfileJson("org.froggerpro.files", 10107, true)
        assertTrue(allowJson.contains("\"key\": \"org.froggerpro.files\""))
        assertTrue(allowJson.contains("\"uid\": 10107"))
        assertTrue(allowJson.contains("\"allow_su\": true"))
        assertTrue(allowJson.contains("\"selinux_domain\": \"u:r:ksu:s0\""))

        val revokeJson = SuiteRootAccess.buildProfileJson("org.froggerpro.files", 10107, false)
        assertTrue(revokeJson.contains("\"allow_su\": false"))
        assertTrue(revokeJson.contains("\"umount_modules\": true"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildProfileJsonRejectsUnknownPackage() {
        SuiteRootAccess.buildProfileJson("com.example.untrusted", 10200, true)
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildProfileJsonRejectsNonPositiveUid() {
        SuiteRootAccess.buildProfileJson("org.froggerpro.files", 0, true)
    }
}
