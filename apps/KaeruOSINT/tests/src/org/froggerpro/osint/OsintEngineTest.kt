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
    }
}
