// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun clipValidationRoundTripExpiryAndHmac() {
        assertNull(AddonRules.validateClipSlot("default"))
        assertNull(AddonRules.validateClipSlot("work_01-a"))
        assertNotNull(AddonRules.validateClipSlot("../evil"))
        assertNotNull(AddonRules.validateClipSlot("a/b"))
        assertNotNull(AddonRules.validateClipSlot(".hidden"))
        assertNotNull(AddonRules.validateClipSlot(""))

        val keyHex = "aa".repeat(32)
        val keyBytes = keyHex.toByteArray(Charsets.UTF_8)
        val secret = "s3cr3t-token\nline2"
        val b64 = Base64.getEncoder().encodeToString(secret.toByteArray(Charsets.UTF_8))
        val nonce = "0123456789abcdef0123456789abcdef"
        val mac = AddonRules.computeClipHmac(keyBytes, "1|linux|tok|1|1000|120|$nonce|$b64")
        val json = """{"v":1,"origin":"linux","label":"tok","once":true,"created_at":1000,"ttl_sec":120,"nonce":"$nonce","data_b64":"$b64","hmac":"$mac"}"""

        val ok = AddonRules.parseClipJson(json, nowSec = 1050L, hmacKeyHex = keyBytes)
        assertNotNull(ok)
        assertEquals(secret, ok!!.text)
        assertEquals("linux", ok.origin)
        assertTrue(ok.once)

        // Expired
        assertNull(AddonRules.parseClipJson(json, nowSec = 1121L, hmacKeyHex = keyBytes))
        // Wrong key / HMAC mismatch
        assertNull(AddonRules.parseClipJson(json, nowSec = 1050L, hmacKeyHex = "bb".repeat(32).toByteArray(Charsets.UTF_8)))
        // Tampered data
        val tampered = json.replace(b64, Base64.getEncoder().encodeToString("evil".toByteArray(Charsets.UTF_8)))
        assertNull(AddonRules.parseClipJson(tampered, nowSec = 1050L, hmacKeyHex = keyBytes))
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

    @Test fun yubiKeyStatusAndEnrollValidation() {
        val st = AddonRules.parseYubiKeyStatus(
            "present=1\ncount=1\nenrolled=1\ntarget=ryu-shared\nserial=12345678\nslot=2\nmode=hmac-sha1-composite\nallow_usb=1\nlock_on_remove=0\nchallenge_set=1\n"
        )
        assertTrue(st.present)
        assertEquals(1, st.count)
        assertTrue(st.enrolled)
        assertEquals("ryu-shared", st.target)
        assertEquals("12345678", st.serial)
        assertEquals("2", st.slot)
        assertTrue(st.allowUsb)
        assertFalse(st.lockOnRemove)
        assertTrue(st.challengeSet)

        assertNull(AddonRules.validateYubiKeyEnrollArgs("ryu-shared", "12345678", "2", "", "hmac-sha1-composite"))
        assertNull(AddonRules.validateYubiKeyEnrollArgs("vault:ops_1", "999", "1", "a0".repeat(32), "hmac-sha1-only"))
        assertNotNull(AddonRules.validateYubiKeyEnrollArgs("vault:../bad", "123", "2"))
        assertNotNull(AddonRules.validateYubiKeyEnrollArgs("ryu-shared", "abc", "2"))
        assertNotNull(AddonRules.validateYubiKeyEnrollArgs("ryu-shared", "123", "3"))
        assertNotNull(AddonRules.validateYubiKeyEnrollArgs("ryu-shared", "123", "2", "deadbeef"))
        assertNotNull(AddonRules.validateYubiKeyEnrollArgs("ryu-shared", "123", "2", "", "plain"))
    }

    @Test fun usbGadgetValidationAndStatus() {
        assertNull(AddonRules.validateUsbGadgetArgs("lockdown"))
        assertNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/local/tmp/live.iso"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/../evil.iso"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("mass-storage-ro", "/data/local/tmp/file.bin"))
        assertNotNull(AddonRules.validateUsbGadgetArgs("badmode"))

        val gs = AddonRules.parseUsbGadgetStatus("gadget=ok\nudc=a600000.dwc3\nfuncs=ncm.gs6\nsys_usb_config=none\n")
        assertTrue(gs.available)
        assertEquals("ncm", gs.activeProfileLabel)
        val unavail = AddonRules.parseUsbGadgetStatus("gadget=unavailable\n")
        assertFalse(unavail.available)
        assertEquals("unavailable", unavail.activeProfileLabel)
    }

    @Test fun doctorSummaryDetectsTamperAndKeyValueAndJson() {
        val s = AddonRules.parseDoctorOutput("PASS OTA guard\nWARN USB debug on\nFAIL Boot digest TAMPER mismatch\n")
        assertEquals(1, s.passCount)
        assertEquals(1, s.warnCount)
        assertEquals(1, s.failCount)
        assertTrue(s.tamperDetected)
        assertEquals("TAMPER", s.statusLevel)

        val kvOk = AddonRules.parseDoctorOutput(
            "selinux=Enforcing\nposture=hardened\nguard=hardened\nota_guard=ok\nslotb_luks=luks2\nryu_shared=unlocked\nverified_boot=green\ntripwire=ok\n"
        )
        assertEquals("OK", kvOk.statusLevel)
        assertEquals(0, kvOk.failCount)
        assertEquals(0, kvOk.warnCount)
        assertFalse(kvOk.tamperDetected)
        assertTrue(kvOk.passCount >= 5)

        val jsonWarn = AddonRules.parseDoctorOutput(
            """{"selinux":"Enforcing","ota_guard":"ok","slotb_luks":"luks2","ryu_shared":"locked","verified_boot":"orange","tripwire":"no_baseline","tamper":false}"""
        )
        assertEquals("WARN", jsonWarn.statusLevel)
        assertFalse(jsonWarn.tamperDetected)

        val jsonTamper = AddonRules.parseDoctorOutput(
            """{"selinux":"Enforcing","ota_guard":"ok","slotb_luks":"luks2","ryu_shared":"locked","verified_boot":"green","tripwire":"tamper","tripwire_detail":"boot_a:changed","tamper":true}"""
        )
        assertEquals("TAMPER", jsonTamper.statusLevel)
        assertTrue(jsonTamper.tamperDetected)
    }

    @Test fun panicStatusParsing() {
        val ok = AddonRules.parsePanicStatus("kaeru-panic dry-run: OK\nmode=dry-run\n", exitCode = 0)
        assertTrue(ok.available)
        assertEquals("DRY-RUN OK", ok.stateLabel)
        assertEquals("OK", ok.level)
        assertEquals(true, ok.dryRunPassed)

        val fail = AddonRules.parsePanicStatus("ERROR: vault close failed during dry-run\n", exitCode = 1)
        assertEquals("DRY-RUN FAIL", fail.stateLabel)
        assertEquals("FAIL", fail.level)
        assertEquals(false, fail.dryRunPassed)

        // Without the vault tool, panic cannot lock the vaults.
        assertEquals("WARN", AddonRules.parsePanicStatus("panic_ready=1\nvault_bin_present=0\n").level)
        assertEquals("OK", AddonRules.parsePanicStatus("panic_ready=1\nvault_bin_present=1\nryu_shared_bin_present=1\n").level)

        val missing = AddonRules.parsePanicStatus("kaeru-panic not installed", exitCode = 127)
        assertFalse(missing.available)
        assertEquals("UNKNOWN", missing.level)
    }

    @Test fun backupValidationListAndVerify() {
        assertNull(AddonRules.validateBackupApp("kaeru-pass"))
        assertNull(AddonRules.validateBackupApp("vault"))
        assertNotNull(AddonRules.validateBackupApp("kaeru-evil"))
        assertNotNull(AddonRules.validateBackupApp("../etc"))

        assertNull(AddonRules.validateBackupId("20261230T164000Z-a1b2c3d4"))
        assertNotNull(AddonRules.validateBackupId("../evil"))
        assertNotNull(AddonRules.validateBackupId("a..b"))
        assertNotNull(AddonRules.validateBackupId(""))

        assertEquals(5, AddonRules.validateBackupKeep("5"))
        assertNull(AddonRules.validateBackupKeep("0"))
        assertNull(AddonRules.validateBackupKeep("1001"))
        assertNull(AddonRules.validateBackupKeep("abc"))

        assertNull(AddonRules.validateBackupSourcePath("/data/local/tmp/pass.kpv2"))
        assertNotNull(AddonRules.validateBackupSourcePath("relative.kpv2"))
        assertNotNull(AddonRules.validateBackupSourcePath("/data/../evil.kpv2"))

        val sha = "aa".repeat(32)
        val mac = "bb".repeat(32)
        val listOut = """
            {"v":1,"app":"kaeru-pass","id":"s-1","file":"s-1.bak","origin":"android","created_at":"2026-12-30T00:01:00Z","created_epoch":1000,"bytes":42,"sha256":"$sha","hmac":"$mac"}
            {"v":1,"app":"kaeru-pass","id":"s-2","file":"s-2.bak","origin":"linux","created_at":"2026-12-30T00:02:00Z","created_epoch":2000,"bytes":99,"sha256":"$sha","hmac":"$mac"}
        """.trimIndent()
        val parsed = AddonRules.parseBackupList(listOut)
        assertEquals(2, parsed.size)
        // Newest first
        assertEquals("s-2", parsed[0].id)
        assertEquals("s-1", parsed[1].id)

        val ok = AddonRules.parseBackupVerify("OK app=kaeru-pass id=s-1 bytes=42\nchecked=1 ok=1 failed=0\n", exitCode = 0)
        assertEquals("OK", ok.statusLevel)
        assertEquals(1, ok.okCount)
        assertEquals(0, ok.failCount)

        val fail = AddonRules.parseBackupVerify("FAIL app=kaeru-pass id=s-1 reason=sha256_mismatch\nchecked=1 ok=0 failed=1\n", exitCode = 1)
        assertEquals("FAIL", fail.statusLevel)
        assertEquals(1, fail.failCount)

        val empty = AddonRules.parseBackupVerify("checked=0 ok=0 failed=0\n", exitCode = 0)
        assertEquals("EMPTY", empty.statusLevel)

        val failExit = AddonRules.parseBackupVerify("ERROR: missing key\n", exitCode = 1)
        assertEquals("FAIL", failExit.statusLevel)
    }

    @Test fun usbLinuxKitsAndDeviceReadiness() {
        assertNull(AddonRules.validateUsbKitPath("/mnt/media_rw/USB1/KaeruOS/field-kit-nethunter"))
        assertNotNull(AddonRules.validateUsbKitPath("relative/kit"))
        assertNotNull(AddonRules.validateUsbKitPath("/mnt/../evil"))

        val kits = AddonRules.parseUsbLinuxKits(
            "KIT|20261230-nh|nethunter|ryu_linux|/mnt/media_rw/USB1/KaeruOS/field-kit-nh\n" +
                "KIT|bad|arch|super|/mnt/media_rw/USB1/KaeruOS/bad\n" +
                "KIT|trav|arch|ryu_linux|/mnt/../evil\n"
        )
        assertEquals(1, kits.size)
        assertEquals("20261230-nh", kits[0].kitId)
        assertEquals("nethunter", kits[0].distro)

        val unchecked = AddonRules.computeDeviceReadiness(null, null, null, null)
        assertEquals("UNCHECKED", unchecked.overallLevel)
        assertEquals(0, unchecked.checkedCount)
        assertEquals(4, unchecked.totalCount)

        val docOk = AddonRules.parseDoctorOutput("selinux=Enforcing\nota_guard=ok\nslotb_luks=luks2\nryu_shared=locked\nverified_boot=green\ntripwire=ok\n")
        val dmOk = AddonRules.parsePanicStatus("deadman=OK armed=1\n", exitCode = 0)
        val bkOk = AddonRules.parseBackupVerify("OK app=kaeru-pass id=s1 bytes=10\nchecked=1 ok=1 failed=0\n", exitCode = 0)
        val allGreen = AddonRules.computeDeviceReadiness(docOk, dmOk, bkOk, """{"format":"KPA1","score":92}""")
        assertEquals("OK", allGreen.overallLevel)
        assertEquals(4, allGreen.checkedCount)

        val partial = AddonRules.computeDeviceReadiness(docOk, null, bkOk, null)
        assertEquals("WARN", partial.overallLevel)
        assertEquals(2, partial.checkedCount)

        val failed = AddonRules.computeDeviceReadiness(docOk, dmOk, bkOk, """{"score":35}""")
        assertEquals("FAIL", failed.overallLevel)
    }

    @Test fun usbVaultBackupValidationAndParsing() {
        assertNull(AddonRules.validateBackupLabel(""))
        assertNull(AddonRules.validateBackupLabel("field-2026-12-31"))
        assertNotNull(AddonRules.validateBackupLabel("../escape"))
        assertNotNull(AddonRules.validateBackupLabel("bad label"))

        val list = AddonRules.parseUsbBackupList(
            "BACKUP|field-01|3|2026-12-31T10:00:00Z|/mnt/media_rw/USB drive/KaeruOS/vault-backups/field-01\n" +
                "BACKUP|../bad|1|2026-12-31T10:00:00Z|/mnt/media_rw/USB/bad\n" +
                "BACKUP|trav|1|2026-12-31T10:00:00Z|/mnt/../evil\n"
        )
        assertEquals(1, list.size)
        assertEquals("field-01", list[0].label)
        assertEquals(3, list[0].snapshotCount)
        assertEquals("/mnt/media_rw/USB drive/KaeruOS/vault-backups/field-01", list[0].dir)
    }
}
