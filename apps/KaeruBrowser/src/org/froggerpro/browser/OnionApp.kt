// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler

/**
 * Pages run in a process of their own, which knows only the phone's real time zone. The web engine tells
 * it about a new one when Android says that it changed, so we keep that receiver and say it ourselves.
 */
class OnionApp : Application() {
    private val clocks = mutableSetOf<BroadcastReceiver>()

    /** Gives every page the time zone of this process, which is UTC. Main thread only. */
    fun tellClock() = clocks.toList().forEach { it.onReceive(this, Intent(Intent.ACTION_TIMEZONE_CHANGED)) }

    /** True for the web engine's receiver. Android itself must not reach it, or it would pass on the real time zone. */
    private fun keep(r: BroadcastReceiver?, f: IntentFilter?): Boolean {
        if (r == null || f == null || f.countActions() != 1 || !f.hasAction(Intent.ACTION_TIMEZONE_CHANGED)) return false
        clocks += r
        return true
    }

    override fun registerReceiver(r: BroadcastReceiver?, f: IntentFilter) = if (keep(r, f)) null else super.registerReceiver(r, f)
    override fun registerReceiver(r: BroadcastReceiver?, f: IntentFilter, flags: Int) = if (keep(r, f)) null else super.registerReceiver(r, f, flags)
    override fun registerReceiver(r: BroadcastReceiver?, f: IntentFilter, permission: String?, h: Handler?) =
        if (keep(r, f)) null else super.registerReceiver(r, f, permission, h)
    override fun registerReceiver(r: BroadcastReceiver?, f: IntentFilter, permission: String?, h: Handler?, flags: Int) =
        if (keep(r, f)) null else super.registerReceiver(r, f, permission, h, flags)

    override fun unregisterReceiver(r: BroadcastReceiver) { if (!clocks.remove(r)) super.unregisterReceiver(r) }
}
