// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AddonRulesTest {
    @Test fun handoffRoundTripAndExpiry() {
        val json = AddonRules.buildHandoffJson("url", "https://example.org/a?b=\"1\"", nowSec = 1000L, ttlSec = 300L, origin = "android")
        val ok = AddonRules.parseHandoffJson(json, nowSec = 1200L)
        assertNotNull(ok)
        assertEquals("url", ok!!.kind)
        assertEquals("https://example.org/a?b=\"1\"", ok.text)
        assertNull(AddonRules.parseHandoffJson(json, nowSec = 1301L))
    }

    @Test fun handoffRejectsBadKind() {
        assertTrue(runCatching { AddonRules.buildHandoffJson("exec", "id", 1000L) }.isFailure)
    }

    @Test fun bootIntentEnforcesAllowlistsAndHmac() {
        val key = ByteArray(32) { it.toByte() }
        val json = AddonRules.buildBootIntentJson("linux", "dark", "osint", 1000L, key, nonce = "ab".repeat(16))
        assertTrue(json.contains("\"target_os\":\"linux\""))
        assertTrue(json.contains("\"posture\":\"dark\""))
        assertTrue(json.contains("\"app\":\"osint\""))
        assertTrue(json.contains("\"hmac\":\""))
        assertTrue(runCatching { AddonRules.buildBootIntentJson("linux", "pwned", null, 1000L, key) }.isFailure)
        assertTrue(runCatching { AddonRules.buildBootIntentJson("linux", null, "sh -c id", 1000L, key) }.isFailure)
        assertTrue(runCatching { AddonRules.buildBootIntentJson("linux", null, "kaeru-osint", 1000L, key) }.isFailure)
    }

    @Test fun usbGadgetValidation() {
        assertNull(AddonRules.validateUsbGadgetArgs("lockdown"))
        assertNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/local/tmp/live.iso"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/../evil.iso"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/local/tmp/file.bin"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("badmode"))
    }

    @Test fun doctorSummaryDetectsTamper() {
        val s = AddonRules.parseDoctorOutput("PASS OTA guard\nWARN USB debug on\nFAIL Boot digest TAMPER mismatch\n")
        assertEquals(1, s.passCount)
        assertEquals(1, s.warnCount)
        assertEquals(1, s.failCount)
        assertTrue(s.tamperDetected)
    }
}
