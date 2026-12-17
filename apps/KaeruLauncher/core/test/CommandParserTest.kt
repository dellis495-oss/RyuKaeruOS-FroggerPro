// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqC(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object CommandParserTest {
    private val apps = listOf("Signal", "Settings", "Firefox", "Files").map { AppEntry(it, "pkg/$it") }
    private fun p(line: String, aliases: Map<String, String> = emptyMap()) = CommandParser(aliases).parse(line, apps)

    fun ryuCommands() {
        eqC(Command.Bridge("shell"), p("ryu shell"), "shell")
        eqC(Command.Bridge("shell:kali"), p("ryu shell kali"), "shell kali")
        eqC(Command.Bridge("shell:parrot"), p("ryu shell parrot"), "shell parrot")
        eqC(true, p("ryu shell debian") is Command.Unknown, "unknown chroot")
        eqC(Command.Bridge("role:BLUE"), p("ryu role BLUE"), "role")
        eqC(Command.Bridge("osmode:hardened"), p("ryu mode hardened"), "mode")
        eqC(Command.Bridge("tool:nmap"), p("ryu tool nmap"), "tool")
        eqC(Command.Bridge("fav:a1_b"), p("ryu fav a1_b"), "fav")
        eqC(Command.Status, p("ryu status"), "status")
        for (bad in listOf("ryu role ../x", "ryu mode a/b", "ryu tool ../x", "ryu fav x/y", "ryu role", "ryu", "ryu nope"))
            eqC(true, p(bad) is Command.Unknown, "reject '$bad'")
    }

    fun builtins() {
        eqC(Command.AliasSet("cam", "camera app"), p("alias cam=camera app"), "alias set")
        eqC(true, p("alias Bad Name=x") is Command.Unknown, "bad alias name")
        eqC(Command.AliasRemove("cam"), p("unalias cam"), "unalias")
        eqC(Command.AliasList, p("aliases"), "aliases")
        eqC(Command.Settings("settings"), p("settings"), "settings")
        eqC(Command.Settings("wifi"), p("wifi"), "wifi")
        eqC(Command.Settings("bt"), p("bt"), "bt")
        eqC(Command.Torch, p("torch"), "torch")
        eqC(Command.Clear, p("clear"), "clear")
        eqC(Command.Help, p("help"), "help")
        eqC(Command.Launch(AppEntry("Firefox", "pkg/Firefox")), p("fire"), "fuzzy launch")
        eqC(true, p("zzzz") is Command.Unknown, "nothing matches")
        eqC(Command.Launch(AppEntry("Signal", "pkg/Signal")), p("s", mapOf("s" to "signal")), "alias to app")
    }

    fun aliasCannotBurn() {
        eqC(Command.ShowBurnButton, p("burn"), "typed burn shows button")
        eqC(Command.ShowBurnButton, p("  burn  "), "trimmed burn")
        val upper = p("BURN")
        eqC(false, upper == Command.ShowBurnButton, "BURN is not burn")
        eqC(Command.ShowBurnButton, p("x", mapOf("x" to "burn")), "alias to burn shows button")
        eqC(Command.ShowBurnButton, p("y", mapOf("y" to "x", "x" to "burn")), "chained alias to burn")
        val inputs = listOf("burn", "BURN", "ryu burn", "ryu tool burn", "ryu fav burn", "x", "alias b=burn", "burn now")
        for (i in inputs) {
            val c = p(i, mapOf("x" to "burn"))
            eqC(false, c == Command.Bridge("burn"), "never Bridge(burn) for '$i'")
        }
    }

    fun aliasCycleStops() {
        eqC(Command.Unknown("a"), p("a", mapOf("a" to "b", "b" to "a")), "two-cycle")
        eqC(Command.Unknown("a"), p("a", mapOf("a" to "a")), "self alias")
    }

    fun helpListsEveryCommand() {
        val text = CommandParser.HELP_LINES.joinToString("\n")
        for (k in listOf("burn", "alias", "unalias", "aliases", "settings", "wifi", "bt", "torch", "clear", "help",
            "ryu status", "ryu shell", "ryu role", "ryu mode", "ryu tool", "ryu fav")) {
            if (!Regex("(^|\\s)" + Regex.escape(k) + "(\\s|$)", RegexOption.MULTILINE).containsMatchIn(text))
                throw AssertionError("help missing '$k'")
        }
    }
}

fun main() {
    CommandParserTest.ryuCommands()
    CommandParserTest.builtins()
    CommandParserTest.aliasCannotBurn()
    CommandParserTest.aliasCycleStops()
    CommandParserTest.helpListsEveryCommand()
}
