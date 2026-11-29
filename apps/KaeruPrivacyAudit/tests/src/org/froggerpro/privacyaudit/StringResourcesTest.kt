// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import android.content.res.Resources
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Formats every string resource of the app under test with dummy arguments, so a malformed
 * placeholder (a bare %, a bad %n$s) fails here instead of when its screen draws. Walks the
 * string resource IDs from app_name's type, since R8 may strip the R class from release APKs.
 */
@RunWith(AndroidJUnit4::class)
class StringResourcesTest {
    private val PLACEHOLDER = Regex("%[0-9]+\\$")
    private val SPEC = Regex("%([0-9]+)\\$[-#+ 0,(]*[0-9]*(?:\\.[0-9]+)?([a-zA-Z])")

    /** One argument per positional placeholder, typed for its conversion (%d needs a number). */
    private fun argsFor(raw: String): Array<Any> {
        val types = sortedMapOf<Int, Char>()
        for (m in SPEC.findAll(raw)) types[m.groupValues[1].toInt()] = m.groupValues[2][0]
        val n = types.keys.maxOrNull() ?: 0
        return Array(maxOf(n, 1)) { i ->
            when (types[i + 1]?.lowercaseChar()) {
                'd', 'x', 'o' -> 0
                'f', 'e', 'g', 'a' -> 0.0
                'c' -> 'x'
                else -> "x"
            }
        }
    }

    @Test fun everyStringFormats() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val res = ctx.resources
        val first = res.getIdentifier("app_name", "string", ctx.packageName)
        assertTrue("app_name not found", first != 0)
        val typeBase = first and 0xFFFF0000.toInt()
        val bad = mutableListOf<String>()
        var checked = 0
        var formatted = 0
        // Resource shrinking leaves gaps in the ID range, so walk all of it.
        for (entry in 0..0xFFFF) {
            val id = typeBase or entry
            val name = try { res.getResourceEntryName(id) } catch (_: Resources.NotFoundException) { continue }
            checked++
            // Only strings that use positional placeholders are formatted at run time; plain
            // ones (even with a literal %) go through stringResource(id) unformatted.
            val raw = res.getString(id)
            if (!PLACEHOLDER.containsMatchIn(raw)) continue
            formatted++
            try {
                res.getString(id, *argsFor(raw))
            } catch (e: Exception) {
                bad += "$name: ${e.javaClass.simpleName} ${e.message}"
            }
        }
        assertTrue("only $checked strings found", checked >= 10)
        assertTrue("no format strings found", formatted > 0)
        assertTrue("malformed strings:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
