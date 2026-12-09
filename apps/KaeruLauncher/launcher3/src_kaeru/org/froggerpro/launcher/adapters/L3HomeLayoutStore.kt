// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.content.ComponentName
import android.content.Context
import android.os.Process
import com.android.launcher3.model.ItemInstallQueue
import com.android.launcher3.model.SerializedItemItem
import org.froggerpro.launcher.api.HomeLayoutStore

/** [HomeLayoutStore] over Launcher3's install queue (adds the app's icon to the first free home cell). */
class L3HomeLayoutStore(private val context: Context) : HomeLayoutStore {
    override fun pinToHome(key: String) {
        val pkg = ComponentName.unflattenFromString(key)?.packageName ?: return
        ItemInstallQueue.INSTANCE.get(context).queueItem(SerializedItemItem(pkg, Process.myUserHandle()))
    }
}
