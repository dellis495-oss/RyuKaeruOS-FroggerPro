// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Spoken summaries for the canvas charts, which screen readers cannot see into. No Android imports.
package org.froggerpro.common

import java.util.Locale

object ChartText {
    private fun num(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else String.format(Locale.US, "%.1f", v)

    fun series(values: List<Float>): String {
        if (values.isEmpty()) return "Chart, no data yet"
        return "Chart, ${values.size} readings, latest ${num(values.last())}, " +
            "lowest ${num(values.min())}, highest ${num(values.max())}"
    }

    /** [peaks] are label, channel and signal in dBm. */
    fun spectrum(peaks: List<Triple<String, Float, Int>>): String {
        if (peaks.isEmpty()) return "Channel chart, no networks"
        val strongest = peaks.sortedByDescending { it.third }.take(3)
            .joinToString("; ") { (label, channel, dbm) -> "${label.ifBlank { "hidden" }} on channel ${num(channel)}, $dbm dBm" }
        return "Channel chart, ${peaks.size} networks. Strongest: $strongest"
    }

    fun radar(total: Int, flagged: Int): String =
        if (total == 0) "Radar plot, nothing detected"
        else "Radar plot, $total detected" + if (flagged > 0) ", $flagged highlighted" else ""
}
