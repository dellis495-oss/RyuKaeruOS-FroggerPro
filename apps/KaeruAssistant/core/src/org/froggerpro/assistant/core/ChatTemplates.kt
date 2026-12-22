// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Pure Kotlin prompt templates for offline llama.cpp GGUF models.
 * Sanitizes template control markers out of untrusted user/document text so pasted input
 * cannot inject fake system/assistant turns across ChatML, Llama-3, or Gemma templates.
 */
enum class ChatTemplate(
    val id: String,
    val label: String,
    val families: String,
) {
    CHATML("chatml", "ChatML", "Qwen / Yi / SmolLM"),
    LLAMA3("llama3", "Llama 3", "Llama 3.x / Instruct"),
    GEMMA("gemma", "Gemma", "Gemma 2 / 3"),
    ;

    fun sanitize(text: String): String = when (this) {
        CHATML, LLAMA3 -> text.replace("<|", "< |")
        GEMMA -> text
            .replace("<start_of_turn>", "< start_of_turn >")
            .replace("<end_of_turn>", "< end_of_turn >")
    }

    fun formatTurn(role: String, text: String): String {
        val safe = sanitize(text)
        return when (this) {
            CHATML -> "<|im_start|>$role\n$safe<|im_end|>\n"
            LLAMA3 -> "<|start_header_id|>$role<|end_header_id|>\n\n$safe<|eot_id|>"
            GEMMA -> {
                val gemmaRole = if (role == "assistant") "model" else "user"
                "<start_of_turn>$gemmaRole\n$safe<end_of_turn>\n"
            }
        }
    }

    fun assistantLead(): String = when (this) {
        CHATML -> "<|im_start|>assistant\n"
        LLAMA3 -> "<|start_header_id|>assistant<|end_header_id|>\n\n"
        GEMMA -> "<start_of_turn>model\n"
    }

    fun formatRequest(question: String): String = formatTurn("user", question) + assistantLead()

    fun formatConversation(
        systemPrompt: String,
        previous: List<Pair<String, String>>,
        question: String,
        maxTurns: Int,
        inputLimitBytes: Int,
    ): FormattedConversation {
        var body = formatRequest(question)
        val baseBytes = body.toByteArray().size
        if (baseBytes > inputLimitBytes) {
            return FormattedConversation(fullPrompt = "", bodyBytes = baseBytes, fits = false)
        }
        val cap = maxTurns.coerceAtLeast(0)
        for ((q, a) in previous.takeLast(cap).asReversed()) {
            val candidate = formatTurn("user", q) + formatTurn("assistant", a) + body
            if (candidate.toByteArray().size > inputLimitBytes) break
            body = candidate
        }
        val bodyBytes = body.toByteArray().size
        val full = when (this) {
            CHATML -> formatTurn("system", systemPrompt) + body
            LLAMA3 -> "<|begin_of_text|>" + formatTurn("system", systemPrompt) + body
            GEMMA -> "<start_of_turn>user\n[System instructions]\n${sanitize(systemPrompt)}<end_of_turn>\n" + body
        }
        return FormattedConversation(fullPrompt = full, bodyBytes = bodyBytes, fits = true)
    }

    fun cleanOutput(raw: String): String {
        var out = raw.trim()
        val suffixes = listOf(" [end of text]", "[end of text]", "<|im_end|>", "<|eot_id|>", "<end_of_turn>")
        var changed = true
        while (changed) {
            changed = false
            for (sfx in suffixes) {
                if (out.endsWith(sfx)) {
                    out = out.removeSuffix(sfx).trim()
                    changed = true
                }
            }
        }
        return out
    }

    companion object {
        fun fromId(id: String?): ChatTemplate = entries.firstOrNull { it.id == id } ?: CHATML

        fun detectFromArchitecture(arch: String?): ChatTemplate {
            val a = arch?.trim()?.lowercase().orEmpty()
            return when {
                a.startsWith("gemma") -> GEMMA
                a == "llama" -> LLAMA3
                else -> CHATML
            }
        }
    }
}

data class FormattedConversation(
    val fullPrompt: String,
    val bodyBytes: Int,
    val fits: Boolean,
)
