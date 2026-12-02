// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Markdown engagement report. */
object RedReport {
    private fun fmt(pattern: String, ms: Long): String =
        SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun cell(s: String) = s.replace("|", "\\|").replace("\n", " ")

    fun render(e: Engagement, now: Long): String {
        val sb = StringBuilder()
        sb.append("# ").append(e.name).append("\n\nReport date: ").append(fmt("yyyy-MM-dd", now)).append("\n\n")

        sb.append("## Scope\n\n")
        if (e.scope.isEmpty()) sb.append("None.\n") else e.scope.forEach { sb.append("- ").append(it).append('\n') }
        sb.append("\nRules of engagement: ").append(e.roe.ifBlank { "None." }).append("\n\n")

        if (e.targets.isEmpty()) sb.append("## Targets\n\nNone.\n\n")
        for (t in e.targets) {
            val inScope = Scope.inScope(t.value, t.type, e.scope)
            sb.append("## ").append(t.value).append("\n\n")
            sb.append("Type: ").append(t.type.name).append(" — ")
                .append(if (inScope) "in scope" else "OUT OF SCOPE").append("\n\n")
            sb.append("### Services\n\n")
            if (t.services.isEmpty()) sb.append("None.\n") else {
                sb.append("| Port | Proto | Service | Version |\n|---|---|---|---|\n")
                for (s in t.services) {
                    val v = listOf(s.product, s.version).filter { it.isNotBlank() }.joinToString(" ")
                    sb.append("| ${s.port} | ${cell(s.proto)} | ${cell(s.name)} | ${cell(v)} |\n")
                }
            }
            sb.append("\n### Findings\n\n")
            val fs = e.findings.filter { it.targetId == t.id }
                .sortedWith(compareByDescending<Finding> { it.severity.ordinal }.thenBy { it.at })
            if (fs.isEmpty()) sb.append("None.\n") else for (f in fs) {
                sb.append("- **").append(f.severity.name).append("** ").append(f.title)
                if (f.note.isNotBlank()) sb.append(" — ").append(f.note)
                if (!f.evidence.isNullOrBlank()) sb.append(" (evidence: ").append(f.evidence).append(')')
                sb.append('\n')
            }
            sb.append('\n')
        }

        sb.append("## Timeline\n\n")
        if (e.runs.isEmpty()) sb.append("None.\n") else for (r in e.runs.sortedBy { it.at }) {
            val target = e.targets.firstOrNull { it.id == r.targetId }?.value ?: r.targetId
            sb.append("- ").append(fmt("yyyy-MM-dd HH:mm", r.at)).append(" UTC — ").append(r.step.name)
                .append(" / ").append(r.tool).append(" on ").append(target).append('\n')
        }
        return sb.toString()
    }
}
