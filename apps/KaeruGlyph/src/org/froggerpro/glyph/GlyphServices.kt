/*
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
        registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED)

        sensorManager = getSystemService(SensorManager::class.java)
        sensorManager?.let { sm ->
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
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
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (!GlyphPrefs.isMasterEnabled(this)) return
        GlyphEngine.playOneShotCue(this, "notif")
    }
}

class GlyphCueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                GlyphBackgroundService.ensureRunning(context)
                if (GlyphPrefs.isMasterEnabled(context)) {
                    GlyphEngine.playOneShotCue(context, "frog")
                }
            }
            ACTION_CUE -> {
                val cue = intent.getStringExtra("cue") ?: "frog"
                GlyphEngine.playOneShotCue(context, cue)
            }
            ACTION_SHOW_PRESET -> {
                val id = intent.getStringExtra("preset") ?: GlyphPreset.FROG.id
                val preset = GlyphPreset.entries.find { it.id == id } ?: GlyphPreset.FROG
                val duration = intent.getLongExtra("duration_ms", 0L)
                GlyphEngine.startPresetLoop(context, preset, duration)
            }
            ACTION_CLEAR -> GlyphEngine.clearAll(context)
        }
    }

    companion object {
        const val ACTION_CUE = "org.froggerpro.glyph.ACTION_CUE"
        const val ACTION_SHOW_PRESET = "org.froggerpro.glyph.ACTION_SHOW_PRESET"
        const val ACTION_CLEAR = "org.froggerpro.glyph.ACTION_CLEAR"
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
        tile.state = if (aod.isNotEmpty()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Kaeru Glyph"
        tile.subtitle = if (aod.isNotEmpty()) "Pixel Frog ON" else "Standby"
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
