// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.froggerpro.assistant.core.EngineCommand
import org.froggerpro.assistant.core.EngineEvent
import org.froggerpro.assistant.core.Level
import org.froggerpro.assistant.core.StreamParser
import org.froggerpro.common.KaeruRoot

internal object ChatEngine {
    private const val ENTER = "sh /system_ext/bin/ba-enter.sh"
    private const val CLAUDE = "/opt/kaeru-ai/bin/claude"
    private val chroot = "CHROOT=blackarch BA_USER=${EngineCommand.UID} BA_HOME=${Level.OBSERVER.home}"
    private val checkIdentity = """
        [ "${'$'}(id -u)" = 2990 ] && [ "${'$'}(id -g)" = 2990 ] || exit 76
        exec "${'$'}@"
    """.trimIndent()
    private val observer = "$chroot $ENTER /bin/sh -c ${KaeruRoot.q(checkIdentity)} sh"
    val signInCommand = "su -c ${KaeruRoot.q("$observer $CLAUDE auth login")}"

    data class Reply(
        val text: String,
        val sessionId: String? = null,
        val isError: Boolean = false,
        val telemetry: String? = null,
    )

    private val networkPreflight = """
        [ "${'$'}(id -u)" = 0 ] || exit 73
        mode=${'$'}(cat /data/local/kaeru/mode 2>/dev/null)
        guard=${'$'}(cat /data/local/kaeru/guard 2>/dev/null)
        case "${'$'}mode:${'$'}guard" in dark:*|rf:*|*:lab_airgap) exit 74 ;; esac
        [ -x /system_ext/bin/kaeru-chroot-exec ] && [ -r /system_ext/bin/ba-enter.sh ] || exit 75
        grep -Fq BA_USER /system_ext/bin/ba-enter.sh || exit 75
    """.trimIndent()

    suspend fun install(script: String): String = runInterruptible(Dispatchers.IO) {
        val command = """
            $networkPreflight
            CHROOT=blackarch $ENTER /usr/bin/timeout -k 5 270 /bin/sh -s -- install
        """.trimIndent()
        val result = KaeruRoot.exec(command, timeoutSec = 280, stdin = script, initNamespace = true)
        when (result.code) {
            0 -> "Engine installed. Sign in to Claude to start a chat."
            73 -> "Grant Kaeru Assistant root in KernelSU, then retry."
            74 -> "Engine installation needs Internet access. Leave the current restricted OS mode first."
            75 -> "Update RyuKaeruOS to a build with unprivileged chroot support."
            124 -> "Installation timed out. Check the connection before retrying."
            else -> "Installation failed. Check that the BlackArch chroot can mount and reach Claude."
        }
    }

    suspend fun authStatus(): String = runInterruptible(Dispatchers.IO) {
        val result = KaeruRoot.exec("$networkPreflight\n$observer $CLAUDE auth status", initNamespace = true)
        when (result.code) {
            0 -> "Signed in to Claude"
            74 -> "Cloud disabled by the current OS mode"
            else -> "Check installation, KernelSU permission and sign-in"
        }
    }

    suspend fun login(onUrl: (String) -> Unit): String = runInterruptible(Dispatchers.IO) {
        val output = StringBuilder()
        var offered = false
        val result = KaeruRoot.exec("$networkPreflight\n$observer /usr/bin/timeout 180 $CLAUDE auth login",
            timeoutSec = 190, initNamespace = true, maxOut = 32768, onChunk = { part ->
                output.append(part)
                if (!offered) {
                    val link = Regex("""https://(?:claude\.ai|console\.anthropic\.com|platform\.claude\.com)/[^\s\u001b]+(?=[\s\u001b])""")
                        .find(output)?.value
                    if (link != null) {
                        offered = true
                        onUrl(link)
                    }
                }
            })
        if (result.ok) "Signed in" else "Login did not finish. Use the terminal command for manual login."
    }

    suspend fun send(prompt: String, sessionId: String?, model: String, image: String?,
                     update: (String) -> Unit): Reply = runInterruptible(Dispatchers.IO) {
        require(model in listOf("default", "sonnet", "opus", "haiku"))
        val pick = if (model == "default") "" else "--model $model"
        val format = if (image == null) "" else "--input-format stream-json"
        val input = if (image == null) prompt else org.json.JSONObject()
            .put("type", "user").put("message", org.json.JSONObject().put("role", "user")
                .put("content", org.json.JSONArray()
                    .put(org.json.JSONObject().put("type", "image").put("source", org.json.JSONObject()
                        .put("type", "base64").put("media_type", "image/jpeg").put("data", image)))
                    .put(org.json.JSONObject().put("type", "text").put("text", prompt)))).toString()
        val resume = sessionId?.let { " --resume ${KaeruRoot.q(it)}" }.orEmpty()
        val command = """
            $networkPreflight
            $observer /usr/bin/env DISABLE_AUTOUPDATER=1 /usr/bin/timeout -k 5 115 $CLAUDE \
                -p $pick $format --output-format stream-json --include-partial-messages --verbose --safe-mode --disable-slash-commands \
                --tools '' --disallowedTools '*' --strict-mcp-config --mcp-config '{"mcpServers":{}}'$resume
        """.trimIndent()
        val partial = StringBuilder()
        val live = StreamParser()
        val parser = StreamParser()
        var response: EngineEvent.Finished? = null
        var startedSession: String? = null
        val text = StringBuilder()
        var unexpectedTool = false
        fun handleLine(line: String) {
            val obj = org.froggerpro.assistant.core.Json.parseOrNull(line) as? Map<*, *> ?: return
            if (obj["type"] == "stream_event") {
                for (event in live.line(line)) if (event is EngineEvent.Text) update(event.text)
                return
            }
            for (event in parser.line(line)) {
                when (event) {
                    is EngineEvent.Started -> startedSession = event.sessionId
                    is EngineEvent.Text -> text.append(event.text)
                    is EngineEvent.Finished -> response = event
                    is EngineEvent.ToolUse, is EngineEvent.ToolResult -> unexpectedTool = true
                }
            }
        }
        val result = KaeruRoot.exec(command, timeoutSec = 125, stdin = input, initNamespace = true,
            onChunk = { chunk ->
                partial.append(chunk)
                while (true) {
                    val end = partial.indexOf("\n")
                    if (end < 0) break
                    val line = partial.substring(0, end)
                    partial.delete(0, end + 1)
                    handleLine(line)
                }
            })
        if (partial.isNotEmpty()) handleLine(partial.toString())
        if (unexpectedTool) {
            return@runInterruptible Reply("The engine returned an unexpected tool event.", isError = true)
        }
        val completed = response
        if (result.ok && completed?.ok == true) {
            val answer = completed.text.ifBlank { text.toString() }
            if (answer.isNotBlank()) return@runInterruptible Reply(answer, completed.sessionId ?: startedSession)
        }
        val output = result.text
        val detail = when {
            result.code == 73 || output.contains("permission denied", ignoreCase = true)
                && !output.contains(CLAUDE) -> "Grant Kaeru Assistant root in KernelSU, then retry."
            result.code == 74 -> "Cloud chat is unavailable in Dark, RF Silent, or the Lab airgap."
            result.code == 75 -> "Update RyuKaeruOS to a build with unprivileged chroot support."
            result.code == 76 -> "The engine launcher failed to drop root. Update RyuKaeruOS before retrying."
            result.code == 124 -> "The assistant timed out. Check the connection and retry."
            output.contains("not logged in", true) || output.contains("/login", true) ||
                output.contains("authentication", true) -> "Sign in to Claude using Setup, then retry."
            result.code == 127 && !output.contains(CLAUDE) ->
                "The root helper or engine could not start. Check KernelSU access and the engine setup."
            output.contains("unknown option", true) -> "Update Claude Code in the engine chroot."
            output.contains("not found", true) || output.contains("No such file", true) ->
                "Set up the Claude Code engine in the BlackArch chroot, then sign in."
            else -> "The assistant returned no reply. Check the BlackArch engine and network connection."
        }
        Reply(detail, isError = true)
    }
}
