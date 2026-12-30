// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun p(line: String) = CommandParser(emptyMap()).parse(line, emptyList())
private fun eq(want: Any?, got: Any?, what: String) = check(want == got) { "$what: wanted $want, got $got" }

fun main() {
    eq(Command.Timer(300), p("timer 5m"), "minutes")
    eq(Command.Timer(45), p("timer 45s"), "seconds")
    eq(Command.Timer(5400), p("timer 1h30m"), "hours and minutes")
    eq(Command.Timer(600), p("timer 10"), "a bare number is minutes")
    eq(Command.Timer(86400), p("timer 24h"), "longest")
    for (bad in listOf("timer", "timer 0", "timer 0m", "timer 25h", "timer 5x", "timer m", "timer 5m now", "timer 99999999999h"))
        check(p(bad) is Command.Unknown) { "should refuse '$bad'" }

    eq(Command.Port(443), p("port 443"), "port")
    for (bad in listOf("port", "port 0", "port 65536", "port -1", "port ssh", "port 1 2"))
        check(p(bad) is Command.Unknown) { "should refuse '$bad'" }

    check("HTTPS" in PortBook.describe(443))
    check("SSH" in PortBook.describe(22))
    check("ADB" in PortBook.describe(5555))
    check("no well-known use" in PortBook.describe(4))
    check("temporary" in PortBook.describe(50000))
    val help = CommandParser.HELP_LINES.joinToString("\n")
    check("timer <time>" in help && "port <number>" in help) { "help" }
}
