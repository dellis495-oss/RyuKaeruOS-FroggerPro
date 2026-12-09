// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/**
 * Syntax of RyuHeart bridge action strings the launcher may send from commands and shortcuts.
 * "burn" is deliberately not sendable here; only the hold-to-burn tile sends it. RyuHeart
 * re-validates roles/modes against its real sets.
 */
object BridgeSyntax {
    val CHROOTS = setOf("kali", "blackarch", "alpine", "parrot")
    val ROLE = Regex("^[A-Z][A-Z_]{0,31}$")
    val MODE = Regex("^[a-z0-9_-]{1,32}$")
    val TOOL = Regex("^[a-z0-9][a-z0-9._+-]{0,63}$")
    val FAV = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun isSendable(action: String): Boolean {
        if (action == "shell") return true
        val i = action.indexOf(':')
        if (i <= 0) return false
        val v = action.substring(i + 1)
        return when (action.substring(0, i)) {
            "shell" -> v in CHROOTS
            "role" -> ROLE.matches(v)
            "osmode" -> MODE.matches(v)
            "tool" -> TOOL.matches(v)
            "fav" -> FAV.matches(v)
            else -> false
        }
    }
}
