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
            "ryu status", "ryu shell", "ryu role", "ryu mode", "ryu tool", "ryu fav",
            "calc", "cidr", "uuid", "pass", "clip", "glyph", "note", "sys", "info", "search")) {
            if (!Regex("(^|\\s)" + Regex.escape(k) + "(\\s|\\||$)", RegexOption.MULTILINE).containsMatchIn(text))
                throw AssertionError("help missing '$k'")
        }
    }

    fun offlineCliCommands() {
        eqC(Command.Calc("0xff + 1"), p("calc 0xff + 1"), "calc")
        eqC(true, p("calc") is Command.Unknown, "calc empty")
        eqC(Command.Encode("b64", "enc", "hello world"), p("b64 enc hello world"), "b64 enc")
        eqC(Command.Encode("b64", "dec", "aGk="), p("b64 dec aGk="), "b64 dec")
        eqC(Command.Encode("url", "enc", "a b"), p("url enc a b"), "url enc")
        eqC(Command.Encode("hex", "dec", "6162"), p("hex dec 6162"), "hex dec")
        eqC(true, p("b64 bad x") is Command.Unknown, "bad codec mode")
        eqC(Command.Hash("sha256", "hello"), p("sha256 hello"), "sha256")
        eqC(Command.Hash("md5", "hello"), p("md5 hello"), "md5")
        eqC(Command.Uuid, p("uuid"), "uuid")
        eqC(Command.Pass(20), p("pass"), "pass default")
        eqC(Command.Pass(32), p("pass 32"), "pass 32")
        eqC(true, p("pass abc") is Command.Unknown, "pass non-int")
        eqC(Command.Defang("https://a.b"), p("defang https://a.b"), "defang")
        eqC(Command.Refang("hxxps://a[.]b"), p("refang hxxps://a[.]b"), "refang")
        eqC(Command.Cidr("10.0.0.1/24"), p("cidr 10.0.0.1/24"), "cidr")
        eqC(true, p("cidr") is Command.Unknown, "cidr empty")
        eqC(Command.Clip("show"), p("clip"), "clip show")
        eqC(Command.Clip("clear"), p("clip clear"), "clip clear")
        eqC(Command.Clip("copy"), p("clip copy"), "clip copy")
        eqC(Command.Glyph("torch"), p("glyph torch"), "glyph torch")
        eqC(Command.Glyph("off"), p("glyph off"), "glyph off")
        eqC(true, p("glyph ../bad") is Command.Unknown, "glyph bad")
        eqC(Command.Note("list", ""), p("note"), "note list implicit")
        eqC(Command.Note("list", ""), p("note list"), "note list explicit")
        eqC(Command.Note("clear", ""), p("note clear"), "note clear")
        eqC(Command.Note("add", "buy milk"), p("note buy milk"), "note add")
        eqC(Command.Sys, p("sys"), "sys")
        eqC(Command.AppInfo("fire", AppEntry("Firefox", "pkg/Firefox")), p("info fire"), "info app")
        eqC(Command.AppInfo("zzzz", null), p("info zzzz"), "info missing app")
        val search = p("search fi") as Command.AppSearch
        eqC("fi", search.query, "search query")
        eqC(listOf(AppEntry("Files", "pkg/Files"), AppEntry("Firefox", "pkg/Firefox")), search.matches, "search matches")
    }
}

fun main() {
    CommandParserTest.ryuCommands()
    CommandParserTest.builtins()
    CommandParserTest.aliasCannotBurn()
    CommandParserTest.aliasCycleStops()
    CommandParserTest.helpListsEveryCommand()
    CommandParserTest.offlineCliCommands()
}
