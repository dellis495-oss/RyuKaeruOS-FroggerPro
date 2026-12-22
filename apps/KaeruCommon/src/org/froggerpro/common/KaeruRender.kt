// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.Activity
import android.content.*
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View

/**
 * Soft per-app view frame-rate hints only (API 36+).
 * Never changes physical display modes or overrides a biometric/UDFPS 120 Hz display request.
 */
internal object KaeruRender {
    const val SETTING_PROFILE = "kaeru_perf_profile"
    const val SETTING_FPS_OVERRIDES = "kaeru_fps_overrides"

    private fun parseOverride(raw: String?, pkg: String): String? {
        if (raw.isNullOrBlank()) return null
        for (entry in raw.split(',')) {
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            if (entry.substring(0, eq).trim() == pkg) return entry.substring(eq + 1).trim()
        }
        return null
    }

    fun attach(activity: Activity) {
        if (Build.VERSION.SDK_INT < 36) return
        val power = activity.getSystemService(PowerManager::class.java) ?: return
        val root = activity.window.decorView
        val pkg = activity.packageName
        fun refresh() {
            val constrained = power.isPowerSaveMode ||
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
            if (constrained) {
                root.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_LOW)
                return
            }
            val cr = activity.contentResolver
            val override = runCatching {
                parseOverride(Settings.Global.getString(cr, SETTING_FPS_OVERRIDES), pkg)
            }.getOrNull()
            val profile = runCatching {
                Settings.Global.getString(cr, SETTING_PROFILE)
            }.getOrNull()
            val hint = when (override?.uppercase()) {
                "HIGH" -> View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                "STANDARD", "NORMAL" -> View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                "SAVER", "LOW" -> View.REQUESTED_FRAME_RATE_CATEGORY_LOW
                else -> when (profile?.uppercase()) {
                    "SAVER" -> View.REQUESTED_FRAME_RATE_CATEGORY_LOW
                    "TRAVEL" -> View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                    "GAMING" -> View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                    else -> if (pkg in listOf("org.froggerpro.privacyaudit", "org.froggerpro.assistant")) {
                        View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                    } else {
                        View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                    }
                }
            }
            root.setRequestedFrameRate(hint)
        }
        val thermal = PowerManager.OnThermalStatusChangedListener { refresh() }
        val saver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        var registered = false
        fun register() {
            if (registered) return
            registered = true
            runCatching {
                activity.registerReceiver(
                    saver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED,
                )
            }
            runCatching { power.addThermalStatusListener(activity.mainExecutor, thermal) }
            runCatching {
                val cr = activity.contentResolver
                cr.registerContentObserver(Settings.Global.getUriFor(SETTING_PROFILE), false, settingsObserver)
                cr.registerContentObserver(Settings.Global.getUriFor(SETTING_FPS_OVERRIDES), false, settingsObserver)
            }
            refresh()
        }
        fun unregister() {
            if (!registered) return
            registered = false
            runCatching { power.removeThermalStatusListener(thermal) }
            runCatching { activity.unregisterReceiver(saver) }
            runCatching { activity.contentResolver.unregisterContentObserver(settingsObserver) }
        }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = register()
            override fun onViewDetachedFromWindow(view: View) = unregister()
        })
        if (root.isAttachedToWindow) register()
    }
}
