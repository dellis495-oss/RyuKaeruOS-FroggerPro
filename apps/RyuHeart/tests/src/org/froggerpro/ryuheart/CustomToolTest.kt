// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomToolTest {
    private val tool = CustomTool("a1", Role.BLUE.name, "Disk use", "ncdu \"\$FILE\"", "ncdu")

    @Test fun refusesValuesThatCannotRun() {
        assertNull(CustomTool.problem("Disk use", "ncdu /", "ncdu"))
        assertNull("No package, so any shell line is fine", CustomTool.problem("Loop", "for i in 1 2; do echo \$i; done", ""))
        assertNotNull(CustomTool.problem("", "ncdu", ""))
        assertNotNull(CustomTool.problem("x", " ", ""))
        assertNotNull(CustomTool.problem("x", "ncdu\nid", ""))
        assertNotNull(CustomTool.problem("x", "ncdu", "a;id"))
        assertNotNull("The install check needs a program name", CustomTool.problem("x", "\$(id) y", "ncdu"))
    }

    @Test fun offersThePackageAsTypedOnEveryDistro() {
        for (c in Chroot.values()) assertEquals("ncdu", Blue.pkgSpec(c, tool.asTool()))
        assertTrue(Blue.wrapped(Chroot.KALI, tool.asTool()).endsWith(tool.command))
        assertEquals(tool.command, Blue.wrapped(Chroot.ALPINE, tool.copy(pkg = "").asTool()))
    }

    @Test fun survivesSavingAndDropsBrokenEntries() {
        val broken = tool.copy(id = "a2", role = "GONE")
        val unsafe = tool.copy(id = "a3", pkg = "x;id")
        assertEquals(listOf(tool), Store.decodeCustomTools(Store.encodeCustomTools(listOf(tool, broken, unsafe))))
        assertTrue(Store.decodeCustomTools("not json").isEmpty())
        assertTrue(Store.decodeCustomTools(null).isEmpty())
    }
}
