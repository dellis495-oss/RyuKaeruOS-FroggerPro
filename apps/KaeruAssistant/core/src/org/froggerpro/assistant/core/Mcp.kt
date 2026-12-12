// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** What an approval card shows: the tool and its exact input JSON, never model-written text. */
data class Approval(val tool: String, val exactInput: String, val level: Level)

interface McpHost {
    fun level(): Level
    suspend fun approve(a: Approval): Boolean
    suspend fun phoneStatus(): String
    suspend fun readLog(lines: Int): String
    suspend fun listDownload(): String
    /** [name] never contains '/' or "..": the handler rejects those before calling. */
    suspend fun readDownload(name: String): String
    suspend fun phoneShell(command: String): String
}

/** JSON-RPC 2.0 MCP handler. The security gate: tools exist per level, checked at call time. */
class McpHandler(private val token: String, private val host: McpHost) {
    init {
        require(token.length >= 64 && token.all { it in '0'..'9' || it in 'a'..'f' }) { "token must be 64+ lowercase hex chars" }
    }

    /** True when any string or key anywhere in [v] has an unpaired surrogate (shown differently from what is run). */
    private fun hasBadSurrogate(v: Any?): Boolean = when (v) {
        is String -> Json.hasUnpairedSurrogate(v)
        is Map<*, *> -> v.entries.any { hasBadSurrogate(it.key) || hasBadSurrogate(it.value) }
        is List<*> -> v.any { hasBadSurrogate(it) }
        else -> false
    }

    private class ToolResult(val text: String, val isError: Boolean = false)

    private class Tool(
        val name: String,
        val minLevel: Level,
        val description: String,
        val properties: Map<String, Any?>,
        val required: List<String>,
        val run: suspend (Map<String, Any?>) -> ToolResult,
    )

    private fun prop(type: String, description: String) = mapOf("type" to type, "description" to description)

    private val tools: List<Tool> = listOf(
        Tool("phone_status", Level.OBSERVER, "Report the phone's current status.", emptyMap(), emptyList()) {
            ToolResult(host.phoneStatus())
        },
        Tool("read_log", Level.OBSERVER, "Read the most recent lines of the Kaeru log.",
            mapOf("lines" to prop("integer", "Number of lines to read, at least 1.")), listOf("lines")) { args ->
            val n = (args["lines"] as? Number)?.toLong()
            if (n == null || n < 1 || n > Int.MAX_VALUE) ToolResult("lines must be a positive integer", true)
            else ToolResult(host.readLog(n.toInt()))
        },
        Tool("list_download", Level.OBSERVER, "List files in the download folder.", emptyMap(), emptyList()) {
            ToolResult(host.listDownload())
        },
        Tool("read_download", Level.OBSERVER, "Read one file from the download folder by name.",
            mapOf("name" to prop("string", "File name, without any path.")), listOf("name")) { args ->
            val name = args["name"] as? String
            if (name == null || name.isEmpty() || name.contains('/') || name.contains('\\') ||
                name.contains('\u0000') || name.contains("..") || name == ".") ToolResult("invalid file name", true)
            else ToolResult(host.readDownload(name))
        },
        Tool("approve", Level.OPERATOR, "Permission prompt tool: asks the user to approve a tool call.",
            mapOf("tool_name" to prop("string", "Name of the tool awaiting permission."),
                "input" to prop("object", "The tool's input.")), listOf("tool_name", "input")) { args ->
            val toolName = args["tool_name"] as? String
            val input = args["input"]
            if (toolName.isNullOrEmpty() || input !is Map<*, *> || Json.hasUnpairedSurrogate(toolName) || hasBadSurrogate(input)) {
                ToolResult("""{"behavior":"deny","message":"Malformed approval request."}""")
            } else {
                val exact = Json.stringify(input)
                if (host.approve(Approval(toolName, exact, host.level()))) {
                    ToolResult("""{"behavior":"allow","updatedInput":$exact}""")
                } else {
                    ToolResult("""{"behavior":"deny","message":"Denied by the user."}""")
                }
            }
        },
        Tool("phone_shell", Level.PHONE_ADMIN, "Run a shell command on the phone as root, after the user approves it.",
            mapOf("command" to prop("string", "The command to run.")), listOf("command")) { args ->
            val command = args["command"] as? String
            val level = host.level()
            if (command.isNullOrEmpty() || Json.hasUnpairedSurrogate(command)) ToolResult("command must be a non-empty string without unpaired surrogates", true)
            else if (level != Level.PHONE_ADMIN) ToolResult("phone_shell is not available at this level", true)
            else if (!host.approve(Approval("phone_shell", command, level))) ToolResult("Denied by the user.", true)
            // The card may have been open for a while: the level can have dropped meanwhile.
            else if (host.level() != Level.PHONE_ADMIN) ToolResult("Phone admin ended before the command ran.", true)
            else ToolResult(host.phoneShell(command))
        },
    )

    private fun available(level: Level) = tools.filter { level >= it.minLevel }

    /** Returns the HTTP status and JSON body (null body for 401 and 202). */
    suspend fun handle(authHeader: String?, body: String): Pair<Int, String?> {
        if (!tokenOk(authHeader)) return 401 to null
        val msg = Json.parseOrNull(body) ?: return 400 to error("null", -32700, "Parse error")
        if (msg !is Map<*, *>) return 400 to error("null", -32600, "Invalid Request")
        val hasId = msg.containsKey("id")
        val id = if (hasId) Json.stringify(msg["id"]) else "null"
        val method = msg["method"] as? String
        if (!hasId) return 202 to null   // notification: never answered
        if (method == null) return 400 to error(id, -32600, "Invalid Request")
        val params = msg["params"] as? Map<*, *>
        return when (method) {
            "initialize" -> 200 to result(id, """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"kaeru","version":"1"}}""")
            "ping" -> 200 to result(id, "{}")
            "tools/list" -> 200 to result(id, listJson())
            "tools/call" -> {
                val name = params?.get("name") as? String ?: return 200 to error(id, -32602, "Invalid params")
                val args = (params["arguments"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value } ?: emptyMap()
                200 to result(id, callJson(name, args))
            }
            else -> 200 to error(id, -32601, "Method not found")
        }
    }

    private fun tokenOk(header: String?): Boolean {
        if (header == null) return false
        return MessageDigest.isEqual(header.toByteArray(Charsets.UTF_8), "Bearer $token".toByteArray(Charsets.UTF_8))
    }

    private fun listJson(): String {
        val list = available(host.level()).map {
            mapOf("name" to it.name, "description" to it.description,
                "inputSchema" to mapOf("type" to "object", "properties" to it.properties, "required" to it.required))
        }
        return Json.stringify(mapOf("tools" to list))
    }

    private suspend fun callJson(name: String, args: Map<String, Any?>): String {
        // Level is read now, not at list time: a tool absent at this level is an unknown tool.
        val tool = available(host.level()).firstOrNull { it.name == name }
        val r = if (tool == null) ToolResult("Unknown tool: $name", true) else try {
            tool.run(args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("Tool failed: ${e.message ?: e.javaClass.simpleName}", true)
        }
        return """{"content":[{"type":"text","text":${Json.quote(r.text)}}],"isError":${r.isError}}"""
    }

    private fun result(id: String, resultJson: String) = """{"jsonrpc":"2.0","id":$id,"result":$resultJson}"""

    private fun error(id: String, code: Int, message: String) =
        """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":${Json.quote(message)}}}"""
}
