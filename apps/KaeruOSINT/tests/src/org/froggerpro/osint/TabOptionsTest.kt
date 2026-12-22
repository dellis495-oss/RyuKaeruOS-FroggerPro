// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import org.junit.Assert.*
import org.junit.Test

class TabOptionsTest {
    private val link = "https://user@example.org:8443/a%20b?q=1#private"
    @Test fun removesUserInfoAndSelectedParts() {
        assertEquals("https://example.org:8443/a%20b#private", privateLink(link, true, false, false))
        assertEquals("https://example.org:8443/a%20b?q=1", privateLink(link, false, true, false))
        assertEquals("https://example.org:8443", privateLink(link, false, false, true))
    }
    @Test fun excludesNonWebUris() {
        assertNull(privateLink("file:///tmp/example", true, true, false))
        assertNull(privateLink("https:///missing", true, true, false))
    }
}
