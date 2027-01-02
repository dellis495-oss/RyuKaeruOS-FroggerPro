// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil

import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.froggerpro.veil.core.Mode
import org.froggerpro.veil.core.Stage

/** One tap turns the last used mode on or off. */
class VeilTile : TileService() {
    override fun onStartListening() {
        val s = VeilService.status.value
        qsTile?.apply {
            state = if (s.mode == Mode.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            subtitle = if (s.stage == Stage.EXPOSED) s.headline else if (s.blocking) "Connecting" else s.mode.title
            updateTile()
        }
    }

    override fun onClick() {
        val on = VeilService.status.value.mode != Mode.OFF
        when {
            // Turning protection off needs an unlocked phone.
            on -> unlockAndRun { VeilService.switch(this, Mode.OFF) }
            VpnService.prepare(this) != null -> unlockAndRun { startActivityAndCollapse(VeilService.open(this)) }
            else -> VeilService.switch(this, VeilService.lastMode(this))
        }
    }
}
