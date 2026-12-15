// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewTest {
    @Test fun masksAreIndependent() {
        assertEquals("[email] 192.0.2.4", reviewText("test@example.org 192.0.2.4", setOf(Mask.EMAIL), ""))
        assertEquals("[address]", reviewText("192.0.2.4", setOf(Mask.ADDRESS), ""))
    }

    @Test fun literalIsNotARegex() {
        assertEquals("[hidden] A12", reviewText("a.* A12", emptySet(), "A.*"))
    }

    @Test fun entireLinkIsMaskedBeforeNumbers() {
        assertEquals("See [link]", reviewText("See https://example.org/?id=23", Mask.values().toSet(), ""))
    }

    @Test fun preserveUnselectedContent() {
        assertEquals("abc 123", reviewText("abc 123", emptySet(), ""))
    }

    @Test fun masksSecretsMacsAndHandles() {
        assertEquals("Key [secret] MAC [mac]", reviewText("Key AKIAIOSFODNN7EXAMPLE MAC 2c:be:eb:11:22:33", setOf(Mask.SECRETS, Mask.MAC), ""))
        assertEquals("Ping [handle]", reviewText("Ping @analyst_01", setOf(Mask.HANDLES), ""))
    }

    @Test fun defangedAndIocOnlyReviewFormats() {
        val lines = listOf("Hit https://evil.example/a from 198.51.100.7")
        val defanged = formatReviewOutput(lines, setOf(0), emptySet(), "", "Defanged", true)
        assertTrue(defanged.contains("hxxps[://]"))
        assertTrue(defanged.contains("198[.]51[.]100[.]7"))

        val iocsOnly = formatReviewOutput(lines, setOf(0), emptySet(), "", "IOCs only", true)
        assertTrue(iocsOnly.contains("198[.]51[.]100[.]7"))
        assertTrue(iocsOnly.contains("hxxps[://]"))
    }
}
