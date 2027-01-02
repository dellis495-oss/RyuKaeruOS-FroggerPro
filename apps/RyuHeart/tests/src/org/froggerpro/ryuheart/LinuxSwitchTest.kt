// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LinuxSwitchTest {
    private val ready = RootTakeoverStatus(rootAvailable = true, activeSlot = "a", bootctlAvailable = true, otherSlotIsLinux = true)

    @Test
    fun switchesOnlyToASlotThatHoldsLinux() {
        assertEquals("B", LinuxSlot.target(ready))
        assertEquals("A", LinuxSlot.target(ready.copy(activeSlot = "_b")))
        assertNull(LinuxSlot.target(ready.copy(otherSlotIsLinux = false)))
        assertNull(LinuxSlot.target(ready.copy(bootctlAvailable = false)))
        assertNull(LinuxSlot.target(ready.copy(activeSlot = "")))
    }

    @Test
    fun widgetNeverShowsAnUnknownModeAsSafe() {
        assertEquals("Unknown", StatusWidget.modeText(null))
        assertEquals("Unknown", StatusWidget.modeText(OsModeStatus(available = false)))
        assertEquals("Hardened", StatusWidget.modeText(OsModeStatus(available = true, mode = OsMode.HARDENED)))
        assertEquals("Ops · 1 alert", StatusWidget.modeText(OsModeStatus(available = true, intrusionEvents = setOf("x"))))
    }
}
