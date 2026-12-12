// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/** Admin level of a conversation, lowest to highest. Declaration order is the privilege order. */
enum class Level {
    OBSERVER,
    OPERATOR,
    CHROOT_ADMIN,
    PHONE_ADMIN;

    /** True when the engine runs as root inside the chroot (no drop to kaeru-ai). */
    val runsAsRoot: Boolean
        get() = this == CHROOT_ADMIN || this == PHONE_ADMIN

    /** HOME inside the engine chroot. Both admin levels share the admin home. */
    val home: String
        get() = when (this) {
            OBSERVER -> "/var/lib/kaeru-ai/observer"
            OPERATOR -> "/var/lib/kaeru-ai/operator"
            CHROOT_ADMIN, PHONE_ADMIN -> "/var/lib/kaeru-ai/admin"
        }

    /** Raising to this level from [from] needs authentication; lowering or staying does not. */
    fun needsAuthToReach(from: Level): Boolean = this > from
}
