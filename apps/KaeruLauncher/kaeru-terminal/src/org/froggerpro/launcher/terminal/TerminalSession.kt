// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList

enum class LineKind { INPUT, OUTPUT, ERROR, BURN }

data class LogLine(val text: String, val kind: LineKind = LineKind.OUTPUT)

/** The terminal scrollback & command history: memory only, never persisted. Burn and screen-off wipe it. */
object TerminalSession {
    const val MAX_LINES = 200
    const val MAX_HISTORY = 60
    val log: SnapshotStateList<LogLine> = mutableStateListOf()
    val history: SnapshotStateList<String> = mutableStateListOf()

    var lastOutput by mutableStateOf("")
        internal set

    /** Optional command queued by KaeruPanel shortcuts (`cmd:...`) to execute in Launcher CLI. */
    var pendingCommand by mutableStateOf<String?>(null)

    fun append(l: LogLine) {
        log.add(l)
        if (log.size > MAX_LINES) log.removeRange(0, log.size - MAX_LINES)
    }

    fun recordHistory(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        if (history.lastOrNull() != trimmed) {
            history.add(trimmed)
            if (history.size > MAX_HISTORY) history.removeRange(0, history.size - MAX_HISTORY)
        }
    }

    /** Clears scrollback display (`clear` command). */
    fun clear() {
        log.clear()
    }

    /** Full trace wipe on Burn or screen-off. */
    fun wipe() {
        log.clear()
        history.clear()
        lastOutput = ""
        pendingCommand = null
    }
}
