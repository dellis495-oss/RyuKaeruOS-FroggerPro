// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.util.Locale

/**
 * Pure-Kotlin catalog for local offline inference personas, sampling/length presets,
 * ChatML prompt assembly, CLI argument construction and per-reply telemetry formatting.
 */
object InferencePresets {
    const val MAX_PROMPT_BYTES = 3600
    const val MAX_CUSTOM_PROMPT_CHARS = 480
    const val MAX_CONTEXT_TURNS = 8
    val CONTEXT_TURN_OPTIONS = listOf(2, 4, 8)

    private val SAFE_TEMP_REGEX = Regex("""^\d+(?:\.\d{1,2})?$""")

    enum class Persona(
        val id: String,
        val label: String,
        val tagline: String,
        val systemPrompt: String,
    ) {
        CONCISE(
            id = "concise",
            label = "Concise",
            tagline = "Brief and direct offline answers",
            systemPrompt = "You are Kaeru Assistant. Answer briefly and accurately.",
        ),
        CODE_SHELL(
            id = "code_shell",
            label = "Code & Shell",
            tagline = "POSIX/Bash, Python and Kotlin snippets",
            systemPrompt = "You are Kaeru Assistant, a concise systems and software engineer. Give minimal, idiomatic POSIX shell, Bash, Python, or Kotlin solutions with brief explanations and safe defaults.",
        ),
        BLUE_TEAM(
            id = "blue_team",
            label = "Blue-Team / Security",
            tagline = "Defensive triage, logs and hardening",
            systemPrompt = "You are Kaeru Assistant, a defensive security analyst. Focus on log triage, IOC extraction, incident containment, least-privilege hardening checklists, and clear risk explanations. Stay strictly defensive.",
        ),
        EDITOR(
            id = "editor",
            label = "Editor & Rewrite",
            tagline = "Clarity, summaries and action items",
            systemPrompt = "You are Kaeru Assistant, a crisp technical editor. Improve clarity, preserve intent, and produce concise summaries or structured bulleted takeaways without fluff.",
        ),
        CUSTOM(
            id = "custom",
            label = "Custom",
            tagline = "Your own bounded local system prompt",
            systemPrompt = "You are Kaeru Assistant. Answer briefly and accurately.",
        ),
        ;

        companion object {
            fun fromId(raw: String?): Persona =
                entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CONCISE
        }
    }

    enum class SamplingPreset(
        val id: String,
        val label: String,
        val shortLabel: String,
        val tempArg: String,
    ) {
        PRECISE("precise", "Precise (0.0)", "0.0", "0"),
        BALANCED("balanced", "Balanced (0.4)", "0.4", "0.4"),
        CREATIVE("creative", "Creative (0.75)", "0.75", "0.75"),
        ;

        companion object {
            fun fromId(raw: String?): SamplingPreset =
                entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PRECISE
        }
    }

    enum class ReplyLength(
        val id: String,
        val label: String,
        val maxTokens: Int,
    ) {
        SHORT("short", "Short (256)", 256),
        MEDIUM("medium", "Medium (512)", 512),
        LONG("long", "Long (1024)", 1024),
        ;

        companion object {
            fun fromId(raw: String?): ReplyLength =
                entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
        }
    }

    data class Config(
        val persona: Persona = Persona.CONCISE,
        val customSystemPrompt: String = "",
        val sampling: SamplingPreset = SamplingPreset.PRECISE,
        val replyLength: ReplyLength = ReplyLength.MEDIUM,
        val contextTurns: Int = 4,
    )

    data class BuiltPrompt(
        val text: String,
        val promptBytes: Int,
        val budgetBytes: Int,
        val includedTurns: Int,
    )

    fun clampContextTurns(turns: Int): Int = turns.coerceIn(1, MAX_CONTEXT_TURNS)

    fun sanitizeCustomPrompt(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw
            .replace("<|", "< |")
            .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
            .trim()
        return cleaned.take(MAX_CUSTOM_PROMPT_CHARS)
    }

    fun resolveSystemPrompt(config: Config): String {
        if (config.persona != Persona.CUSTOM) return config.persona.systemPrompt
        val custom = sanitizeCustomPrompt(config.customSystemPrompt)
        return custom.ifBlank { Persona.CONCISE.systemPrompt }
    }

    /**
     * Resolves safe output token limit. When constrained by thermal pressure or power saver,
     * never exceeds the profile's safety cap.
     */
    fun effectiveOutputTokens(
        requested: ReplyLength,
        profileOutputCap: Int,
        constrained: Boolean = false,
    ): Int {
        val safeCap = profileOutputCap.coerceIn(64, 1024)
        return if (constrained) {
            minOf(requested.maxTokens, safeCap)
        } else {
            requested.maxTokens.coerceIn(64, 1024)
        }
    }

    fun buildLlamaArgs(
        executable: String,
        modelPath: String,
        threads: Int,
        profileOutputCap: Int,
        config: Config,
        constrained: Boolean = false,
    ): List<String> {
        require(executable.isNotBlank() && !executable.contains('\u0000'))
        require(modelPath.isNotBlank() && !modelPath.contains('\u0000'))
        require(SAFE_TEMP_REGEX.matches(config.sampling.tempArg))
        val safeThreads = threads.coerceIn(1, 8)
        val safeTokens = effectiveOutputTokens(config.replyLength, profileOutputCap, constrained)
        return listOf(
            executable,
            "-m", modelPath,
            "-t", safeThreads.toString(),
            "-c", "4096",
            "-n", safeTokens.toString(),
            "--no-display-prompt",
            "--no-conversation",
            "--no-warmup",
            "--no-escape",
            "--temp", config.sampling.tempArg,
            "-f", "/dev/stdin",
        )
    }

    private fun turn(role: String, text: String): String =
        "<|im_start|>$role\n" + text.replace("<|", "< |") + "<|im_end|>\n"

    /**
     * Builds a ChatML prompt bounded by UTF-8 byte budget so tokens stay bounded even
     * under byte fallback. Returns null if the system prompt + user question alone exceeds budget.
     */
    fun buildChatPrompt(
        question: String,
        previous: List<Pair<String, String>>,
        config: Config,
        budgetBytes: Int = MAX_PROMPT_BYTES,
    ): BuiltPrompt? {
        val safeBudget = budgetBytes.coerceAtLeast(512)
        val systemBlock = turn("system", resolveSystemPrompt(config))
        var conversation = turn("user", question) + "<|im_start|>assistant\n"
        val minBytes = (systemBlock + conversation).toByteArray(Charsets.UTF_8).size
        if (minBytes > safeBudget) return null

        val maxTurns = clampContextTurns(config.contextTurns)
        var included = 0
        for ((q, a) in previous.takeLast(maxTurns).asReversed()) {
            val candidate = turn("user", q) + turn("assistant", a) + conversation
            val totalBytes = (systemBlock + candidate).toByteArray(Charsets.UTF_8).size
            if (totalBytes > safeBudget) break
            conversation = candidate
            included++
        }
        val full = systemBlock + conversation
        return BuiltPrompt(
            text = full,
            promptBytes = full.toByteArray(Charsets.UTF_8).size,
            budgetBytes = safeBudget,
            includedTurns = included,
        )
    }

    fun formatTelemetry(
        elapsedMs: Long,
        outputChars: Int,
        promptBytes: Int,
        budgetBytes: Int,
        modelLabel: String,
        personaLabel: String,
    ): String {
        val safeElapsedMs = elapsedMs.coerceAtLeast(1L)
        val elapsedSec = safeElapsedMs / 1000.0
        val approxTokens = if (outputChars <= 0) 0 else maxOf(1, (outputChars + 3) / 4)
        val tokPerSec = if (approxTokens == 0) 0.0 else approxTokens / maxOf(0.05, elapsedSec)
        val secStr = String.format(Locale.US, "%.1fs", elapsedSec)
        val speedStr = String.format(Locale.US, "~%.1f tok/s", tokPerSec)
        return "$secStr · $speedStr · $promptBytes/$budgetBytes B · $modelLabel · $personaLabel"
    }
}
