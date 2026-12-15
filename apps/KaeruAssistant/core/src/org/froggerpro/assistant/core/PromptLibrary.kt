// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Categorized offline prompt workflow library for Kaeru Assistant.
 */
object PromptLibrary {
    enum class Category(val id: String, val label: String) {
        GENERAL("general", "General"),
        CODE_SHELL("code", "Code & Shell"),
        SECURITY_LOGS("security", "Security & Logs"),
        DOCS_WRITING("writing", "Docs & Writing"),
    }

    data class Template(
        val id: String,
        val category: Category,
        val title: String,
        val summary: String,
        val prompt: String,
        val suggestedPersona: InferencePresets.Persona? = null,
        val prefersAttachment: Boolean = false,
    )

    val templates: List<Template> = listOf(
        // General
        Template(
            id = "gen_summarize",
            category = Category.GENERAL,
            title = "Summarize attached text",
            summary = "Condense an attached or pasted document into concise bullet points.",
            prompt = "Summarize the key points of this text in 5 concise bullet points, highlighting any decisions or risks:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
            prefersAttachment = true,
        ),
        Template(
            id = "gen_action_items",
            category = Category.GENERAL,
            title = "Extract action items",
            summary = "Pull tasks, owners, and open questions from rough notes.",
            prompt = "Extract all action items, owners (if mentioned), and unresolved questions from these notes as a checklist:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
        ),
        Template(
            id = "gen_explain_simple",
            category = Category.GENERAL,
            title = "Explain concept simply",
            summary = "Break down a technical topic into plain language with a short example.",
            prompt = "Explain the following concept simply in 3 short paragraphs plus one concrete example:\n\n",
            suggestedPersona = InferencePresets.Persona.CONCISE,
        ),
        Template(
            id = "gen_prioritize",
            category = Category.GENERAL,
            title = "Plan & prioritize tasks",
            summary = "Turn a rough to-do list into an ordered plan with quick wins first.",
            prompt = "Order these tasks by impact and dependency, flag blockers, and suggest a focused plan:\n\n",
            suggestedPersona = InferencePresets.Persona.CONCISE,
        ),

        // Code & Shell
        Template(
            id = "code_stack_trace",
            category = Category.CODE_SHELL,
            title = "Explain & fix stack trace",
            summary = "Diagnose an error message or exception trace and suggest a minimal fix.",
            prompt = "Explain the root cause of this error or stack trace and provide the minimal safe fix:\n\n",
            suggestedPersona = InferencePresets.Persona.CODE_SHELL,
        ),
        Template(
            id = "code_shell_oneliner",
            category = Category.CODE_SHELL,
            title = "Write awk/sed/grep one-liner",
            summary = "Build a portable POSIX shell pipeline with a brief breakdown.",
            prompt = "Write a safe POSIX shell one-liner (using awk, sed, or grep) to accomplish the following, and briefly explain each flag:\n\n",
            suggestedPersona = InferencePresets.Persona.CODE_SHELL,
        ),
        Template(
            id = "code_compare",
            category = Category.CODE_SHELL,
            title = "Compare two snippets",
            summary = "Spot behavioral differences, edge cases, and regressions between snippets.",
            prompt = "Compare Snippet A and Snippet B below. List behavioral differences, edge cases, and potential regressions:\n\nSnippet A:\n\nSnippet B:\n",
            suggestedPersona = InferencePresets.Persona.CODE_SHELL,
        ),
        Template(
            id = "code_bug_review",
            category = Category.CODE_SHELL,
            title = "Review code for bugs",
            summary = "Audit a function or script for off-by-one, null safety, or resource leaks.",
            prompt = "Review this code for correctness bugs, edge cases, resource leaks, and unsafe assumptions. Be concise:\n\n",
            suggestedPersona = InferencePresets.Persona.CODE_SHELL,
        ),

        // Security & Logs
        Template(
            id = "sec_crash_report",
            category = Category.SECURITY_LOGS,
            title = "Analyze crash/exit report",
            summary = "Triage Android process exits, ANRs, or native crash summaries.",
            prompt = "Analyze this crash or process exit report. Identify the likely subsystem, failure mode, and top 3 local checks to run next:\n\n",
            suggestedPersona = InferencePresets.Persona.BLUE_TEAM,
            prefersAttachment = true,
        ),
        Template(
            id = "sec_ioc_extract",
            category = Category.SECURITY_LOGS,
            title = "Extract IOCs from logs",
            summary = "Pull suspicious IPs, domains, hashes, and commands from log lines.",
            prompt = "Triage these log lines defensively. List suspicious indicators (IPs, domains, hashes, commands), timeline clues, and safe containment checks:\n\n",
            suggestedPersona = InferencePresets.Persona.BLUE_TEAM,
            prefersAttachment = true,
        ),
        Template(
            id = "sec_checklist",
            category = Category.SECURITY_LOGS,
            title = "Draft security checklist",
            summary = "Generate a practical least-privilege hardening checklist.",
            prompt = "Draft a concise, practical defensive hardening checklist (least privilege, network isolation, logging, verification) for:\n\n",
            suggestedPersona = InferencePresets.Persona.BLUE_TEAM,
        ),
        Template(
            id = "sec_drain_triage",
            category = Category.SECURITY_LOGS,
            title = "Triage battery & thermal drain",
            summary = "Interpret local health counters, thermal pressure, and background drain.",
            prompt = "Review these device health, thermal, and background drain counters. Point out anomalies and practical steps to reduce drain:\n\n",
            suggestedPersona = InferencePresets.Persona.BLUE_TEAM,
        ),

        // Docs & Writing
        Template(
            id = "doc_redact",
            category = Category.DOCS_WRITING,
            title = "Redact sensitive details",
            summary = "Replace names, emails, keys, IPs, and private paths with placeholders.",
            prompt = "Rewrite the text below replacing personal names, emails, IPs, credentials, and local paths with clean <redacted> placeholders while keeping the technical meaning:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
            prefersAttachment = true,
        ),
        Template(
            id = "doc_rewrite",
            category = Category.DOCS_WRITING,
            title = "Rewrite for clarity",
            summary = "Tighten a draft message so it is shorter, clearer, and direct.",
            prompt = "Rewrite this draft to be clearer, tighter, and direct while keeping the same tone and facts:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
        ),
        Template(
            id = "doc_bug_report",
            category = Category.DOCS_WRITING,
            title = "Draft bug report",
            summary = "Format rough notes into a clean summary, steps, expected vs actual.",
            prompt = "Turn these rough notes into a concise bug report with Summary, Steps to Reproduce, Expected Result, and Actual Result:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
        ),
        Template(
            id = "doc_checklist",
            category = Category.DOCS_WRITING,
            title = "Turn notes into checklist",
            summary = "Convert unstructured prose into verifiable step-by-step items.",
            prompt = "Convert the following notes into a concise, verifiable step-by-step checklist:\n\n",
            suggestedPersona = InferencePresets.Persona.EDITOR,
        ),
    )

    fun filter(category: Category? = null, query: String = ""): List<Template> {
        val needle = query.trim().lowercase()
        return templates.filter { item ->
            val catMatch = category == null || item.category == category
            val queryMatch = needle.isEmpty() ||
                item.title.lowercase().contains(needle) ||
                item.summary.lowercase().contains(needle) ||
                item.category.label.lowercase().contains(needle) ||
                item.prompt.lowercase().contains(needle)
            catMatch && queryMatch
        }
    }

    fun quickSuggestions(hasAttachment: Boolean, hasContext: Boolean): List<Template> = when {
        hasAttachment -> templates.filter { it.prefersAttachment }.take(3)
        hasContext -> listOf("gen_action_items", "doc_checklist", "gen_explain_simple")
            .mapNotNull { id -> templates.firstOrNull { it.id == id } }
        else -> listOf("gen_summarize", "code_stack_trace", "sec_crash_report", "doc_rewrite")
            .mapNotNull { id -> templates.firstOrNull { it.id == id } }
    }
}
