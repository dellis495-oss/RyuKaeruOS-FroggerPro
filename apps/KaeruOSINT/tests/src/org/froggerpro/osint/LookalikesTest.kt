// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LookalikesTest {
    private fun names(d: String) = Lookalikes.generate(d).associate { it.domain to it.kind }

    @Test
    fun makesTheUsualTypos() {
        val n = names("google.com")
        for (d in listOf("gogle.com", "gooogle.com", "goolge.com", "g00gle.com", "googie.com", "goog-le.com", "google.net", "googke.com"))
            assertTrue(d, d in n)
        assertFalse("google.com" in n)
    }

    @Test
    fun rnLooksLikeM() {
        assertTrue("rnicrosoft.com" in names("microsoft.com"))
        assertTrue("rnodem.com" in names("modem.com"))
    }

    @Test
    fun twoPartEndingsStayWhole() {
        val n = names("bbc.co.uk")
        assertTrue("bc.co.uk" in n)
        assertTrue("bbc.com" in n)
        assertTrue(n.keys.none { it.endsWith(".c.uk") || it.endsWith(".oc.uk") })
    }

    @Test
    fun subdomainsAndUrlsUseTheMainName() {
        assertEquals(names("example.com"), names("https://www.example.com/login?x=1"))
    }

    @Test
    fun everyNameIsAValidHost() {
        for (d in names("a-b.com").keys + names("ab.io").keys) {
            val label = d.substringBefore('.')
            assertTrue(d, Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?").matches(label))
            assertFalse(d, "--" in label)
        }
    }

    @Test
    fun refusesWhatIsNotADomain() {
        for (bad in listOf("", "localhost", "192.168.1.1", "a b.com", ".com")) assertTrue(bad, Lookalikes.generate(bad).isEmpty())
    }

    @Test
    fun staysWithinTheLimit() = assertTrue(Lookalikes.generate("averyveryverylongcompanyname.com").size <= Lookalikes.MAX)

    @Test
    fun dnsAnswerCodesAreReadHonestly() {
        assertEquals(Lookalikes.State.REGISTERED, Lookalikes.stateOf(0))
        assertEquals(Lookalikes.State.FREE, Lookalikes.stateOf(3))
        assertEquals(Lookalikes.State.UNKNOWN, Lookalikes.stateOf(2))
        assertEquals(Lookalikes.State.UNKNOWN, Lookalikes.stateOf(null))
    }

    @Test
    fun csvListsOnlyWhatWasChecked() {
        assertNull(Lookalikes.csv(emptyList()).lines().getOrNull(1)?.takeIf { it.isNotBlank() })
        val csv = Lookalikes.csv(listOf(Lookalikes.Result("gogle.com", "Missing letter", Lookalikes.State.REGISTERED)))
        assertEquals("domain,change,state\ngogle.com,Missing letter,registered\n", csv)
    }
}
