// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.dolphy

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SerialButtonsTest {
    @Test
    fun savedButtonsReadBackTheSame() {
        val list = listOf(SerialButton("Boot log", "dmesg | tail", false), SerialButton("Wake\t1", "AA 55 0D", true))
        assertEquals(list, SerialButtons.decode(SerialButtons.encode(list)))
        assertTrue(SerialButtons.decode(null).isEmpty())
        assertTrue(SerialButtons.decode("x\ty\nbroken").isEmpty())
    }

    @Test
    fun refusesWhatCannotBeSent() {
        assertEquals("Type a command first", SerialButtons.problem(SerialButton("a", " ", false)))
        assertEquals("Hex must look like AA 55 0D", SerialButtons.problem(SerialButton("a", "GG", true)))
        assertNull(SerialButtons.problem(SerialButton("a", "AA 55 0D", true)))
        assertNull(SerialButtons.problem(SerialButton("", "reset", false)))
    }

    @Test
    fun sameLabelReplacesAndAnEmptyLabelUsesTheCommand() {
        val one = SerialButtons.save(emptyList(), SerialButton("", "reset", false))
        assertEquals("reset", one.single().label)
        val two = SerialButtons.save(one, SerialButton("reset", "restart", false))
        assertEquals("restart", two.single().command)
        assertFalse(two.size > 1)
    }

    @Test
    fun keepsAtMostTheLimit() {
        var l = emptyList<SerialButton>()
        repeat(SerialButtons.MAX + 3) { l = SerialButtons.save(l, SerialButton("b$it", "c", false)) }
        assertEquals(SerialButtons.MAX, l.size)
    }
}
