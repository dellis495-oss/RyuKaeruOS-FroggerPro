// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RootTest {
    @Test fun quotesSingleQuotes() {
        assertEquals("'a'\\''b'", Root.q("a'b"))
        assertEquals("'\$(id)'", Root.q("\$(id)"))
    }

    @Test fun toolFinderGatesDataFallbackOnReleaseProp() {
        val s = Root.findTool("KM", "kaeru-mode")
        assertTrue(s.contains("getprop ro.kaeru.release_hardened"))
        assertTrue(s.contains("/system_ext/bin"))
        assertTrue(s.contains("/data/local/kaeru"))
        assertTrue(s.contains("exit 127"))
    }

    /** Runs the snippet with the device's own sh: on a non-hardened or hardened build alike it must parse. */
    @Test fun toolFinderIsValidShell() {
        val p = ProcessBuilder("/system/bin/sh", "-n", "-c", Root.findTool("KM", "kaeru-mode") + "echo \"\$KM\"").start()
        assertEquals(0, p.waitFor())
    }
}
