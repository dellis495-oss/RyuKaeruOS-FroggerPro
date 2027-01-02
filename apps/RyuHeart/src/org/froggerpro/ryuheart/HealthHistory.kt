// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import android.os.Build
import android.provider.Settings

/** Keep one local snapshot per boot or new crash summary, without logcat or device IDs. */
internal fun Context.captureBootReport() {
    if (Build.VERSION.SDK_INT < 30) return
    val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
    val exits = exitSummary()
    val marker = "$boot|$exits"
    if (pref("health_marker") != marker) {
        storeTool("health_report", "${java.util.Date()} · boot $boot\n${snapshot()}\n$exits")
        storeTool("health_marker", marker)
    }
}
