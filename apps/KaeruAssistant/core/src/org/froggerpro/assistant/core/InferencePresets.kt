// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Android-free inference personas, sampling presets, health sample statistics, and chat export helpers.
package org.froggerpro.assistant.core

import java.util.Locale

enum class AssistantPersona(val id: String, val label: String, val systemPrompt: String) {
    CONCISE(
        "concise",
        "Concise",
        "You are Kaeru Assistant. Answer briefly and accurately.",
    ),
    CODE_SHELL(
        "code",
        "Code & Shell",
        "You are Kaeru Assistant, a concise POSIX shell, Linux, Python, and Kotlin coding helper. Prefer minimal, correct commands and code blocks with brief explanations.",
    ),
    SECURITY_BLUE(
        "security",
        "Blue-Team",
        "You are Kaeru Assistant, a defensive security and privacy analyst. Help triage logs, crashes, permissions, and hardening steps clearly and accurately.",
    ),
    EDITOR(
        "editor",
        "Editor",
        "You are Kaeru Assistant, a clear technical editor. Summarize, restructure, or tighten text while preserving facts and avoiding filler.",
    ),
    CUSTOM(
        "custom",
        "Custom",
        "You are Kaeru Assistant. Answer briefly and accurately.",
    );

    companion object {
        fun fromId(id: String?): AssistantPersona = entries.firstOrNull { it.id == id } ?: CONCISE
    }
}

enum class SamplingPreset(val id: String, val label: String, val temp: String, val topP: String?) {
    PRECISE("precise", "Precise (0.0)", "0", null),
    BALANCED("balanced", "Balanced (0.4)", "0.4", "0.9"),
    CREATIVE("creative", "Creative (0.75)", "0.75", "0.92");

    companion object {
        fun fromId(id: String?): SamplingPreset = entries.firstOrNull { it.id == id } ?: PRECISE
    }
}

enum class ReplyLengthPreset(val id: String, val label: String, val tokens: Int?) {
    AUTO("auto", "Auto", null),
    SHORT("short", "Short (192)", 192),
    MEDIUM("medium", "Medium (384)", 384),
    LONG("long", "Long (640)", 640);

    companion object {
        fun fromId(id: String?): ReplyLengthPreset = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ContextTurnsPreset(val id: String, val label: String, val turns: Int) {
    T2("2", "2 turns", 2),
    T3("3", "3 turns", 3),
    T6("6", "6 turns", 6);

    companion object {
        fun fromId(id: String?): ContextTurnsPreset = entries.firstOrNull { it.id == id } ?: T3
    }
}

data class InferenceConfig(
    val persona: AssistantPersona = AssistantPersona.CONCISE,
    val customSystemPrompt: String = "",
    val sampling: SamplingPreset = SamplingPreset.PRECISE,
    val replyLength: ReplyLengthPreset = ReplyLengthPreset.AUTO,
    val contextTurns: ContextTurnsPreset = ContextTurnsPreset.T3,
) {
    fun resolveSystemPrompt(): String {
        val raw = if (persona == AssistantPersona.CUSTOM && customSystemPrompt.isNotBlank()) {
            customSystemPrompt
        } else {
            persona.systemPrompt
        }
        return raw.replace("<|", "< |").trim().take(420).ifEmpty { AssistantPersona.CONCISE.systemPrompt }
    }

    /** Computes effective output token limit respecting low-power Saver/Gaming caps. */
    fun effectiveOutputTokens(profileOutput: Int): Int {
        val requested = replyLength.tokens ?: return profileOutput
        // Under severe power-saving profiles (<=192), never exceed profile budget.
        return if (profileOutput <= 192) minOf(requested, profileOutput) else requested.coerceIn(64, 768)
    }

    fun samplingArgs(): List<String> = buildList {
        add("--temp")
        add(sampling.temp)
        sampling.topP?.let {
            add("--top-p")
            add(it)
        }
    }
}

data class HealthSampleSummary(
    val count: Int,
    val batteryMin: Int,
    val batteryMax: Int,
    val batteryLatest: Int,
    val batteryDelta: Int,
    val ramMinMb: Long,
    val ramAvgMb: Long,
    val ramLatestMb: Long,
    val peakThermal: Int,
    val chargingSamples: Int,
) {
    fun headline(): String {
        val sign = if (batteryDelta > 0) "+" else ""
        return "$count samples · Battery $batteryMin–$batteryMax% (now $batteryLatest%, $sign$batteryDelta%) · " +
            "Free RAM avg $ramAvgMb MiB (min $ramMinMb, now $ramLatestMb) · Peak thermal $peakThermal"
    }
}

object AssistantStats {
    fun summarizeHealthSamples(rows: String): HealthSampleSummary? {
        var count = 0
        var batMin = Int.MAX_VALUE
        var batMax = Int.MIN_VALUE
        var batFirst = 0
        var batLast = 0
        var ramMin = Long.MAX_VALUE
        var ramSum = 0L
        var ramLast = 0L
        var peakThermal = 0
        var charging = 0
        for (line in rows.lineSequence()) {
            if (line.isBlank()) continue
            val f = line.split(',')
            if (f.size < 6) continue
            f[0].toLongOrNull() ?: continue
            val bat = f[1].toIntOrNull() ?: continue
            val ram = f[2].toLongOrNull() ?: continue
            val chg = f[4].toIntOrNull() ?: 0
            val therm = f[5].toIntOrNull() ?: 0
            if (count == 0) batFirst = bat
            batLast = bat
            if (bat < batMin) batMin = bat
            if (bat > batMax) batMax = bat
            if (ram < ramMin) ramMin = ram
            ramSum += ram
            ramLast = ram
            if (therm > peakThermal) peakThermal = therm
            if (chg == 1) charging++
            count++
        }
        if (count == 0) return null
        return HealthSampleSummary(
            count = count,
            batteryMin = batMin,
            batteryMax = batMax,
            batteryLatest = batLast,
            batteryDelta = batLast - batFirst,
            ramMinMb = ramMin,
            ramAvgMb = ramSum / count,
            ramLatestMb = ramLast,
            peakThermal = peakThermal,
            chargingSamples = charging,
        )
    }

    fun formatTelemetry(elapsedMs: Long, outputChars: Int, promptBytes: Int, inputLimit: Int): String {
        val sec = (elapsedMs.coerceAtLeast(1L)) / 1000.0
        val approxTokens = (outputChars / 4.0).coerceAtLeast(1.0)
        val tokPerSec = approxTokens / sec
        return String.format(
            Locale.US,
            "%.1fs · ~%.1f tok/s · %d/%d B prompt",
            sec,
            tokPerSec,
            promptBytes,
            inputLimit,
        )
    }

    fun formatChatMarkdown(title: String, messages: List<Pair<String, String>>): String = buildString {
        appendLine("# ${title.ifBlank { "Kaeru Assistant Chat" }}")
        appendLine()
        for ((author, body) in messages) {
            appendLine("## $author")
            appendLine(body.trim())
            appendLine()
        }
    }.trim()
}
