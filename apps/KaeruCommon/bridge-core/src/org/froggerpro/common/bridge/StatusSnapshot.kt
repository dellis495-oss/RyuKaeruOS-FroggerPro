// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common.bridge

/**
 * Status published by RyuHeart as key/value rows: `chroot.<id>` -> up|idle|missing,
 * `posture` -> OsMode id, `tor` -> on|off.
 */
data class StatusSnapshot(
    val chroots: Map<String, String>,
    val posture: String,
    val tor: Boolean?,
) {
    fun toRows(): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        for ((id, state) in chroots) rows.add("chroot.$id" to state)
        rows.add("posture" to posture)
        if (tor != null) rows.add("tor" to if (tor) "on" else "off")
        return rows
    }

    companion object {
        /** Minimum interval between fresh status reads, shared with the launcher. */
        const val CACHE_MS = 5_000L

        private val CHROOT_STATES = setOf("up", "idle", "missing")

        fun fromRows(rows: List<Pair<String, String>>): StatusSnapshot {
            val chroots = linkedMapOf<String, String>()
            var posture = "unknown"
            var tor: Boolean? = null
            for ((key, value) in rows) {
                when {
                    key.startsWith("chroot.") -> {
                        val id = key.removePrefix("chroot.")
                        if (id.isNotEmpty() && value in CHROOT_STATES) chroots[id] = value
                    }
                    key == "posture" -> if (value.isNotEmpty()) posture = value
                    key == "tor" -> tor = when (value) {
                        "on" -> true
                        "off" -> false
                        else -> null
                    }
                }
            }
            return StatusSnapshot(chroots, posture, tor)
        }
    }
}
