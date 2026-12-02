// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class TldrExample(val description: String, val command: String)
data class TldrPage(val name: String, val summary: List<String>, val examples: List<TldrExample>)

/**
 * Offline tool examples from tldr-pages (English common + linux pages, CC BY 4.0), bundled as
 * assets/tldr/pages.tsv by tools/pack-tldr.py.
 */
object Tldr {
    const val CREDIT = "Examples: tldr-pages (tldr.sh), CC BY 4.0"
    private val lock = Mutex()
    @Volatile private var pages: Map<String, String>? = null

    private suspend fun all(ctx: Context): Map<String, String> = pages ?: lock.withLock {
        pages ?: withContext(Dispatchers.IO) {
            val m = HashMap<String, String>(8192)
            ctx.assets.open("tldr/pages.tsv").bufferedReader().useLines { lines ->
                for (l in lines) {
                    val t = l.indexOf('\t')
                    if (t > 0) m[l.substring(0, t)] = l.substring(t + 1)
                }
            }
            m
        }.also { pages = it }
    }

    /**
     * Pages for a tool: each of its commands that has one (package name as a fallback), plus
     * subcommand pages such as `nxc-smb` for its main commands.
     */
    suspend fun forTool(ctx: Context, t: Tool): List<TldrPage> {
        val m = all(ctx)
        val names = (t.commands + t.pkg).distinct().filter { m.containsKey(it) }.take(16)
        val subs = names.take(3).flatMap { n ->
            m.keys.filter { it.startsWith("$n-") && it !in names }.sorted().take(12)
        }
        return (names + subs).mapNotNull { page(m, it) }
    }

    /** `nxc-smb` -> `nxc smb` for a subcommand page of [base]; a command page stays as is. */
    fun invocation(page: String, commands: List<String>): String =
        if (page in commands) page
        else commands.firstOrNull { page.startsWith("$it-") }?.let { it + " " + page.removePrefix("$it-") } ?: page

    suspend fun page(ctx: Context, name: String): TldrPage? = page(all(ctx), name)

    private fun page(m: Map<String, String>, name: String, depth: Int = 0): TldrPage? {
        val raw = m[name] ?: return null
        val p = parse(name, raw)
        // Alias pages ("This command is an alias of `x`") only point at `tldr x`: follow once.
        if (depth == 0 && p.examples.isNotEmpty() && p.examples.all { it.command.startsWith("tldr ") }) {
            val target = p.examples.first().command.split(' ').last()
            page(m, target, 1)?.let { return it.copy(name = name, summary = p.summary + it.summary) }
        }
        return p
    }

    private fun parse(name: String, raw: String): TldrPage {
        val summary = ArrayList<String>()
        val examples = ArrayList<TldrExample>()
        var desc: String? = null
        for (line in raw.split('\u001e')) {
            when {
                line.startsWith("> ") -> summary += prose(line.substring(2))
                line.startsWith("- ") -> desc = prose(line.substring(2)).removeSuffix(":")
                line.length > 1 && line.startsWith("`") && line.endsWith("`") -> {
                    examples += TldrExample(desc.orEmpty(), line.substring(1, line.length - 1))
                    desc = null
                }
            }
        }
        return TldrPage(name, summary, examples)
    }

    /** Drop tldr markup from prose: `code`, <links>, and [m]nemonic brackets. */
    private fun prose(s: String) = s.replace("`", "")
        .replace(Regex("<(https?://[^>]+)>"), "$1")
        .replace(Regex("\\[([A-Za-z0-9]{1,3})\\]"), "$1")

    /** Placeholder spans in a tldr command, for highlighting: ranges of `{{...}}`. */
    val PLACEHOLDER = Regex("\\{\\{(.*?)\\}\\}")

    /**
     * A tldr command as something to edit and run as root in the chroot: option choices
     * `{{[-o|--output]}}` become the long form, other placeholders become `<name>`, and a
     * leading sudo is dropped.
     */
    fun toShell(cmd: String): String = PLACEHOLDER.replace(cmd) { mr ->
        val v = mr.groupValues[1]
        val opt = Regex("^\\[([^\\]|]+)\\|([^\\]]+)\\]$").find(v)
        if (opt != null) opt.groupValues[2] else "<$v>"
    }.removePrefix("sudo ")

    /** A tldr command for display: placeholders keep their text, without the braces. */
    fun display(cmd: String): String = PLACEHOLDER.replace(cmd) { mr ->
        val v = mr.groupValues[1]
        Regex("^\\[([^\\]|]+)\\|([^\\]]+)\\]$").find(v)?.groupValues?.get(2) ?: v
    }
}

/** A tool's own usage text, read inside the chroot: `<cmd> --help`, then `-h` if that says nothing. */
object ToolHelp {
    private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B[@-Z\\\\-_]")
    private val cache = HashMap<String, String>()

    suspend fun get(c: Chroot, cmd: String, ctx: Context? = null): String {
        val key = "${c.id}/$cmd"
        synchronized(cache) { cache[key] }?.let { return it }
        // stdin closed, killed after 8 s, output capped: some tools ignore --help and start working.
        val one = { flag: String ->
            "timeout -s KILL 8 ${Root.q(cmd)} $flag </dev/null 2>&1 | head -n 120 | head -c 12000"
        }
        val inner = "out=$(${one("--help")}); " +
            "[ \"$(printf %s \"\$out\" | wc -l)\" -lt 2 ] && out=$(${one("-h")}); printf '%s\\n' \"\$out\""
        val r = if (Root.available()) {
            val dir = ChrootTools.dir() ?: return "Chroot tools not found."
            Root.run(ChrootTools.enter(dir, c, inner), 40)
        } else if (ctx != null && ProotRuntime.isInstalled(ctx, c)) {
            ProotRuntime.runInProot(ctx, c, inner, 40)
        } else {
            return "Chroot ${c.label} is not installed yet."
        }
        val text = (r.out.ifBlank { r.err }).replace(ANSI, "").replace("\r", "")
            .lines().filterNot { it.startsWith("[chroot]") || it.startsWith("[${c.id}]") }
            .joinToString("\n").trim()
            .ifEmpty { "$cmd printed nothing for --help or -h." }
        synchronized(cache) { cache[key] = text }
        return text
    }
}
