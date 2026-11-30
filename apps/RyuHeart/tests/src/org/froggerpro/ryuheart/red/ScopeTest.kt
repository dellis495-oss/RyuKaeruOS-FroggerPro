// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScopeTest {
    @Test fun detectsTypes() {
        assertEquals(TargetType.IP, TargetParse.detect("192.168.1.20"))
        assertEquals(TargetType.IP, TargetParse.detect("fe80::1"))
        assertEquals(TargetType.CIDR, TargetParse.detect("192.168.1.0/24"))
        assertEquals(TargetType.URL, TargetParse.detect("http://192.168.1.20:8080/app"))
        assertEquals(TargetType.DOMAIN, TargetParse.detect("Lab.Example.com."))
        assertNull(TargetParse.detect(""))
        assertNull(TargetParse.detect("300.1.1.1"))
        assertNull(TargetParse.detect("10.0.0.0/33"))
    }

    @Test fun rejectsShellMetacharacters() {
        for (s in listOf("10.0.0.1; rm -rf /", "`id`", "\$(id)", "a.com|nc x 1", "http://a.com/\$(id)", "a b.com"))
            assertNull(s, TargetParse.detect(s))
    }

    @Test fun normalizesDomains() = assertEquals("lab.example.com", TargetParse.normalize("Lab.Example.com.", TargetType.DOMAIN))
    @Test fun ipInsideCidrIsInScope() = assertTrue(Scope.inScope("192.168.1.20", TargetType.IP, listOf("192.168.1.0/24")))
    @Test fun partialOverlapIsOutOfScope() = assertFalse(Scope.inScope("192.168.1.0/24", TargetType.CIDR, listOf("192.168.1.0/25")))
    @Test fun subdomainIsInScope() = assertTrue(Scope.inScope("api.example.com", TargetType.DOMAIN, listOf("example.com")))
    @Test fun lookalikeDomainIsOutOfScope() = assertFalse(Scope.inScope("evilexample.com", TargetType.DOMAIN, listOf("example.com")))
    @Test fun urlUsesItsHost() {
        assertTrue(Scope.inScope("https://api.example.com/x", TargetType.URL, listOf("example.com")))
        assertTrue(Scope.inScope("http://192.168.1.20:8080", TargetType.URL, listOf("192.168.1.0/24")))
    }
    @Test fun emptyScopeIsOutOfScope() = assertFalse(Scope.inScope("10.0.0.1", TargetType.IP, emptyList()))
}
