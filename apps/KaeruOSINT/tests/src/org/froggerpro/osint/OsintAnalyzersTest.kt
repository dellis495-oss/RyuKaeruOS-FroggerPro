// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsintAnalyzersTest {
    @Test fun defangAndRefangRoundTrip() {
        val raw = "Visit https://sub.example.org/p?a=1 from 198.51.100.22 or mail analyst@example.org"
        val defanged = OsintAnalyzers.defang(raw)
        assertTrue(defanged.contains("hxxps[://]"))
        assertTrue(defanged.contains("198[.]51[.]100[.]22"))
        assertTrue(defanged.contains("analyst[@]example[.]org"))
        val refanged = OsintAnalyzers.refang(defanged)
        assertEquals(raw, refanged)
    }

    @Test fun bulkIocExtractionSupportsDefangedBlobs() {
        val sample = """
            Alert CVE-2024-3094 from AS13335 IP 203[.]0[.]113[.]9 and hxxps[://]bad[.]example[.]com/x
            Contact ops[@]example[.]org hash d41d8cd98f00b204e9800998ecf8427e
            Key AKIAIOSFODNN7EXAMPLE MAC 2C:BE:EB:01:02:03 BTC bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4
        """.trimIndent()
        val iocs = OsintAnalyzers.extractIocs(sample)
        assertEquals(listOf("CVE-2024-3094"), iocs.cves)
        assertEquals(listOf("AS13335"), iocs.asns)
        assertEquals(listOf("203.0.113.9"), iocs.ipv4s)
        assertEquals(listOf("https://bad.example.com/x"), iocs.urls)
        assertEquals(listOf("ops@example.org"), iocs.emails)
        assertEquals(listOf("AKIAIOSFODNN7EXAMPLE"), iocs.awsKeys)
        assertEquals(listOf("2C:BE:EB:01:02:03"), iocs.macs)
        assertTrue(iocs.hashes.any { it.first == "MD5" })
        assertTrue(iocs.crypto.any { it.first.startsWith("BTC") })
    }

    @Test fun emailHeaderAnalyzerDetectsMismatchAndHops() {
        val headers = """
            Received: from mx2.example.org (198.51.100.5) by inbox.example.net; Tue, 15 Dec 2026 10:01:00 +0000
            Received: from mail.spoof.test (203.0.113.88) by mx2.example.org; Tue, 15 Dec 2026 10:00:00 +0000
            Authentication-Results: inbox.example.net; spf=fail; dkim=pass; dmarc=fail
            From: CEO <ceo@corp.example>
            Return-Path: <bounce@spoof.test>
            Reply-To: <pay@evil.test>
            DKIM-Signature: v=1; d=spoof.test; s=s1;
        """.trimIndent()
        val report = OsintAnalyzers.analyzeEmailHeaders(headers)
        assertEquals(2, report.hops.size)
        assertEquals(listOf("203.0.113.88", "198.51.100.5"), report.originatingIps)
        assertTrue(report.authVerdicts.any { it.first == "SPF" && it.second == "fail" })
        assertTrue(report.warnings.any { it.contains("Return-Path") })
        assertTrue(report.warnings.any { it.contains("Reply-To") })
    }

    @Test fun urlUnwrapperHandlesSafeLinksAndProofpoint() {
        val sl = "https://nam01.safelinks.protection.outlook.com/?url=https%3A%2F%2Ftarget.example%2Fdoc&data=01"
        assertEquals("https://target.example/doc", OsintAnalyzers.unwrapRedirectUrl(sl))

        val pp3 = "https://urldefense.com/v3/__https://target.example/report__;!!abc!"
        assertEquals("https://target.example/report", OsintAnalyzers.unwrapRedirectUrl(pp3))
    }

    @Test fun cidrReverseDnsUuidAndEui64() {
        val cidr = OsintAnalyzers.analyzeCidr("192.0.2.10/24")
        assertNotNull(cidr)
        assertTrue(cidr!!.any { it.first == "Network" && it.second == "192.0.2.0/24" })
        assertTrue(cidr.any { it.first == "Broadcast" && it.second == "192.0.2.255" })

        assertEquals("1.2.0.192.in-addr.arpa", toReverseDnsName("192.0.2.1"))
        assertEquals(13335L, parseAsn("as 13335"))
        assertNull(parseAsn("not-an-asn"))

        // EUI-64 IPv6: interface ID 2ebe:ebff:fe01:0203 -> MAC 2C:BE:EB:01:02:03 (Nothing Technology)
        val mac = OsintAnalyzers.extractEui64Mac("2001:db8::2ebe:ebff:fe01:0203")
        assertEquals("2C:BE:EB:01:02:03", mac)
        assertEquals("Nothing Technology", OsintAnalyzers.lookupOuiVendor(mac!!))

        val uuid1 = OsintAnalyzers.analyzeUuid("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
        assertNotNull(uuid1)
        assertTrue(uuid1!!.any { it.first == "UUIDv1 Node MAC" && it.second == "00:C0:4F:D4:30:C8" })
    }

    @Test fun codecsAndCustomDorkComposer() {
        assertEquals("6b61657275", OsintAnalyzers.hexEncode("kaeru"))
        assertEquals("kaeru", OsintAnalyzers.hexDecode("6b 61 65 72 75"))
        assertEquals("hello", OsintAnalyzers.rot13(OsintAnalyzers.rot13("hello")))
        assertEquals("<a&b>", OsintAnalyzers.htmlDecode("&lt;a&amp;b&gt;"))
        assertEquals("A!", OsintAnalyzers.unicodeUnescape("\\u0041\\u0021"))

        val q = composeCustomDork("https://example.org/p", true, "pdf", "admin", "index of", "", "www blog", "")
        assertEquals("site:example.org filetype:pdf inurl:admin intitle:\"index of\" -www -blog", q)
    }
}
