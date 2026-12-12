// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object ActivityLogTest {
    fun logLineRoundTrips() {
        val e = LogEntry(1_765_000_000_123L, Level.PHONE_ADMIN, "phone_shell",
            "echo \"hi\"\nline2\\tab\t\u0001 😀", "denied: \"no\"\r\n")
        val line = ActivityLog.line(e)
        check('\n' !in line && '\r' !in line, "line must be one line: $line")
        check(ActivityLog.parse(line) == e, "round trip: $line")
        check(line.startsWith("""{"t":1765000000123,"level":"PHONE_ADMIN","kind":"phone_shell","detail":"""), line)
        for (l in Level.entries) {
            val x = LogEntry(0L, l, "", "", "")
            check(ActivityLog.parse(ActivityLog.line(x)) == x, "level $l")
        }
    }

    fun unpairedSurrogateSurvivesAsEscape() {
        val e = LogEntry(5L, Level.OBSERVER, "k", "bad\ud800end", "ok")
        check(ActivityLog.parse(ActivityLog.line(e)) == e, "unpaired surrogate")
    }

    fun parseRejectsBadLinesWithoutThrowing() {
        val ok = """{"t":1,"level":"OBSERVER","kind":"k","detail":"d","result":"r"}"""
        check(ActivityLog.parse(ok) != null, "baseline")
        val bad = listOf(
            "", "not json", "{", "[]", "null", "42", "\"s\"",
            """{"t":1,"level":"ROOT","kind":"k","detail":"d","result":"r"}""",
            """{"t":1,"level":"observer","kind":"k","detail":"d","result":"r"}""",
            """{"t":"1","level":"OBSERVER","kind":"k","detail":"d","result":"r"}""",
            """{"t":1.5,"level":"OBSERVER","kind":"k","detail":"d","result":"r"}""",
            """{"level":"OBSERVER","kind":"k","detail":"d","result":"r"}""",
            """{"t":1,"level":"OBSERVER","kind":"k","detail":"d"}""",
            """{"t":1,"level":"OBSERVER","kind":1,"detail":"d","result":"r"}""",
            """{"t":1,"level":null,"kind":"k","detail":"d","result":"r"}""",
            ok + "x",
        )
        for (b in bad) check(ActivityLog.parse(b) == null, "accepted: $b")
    }
}

fun main() {
    ActivityLogTest.logLineRoundTrips()
    ActivityLogTest.unpairedSurrogateSurvivesAsEscape()
    ActivityLogTest.parseRejectsBadLinesWithoutThrowing()
}
