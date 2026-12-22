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
        assertTrue("expected expanded platform catalog", OsintEngine.PLATFORMS.size >= 50)
        val mainstream = OsintEngine.PLATFORMS.filter { it.category == PlatformCategory.MAINSTREAM_SOCIAL }
        assertTrue("expected mainstream social platforms", mainstream.size >= 20)
        val names = mainstream.map { it.name }.toSet()
        for (expected in listOf("YouTube", "X (Twitter)", "Instagram", "TikTok", "Facebook", "LinkedIn", "Telegram", "Twitch", "Kick", "Linktree")) {
            assertTrue("missing social platform $expected", expected in names)
        }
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
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.TELEGRAM, 200, "<div class=\"tgme_page_extra\">1 200 subscribers</div>").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.TELEGRAM, 200, "<title>Telegram: Contact @ghost</title><div class=\"tgme_page_icon\"></div>").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.STEAM, 200, "<span class=\"actual_persona_name\">Reaper</span>").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.STEAM, 200, "<h3>The specified profile could not be found.</h3>").first)
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.TWITCH, 200, "<meta property=\"og:title\" content=\"reaper - Twitch\">").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.TWITCH, 200, "<title>Twitch</title>").first)
        val okHtml = "<html><head><meta property=\"og:title\" content=\"Ada (@ada) - YouTube\"></head><body>" + "x".repeat(200) + "</body></html>"
        assertEquals(true, OsintEngine.judge(OsintEngine.Rule.HTML_PROFILE, 200, okHtml).first)
        val loginWall = "<html><head><title>Login • Instagram</title></head><body><a href=\"/accounts/login/\">" + "x".repeat(200) + "</a></body></html>"
        assertNull(OsintEngine.judge(OsintEngine.Rule.HTML_PROFILE, 200, loginWall).first)
        assertNull(OsintEngine.judge(OsintEngine.Rule.HTML_PROFILE, 999, "").first)
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.HTML_PROFILE, 404, "").first)
        val soft404 = "<html><head><title>Not Found</title></head><body>Sorry, this page isn't available." + "x".repeat(200) + "</body></html>"
        assertEquals(false, OsintEngine.judge(OsintEngine.Rule.HTML_PROFILE, 200, soft404).first)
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

        val (kickName, kickDetails) = OsintEngine.extractProfileMeta(
            "Kick",
            """{"slug":"ada","followers_count":420,"verified":true,"user":{"username":"AdaLive","bio":"OSINT stream"}}""",
        )
        assertEquals("AdaLive", kickName)
        assertTrue(kickDetails.any { it.first == "Followers" && it.second == "420" })

        val (tgName, tgDetails) = OsintEngine.extractProfileMeta(
            "Telegram",
            """<meta property="og:title" content="Kaeru Channel"><meta property="og:description" content="Security updates"><div class="tgme_page_extra">500 subscribers</div>""",
        )
        assertEquals("Kaeru Channel", tgName)
        assertTrue(tgDetails.any { it.first == "Audience / Handle" && it.second == "500 subscribers" })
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

        val socialDorks = OsintEngine.buildDorks("@ada_sec", SearchEngine.DUCKDUCKGO, setOf(DorkCategory.SOCIAL_MEDIA))
        assertTrue("expected social media dorks", socialDorks.size >= 8)
        assertTrue(socialDorks.any { it.queryPreview?.contains("instagram.com") == true })
        assertTrue(socialDorks.any { it.queryPreview?.contains("x.com") == true })
        assertTrue(socialDorks.any { it.queryPreview?.contains("tiktok.com") == true })

        assertTrue(SOCIAL_PIVOTS.size >= 20)
        for (pivot in SOCIAL_PIVOTS) {
            val u = pivot.profileUrl("@ada_sec")
            assertTrue(pivot.name, u.startsWith("https://") && u.contains("ada_sec"))
            val q = pivot.dorkQuery("@ada_sec")
            assertTrue(pivot.name, q.contains("ada_sec") && !q.contains("%s"))
        }
        assertTrue(socialDorkQueryFor("Instagram", "@ada_sec")?.contains("site:instagram.com") == true)
    }
}
