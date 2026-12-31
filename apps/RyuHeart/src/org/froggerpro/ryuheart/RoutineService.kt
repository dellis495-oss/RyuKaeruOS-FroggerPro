// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.TextView
import kotlinx.coroutines.*
import java.util.Date

class RoutineService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val notices by lazy { getSystemService(NotificationManager::class.java) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var label: TextView? = null
    private var job: Job? = null
    private var quiet = false
    private var listening = false
    private var connected = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED) connected = true
        }
    }
    override fun onBind(intent: Intent?) = null
    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, 1, Intent(this, RoutineService::class.java).setAction("stop"), flags)
        return Notification.Builder(this, "kaeru_tools").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Kaeru Toolbox").setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, ToolboxActivity::class.java), flags))
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }
    private fun cleanup() {
        job?.cancel()
        if (listening) unregisterReceiver(receiver)
        listening = false
        connected = false
        label?.let { windows.removeView(it) }
        label = null
        if (quiet && notices.isNotificationPolicyAccessGranted)
            runCatching { notices.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
        quiet = false
    }
    override fun onDestroy() { cleanup(); scope.cancel(); super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        cleanup()
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        val overlay = intent?.getStringExtra("overlay")
        val kind = if (overlay == null) pref("trigger") else "FPS"
        notices.createNotificationChannel(NotificationChannel("kaeru_tools","Toolbox sessions", NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(781, notification("$kind session active"))
        job = scope.launch {
            try {
                if (overlay != null) {
                    require(ToolboxCore.validPackage(overlay) && Settings.canDrawOverlays(this@RoutineService))
                    val view = TextView(this@RoutineService).apply {
                        text = "FPS —"; setTextColor(0xff94ffcd.toInt()); setBackgroundColor(0xcc101419.toInt())
                        setPadding(16,8,16,8)
                    }
                    windows.addView(view, WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; y = 120 })
                    label = view
                    var previous = -1L
                    var stamp = 0L
                    while (isActive) {
                        val result = Root.run("dumpsys gfxinfo $overlay | grep -m1 'Total frames rendered'", 5)
                        val frames = result.out.substringAfter(':').trim().toLongOrNull() ?: -1L
                        val now = SystemClock.elapsedRealtime()
                        val fps = ToolboxCore.sampleFps(previous, frames, now-stamp)
                        view.text = "UI FPS  ${fps ?: "—"}"
                        previous = frames; stamp = now
                        delay(1200)
                    }
                } else {
                    if (kind == "Bluetooth") {
                        val filter = IntentFilter(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_EXPORTED)
                        else registerReceiver(receiver, filter)
                        listening = true
                    }
                    var wasActive = false
                    val action = pref("action")
                    while (isActive) {
                        recordHealth()
                        val foreground = if (kind == "App") {
                            val result = Root.run("dumpsys activity activities | grep -m1 -E 'ResumedActivity'", 5)
                            result.out.substringBefore('/').substringAfterLast(' ')
                        } else ""
                        val active = ToolboxCore.trigger(kind, getSystemService(BatteryManager::class.java).isCharging,
                            connected, java.text.SimpleDateFormat("HH:mm",java.util.Locale.ROOT).format(Date()), pref("time"), foreground, pref("target"))
                        connected = false
                        if (active && !wasActive) {
                            val event = "$kind · ${Date()} · ${level()}% · ${temp()/10f} °C"
                            storeTool("event",event)
                            if (action == "Notify") notices.notify(782, notification(event))
                            if (action == "Priority notifications" && notices.isNotificationPolicyAccessGranted) {
                                notices.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                                quiet = true
                            }
                        }
                        if (!active && quiet) {
                            if (notices.isNotificationPolicyAccessGranted) notices.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                            quiet = false
                        }
                        wasActive = active
                        delay(if (kind == "App") 5000L else 15000L)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                storeTool("event", "Session unavailable · ${e.javaClass.simpleName}")
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
}
