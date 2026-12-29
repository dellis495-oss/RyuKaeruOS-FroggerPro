// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TakeoverTest {
    private val ops = OsModeStatus(available = true, mode = OsMode.OPS, usbAutoloadActive = true)
    private val rom = RootTakeoverStatus(rootAvailable = true, isKaeruRom = true, idsRunning = true)
    private val other = RootTakeoverStatus(rootAvailable = true, rootManager = "Magisk", bootModuleSupported = true)
    private val otherOn = other.copy(takeoverEnabled = true, scriptsDeployed = true, idsRunning = true)

    private fun rows(s: RootTakeoverStatus, m: OsModeStatus = ops) = Takeover.rows(s, m).associateBy { it.part }

    @Test
    fun withoutRootThereIsNothingToSwitch() {
        assertTrue(Takeover.rows(RootTakeoverStatus(), ops).isEmpty())
        assertEquals("Needs root", Takeover.summary(RootTakeoverStatus()))
    }

    @Test
    fun onOurRomTheToolsAreBuiltInAndTheMonitorCanBeSwitched() {
        val r = rows(rom)
        assertEquals(setOf(TakeoverPart.TOOLS, TakeoverPart.MONITOR, TakeoverPart.USB, TakeoverPart.MODE), r.keys)
        assertTrue(r.getValue(TakeoverPart.TOOLS).on)
        assertEquals(TakeoverControl.NONE, r.getValue(TakeoverPart.TOOLS).control)
        assertTrue(r.getValue(TakeoverPart.MONITOR).on)
        assertEquals(TakeoverControl.SWITCH, r.getValue(TakeoverPart.MONITOR).control)
        assertEquals("Built in, monitor on", Takeover.summary(rom))
        assertEquals("Built in, monitor off", Takeover.summary(rom.copy(idsRunning = false)))
    }

    @Test
    fun otherPhonesMustTurnTheToolsOnFirst() {
        val r = rows(other)
        assertEquals(setOf(TakeoverPart.TOOLS, TakeoverPart.MONITOR, TakeoverPart.BOOT, TakeoverPart.MODE), r.keys)
        assertEquals(TakeoverControl.SWITCH, r.getValue(TakeoverPart.TOOLS).control)
        for (p in listOf(TakeoverPart.MONITOR, TakeoverPart.BOOT, TakeoverPart.MODE)) {
            assertEquals(p.name, TakeoverControl.NONE, r.getValue(p).control)
            assertFalse(p.name, r.getValue(p).on)
        }
        assertEquals("Off", Takeover.summary(other))
        val on = rows(otherOn)
        assertEquals(TakeoverControl.SWITCH, on.getValue(TakeoverPart.MONITOR).control)
        assertEquals(TakeoverControl.SWITCH, on.getValue(TakeoverPart.BOOT).control)
        assertEquals(TakeoverControl.OPEN, on.getValue(TakeoverPart.MODE).control)
        assertEquals("On, monitor on", Takeover.summary(otherOn))
    }

    @Test
    fun startAtBootIsNotOfferedWithoutModuleSupport() {
        val r = rows(otherOn.copy(bootModuleSupported = false)).getValue(TakeoverPart.BOOT)
        assertEquals(TakeoverControl.NONE, r.control)
        assertFalse(r.on)
    }

    @Test
    fun usbDriversCannotBeSwitchedOnPastHardenedOrDark() {
        assertEquals(TakeoverControl.SWITCH, rows(rom).getValue(TakeoverPart.USB).control)
        for (m in listOf(OsMode.HARDENED, OsMode.DARK)) {
            val r = rows(rom, ops.copy(mode = m, usbAutoloadActive = false)).getValue(TakeoverPart.USB)
            assertEquals(TakeoverControl.NONE, r.control)
        }
        // Forced on earlier: it must stay possible to switch it off.
        assertEquals(TakeoverControl.SWITCH, rows(rom, ops.copy(mode = OsMode.DARK)).getValue(TakeoverPart.USB).control)
    }

    @Test
    fun anUnknownModeIsNotShownAsOps() {
        val r = rows(rom, OsModeStatus(available = false)).getValue(TakeoverPart.MODE)
        assertFalse(r.on)
        assertTrue(r.detail, r.detail.startsWith("Unknown"))
    }

    @Test
    fun alertsAreCounted() {
        val d = rows(rom, ops.copy(intrusionEvents = setOf("a", "b"))).getValue(TakeoverPart.MONITOR).detail
        assertTrue(d, d.contains("2 alerts"))
    }

    @Test
    fun scriptsUseTheMonitorCommandThatExists() {
        val all = listOf(RootTakeover.monitorScript(true), RootTakeover.enableScript(true), RootTakeover.disableScript())
        assertTrue(RootTakeover.monitorScript(true).contains("kaeru-mode intrusion start"))
        assertTrue(RootTakeover.monitorScript(false).contains("kaeru-mode intrusion stop"))
        // A monitor that did not start must never be reported as active.
        for (s in all) assertFalse(s, Regex("""intrusion (start|stop)[^\n]*\|\| true""").containsMatchIn(s.substringAfterLast("\nEOF")))
        assertFalse(RootTakeover.enableScript(false).contains("module.prop"))
        assertTrue(RootTakeover.enableScript(true).contains("module.prop"))
    }
}
