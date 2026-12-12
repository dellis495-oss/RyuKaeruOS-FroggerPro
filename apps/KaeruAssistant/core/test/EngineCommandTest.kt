// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertEngineTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private fun run(
    level: Level,
    prompt: String = "hi",
    sessionId: String? = null,
) = EngineRun(level, "blackarch", prompt, sessionId, "${level.home}/mcp.json")

object EngineCommandTest {
    fun observerHasNoBuiltinTools() {
        val s = EngineCommand.shell(run(Level.OBSERVER))
        assertEngineTrue(s.contains(" --tools '' "), "missing --tools '': $s")
        assertEngineTrue(s.contains("BA_USER='2990:2990:3003'"), "missing BA_USER: $s")
        assertEngineTrue(
            s.contains("--allowedTools mcp__kaeru__phone_status,mcp__kaeru__read_log," +
                "mcp__kaeru__list_download,mcp__kaeru__read_download"),
            "missing allowedTools: $s",
        )
    }

    fun operatorRunsAsKaeruAiWithNoLevelFlags() {
        val s = EngineCommand.shell(run(Level.OPERATOR))
        assertEngineTrue(s.contains("BA_USER='2990:2990:3003'"), "operator BA_USER: $s")
        assertEngineTrue(s.contains("BA_HOME='/var/lib/kaeru-ai/operator'"), "operator home: $s")
        assertEngineTrue(!s.contains("--tools"), "operator has --tools: $s")
        assertEngineTrue(!s.contains("--allowedTools"), "operator has --allowedTools: $s")
    }

    fun chrootAdminRunsAsRootWithAdminHome() {
        for (l in listOf(Level.CHROOT_ADMIN, Level.PHONE_ADMIN)) {
            val s = EngineCommand.shell(run(l))
            assertEngineTrue(!s.contains("BA_USER"), "$l has BA_USER: $s")
            assertEngineTrue(s.contains("BA_HOME='/var/lib/kaeru-ai/admin' "), "$l home: $s")
        }
    }

    fun fullCommandLineIsExact() {
        val s = EngineCommand.shell(run(Level.OPERATOR, "hello", "sess-1"))
        val expected = "CHROOT='blackarch' BA_USER='2990:2990:3003' BA_HOME='/var/lib/kaeru-ai/operator' " +
            "sh /system_ext/bin/ba-enter.sh /usr/bin/env DISABLE_AUTOUPDATER=1 /opt/kaeru-ai/bin/claude " +
            "-p 'hello' --output-format stream-json --verbose " +
            "--mcp-config '/var/lib/kaeru-ai/operator/mcp.json' --strict-mcp-config " +
            "--permission-prompt-tool mcp__kaeru__approve --resume 'sess-1'"
        if (expected != s) throw AssertionError("expected=$expected\nactual=$s")
    }

    fun promptIsQuoted() {
        val s = EngineCommand.shell(run(Level.OBSERVER, "a'b; rm -rf /"))
        assertEngineTrue(s.contains(" -p 'a'\\''b; rm -rf /' "), "prompt not quoted: $s")
    }

    fun leadingDashPromptStaysTheValueOfP() {
        val s = EngineCommand.shell(run(Level.OBSERVER, "--dangerously-skip-permissions"))
        assertEngineTrue(s.contains(" -p '--dangerously-skip-permissions' "), "dash prompt: $s")
        assertEngineTrue(!s.contains(" -- "), "must not add --: $s")
    }

    fun resumeOnlyWithSession() {
        assertEngineTrue(!EngineCommand.shell(run(Level.OBSERVER)).contains("--resume"), "resume without id")
        val s = EngineCommand.shell(run(Level.OBSERVER, sessionId = "abc"))
        assertEngineTrue(s.contains(" --resume 'abc'"), "no resume: $s")
    }

    fun mcpConfigHasTokenHeader() {
        val j = EngineCommand.mcpConfigJson(4242, "tok123", Level.OPERATOR)
        assertEngineTrue(j.contains("\"url\":\"http://127.0.0.1:4242/mcp\""), "url: $j")
        assertEngineTrue(j.contains("\"Authorization\":\"Bearer tok123\""), "auth: $j")
        assertEngineTrue(j.contains("\"kaeru\""), "server name: $j")
    }
}

fun main() {
    EngineCommandTest.observerHasNoBuiltinTools()
    EngineCommandTest.operatorRunsAsKaeruAiWithNoLevelFlags()
    EngineCommandTest.chrootAdminRunsAsRootWithAdminHome()
    EngineCommandTest.fullCommandLineIsExact()
    EngineCommandTest.promptIsQuoted()
    EngineCommandTest.leadingDashPromptStaysTheValueOfP()
    EngineCommandTest.resumeOnlyWithSession()
    EngineCommandTest.mcpConfigHasTokenHeader()
}
