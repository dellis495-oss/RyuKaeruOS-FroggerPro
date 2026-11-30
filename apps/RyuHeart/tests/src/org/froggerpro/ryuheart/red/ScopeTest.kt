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

    @Test fun rejectsLeadingZeroOctets() {
        assertNull(TargetParse.detect("010.0.0.1"))
        assertNull(TargetParse.detect("10.0.0.01"))
        assertNull(TargetParse.detect("010.0.0.0/8"))
        assertFalse(Scope.inScope("010.0.0.1", TargetType.IP, listOf("10.0.0.0/8")))
        assertFalse(Scope.inScope("10.0.0.1", TargetType.IP, listOf("010.0.0.0/8")))
        assertEquals(TargetType.IP, TargetParse.detect("10.0.0.0"))
    }

    @Test fun rejectsMalformedIpv6WithoutDns() {
        assertNull(TargetParse.detect("1:2:3:4:5:6:7:8:9"))
        assertNull(TargetParse.detect("abc::def::1"))
        assertNull(TargetParse.detect("a:b:c"))
        assertEquals(TargetType.IP, TargetParse.detect("1:2:3:4:5:6:7:8"))
        assertEquals(TargetType.IP, TargetParse.detect("::1"))
        assertEquals(TargetType.IP, TargetParse.detect("::ffff:10.0.0.1"))
        assertEquals(TargetType.IP, TargetParse.detect("fe80::1%eth0"))
        assertEquals(TargetType.CIDR, TargetParse.detect("2001:db8::/32"))
    }

    @Test fun ipv6AndIpv4NeverMix() {
        assertFalse(Scope.inScope("::ffff:10.0.0.0/8", TargetType.CIDR, listOf("10.0.0.0/8")))
        assertFalse(Scope.inScope("::ffff:10.0.0.1", TargetType.IP, listOf("10.0.0.0/8")))
        assertTrue(Scope.inScope("2001:db8::5", TargetType.IP, listOf("2001:db8::/32")))
        assertTrue(Scope.inScope("2001:db8:1::/48", TargetType.CIDR, listOf("2001:db8::/32")))
        assertFalse(Scope.inScope("2001:db9::5", TargetType.IP, listOf("2001:db8::/32")))
    }

    @Test fun varGuardFlagsOutOfScopeReferencedVars() =
        assertEquals(listOf("TARGET"), Scope.varsOutOfScope("nmap \"\${TARGET:?}\"", mapOf("TARGET" to "10.9.9.9", "URL" to "http://evil.com"), listOf("192.168.1.0/24")))

    @Test fun varGuardIgnoresUnreferencedAndBlank() =
        assertTrue(Scope.varsOutOfScope("whatweb \"\$URL\"", mapOf("TARGET" to "10.9.9.9", "URL" to ""), listOf("192.168.1.0/24")).isEmpty())

    @Test fun varGuardPassesInScope() =
        assertTrue(Scope.varsOutOfScope("curl \"\$URL\"", mapOf("URL" to "https://api.example.com"), listOf("example.com")).isEmpty())

    @Test fun varGuardChecksOnionAsDomain() =
        assertEquals(listOf("ONION"), Scope.varsOutOfScope("curl \"\$ONION\"", mapOf("ONION" to "abc.onion"), listOf("example.com")))
}
