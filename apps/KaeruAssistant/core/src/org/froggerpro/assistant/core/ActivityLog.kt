// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

data class LogEntry(val timeMs: Long, val level: Level, val kind: String, val detail: String, val result: String)

/** One JSON object per line: {"t":ms,"level":NAME,"kind":..,"detail":..,"result":..}. */
object ActivityLog {
    fun line(e: LogEntry): String = Json.stringify(linkedMapOf<String, Any?>(
        "t" to e.timeMs, "level" to e.level.name, "kind" to e.kind, "detail" to e.detail, "result" to e.result))

    /** The entry for [l], or null when it is malformed or names an unknown level. Never throws. */
    fun parse(l: String): LogEntry? {
        val m = Json.parseOrNull(l) as? Map<*, *> ?: return null
        val t = (m["t"] as? JsonNumber)?.raw?.toLongOrNull() ?: return null
        val level = Level.entries.firstOrNull { it.name == m["level"] } ?: return null
        return LogEntry(t, level, m["kind"] as? String ?: return null,
            m["detail"] as? String ?: return null, m["result"] as? String ?: return null)
    }
}
