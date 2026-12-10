// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common.bridge

sealed class BridgeAction {
    object Shell : BridgeAction()
    data class Role(val name: String) : BridgeAction()
    data class OsMode(val id: String) : BridgeAction()
    data class Tool(val name: String) : BridgeAction()
    data class Fav(val id: String) : BridgeAction()
    object Burn : BridgeAction()
    data class ShellIn(val chroot: String) : BridgeAction()

    object Parser {
        private val TOOL = Regex("^[a-z0-9][a-z0-9._+-]{0,63}$")
        private val FAV = Regex("^[A-Za-z0-9_-]{1,64}$")

        fun parse(
            s: String?,
            roles: Set<String>,
            osModes: Set<String>,
            chroots: Set<String> = emptySet(),
        ): BridgeAction? {
            if (s.isNullOrEmpty()) return null
            if (s == "shell") return Shell
            if (s == "burn") return Burn
            if (s.startsWith("shell:")) {
                val id = s.removePrefix("shell:")
                return if (id in chroots) ShellIn(id) else null
            }
            if (s.startsWith("role:")) {
                val name = s.removePrefix("role:")
                return if (name in roles) Role(name) else null
            }
            if (s.startsWith("osmode:")) {
                val id = s.removePrefix("osmode:")
                return if (id in osModes) OsMode(id) else null
            }
            if (s.startsWith("tool:")) {
                val name = s.removePrefix("tool:")
                return if (TOOL.matches(name)) Tool(name) else null
            }
            if (s.startsWith("fav:")) {
                val id = s.removePrefix("fav:")
                return if (FAV.matches(id)) Fav(id) else null
            }
            return null
        }
    }
}
