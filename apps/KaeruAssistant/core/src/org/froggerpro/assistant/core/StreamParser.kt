// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/** What the chat UI hears from one engine run. */
sealed class EngineEvent {
    data class Started(val sessionId: String) : EngineEvent()
    data class Text(val text: String) : EngineEvent()
    /** [inputJson] is the tool input as compact JSON, key order kept: approval cards show it verbatim. */
    data class ToolUse(val id: String, val name: String, val inputJson: String) : EngineEvent()
    data class ToolResult(val id: String, val text: String, val isError: Boolean) : EngineEvent()
    data class Finished(val ok: Boolean, val text: String, val sessionId: String?) : EngineEvent()
}

/**
 * Turns Claude Code `--output-format stream-json` stdout lines into [EngineEvent]s.
 * Lines that are not a JSON object (or are cut off mid-write) are ignored. Call [end] when
 * stdout closes: if no `result` line was seen it yields a failed [EngineEvent.Finished].
 */
class StreamParser {
    private var finished = false

    fun line(l: String): List<EngineEvent> {
        val obj = Json.parseOrNull(l) as? Map<*, *> ?: return emptyList()
        return when (obj["type"]) {
            "system" -> if (obj["subtype"] == "init") {
                (obj["session_id"] as? String)?.let { listOf(EngineEvent.Started(it)) } ?: emptyList()
            } else emptyList()
            "stream_event" -> {
                val event = obj["event"] as? Map<*, *> ?: return emptyList()
                val delta = event["delta"] as? Map<*, *> ?: return emptyList()
                if (event["type"] != "content_block_delta" || delta["type"] != "text_delta") return emptyList()
                val text = delta["text"] as? String ?: return emptyList()
                listOf(EngineEvent.Text(text))
            }
            "assistant" -> assistant(obj)
            "user" -> user(obj)
            "result" -> {
                finished = true
                listOf(EngineEvent.Finished(
                    ok = obj["subtype"] == "success" && obj["is_error"] != true,
                    text = obj["result"] as? String ?: "",
                    sessionId = obj["session_id"] as? String,
                ))
            }
            else -> emptyList()
        }
    }

    fun end(): List<EngineEvent> {
        if (finished) return emptyList()
        finished = true
        return listOf(EngineEvent.Finished(false, "The assistant stopped unexpectedly.", null))
    }

    private fun blocks(obj: Map<*, *>): List<Map<*, *>> {
        val content = (obj["message"] as? Map<*, *>)?.get("content") as? List<*> ?: return emptyList()
        return content.filterIsInstance<Map<*, *>>()
    }

    private fun assistant(obj: Map<*, *>): List<EngineEvent> = blocks(obj).mapNotNull { b ->
        when (b["type"]) {
            "text" -> (b["text"] as? String)?.let { EngineEvent.Text(it) }
            "tool_use" -> {
                val id = b["id"] as? String ?: return@mapNotNull null
                val name = b["name"] as? String ?: return@mapNotNull null
                EngineEvent.ToolUse(id, name, Json.stringify(b["input"] ?: emptyMap<String, Any?>()))
            }
            else -> null
        }
    }

    private fun user(obj: Map<*, *>): List<EngineEvent> = blocks(obj).mapNotNull { b ->
        if (b["type"] != "tool_result") return@mapNotNull null
        val id = b["tool_use_id"] as? String ?: return@mapNotNull null
        EngineEvent.ToolResult(id, resultText(b["content"]), b["is_error"] == true)
    }

    private fun resultText(c: Any?): String = when (c) {
        is String -> c
        is List<*> -> c.filterIsInstance<Map<*, *>>()
            .filter { it["type"] == "text" }
            .mapNotNull { it["text"] as? String }
            .joinToString("\n")
        else -> ""
    }
}
