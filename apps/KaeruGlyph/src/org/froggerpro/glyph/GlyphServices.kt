/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Background service (Flip-to-Glyph, Charging Ring, Call monitor),
 * NotificationListenerService, Security Cue BroadcastReceiver, and Quick Settings tiles.
 */
package org.froggerpro.glyph

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.telephony.TelephonyManager

class GlyphBackgroundService : Service(), SensorEventListener {
    private var sensorManager: SensorManager? = null
    private var proxNear = false
    private var faceDown = false

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    if (GlyphPrefs.isMasterEnabled(context) && GlyphPrefs.isChargingRing(context)) {
                        GlyphEngine.playOneShotCue(context, "charge")
                    }
                }
                TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                    val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                    when (state) {
                        TelephonyManager.EXTRA_STATE_RINGING -> {
                            if (GlyphPrefs.isMasterEnabled(context)) {
                                GlyphEngine.playOneShotCue(context, "call")
                            }
                        }
                        TelephonyManager.EXTRA_STATE_IDLE,
                        TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                            GlyphEngine.stopCallRing(context)
                        }
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startQuietForeground()
        GlyphEngine.refreshHalStatus(this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        }
        // System broadcasts are delivered to non-exported receivers too.
        registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)

        sensorManager = getSystemService(SensorManager::class.java)
        // Proximity is an on-change sensor and costs almost nothing. The gravity sensor streams
        // continuously, so it only runs while something is near the screen (a face-down phone
        // always is) and only if Flip-to-Glyph is on.
        sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    private var gravityOn = false

    private fun setGravityListening(on: Boolean) {
        if (on == gravityOn) return
        val sm = sensorManager ?: return
        val g = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: return
        if (on) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_UI)
        else sm.unregisterListener(this, g)
        gravityOn = on
    }

    private fun startQuietForeground() {
        val chId = "kaeru_glyph_service"
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(chId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(chId, "Kaeru Glyph Engine", NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) }
            )
        }
        val notif = Notification.Builder(this, chId)
            .setContentTitle("Kaeru Glyph")
            .setContentText("13×13 Matrix controller active")
            .setSmallIcon(R.drawable.ic_qs_glyph)
            .setOngoing(true)
            .build()
        startForeground(1042, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(systemReceiver) }
        runCatching { sensorManager?.unregisterListener(this) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                proxNear = event.values[0] < (event.sensor.maximumRange.coerceAtMost(3f))
                setGravityListening(proxNear && GlyphPrefs.isFlipToGlyph(this))
                if (!proxNear && faceDown) {
                    faceDown = false
                    GlyphEngine.setFaceDown(this, false)
                }
            }
            Sensor.TYPE_GRAVITY -> {
                val z = event.values[2]
                val nowFaceDown = z < -8.2f && proxNear
                if (nowFaceDown != faceDown) {
                    faceDown = nowFaceDown
                    GlyphEngine.setFaceDown(this, faceDown)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        fun ensureRunning(ctx: Context) {
            runCatching {
                ctx.applicationContext.startForegroundService(
                    Intent(ctx.applicationContext, GlyphBackgroundService::class.java)
                )
            }
        }
    }
}

class GlyphNotificationListener : NotificationListenerService() {
    /** Keys already cued, so FLAG_ONLY_ALERT_ONCE updates (progress, edits) do not cue again. */
    private val seen = LinkedHashSet<String>()

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: NotificationListenerService.RankingMap?) {
        if (sbn == null) return
        if (!GlyphPrefs.isMasterEnabled(this)) return
        val ranking = NotificationListenerService.Ranking()
        val ranked = rankingMap?.getRanking(sbn.key, ranking) == true
        val flags = sbn.notification.flags
        val alertOnceRepeat = (flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0 && sbn.key in seen
        val cue = shouldCue(
            own = sbn.packageName == packageName,
            ongoing = sbn.isOngoing,
            groupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            alertOnceRepeat = alertOnceRepeat,
            importance = if (ranked) ranking.importance else NotificationManager.IMPORTANCE_DEFAULT,
            matchesInterruptionFilter = !ranked || ranking.matchesInterruptionFilter(),
        )
        seen += sbn.key
        if (seen.size > 256) seen.iterator().let { it.next(); it.remove() }
        if (cue) GlyphEngine.playNotificationForPackage(this, sbn.packageName)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.key?.let { seen.remove(it) }
    }

    companion object {
        /**
         * Light up only for notifications that would themselves alert the user: not our own,
         * not ongoing, not group summaries (the child already cued), not a silent re-post of an
         * alert-once notification, at least default importance, and allowed through the current
         * Do Not Disturb filter.
         */
        fun shouldCue(
            own: Boolean,
            ongoing: Boolean,
            groupSummary: Boolean,
            alertOnceRepeat: Boolean,
            importance: Int,
            matchesInterruptionFilter: Boolean,
        ): Boolean = !own && !ongoing && !groupSummary && !alertOnceRepeat &&
            importance >= NotificationManager.IMPORTANCE_DEFAULT && matchesInterruptionFilter
    }
}

class GlyphCueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                GlyphBackgroundService.ensureRunning(context)
                if (GlyphPrefs.isMasterEnabled(context)) {
                    GlyphEngine.playOneShotCue(context, "frog")
                }
            }
            ACTION_CUE -> {
                GlyphBackgroundService.ensureRunning(context)
                val cue = intent.getStringExtra("cue") ?: "frog"
                GlyphEngine.playOneShotCue(context, cue)
            }
            ACTION_SHOW_PRESET -> {
                GlyphBackgroundService.ensureRunning(context)
                val id = intent.getStringExtra("preset") ?: GlyphPreset.FROG.id
                val preset = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.FROG
                val duration = intent.getLongExtra("duration_ms", 0L).coerceAtLeast(0L)
                GlyphEngine.startPresetLoop(context, preset, duration)
            }
            ACTION_CLEAR -> GlyphEngine.clearAll(context)
            ACTION_TELEMETRY -> {
                GlyphBackgroundService.ensureRunning(context)
                val telemetry = TelemetryState(
                    posture = TelemetryPosture.fromId(intent.getStringExtra("posture")),
                    micActive = intent.getBooleanExtra("mic_active", false),
                    cameraActive = intent.getBooleanExtra("camera_active", false),
                    sshActive = intent.getBooleanExtra("ssh_active", false),
                    usbNcmActive = intent.getBooleanExtra("usb_ncm_active", false),
                    idsAlert = intent.getBooleanExtra("ids_alert", false),
                    transferProgressPct = if (intent.hasExtra("transfer_pct")) intent.getIntExtra("transfer_pct", 0) else null,
                    sdrSignalPct = if (intent.hasExtra("sdr_pct")) intent.getIntExtra("sdr_pct", 0) else null,
                    tick = intent.getIntExtra("tick", 0),
                    tacticalAlert = TacticalAlert.fromId(intent.getStringExtra("tactical_alert")),
                )
                GlyphEngine.updateTelemetry(context, telemetry, respectPrefs = true)
            }
        }
    }

    companion object {
        const val ACTION_CUE = "org.froggerpro.glyph.ACTION_CUE"
        const val ACTION_SHOW_PRESET = "org.froggerpro.glyph.ACTION_SHOW_PRESET"
        const val ACTION_CLEAR = "org.froggerpro.glyph.ACTION_CLEAR"
        const val ACTION_TELEMETRY = "org.froggerpro.glyph.ACTION_TELEMETRY"
    }
}

class GlyphQsTile : TileService() {
    override fun onStartListening() {
        updateTile()
    }

    override fun onClick() {
        val currentAod = GlyphPrefs.getAlwaysOnPresetId(this)
        if (currentAod.isEmpty()) {
            GlyphPrefs.setMasterEnabled(this, true)
            GlyphEngine.toggleAlwaysOn(this, GlyphPreset.FROG)
        } else {
            GlyphEngine.toggleAlwaysOn(this, null)
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val aod = GlyphPrefs.getAlwaysOnPresetId(this)
        val aodTitle = GlyphPreset.entries.find { it.id == aod }?.title ?: "Always-On"
        tile.state = if (aod.isNotEmpty()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Kaeru Glyph"
        tile.subtitle = if (aod.isNotEmpty()) "$aodTitle ON" else "Standby"
        tile.updateTile()
    }
}

class GlyphTorchTile : TileService() {
    override fun onStartListening() {
        updateTile()
    }

    override fun onClick() {
        val next = !GlyphEngine.state.value.torchOn
        GlyphEngine.setTorch(this, next)
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val on = GlyphEngine.state.value.torchOn
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Glyph Torch"
        tile.subtitle = if (on) "137 LEDs ON" else "Off"
        tile.updateTile()
    }
}
