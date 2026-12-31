// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.*
import org.junit.Test

class ToolboxCoreTest {
    @Test fun refreshPreservesUnrelatedApps() {
        assertEquals("a.app,b.app", ToolboxCore.rateList("a.app", "b.app", true))
        assertEquals("a.app", ToolboxCore.rateList("a.app,b.app", "b.app", false))
        assertEquals("", ToolboxCore.rateList("null", "b.app", false))
        assertFalse(ToolboxCore.validPackage("a.app;cmd"))
    }
    @Test fun countersCanReset() {
        assertNull(ToolboxCore.sampleFps(-1, 120, 1000))
        assertNull(ToolboxCore.sampleFps(30, 0, 1000))
        assertNull(ToolboxCore.sampleFps(30, 30, 1000))
        assertEquals(60, ToolboxCore.sampleFps(30, 120, 1500))
    }
    @Test fun boundedHistory() {
        var history = ""
        repeat(300) { history = ToolboxCore.history(history, 300000L * it, 75, 300) }
        assertEquals(288, history.lines().size)
        assertEquals(history, ToolboxCore.history(history, 300000L * 299 + 1, 70, 280))
    }
    @Test fun conditions() {
        for (kind in listOf("App","Bluetooth","Charging","Time")) {
            assertTrue(ToolboxCore.trigger(kind,true,true,"08:00","08:00","app.one","app.one"))
            assertFalse(ToolboxCore.trigger(kind,false,false,"08:01","08:00","app.two","app.one"))
        }
    }
}
