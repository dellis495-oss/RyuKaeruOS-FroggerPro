// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.froggerpro.common.bridge.BridgeAction
import org.froggerpro.common.bridge.StatusSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KaeruBridgeTest {
    @Test fun toolIntentCarriesNameAndToken() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val i = Launch.toolIntent(ctx, "nmap")
        assertEquals(Launch.ACTION_TOOL, i.action)
        assertEquals("nmap", i.getStringExtra(Launch.EXTRA_ID))
        assertTrue(!i.getStringExtra(Launch.EXTRA_TOKEN).isNullOrEmpty())
        assertTrue(Launch.trusted(ctx, i))
    }

    @Test fun statusRowsFromSnapshot() {
        val snap = StatusSnapshot(mapOf("kali" to "up", "parrot" to "missing"), "dark", true)
        val c = StatusProvider.cursorFor(snap)
        val got = ArrayList<Pair<String, String>>()
        while (c.moveToNext()) got.add(c.getString(0) to c.getString(1))
        c.close()
        assertEquals(snap.toRows(), got)
        assertEquals(listOf("key", "value"), c.columnNames.toList())
    }

    @Test fun burnRefusedWhileLocked() {
        assertFalse(KaeruBridge.shouldRun(BridgeAction.Burn, locked = true))
        assertTrue(KaeruBridge.shouldRun(BridgeAction.Burn, locked = false))
        assertTrue(KaeruBridge.shouldRun(BridgeAction.Shell, locked = true))
    }

    @Test fun statusProviderRejectsUnknownPathsWithoutReturningStatus() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.parse("content://org.froggerpro.ryuheart.status/unknown")
        checkNotNull(ctx.contentResolver.query(uri, null, null, null, null)).use { cursor ->
            assertEquals(listOf("key", "value"), cursor.columnNames.toList())
            assertFalse(cursor.moveToFirst())
        }
    }
}
