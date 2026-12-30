// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** Parses one terminal line. Typed or aliased "burn" only ever shows the hold-to-burn button. */
class CommandParser(val aliases: Map<String, String>) {
    fun parse(line: String, apps: List<AppEntry>): Command = parse(line.trim(), apps, depth = 0, original = line.trim())

    private fun parse(line: String, apps: List<AppEntry>, depth: Int, original: String): Command {
        if (line.isEmpty()) return Command.Unknown(original)
        val words = line.split(WS)
        val head = words[0]
        val tail = line.substring(head.length).trim()
        when (head) {
            "burn" -> return if (words.size == 1) Command.ShowBurnButton else Command.Unknown(original)
            "ryu" -> return ryu(words.drop(1), original)
            "alias" -> return alias(tail, original)
            "unalias" -> return if (words.size == 2 && ALIAS_NAME.matches(words[1])) Command.AliasRemove(words[1]) else Command.Unknown(original)
            "calc" -> return if (tail.isNotEmpty()) Command.Calc(tail) else Command.Unknown(original)
            "b64", "url", "hex" -> return codec(head, tail, original)
            "sha256", "md5" -> return if (tail.isNotEmpty()) Command.Hash(head, tail) else Command.Unknown(original)
            "uuid" -> return if (words.size == 1) Command.Uuid else Command.Unknown(original)
            "pass" -> return pass(words, original)
            "defang" -> return if (tail.isNotEmpty()) Command.Defang(tail) else Command.Unknown(original)
            "refang" -> return if (tail.isNotEmpty()) Command.Refang(tail) else Command.Unknown(original)
            "cidr" -> return if (words.size == 2) Command.Cidr(words[1]) else Command.Unknown(original)
            "clip" -> return clip(words, original)
            "glyph" -> return if (words.size == 2 && GLYPH_CUE.matches(words[1])) Command.Glyph(words[1].lowercase()) else Command.Unknown(original)
            "note" -> return note(words, tail)
            "timer" -> return if (words.size == 2) timer(words[1]) ?: Command.Unknown(original) else Command.Unknown(original)
            "port" -> return words.getOrNull(1)?.takeIf { words.size == 2 }?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?.let { Command.Port(it) } ?: Command.Unknown(original)
            "sys" -> return if (words.size == 1) Command.Sys else Command.Unknown(original)
            "info" -> return if (tail.isNotEmpty()) Command.AppInfo(tail, FuzzyMatcher.rank(tail, apps, limit = 1).firstOrNull()) else Command.Unknown(original)
            "search" -> return if (tail.isNotEmpty()) Command.AppSearch(tail, FuzzyMatcher.rank(tail, apps, limit = 12)) else Command.Unknown(original)
        }
        if (words.size == 1) {
            when (line) {
                "aliases" -> return Command.AliasList
                "settings", "wifi", "bt" -> return Command.Settings(line)
                "torch" -> return Command.Torch
                "clear" -> return Command.Clear
                "help" -> return Command.Help
            }
        }
        aliases[line]?.let { target ->
            return if (depth >= MAX_ALIAS_DEPTH) Command.Unknown(original) else parse(target.trim(), apps, depth + 1, original)
        }
        return FuzzyMatcher.rank(line, apps, limit = 1).firstOrNull()?.let { Command.Launch(it) } ?: Command.Unknown(original)
    }

    private fun codec(codec: String, tail: String, original: String): Command {
        if (tail.isEmpty()) return Command.Unknown(original)
        val sp = tail.indexOfFirst { it.isWhitespace() }
        if (sp <= 0) return Command.Unknown(original)
        val rawMode = tail.substring(0, sp).lowercase()
        val mode = when (rawMode) {
            "enc", "encode", "e" -> "enc"
            "dec", "decode", "d" -> "dec"
            else -> return Command.Unknown(original)
        }
        val payload = tail.substring(sp).trimStart()
        return if (payload.isNotEmpty()) Command.Encode(codec, mode, payload) else Command.Unknown(original)
    }

    private fun pass(words: List<String>, original: String): Command = when (words.size) {
        1 -> Command.Pass(CliTools.DEFAULT_PASS_LEN)
        2 -> words[1].toIntOrNull()?.let { Command.Pass(it.coerceIn(CliTools.MIN_PASS_LEN, CliTools.MAX_PASS_LEN)) }
            ?: Command.Unknown(original)
        else -> Command.Unknown(original)
    }

    /** "45s", "5m", "1h30m"; a bare number is minutes. At most 24 hours, the limit of Android's timer. */
    private fun timer(text: String): Command? {
        val m = TIMER.matchEntire(if (text.all { it in '0'..'9' }) "${text}m" else text.lowercase()) ?: return null
        val (h, min, s) = m.destructured
        val total = (h.toLongOrNull() ?: 0L) * 3600 + (min.toLongOrNull() ?: 0L) * 60 + (s.toLongOrNull() ?: 0L)
        return if (total in 1L..86_400L) Command.Timer(total.toInt()) else null
    }

    private fun clip(words: List<String>, original: String): Command = when {
        words.size == 1 -> Command.Clip("show")
        words.size == 2 && words[1] in setOf("clear", "copy", "show") -> Command.Clip(words[1])
        else -> Command.Unknown(original)
    }

    private fun note(words: List<String>, tail: String): Command = when {
        words.size == 1 || (words.size == 2 && words[1] == "list") -> Command.Note("list", "")
        words.size == 2 && words[1] == "clear" -> Command.Note("clear", "")
        else -> Command.Note("add", tail)
    }

    private fun ryu(args: List<String>, original: String): Command {
        val bad = Command.Unknown(original)
        return when (args.getOrNull(0)) {
            "status" -> if (args.size == 1) Command.Status else bad
            "shell" -> when {
                args.size == 1 -> Command.Bridge("shell")
                args.size == 2 && args[1] in BridgeSyntax.CHROOTS -> Command.Bridge("shell:" + args[1])
                else -> bad
            }
            "role" -> arg(args, BridgeSyntax.ROLE)?.let { Command.Bridge("role:$it") } ?: bad
            "mode" -> arg(args, BridgeSyntax.MODE)?.let { Command.Bridge("osmode:$it") } ?: bad
            "tool" -> arg(args, BridgeSyntax.TOOL)?.let { Command.Bridge("tool:$it") } ?: bad
            "fav" -> arg(args, BridgeSyntax.FAV)?.let { Command.Bridge("fav:$it") } ?: bad
            else -> bad
        }
    }

    private fun arg(args: List<String>, re: Regex): String? = args.takeIf { it.size == 2 }?.get(1)?.takeIf { re.matches(it) }

    private fun alias(rest: String, original: String): Command {
        val eq = rest.indexOf('=')
        if (eq <= 0) return Command.Unknown(original)
        val name = rest.substring(0, eq).trim()
        val target = rest.substring(eq + 1).trim()
        return if (ALIAS_NAME.matches(name) && target.isNotEmpty()) Command.AliasSet(name, target) else Command.Unknown(original)
    }

    companion object {
        const val MAX_ALIAS_DEPTH = 5
        val HELP_LINES = listOf(
            "<app name>              fuzzy-launch an app",
            "search <query>          fuzzy-search apps + packages",
            "info <app>              open App Info settings",
            "calc <expr>             calculator (dec/hex/bin, 0x/0b)",
            "cidr <ip/prefix>        IPv4 subnet calculator",
            "b64|url|hex <enc|dec> <text>",
            "sha256|md5 <text>       compute digest",
            "defang|refang <text>    OSINT indicator defang/refang",
            "uuid                    generate UUIDv4",
            "pass [len]              offline CSPRNG password",
            "clip [copy|clear]       inspect, copy last, or clear clipboard",
            "glyph <cue|torch|off>   trigger KaeruGlyph cue/torch",
            "note [text|list|clear]  local scratchpad notes",
            "timer <time>            start a timer: 45s, 5m, 1h30m",
            "port <number>           what a port is normally used for",
            "sys                     battery, RAM, storage, IP/VPN",
            "ryu status              chroots, posture, tor",
            "ryu shell [kali|blackarch|alpine|parrot]",
            "ryu role <ROLE>         open a RyuHeart role board",
            "ryu mode <posture>      switch OS posture",
            "ryu tool <name>         RyuHeart tool search",
            "ryu fav <id>            run a saved favorite",
            "alias <name>=<text>     define an alias",
            "unalias <name>          remove an alias",
            "aliases                 list aliases",
            "settings | wifi | bt    open settings panels",
            "torch                   toggle the flashlight",
            "clear                   clear this session",
            "burn                    show the hold-to-erase button (with root: Android and Linux)",
            "help                    this list",
        )
        private val WS = Regex("\\s+")
        private val TIMER = Regex("(?:(\\d{1,5})h)?(?:(\\d{1,5})m)?(?:(\\d{1,5})s)?")
        private val ALIAS_NAME = Regex("^[a-z0-9_-]{1,32}$")
        private val GLYPH_CUE = Regex("^[A-Za-z0-9_-]{1,24}$")
    }
}
