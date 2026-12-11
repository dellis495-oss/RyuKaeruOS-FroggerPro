// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RootQuotingTest {
    @Test fun quotesForShell() {
        assertEquals("'plain'", CryptoOps.shq("plain"))
        assertEquals("'it'\\''s'", CryptoOps.shq("it's"))
        assertEquals("'\$(reboot); `id`'", CryptoOps.shq("\$(reboot); `id`"))
    }

    @Test fun quotedArgumentRoundTripsThroughSh() {
        val nasty = "a'b \$(echo pwned) \"c\" ; d"
        val p = ProcessBuilder("/system/bin/sh", "-c", "printf %s " + CryptoOps.shq(nasty)).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        assertEquals(nasty, out)
    }
}
