// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

enum class Mod { CTRL, ALT }

enum class ModLevel { OFF, ONE_SHOT, LOCKED }

class ModifierState {
    var ctrl: ModLevel = ModLevel.OFF
    var alt: ModLevel = ModLevel.OFF

    fun tap(mod: Mod, doubleTap: Boolean) {
        val cur = if (mod == Mod.CTRL) ctrl else alt
        val next = when {
            cur == ModLevel.LOCKED -> ModLevel.OFF
            doubleTap -> ModLevel.LOCKED
            cur == ModLevel.OFF -> ModLevel.ONE_SHOT
            else -> ModLevel.OFF
        }
        if (mod == Mod.CTRL) ctrl = next else alt = next
    }

    fun consume() {
        if (ctrl == ModLevel.ONE_SHOT) ctrl = ModLevel.OFF
        if (alt == ModLevel.ONE_SHOT) alt = ModLevel.OFF
    }

    fun isAnyActive(): Boolean = ctrl != ModLevel.OFF || alt != ModLevel.OFF

    fun metaState(): Int {
        var meta = 0
        if (ctrl != ModLevel.OFF) meta = meta or META_CTRL_ON
        if (alt != ModLevel.OFF) meta = meta or META_ALT_ON
        return meta
    }

    companion object {
        const val META_ALT_ON = 0x02
        const val META_CTRL_ON = 0x1000
    }
}
