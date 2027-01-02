// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxInboxTest {
    @Test
    fun namesFromOtherAppsBecomePlainFileNames() {
        assertEquals("photo.jpg", LinuxInbox.safeName("photo.jpg"))
        assertEquals("_etc_passwd", LinuxInbox.safeName("/etc/passwd"))
        assertEquals("_evil", LinuxInbox.safeName("../evil"))
        assertEquals("hidden", LinuxInbox.safeName(".hidden"))
        assertEquals("two_lines", LinuxInbox.safeName("two\nlines"))
        for (empty in listOf(null, "", "   ", "...")) assertEquals("Shared file", LinuxInbox.safeName(empty))
    }

    @Test
    fun longNamesKeepTheirEnding() {
        val name = LinuxInbox.safeName("\uD83D\uDC38".repeat(200) + ".tar.gz")
        assertTrue(name.toByteArray().size <= 200)
        assertTrue(name.endsWith(".gz"))
        assertTrue("half a character is left", !name.contains('?') && String(name.toByteArray()) == name)
    }

    @Test
    fun listKeepsSpacesInNames() {
        assertEquals(
            listOf(LinuxInbox.Item("note one.txt", 10), LinuxInbox.Item("a", 0)),
            LinuxInbox.parse("10 note one.txt\n0 a\nnoise\n\n"),
        )
    }
}
