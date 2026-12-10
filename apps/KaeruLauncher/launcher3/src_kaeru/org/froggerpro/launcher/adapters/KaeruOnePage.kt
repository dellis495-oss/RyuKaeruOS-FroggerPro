// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.ContentValues
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.WorkspaceLayoutManager.FIRST_SCREEN_ID
import com.android.launcher3.model.ModelDbController
import org.froggerpro.launcher.core.OnePagePacker

/** Kaeru home is a single page: before the loader reads the DB, moves later-page items into free page-0 cells. */
object KaeruOnePage {
    @JvmStatic
    fun relocate(db: ModelDbController, idp: InvariantDeviceProfile) {
        val occupied = ArrayList<OnePagePacker.Rect>()
        val offPage = ArrayList<OnePagePacker.Item>()
        db.query(
            arrayOf(Favorites._ID, Favorites.SCREEN, Favorites.CELLX, Favorites.CELLY, Favorites.SPANX, Favorites.SPANY),
            "${Favorites.CONTAINER} = ${Favorites.CONTAINER_DESKTOP}", null,
            "${Favorites.SCREEN}, ${Favorites.CELLY}, ${Favorites.CELLX}",
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getInt(0)
                val (x, y, sx, sy) = listOf(c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5))
                if (c.getInt(1) == FIRST_SCREEN_ID) occupied += OnePagePacker.Rect(x, y, sx, sy)
                else offPage += OnePagePacker.Item(id, sx, sy)
            }
        }
        if (offPage.isEmpty()) return
        val moves = OnePagePacker.pack(idp.numColumns, idp.numRows, occupied, offPage)
        if (moves.isEmpty()) return
        db.newTransaction().use { t ->
            for ((id, cell) in moves) {
                val v = ContentValues().apply {
                    put(Favorites.SCREEN, FIRST_SCREEN_ID)
                    put(Favorites.CELLX, cell.x)
                    put(Favorites.CELLY, cell.y)
                }
                db.update(v, "${Favorites._ID} = ?", arrayOf(id.toString()))
            }
            t.commit()
        }
    }
}
