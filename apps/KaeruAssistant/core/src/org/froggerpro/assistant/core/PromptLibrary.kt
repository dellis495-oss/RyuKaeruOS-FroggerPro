// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Categorized offline prompt workflow library for Kaeru Assistant.
package org.froggerpro.assistant.core

enum class PromptCategory(val label: String) {
    GENERAL("General"),
    CODE_SHELL("Code & Shell"),
    SECURITY("Security & Logs"),
    WRITING("Docs & Writing"),
}

data class PromptTemplate(
    val id: String,
    val title: String,
    val category: PromptCategory,
    val prompt: String,
    val prefersAttachment: Boolean = false,
)

object PromptLibrary {
    val ALL: List<PromptTemplate> = listOf(
        // General
        PromptTemplate("sum_doc", "Summarize attachment", PromptCategory.GENERAL, "Summarize the attached document in 5 concise bullet points.", prefersAttachment = true),
        PromptTemplate("key_points", "Extract action items", PromptCategory.GENERAL, "Extract concrete action items and open questions from this text:", prefersAttachment = true),
        PromptTemplate("explain_simple", "Explain simply", PromptCategory.GENERAL, "Explain this concept plainly with one concrete example: "),
        PromptTemplate("checklist", "Build a checklist", PromptCategory.GENERAL, "Turn the following goal into a short step-by-step checklist: "),
        // Code & Shell
        PromptTemplate("stacktrace", "Explain & fix error", PromptCategory.CODE_SHELL, "Explain the root cause of this error or stack trace and suggest the minimal fix:\n"),
        PromptTemplate("shell_oneliner", "Shell / awk / sed", PromptCategory.CODE_SHELL, "Write a safe POSIX shell / awk / sed command to: "),
        PromptTemplate("regex_build", "Write & explain regex", PromptCategory.CODE_SHELL, "Write a clear regex and explain each part for matching: "),
        PromptTemplate("code_review", "Review code snippet", PromptCategory.CODE_SHELL, "Review this snippet for bugs, edge cases, and security issues:\n"),
        // Security & Logs
        PromptTemplate("triage_crash", "Triage crash / exit report", PromptCategory.SECURITY, "Analyze this device health or app exit report and list likely causes and next diagnostic steps:\n", prefersAttachment = true),
        PromptTemplate("log_summary", "Analyze log lines", PromptCategory.SECURITY, "Summarize anomalies, errors, and timeline from these log lines:\n", prefersAttachment = true),
        PromptTemplate("hardening", "Hardening checklist", PromptCategory.SECURITY, "Give a concise defensive hardening checklist for: "),
        PromptTemplate("redact_pii", "Spot private details", PromptCategory.SECURITY, "List any identifiers (emails, IPs, tokens, paths, names) that should be redacted before sharing this text:\n", prefersAttachment = true),
        // Docs & Writing
        PromptTemplate("tighten", "Rewrite clearer & shorter", PromptCategory.WRITING, "Rewrite this to be clearer and 30% shorter without losing facts:\n"),
        PromptTemplate("compare", "Compare two options", PromptCategory.WRITING, "Compare the pros, cons, and tradeoffs of: "),
        PromptTemplate("incident_note", "Draft incident note", PromptCategory.WRITING, "Draft a brief, factual incident note (Impact, Cause, Action Taken, Next Steps) from these notes:\n"),
        PromptTemplate("handoff", "Summarize for handoff", PromptCategory.WRITING, "Summarize what is done, what is blocked, and exact next steps from these notes:\n"),
    )

    fun filter(
        category: PromptCategory? = null,
        query: String = "",
        hasAttachment: Boolean = false,
    ): List<PromptTemplate> {
        val q = query.trim()
        return ALL
            .filter { t ->
                (category == null || t.category == category) &&
                    (q.isEmpty() || t.title.contains(q, true) || t.prompt.contains(q, true) || t.category.label.contains(q, true))
            }
            .sortedByDescending { if (hasAttachment && it.prefersAttachment) 1 else 0 }
    }
}
