// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.froggerpro.ryuheart.Chroot
import org.froggerpro.ryuheart.ProotRuntime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedWipeTest {
    @Test fun wipeAllRemovesProotFoldersAndRecords() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ProotRuntime.rootfsDir(ctx, Chroot.ALPINE), "root/engagements/Lab").apply { mkdirs() }
        File(dir, "x.txt").writeText("x")
        EngagementStore.save(ctx, listOf(EngagementOps.create("Lab", emptyList(), "", 0)), null, noTrace = false)
        RedController.wipeAll(ctx)
        assertFalse(dir.exists())
        assertTrue(EngagementStore.load(ctx).first.isEmpty())
    }
}
