// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Which of RyuHeart's saved variables other apps may offer as a target. Free of Android imports
// so the host tests can run it; SavedTargetChip does the reading.
package org.froggerpro.common

data class SavedTarget(val key: String, val value: String)

object SavedTargets {
    /** Only these. Custom variables can hold tokens or passwords, so they never leave the reader. */
    val KEYS = listOf("TARGET", "DOMAIN", "URL")

    /** Usable targets from RyuHeart's key and value [rows]. With [hostOnly], each is cut down to its host. */
    fun pick(rows: List<Pair<String, String>>, hostOnly: Boolean): List<SavedTarget> =
        KEYS.mapNotNull { key ->
            val raw = rows.firstOrNull { it.first == key }?.second?.trim().orEmpty()
            val value = if (hostOnly) SuiteRoutes.hostOf(raw) else raw.takeIf { it.isNotEmpty() && it.length <= 2048 }
            value?.let { SavedTarget(key, it) }
        }.distinctBy { it.value }
}
