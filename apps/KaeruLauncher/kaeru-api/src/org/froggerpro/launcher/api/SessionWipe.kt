// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

/** Clears launcher-side session traces (terminal log) after Burn. Kaeru modules register listeners. */
object SessionWipe {
    val listeners: MutableList<() -> Unit> = mutableListOf()

    fun wipe() = listeners.forEach { it() }
}
