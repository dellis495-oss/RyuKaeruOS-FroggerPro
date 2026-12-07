// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

sealed class BridgeAction {
    object Shell : BridgeAction()
    data class Role(val name: String) : BridgeAction()
    data class OsMode(val id: String) : BridgeAction()

    object Parser {
        fun parse(s: String?, roles: Set<String>, osModes: Set<String>): BridgeAction? {
            if (s.isNullOrEmpty()) return null
            if (s == "shell") return Shell
            if (s.startsWith("role:")) {
                val name = s.removePrefix("role:")
                return if (name in roles) Role(name) else null
            }
            if (s.startsWith("osmode:")) {
                val id = s.removePrefix("osmode:")
                return if (id in osModes) OsMode(id) else null
            }
            return null
        }
    }
}
