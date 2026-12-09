// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList

enum class LineKind { INPUT, OUTPUT, ERROR, BURN }

data class LogLine(val text: String, val kind: LineKind = LineKind.OUTPUT)

/** The terminal scrollback: memory only, never persisted, capped at [MAX_LINES]. Burn and screen-off clear it. */
object TerminalSession {
    const val MAX_LINES = 200
    val log: SnapshotStateList<LogLine> = mutableStateListOf()

    fun append(l: LogLine) {
        log.add(l)
        if (log.size > MAX_LINES) log.removeRange(0, log.size - MAX_LINES)
    }

    fun clear() = log.clear()
}
