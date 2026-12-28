// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// "Restart into Linux" Quick Settings tile (dual boot) and the RyuHeart home screen widget.
package org.froggerpro.ryuheart

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

/** Whether the phone can restart into Linux, and where Linux is. */
object LinuxSlot {
    /** The slot that holds Linux ("A" or "B"), or null if there is none to switch to. */
    fun target(s: RootTakeoverStatus): String? =
        if (!s.otherSlotIsLinux || !s.bootctlAvailable) null
        else when (s.activeSlot.trim().lowercase().removePrefix("_")) {
            "a" -> "B"
            "b" -> "A"
            else -> null
        }

    /** One short line for the tile and the widget. */
    fun summary(s: RootTakeoverStatus): String = when {
        !s.rootAvailable -> "Needs root access"
        target(s) != null -> "Ready in slot ${target(s)}"
        s.otherSlotIsLinux -> "Can't switch from here"
        else -> "Not installed"
    }

    /** Guests and secret containers must not be able to restart the phone into another system. */
    fun ownerOnly(ctx: Context): Boolean = ctx.getSystemService(UserManager::class.java)?.isSystemUser == true
}

/** Quick Settings tile. It only opens the question; [LinuxSwitchActivity] checks again and restarts. */
class LinuxTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_linux)
        if (!LinuxSlot.ownerOnly(this)) return show(tile, false, "Main user only")
        show(tile, false, "Checking")
        BridgeScope.launch {
            val status = RootTakeover.probe()
            withContext(Dispatchers.Main) {
                // The panel can be closed by now; qsTile is then null or stale, and updating is harmless.
                runCatching { qsTile?.let { show(it, LinuxSlot.target(status) != null, LinuxSlot.summary(status)) } }
            }
        }
    }

    private fun show(tile: Tile, ready: Boolean, text: String) {
        tile.state = if (ready) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = text
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = Intent(this, LinuxSwitchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 60, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

/** Asks, then restarts into Linux. Not exported, so only RyuHeart's own tile can open it. */
class LinuxSwitchActivity : Activity() {
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LinuxSlot.ownerOnly(this)) return finish()
        BridgeScope.launch {
            val status = RootTakeover.probe()
            withContext(Dispatchers.Main) { if (!isFinishing && !isDestroyed) ask(status) }
        }
    }

    private fun ask(status: RootTakeoverStatus) {
        val slot = LinuxSlot.target(status)
        if (slot == null) {
            Toast.makeText(this, "Linux: ${LinuxSlot.summary(status)}", Toast.LENGTH_LONG).show()
            return finish()
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.linux_switch_title)
            .setMessage(getString(R.string.linux_switch_body, slot))
            .setPositiveButton(R.string.linux_switch_confirm) { _, _ -> restart(status.activeSlot) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun restart(activeSlot: String) {
        val app = applicationContext
        Toast.makeText(app, R.string.linux_switch_working, Toast.LENGTH_LONG).show()
        BridgeScope.launch {
            val r = RootTakeover.switchSlotAndReboot(activeSlot)
            if (!r.ok) withContext(Dispatchers.Main) {
                Toast.makeText(app, "Could not switch to Linux: ${r.err.ifBlank { r.out }.trim().take(200)}", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }
}

/** Home screen widget: this system, the security mode, and whether Linux is ready. */
class StatusWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = update(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) update(ctx) else super.onReceive(ctx, intent)
    }

    private fun update(ctx: Context) {
        val pending = goAsync()
        BridgeScope.launch {
            try {
                refresh(ctx.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val ACTION_REFRESH = "org.froggerpro.ryuheart.widget.REFRESH"

        /** A broadcast may run for about 10 seconds, so slow reads are cut off before that. */
        private const val TIMEOUT_MS = 8_000L

        /** What the security line says. An unknown mode is never shown as a safe one. */
        fun modeText(s: OsModeStatus?): String = when {
            s == null || !s.available -> "Unknown"
            s.intrusionEvents.isNotEmpty() -> "${s.mode.label} · ${s.intrusionEvents.size} alert${if (s.intrusionEvents.size == 1) "" else "s"}"
            else -> s.mode.label
        }

        suspend fun refresh(ctx: Context) {
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val me = ComponentName(ctx, StatusWidget::class.java)
            if (manager.getAppWidgetIds(me).isEmpty()) return
            var mode: OsModeStatus? = null
            var root: RootTakeoverStatus? = null
            withTimeoutOrNull(TIMEOUT_MS) {
                coroutineScope {
                    val m = async { mode = KaeruMode.readStatus() }
                    val r = async { root = RootTakeover.probe() }
                    m.await()
                    r.await()
                }
            }
            val slot = root?.activeSlot.orEmpty().uppercase()
            val views = RemoteViews(ctx.packageName, R.layout.widget_status)
            views.setTextViewText(R.id.widget_system, "Android ${Build.VERSION.RELEASE}" + if (slot.isEmpty()) "" else " · slot $slot")
            views.setTextViewText(R.id.widget_mode, modeText(mode))
            views.setTextViewText(R.id.widget_linux, root?.let { LinuxSlot.summary(it) } ?: "Unknown")
            views.setTextViewText(R.id.widget_time, "Checked ${DateFormat.getTimeFormat(ctx).format(Date())}")
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            views.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(ctx, 61, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags),
            )
            views.setOnClickPendingIntent(
                R.id.widget_refresh,
                PendingIntent.getBroadcast(ctx, 62, Intent(ctx, StatusWidget::class.java).setAction(ACTION_REFRESH), flags),
            )
            manager.updateAppWidget(me, views)
        }
    }
}
