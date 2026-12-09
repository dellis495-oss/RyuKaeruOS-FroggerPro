// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** Parses one terminal line. Typed or aliased "burn" only ever shows the hold-to-burn button. */
class CommandParser(val aliases: Map<String, String>) {
    fun parse(line: String, apps: List<AppEntry>): Command = parse(line.trim(), apps, depth = 0, original = line.trim())

    private fun parse(line: String, apps: List<AppEntry>, depth: Int, original: String): Command {
        if (line.isEmpty()) return Command.Unknown(original)
        val words = line.split(WS)
        when (words[0]) {
            "burn" -> return if (words.size == 1) Command.ShowBurnButton else Command.Unknown(original)
            "ryu" -> return ryu(words.drop(1), original)
            "alias" -> return alias(line.removePrefix("alias").trim(), original)
            "unalias" -> return if (words.size == 2 && ALIAS_NAME.matches(words[1])) Command.AliasRemove(words[1]) else Command.Unknown(original)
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
            "burn                    show the hold-to-burn button",
            "help                    this list",
        )
        private val WS = Regex("\\s+")
        private val ALIAS_NAME = Regex("^[a-z0-9_-]{1,32}$")
    }
}
