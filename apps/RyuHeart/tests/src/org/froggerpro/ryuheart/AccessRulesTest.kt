// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessRulesTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)

    @Test fun nobodyIsAllowedUnasked() = assertNull(AccessGrants().decide(10100, mapOf("x.y" to a)))

    @Test fun answerSurvivesARestart() {
        val g = AccessGrants()
        assertTrue(g.set(10100, mapOf("x.y" to a), true))
        assertTrue(g.set(1010101, mapOf("x.z" to b), false))
        val read = AccessGrants.parse(g.serialize())
        assertEquals(true, read.decide(10100, mapOf("x.y" to a)))
        assertEquals(false, read.decide(1010101, mapOf("x.z" to b)))
        assertEquals(g.serialize(), read.serialize())
    }

    @Test fun reusedUidIsAskedAgain() {
        val g = AccessGrants().apply { set(10100, mapOf("x.y" to a), true) }
        assertNull(g.decide(10100, mapOf("other.app" to a)))
        assertNull(g.decide(10100, mapOf("x.y" to b))) // same name, other maker
        assertNull(g.decide(10100, mapOf("x.y" to "")))
        assertNull(g.decide(10100, emptyMap()))
    }

    @Test fun noCertificateMeansNotRemembered() {
        val g = AccessGrants().apply { set(10100, mapOf("x.y" to a), true) }
        assertFalse(g.set(10100, mapOf("x.y" to ""), true))
        assertNull(g.decide(10100, mapOf("x.y" to a)))
    }

    @Test fun forgetting() {
        val g = AccessGrants().apply { set(10100, mapOf("x.y" to a), true) }
        assertTrue(g.forget(10100))
        assertFalse(g.forget(10100))
        assertNull(g.decide(10100, mapOf("x.y" to a)))
    }

    @Test fun damagedFileOnlyTakesAccessAway() {
        val h = "ryuheart-access 1\n"
        for (bad in listOf(
            "", "10100\tallow\tx.y=$a", "$h 10100\tallow\tx.y=$a", "${h}10100\tyes\tx.y=$a", "${h}2000\tallow\tx.y=$a",
            "${h}10100\tallow\tx.y=", "${h}10100\tallow\tx.y=$a=1", "${h}10100\tallow", "${h}abc\tallow\tx.y=$a",
        )) assertEquals(bad, 0, AccessGrants.parse(bad).size)
        assertEquals(1, AccessGrants.parse("${h}rubbish\n10100\tallow\tx.y=$a\n").size)
    }

    @Test fun commands() {
        val apk = "/data/app/~~aB3_-x==/org.froggerpro.ryuheart.standalone-Zz==/base.apk"
        val onPhone = AccessCommand.onPhone(apk, "org.froggerpro.ryuheart.standalone")
        assertTrue(onPhone, onPhone.startsWith("CLASSPATH='$apk' exec app_process /system/bin org.froggerpro.ryuheart.AccessMain start "))
        val pc = AccessCommand.fromComputer(apk, "org.froggerpro.ryuheart.standalone")
        assertTrue(pc, pc.startsWith("adb shell CLASSPATH=/data/app/"))
        assertTrue(pc, pc.none { it in "'\"\$`\\;&|<>*?()" }) // the same in every computer's shell
        assertTrue(AccessCommand.PROCESS_NAME.length <= 15) // the kernel cuts longer names
    }

    @Test fun rish() {
        val script = AccessCommand.rish("org.froggerpro.ryuheart.standalone")
        assertTrue(script, script.startsWith("#!/system/bin/sh\n"))
        assertTrue(script, script.endsWith("AccessShell org.froggerpro.ryuheart.standalone \"\$@\"\n"))
        val install = AccessCommand.installRish("org.froggerpro.ryuheart.standalone")
        assertTrue(install, install.endsWith("\n" + script + "RISH\n"))
    }

    @Test fun answeredAppsAreListed() {
        val g = AccessGrants().apply { set(10100, mapOf("x.y" to a), true); set(10101, mapOf("x.z" to b), false) }
        assertEquals(setOf(10100, 10101), g.uids)
    }
}
