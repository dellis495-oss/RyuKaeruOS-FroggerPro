// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/**
 * Hold-only trigger (Burn): fires once when a press has been held for [holdMs]. Releasing or
 * cancelling earlier resets it; after firing, nothing more happens until the next [down].
 */
class HoldToFire(private val holdMs: Long = 1500) {
    private var downAt = -1L
    var fired = false
        private set

    /** A press is in progress and has not fired or been cancelled. */
    val isHeld: Boolean get() = downAt >= 0

    fun down(nowMs: Long) {
        downAt = nowMs
        fired = false
    }

    /** Progress 0..1 of the current hold (0 when not held); fires when it reaches 1. */
    fun tick(nowMs: Long): Float {
        if (fired) return 1f
        if (downAt < 0) return 0f
        val p = ((nowMs - downAt).toFloat() / holdMs).coerceIn(0f, 1f)
        if (p >= 1f) {
            fired = true
            downAt = -1L
        }
        return p
    }

    /** Ends the press; returns whether this hold fired. */
    fun up(nowMs: Long): Boolean {
        if (downAt >= 0) tick(nowMs)
        downAt = -1L
        return fired
    }

    /** Pointer moved [movedPx] from its down position; past [slopPx] it is a drag/scroll, not a hold. */
    fun move(movedPx: Float, slopPx: Float) {
        if (!fired && movedPx > slopPx) cancel()
    }

    fun cancel() {
        downAt = -1L
    }
}
