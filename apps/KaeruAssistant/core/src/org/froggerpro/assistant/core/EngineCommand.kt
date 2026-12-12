// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/** One engine invocation: which level, which chroot, and what to say. */
data class EngineRun(
    val level: Level,
    val chroot: String,
    val prompt: String,
    val sessionId: String?,
    /** In-chroot path of the MCP config, `<level home>/mcp.json` (ruling R3). */
    val mcpConfigPath: String,
)

/** Builds the su command line that starts Claude Code at a level, and its MCP config. */
object EngineCommand {
    /** uid:gid:supplementary group of the chroot user kaeru-ai (3003 = Android inet). */
    const val UID = "2990:2990:3003"

    private const val OBSERVER_TOOLS =
        "mcp__kaeru__phone_status,mcp__kaeru__read_log,mcp__kaeru__list_download,mcp__kaeru__read_download"

    /** Single-quote [s] for sh: `'` becomes `'\''`; empty becomes `''`. */
    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Full command line for `su -c`. Every variable value is single-quoted; fixed flags are bare.
     * The prompt is NOT on the command line: `claude -p` reads it from stdin, which the runner
     * writes (so a prompt starting with `-` can never be parsed as an option).
     * BA_USER is always set for non-root levels: an empty one would silently mean chroot root.
     */
    fun shell(run: EngineRun): String {
        val sb = StringBuilder()
        sb.append("CHROOT=").append(q(run.chroot)).append(' ')
        if (!run.level.runsAsRoot) sb.append("BA_USER=").append(q(UID)).append(' ')
        sb.append("BA_HOME=").append(q(run.level.home)).append(' ')
        sb.append("sh /system_ext/bin/ba-enter.sh /usr/bin/env DISABLE_AUTOUPDATER=1 ")
        sb.append("/opt/kaeru-ai/bin/claude -p")
        sb.append(" --output-format stream-json --verbose")
        sb.append(" --mcp-config ").append(q(run.mcpConfigPath)).append(" --strict-mcp-config")
        sb.append(" --permission-prompt-tool mcp__kaeru__approve")
        if (run.sessionId != null) sb.append(" --resume ").append(q(run.sessionId))
        if (run.level == Level.OBSERVER) {
            sb.append(" --tools ").append(q("")).append(" --allowedTools ").append(OBSERVER_TOOLS)
        }
        return sb.toString()
    }

    /** JSON for `--mcp-config`: the one `kaeru` HTTP server on loopback with its bearer token. */
    fun mcpConfigJson(port: Int, token: String): String =
        "{\"mcpServers\":{\"kaeru\":{\"type\":\"http\",\"url\":\"http://127.0.0.1:$port/mcp\"," +
            "\"headers\":{\"Authorization\":\"Bearer ${jsonEscape(token)}\"}}}}"

    private fun jsonEscape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")
}
