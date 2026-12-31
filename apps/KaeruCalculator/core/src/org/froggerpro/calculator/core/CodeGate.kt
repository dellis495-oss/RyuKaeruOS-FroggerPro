// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

/** Decides which input is also tried as a vault code, and how long to wait before trying. */
object CodeGate {
    const val MIN_DIGITS = 8
    const val MAX_DIGITS = 16
    private const val FREE_TRIES = 5
    private const val MAX_WAIT_MS = 60_000L

    /** Only a plain number counts, so ordinary calculations never cost a try. */
    fun isCandidate(input: String): Boolean =
        input.length in MIN_DIGITS..MAX_DIGITS && input.all { it in '0'..'9' }

    /** Wait before the next try after [failures] wrong ones. The screen never shows it. */
    fun waitMs(failures: Int): Long {
        if (failures < FREE_TRIES) return 0
        return minOf(1_000L shl minOf(failures - FREE_TRIES, 10), MAX_WAIT_MS)
    }
}
