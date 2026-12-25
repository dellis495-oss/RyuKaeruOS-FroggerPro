// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.net.URI

/** Built-in OpenAI-compatible cloud/remote presets. Any compatible URL can be used via [CUSTOM]. */
enum class CloudPreset(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
) {
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", true),
    GEMINI("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", true),
    OLLAMA("ollama", "Ollama", "http://127.0.0.1:11434/v1", "llama3.2", false),
    CUSTOM("custom", "Custom", "", "", false);

    companion object {
        fun fromId(id: String?): CloudPreset = entries.firstOrNull { it.id == id } ?: OPENAI
    }
}

data class CloudConfig(
    val preset: CloudPreset = CloudPreset.OPENAI,
    val baseUrl: String = CloudPreset.OPENAI.defaultBaseUrl,
    val model: String = CloudPreset.OPENAI.defaultModel,
) {
    val effectiveBaseUrl: String
        get() = OpenAiProtocol.normalizeBaseUrl(baseUrl.ifBlank { preset.defaultBaseUrl })

    val effectiveModel: String
        get() = model.trim().ifBlank { preset.defaultModel }

    val hostLabel: String
        get() = runCatching { URI(effectiveBaseUrl).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: preset.label

    val isLoopback: Boolean
        get() = OpenAiProtocol.isLoopbackUrl(effectiveBaseUrl)
}

sealed interface SseEvent {
    data class Delta(val text: String) : SseEvent
    data object Done : SseEvent
    data object ToolCall : SseEvent
    data class Error(val message: String) : SseEvent
    data object Ignore : SseEvent
}

/**
 * Pure Kotlin OpenAI-compatible Chat Completions protocol helpers.
 * Zero Android dependencies so every rule is verified by host unit tests.
 */
object OpenAiProtocol {
    fun normalizeBaseUrl(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.endsWith("/chat/completions")) {
            s = s.removeSuffix("/chat/completions").trimEnd('/')
        }
        return s
    }

    fun isLoopbackHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return false
        return h == "localhost" || h == "127.0.0.1" || h == "::1"
    }

    fun isLoopbackUrl(raw: String): Boolean {
        val uri = runCatching { URI(normalizeBaseUrl(raw)) }.getOrNull() ?: return false
        return isLoopbackHost(uri.host)
    }

    /** Returns an error message if [raw] is not a safe endpoint URL, or null when valid. */
    fun validateEndpointUrl(raw: String): String? {
        val cleaned = normalizeBaseUrl(raw)
        if (cleaned.isEmpty()) return "Enter an API base URL in Setup."
        if (cleaned.any { it.isWhitespace() || it.code < 0x20 }) return "The API base URL contains invalid characters."
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return "Invalid API base URL."
        val scheme = uri.scheme?.lowercase() ?: return "API base URL must start with https://."
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return "API base URL is missing a host."
        if (!uri.userInfo.isNullOrEmpty()) return "Do not put credentials in the API URL. Use the API key field."
        return when (scheme) {
            "https" -> null
            "http" -> if (isLoopbackHost(host)) null else "Use https:// for remote servers (http:// is allowed only for localhost/127.0.0.1)."
            else -> "Unsupported URL scheme '$scheme'. Use https://."
        }
    }

    fun chatCompletionsUrl(baseUrl: String): String = "${normalizeBaseUrl(baseUrl)}/chat/completions"

    fun modelsUrl(baseUrl: String): String = "${normalizeBaseUrl(baseUrl)}/models"

    /**
     * Builds an OpenAI `/v1/chat/completions` streaming request body.
     * Tools are never advertised; the server receives only the system prompt, recent turns,
     * and the current user message (optionally with one JPEG image data URI).
     */
    fun buildChatRequest(
        model: String,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        prompt: String,
        imageBase64: String? = null,
    ): String {
        val messages = ArrayList<Map<String, Any?>>()
        if (systemPrompt.isNotBlank()) {
            messages.add(linkedMapOf("role" to "system", "content" to systemPrompt))
        }
        for ((q, a) in history) {
            if (q.isNotBlank() && a.isNotBlank()) {
                messages.add(linkedMapOf("role" to "user", "content" to q))
                messages.add(linkedMapOf("role" to "assistant", "content" to a))
            }
        }
        val userContent: Any = if (imageBase64.isNullOrBlank()) {
            prompt
        } else {
            listOf(
                linkedMapOf("type" to "text", "text" to prompt),
                linkedMapOf(
                    "type" to "image_url",
                    "image_url" to linkedMapOf("url" to "data:image/jpeg;base64,$imageBase64"),
                ),
            )
        }
        messages.add(linkedMapOf("role" to "user", "content" to userContent))
        val body = linkedMapOf<String, Any?>(
            "model" to model.trim(),
            "stream" to true,
            "messages" to messages,
        )
        return Json.stringify(body)
    }

    /** Parses a single SSE line (or plain JSON line from a non-streaming endpoint). */
    fun parseSseLine(rawLine: String): SseEvent {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith(":")) return SseEvent.Ignore
        val payload = when {
            line.startsWith("data:") -> line.removePrefix("data:").trim()
            line.startsWith("{") -> line
            else -> return SseEvent.Ignore
        }
        if (payload.isEmpty()) return SseEvent.Ignore
        if (payload == "[DONE]") return SseEvent.Done
        val obj = Json.parseOrNull(payload) as? Map<*, *> ?: return SseEvent.Ignore
        val err = obj["error"]
        if (err is Map<*, *>) {
            val msg = err["message"]?.toString()?.trim().orEmpty()
            return SseEvent.Error(msg.ifEmpty { "Provider returned an error." })
        } else if (err is String && err.isNotBlank()) {
            return SseEvent.Error(err.trim())
        }
        val choices = obj["choices"] as? List<*> ?: return SseEvent.Ignore
        val first = choices.firstOrNull() as? Map<*, *> ?: return SseEvent.Ignore
        val delta = first["delta"] as? Map<*, *>
        if (delta != null) {
            val tc = delta["tool_calls"] as? List<*>
            if (!tc.isNullOrEmpty() || delta["function_call"] != null) return SseEvent.ToolCall
            val text = delta["content"] as? String
            if (!text.isNullOrEmpty()) return SseEvent.Delta(text)
            return SseEvent.Ignore
        }
        val message = first["message"] as? Map<*, *>
        if (message != null) {
            val tc = message["tool_calls"] as? List<*>
            if (!tc.isNullOrEmpty() || message["function_call"] != null) return SseEvent.ToolCall
            val text = message["content"] as? String
            if (!text.isNullOrEmpty()) return SseEvent.Delta(text)
        }
        return SseEvent.Ignore
    }

    /** Parses OpenAI `GET /v1/models` response into sorted model IDs (capped at 200). */
    fun parseModelsList(body: String): List<String> {
        val obj = Json.parseOrNull(body) as? Map<*, *> ?: return emptyList()
        val data = obj["data"] as? List<*> ?: return emptyList()
        return data.mapNotNull { item ->
            (item as? Map<*, *>)?.get("id")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct().sorted().take(200)
    }

    fun extractErrorMessage(body: String): String {
        val obj = Json.parseOrNull(body) as? Map<*, *>
        val err = obj?.get("error")
        val raw = when (err) {
            is Map<*, *> -> err["message"]?.toString().orEmpty()
            is String -> err
            else -> obj?.get("message")?.toString() ?: body
        }
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return ReportRedactor.redact(line).take(160)
    }

    fun explainHttpError(code: Int, body: String, host: String): String {
        val detail = extractErrorMessage(body)
        return when (code) {
            401, 403 -> "Authentication failed for $host. Check your API key in Setup."
            404 -> if (detail.isNotEmpty()) "Endpoint or model not found ($detail). Check Base URL and Model in Setup."
                else "Endpoint or model not found on $host. Check Base URL and Model in Setup."
            429 -> "Rate limit or quota reached on $host. Try again later or switch provider."
            in 500..599 -> "Server error ($code) from $host. Try again shortly."
            else -> if (detail.isNotEmpty()) "Request failed ($code): $detail" else "Request failed ($code) from $host."
        }
    }
}
