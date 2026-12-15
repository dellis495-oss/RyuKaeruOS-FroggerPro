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
class OsintEngineTest {
    @Test fun userAgentIsGeneric() {
        assertFalse(OsintEngine.UA.contains("kaeru", ignoreCase = true))
        assertFalse(OsintEngine.UA.contains("ryu", ignoreCase = true))
        assertTrue(OsintEngine.UA.startsWith("Mozilla/5.0"))
    }

    @Test fun platformsUseHttpsAndTemplate() {
        assertTrue("expected expanded platform catalog", OsintEngine.PLATFORMS.size >= 25)
        for (p in OsintEngine.PLATFORMS) {
            assertTrue(p.name, p.apiUrl.startsWith("https://") && p.apiUrl.contains("%s"))
            assertTrue(p.name, p.profileUrl.contains("%s"))
        }
    }

    @Test fun statusRule() {
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.STATUS, 200, "").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.STATUS, 404, "").first)
        assertNull(OsintEngine.judge(OsintEngine.Rule.STATUS, 429, "").first)
        assertNull(OsintEngine.judge(OsintEngine.Rule.STATUS, 403, "").first)
    }

    @Test fun bodyRules() {
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.JSON_ARRAY_NONEMPTY, 200, "[]").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.JSON_ARRAY_NONEMPTY, 200, "[{\"id\":1}]").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.NOT_NULL_BODY, 200, "null").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.NOT_NULL_BODY, 200, "{\"id\":\"pg\"}").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.KEYBASE, 200, "{\"status\":{},\"them\":[null]}").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.KEYBASE, 200, "{\"them\":[{\"id\":\"x\"}]}").first)
        assertNull(OsintEngine.judge(OsintEngine.Rule.KEYBASE, 500, "").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.WIKIPEDIA, 200, "{\"query\":{\"users\":[{\"name\":\"x\",\"missing\":\"\"}]}}").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.WIKIPEDIA, 200, "{\"query\":{\"users\":[{\"userid\":42,\"name\":\"x\"}]}}").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.JSON_NONEMPTY_OBJECT, 200, "{}").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.JSON_NONEMPTY_OBJECT, 200, "{\"dir\":\"/x\"}").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.JSON_USERS_NONEMPTY, 200, "{\"users\":[]}").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.JSON_USERS_NONEMPTY, 200, "{\"users\":[{\"id\":1}]}").first)
    }

    @Test fun profileMetaExtractsGithubAndBluesky() {
        val (ghName, ghDetails) = OsintEngine.extractProfileMeta(
            "GitHub",
            """{"name":"Ada","bio":"Security","location":"London","public_repos":12,"followers":99,"created_at":"2020-01-02T00:00:00Z"}""",
        )
        assertEquals("Ada", ghName)
        assertTrue(ghDetails.any { it.first == "Location" && it.second == "London" })
        assertTrue(ghDetails.any { it.first == "Created" && it.second == "2020-01-02" })

        val (bsName, bsDetails) = OsintEngine.extractProfileMeta(
            "Bluesky",
            """{"displayName":"Ada B","handle":"ada.bsky.social","did":"did:plc:123","followersCount":5,"postsCount":2}""",
        )
        assertEquals("Ada B", bsName)
        assertTrue(bsDetails.any { it.first == "DID" && it.second == "did:plc:123" })
    }

    @Test fun dohAndRdapSourcesBuildValidHttpsUrls() {
        for (p in DohProvider.values()) {
            val u = p.queryUrl("example.org", "TXT")
            assertTrue(p.id, u.startsWith("https://"))
            assertTrue(p.id, u.contains("example.org"))
        }
        assertEquals("https://rdap.org/autnum/13335", RdapServer.AUTO.endpointFor("AS13335"))
        assertEquals("https://rdap.arin.net/registry/ip/192.0.2.1", RdapServer.ARIN.endpointFor("192.0.2.1"))
    }

    @Test fun multiEngineDorksRespectSelection() {
        val braveDorks = OsintEngine.buildDorks("example.org", SearchEngine.BRAVE, setOf(DorkCategory.SEARCH_DORKS))
        assertTrue(braveDorks.isNotEmpty())
        assertTrue(braveDorks.all { it.url.startsWith("https://search.brave.com/search?q=") })
        assertTrue(braveDorks.all { it.category == DorkCategory.SEARCH_DORKS })
    }
}
