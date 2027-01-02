// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CertAuditTest {
    private val now = 1_000_000_000_000L
    private fun c(alias: String, end: Long = now + 1, subject: String = "CN=Some CA,O=Org") =
        CertAudit.Cert(alias, subject, end, "aa")

    @Test
    fun onlyAddedCertificatesAreListed() {
        val r = CertAudit.review(listOf(c("system:1.0"), c("user:2.0")), now)
        assertEquals(listOf("user:2.0"), r.added.map { it.alias })
        assertEquals(1, r.builtIn)
        assertTrue(r.warn)
    }

    @Test
    fun noAddedCertificatesIsFine() {
        val r = CertAudit.review(listOf(c("system:1.0")), now)
        assertFalse(r.warn)
        assertEquals("None added (1 built in)", r.summary)
    }

    @Test
    fun anUnreadableStoreIsNotCalledFine() {
        val r = CertAudit.review(null, now)
        assertTrue(r.warn)
        assertEquals("Could not read the certificate store", r.summary)
        assertTrue(CertAudit.review(emptyList(), now).warn)
    }

    @Test
    fun namesAreReadable() {
        assertEquals("Some CA", c("user:1").name)
        assertEquals("Burp, Inc", c("user:1", subject = "CN=\"Burp, Inc\",O=x").name)
        assertEquals("Only Org", c("user:1", subject = "O=Only Org").name)
        assertEquals("user:1", c("user:1", subject = "").name)
    }

    @Test
    fun expiredIsMarked() {
        val r = CertAudit.review(listOf(c("user:1", end = now - 1)), now)
        assertTrue(r.added.single().expired(now))
        assertEquals("1 added certificate", r.summary)
        assertNull(r.added.firstOrNull { !it.expired(now) })
    }
}
