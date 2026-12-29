// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

import java.time.Instant

data class QrBatchItem(val raw: String, val format: String, val kind: String, val timestampMs: Long)

/** Codes scanned one after another, each once, for export as one CSV list. Kept in memory only. */
data class QrBatch(val items: List<QrBatchItem> = emptyList(), val lastWasNew: Boolean = false) {
    val isFull: Boolean get() = items.size >= MAX

    fun add(raw: String, format: String, kind: String, timestampMs: Long): QrBatch {
        if (isFull || items.any { it.raw == raw && it.format == format }) return copy(lastWasNew = false)
        return QrBatch(items + QrBatchItem(raw, format, kind, timestampMs), lastWasNew = true)
    }

    fun remove(index: Int): QrBatch = copy(items = items.filterIndexed { i, _ -> i != index })

    fun toCsv(): String = buildString {
        append("number,time_utc,type,kind,content\r\n")
        items.forEachIndexed { i, e ->
            append(i + 1).append(',').append(Instant.ofEpochMilli(e.timestampMs))
            for (field in listOf(e.format, e.kind, e.raw)) append(',').append(cell(field))
            append("\r\n")
        }
    }

    companion object {
        const val MAX = 1000

        /** One CSV cell. Text a spreadsheet would run as a formula gets a ' in front, so a hostile code stays text. */
        fun cell(text: String): String {
            val first = text.trimStart().firstOrNull()
            val safe = if (first != null && first in "=+-@" || text.startsWith('\t')) "'$text" else text
            return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
        }
    }
}
