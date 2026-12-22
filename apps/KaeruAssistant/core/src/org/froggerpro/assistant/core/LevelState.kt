// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * The level of one conversation. PHONE_ADMIN is temporary: it lapses to CHROOT_ADMIN once
 * [phoneAdminMinutes] have passed since it was last (re)granted. Raising needs authentication.
 */
class LevelState(
    initial: Level = Level.OBSERVER,
    private val phoneAdminMinutes: Int = 15,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var level = initial
    private var deadlineMs = 0L

    init {
        require(phoneAdminMinutes >= 1) { "phoneAdminMinutes must be at least 1" }
        if (initial == Level.PHONE_ADMIN) deadlineMs = now() + phoneAdminMinutes * 60_000L
    }

    /** The level now; a PHONE_ADMIN past its deadline reads as CHROOT_ADMIN. */
    @Synchronized
    fun current(): Level {
        if (level == Level.PHONE_ADMIN && now() >= deadlineMs) level = Level.CHROOT_ADMIN
        return level
    }

    /**
     * Moves to [to]. Returns false, changing nothing, when that is a raise and [authenticated] is false.
     * A target at or below the current level acts as [lower]. Re-raising to PHONE_ADMIN while already
     * there restarts the 15-minute window only when [authenticated].
     */
    @Synchronized
    fun raise(to: Level, authenticated: Boolean): Boolean {
        val cur = current()
        if (to < cur) { lower(to); return true }
        if (to == cur) {
            if (to == Level.PHONE_ADMIN && authenticated) deadlineMs = now() + phoneAdminMinutes * 60_000L
            return true
        }
        if (!authenticated) return false
        level = to
        if (to == Level.PHONE_ADMIN) deadlineMs = now() + phoneAdminMinutes * 60_000L
        return true
    }

    /** Drops to [to]; does nothing when [to] is not below the current level. Needs no authentication. */
    @Synchronized
    fun lower(to: Level) {
        if (to < current()) level = to
    }

    /** Milliseconds of phone admin left; 0 when not at PHONE_ADMIN. */
    @Synchronized
    fun phoneAdminRemainingMs(): Long =
        if (current() == Level.PHONE_ADMIN) (deadlineMs - now()).coerceAtLeast(0) else 0L
}
