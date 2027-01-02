// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.app.*
import android.content.*
import android.database.MatrixCursor
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.froggerpro.common.KaeruTheme
import java.io.File
import java.text.DateFormat
import java.util.Date

internal val Context.tools get() = getSharedPreferences("toolbox", Context.MODE_PRIVATE)
internal fun Context.pref(key: String, fallback: String = "") = tools.getString(key, fallback) ?: fallback
internal fun Context.storeTool(key: String, value: String) = tools.edit().putString(key, value).apply()
internal fun Context.powerInfo() = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
internal fun Context.level() = powerInfo()?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
internal fun Context.temp() = powerInfo()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
private const val threshold = "/sys/class/power_supply/battery/charge_control_end_threshold"

// Only the public appearance tuple is shared. No caller-controlled preference keys.
class AppearanceProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) =
        MatrixCursor(arrayOf("style")).apply {
            if (uri.path == "/style") addRow(arrayOf<Any>(context!!.pref("style")))
        }
    override fun getType(uri: Uri) = "vnd.android.cursor.item/kaeru-style"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
}

internal fun Context.snapshot(): String {
    fun read(path: String) = runCatching { File(path).readText().trim() }.getOrNull()
    val mem = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(mem)
    val data = StatFs(Environment.getDataDirectory().path)
    val thermal = if (Build.VERSION.SDK_INT >= 29) getSystemService(PowerManager::class.java).currentThermalStatus else -1
    val state = listOf("Normal","Light","Moderate","Severe","Critical","Emergency","Shutdown").getOrNull(thermal)
    val health = listOf("Unknown","Unknown","Good","Overheating","Dead","Overvoltage","Failure","Cold")
        .getOrNull(powerInfo()?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0)
    val clocks = (0..15).mapNotNull { read("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq")?.toLongOrNull() }
    val gpu = "/sys/class/kgsl/kgsl-3d0"
    val hz = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
    return listOf(
        "CPU  ·  " + (clocks.maxOrNull()?.let { "${it/1000} MHz peak core" } ?: "${Runtime.getRuntime().availableProcessors()} cores"),
        "GPU  ·  " + (read("$gpu/devfreq/cur_freq")?.toLongOrNull()?.let { "${it/1000000} MHz" } ?: "clock unavailable") +
            "  " + read("$gpu/gpu_busy_percentage").orEmpty(),
        "RAM  ·  ${mem.availMem shr 20} / ${mem.totalMem shr 20} MiB available",
        "Storage  ·  ${data.availableBytes shr 30} / ${data.totalBytes shr 30} GiB free",
        "Panel  ·  ${hz?.toInt() ?: "?"} Hz    Thermal  ·  ${state ?: "Unknown"}",
        "Battery  ·  ${level()}%    ${temp()/10f} °C    ${health ?: "Unknown"}",
        "Charge ceiling  ·  " + (read(threshold)?.let { "$it%" } ?: "unavailable")
    ).joinToString("\n")
}

internal fun Context.recordHealth() {
    val now = System.currentTimeMillis()
    val old = pref("history")
    val next = ToolboxCore.history(old, now, level(), temp())
    if (old != next) storeTool("history", next)
}

internal fun Context.exitSummary(): String = if (Build.VERSION.SDK_INT < 30) "Exit history requires Android 11" else
    getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 12)
        .filter { it.reason in listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR) }
        .joinToString("\n") { "${Date(it.timestamp)}  ${if (it.reason == ApplicationExitInfo.REASON_ANR) "ANR" else "Crash"}" }
        .ifEmpty { "No recent RyuHeart crashes or ANRs" }

class ToolboxActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        org.froggerpro.common.KaeruWindow.harden(this)
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { Tools() } } }
    }

    private fun launchSafe(action: String, data: Uri? = null) {
        runCatching { startActivity(Intent(action, data).apply { if (action == "android.intent.action.APPLICATION_PREFERENCES") setPackage("org.froggerpro.launcher") }) }.onFailure {
            Toast.makeText(this, "Unavailable on this build", Toast.LENGTH_SHORT).show()
        }
    }

    @Composable private fun Action(label: String, block: () -> Unit) {
        FilledTonalButton(onClick = block, modifier = Modifier.fillMaxWidth()) { Text(label) }
    }

    @Composable private fun Pick(label: String, options: List<String>, value: String, change: (String) -> Unit) {
        var open by remember { mutableStateOf(false) }
        Box {
            Action("$label  ·  $value") { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { open = false; change(option) })
                }
            }
        }
    }

    @Composable private fun Tools() {
        val scope = rememberCoroutineScope()
        var section by remember { mutableStateOf("Monitor") }
        var status by remember { mutableStateOf("") }
        var stats by remember { mutableStateOf("Sampling…") }
        var pkg by remember { mutableStateOf(pref("app", packageName)) }
        val apps by produceState(listOf(packageName)) {
            value = withContext(Dispatchers.IO) {
                packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName }.filter(ToolboxCore::validPackage).distinct().sorted()
            }
        }
        fun runAction(task: suspend () -> String) {
            scope.launch {
                status = "Working…"
                status = try { task() } catch (e: Exception) { e.message ?: "Unavailable" }
            }
        }
        LaunchedEffect(section) {
            while (section in listOf("Monitor", "Battery", "Recovery")) {
                stats = withContext(Dispatchers.IO) { recordHealth(); snapshot() }
                delay(3000)
            }
        }
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 18.dp)) {
            Text("Kaeru Toolbox", style = MaterialTheme.typography.headlineMedium)
            Pick("Section", listOf("Monitor","Battery","Game mode","Appearance","Desktop","Routines","Recovery"), section) {
                section = it; status = ""
            }
            HiddenVaultButton()
            key(section) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
                    if (section in listOf("Game mode","Desktop","Routines")) {
                        Pick("App", apps, pkg) { pkg = it; storeTool("app", it) }
                    }
                    when (section) {
                        "Monitor" -> {
                            Text(stats)
                            Text("Hardware  ·  ${Build.MODEL}   Android ${Build.VERSION.RELEASE}")
                            val sensors = getSystemService(android.hardware.SensorManager::class.java)
                            Text("Sensors  ·  ${sensors.getSensorList(android.hardware.Sensor.TYPE_ALL).size} available")
                            Action("Hardware diagnostics") {
                                val test = listOf("Accelerometer" to 1, "Gyroscope" to 4, "Light" to 5, "Proximity" to 8, "Compass" to 2)
                                status = test.joinToString("\n") { (name, id) ->
                                    "$name  ·  ${sensors.getDefaultSensor(id)?.name ?: "unavailable"}"
                                }
                            }
                            Action("Storage analysis") { launchSafe(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }
                            Action("Battery use by app") { launchSafe(Intent.ACTION_POWER_USAGE_SUMMARY) }
                            Action("Read GPU & CPU counters with root") { runAction {
                                shellResult("cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq; head -1 /proc/stat")
                            } }
                        }
                        "Battery" -> {
                            Text(stats)
                            Text("Charge ceiling uses the kernel threshold until reboot or a system override. Root required.")
                            Pick("Set ceiling", listOf("80","85","90","95","100"), "Choose %") { limit ->
                                runAction {
                                    shellResult("test -w $threshold && test $limit -gt $(cat ${threshold.replace("end_", "start_")}) && echo $limit > $threshold && test $(cat $threshold) = $limit && echo 'Ceiling verified at $limit%'")
                                }
                            }
                            Text("Recent samples · every 5 minutes with Toolbox or routines running")
                            Text(pref("history").lines().takeLast(12).reversed().mapNotNull {
                                val row = it.split(',')
                                if (row.size != 3) null else "${DateFormat.getDateTimeInstance().format(Date(row[0].toLong()))}   ${row[1]}%   ${row[2].toInt()/10f} °C"
                            }.joinToString("\n"))
                        }
                        "Appearance" -> Appearance()
                        "Desktop" -> Desktop(pkg)
                        "Game mode" -> Games(pkg, apps, ::runAction)
                        "Routines" -> Routines(pkg)
                        "Recovery" -> {
                            Text(pref("health_report", "Boot report pending"))
                            Text("Read-only checks · ${Build.DISPLAY}\n$stats\n${exitSummary()}")
                            Action("Boot and crash summary · root") { runAction {
                                shellResult("getprop ro.boot.slot_suffix; getprop ro.boot.bootreason; getprop sys.boot_completed; echo Fatal; logcat -d -b crash | grep -c 'FATAL EXCEPTION' || true; echo Persistent_logs; ls /sys/fs/pstore | wc -l")
                            } }
                            val ready = level() >= 30 && StatFs(Environment.getDataDirectory().path).availableBytes >= (1L shl 30)
                            Text(if (ready) "Battery and storage minimums met. Check package compatibility before installing."
                                 else "USB sideload needs at least 30% battery and 1 GiB free.")
                            Text("Before updating, verify the backup and check the other slot. An Android OTA can overwrite Linux. If boot fails, use recovery to inspect the install log before retrying.")
                            Action("Open system updater") { launchSafe(if (Intent(Settings.ACTION_SYSTEM_UPDATE_SETTINGS).resolveActivity(packageManager) != null) Settings.ACTION_SYSTEM_UPDATE_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS) }
                            Action("Share summary without logs or device identifiers") {
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, "${Build.DISPLAY}\n$stats\n${exitSummary()}"), "Share diagnostics"))
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Appearance() {
        var accent by remember { mutableStateOf(pref("style","Emerald|dark|Barlow").substringBefore('|')) }
        var black by remember { mutableStateOf("|black|" in pref("style")) }
        var font by remember { mutableStateOf(pref("style","Barlow").substringAfterLast('|')) }
        fun applyStyle() {
            storeTool("style", "$accent|${if (black) "black" else "dark"}|$font")
            contentResolver.notifyChange(Uri.parse("content://$packageName.appearance/style"), null)
        }
        Pick("Accent", listOf("Emerald","Sky","Amber","Wallpaper"), accent) { accent = it; applyStyle() }
        Pick("Font", listOf("Barlow","System","Mono"), font) { font = it; applyStyle() }
        Action(if (black) "Use charcoal surfaces" else "Use OLED black surfaces") { black = !black; applyStyle() }
        Action("Reduce motion · Android accessibility") { launchSafe(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        Action("Launcher appearance & icon shape") { launchSafe("android.intent.action.APPLICATION_PREFERENCES") }
        Action("Wallpaper & style") { launchSafe(Intent.ACTION_SET_WALLPAPER) }
    }

    @Composable private fun Desktop(pkg: String) {
        val manager = getSystemService(DisplayManager::class.java)
        var displays by remember { mutableStateOf(manager.displays.toList()) }
        Action("Refresh displays") { displays = manager.displays.toList() }
        Action("Display settings") { launchSafe(Settings.ACTION_DISPLAY_SETTINGS) }
        Text("Window placement depends on freeform support. Connect an external display and refresh to use it.")
        for (screen in displays) {
            Text("${screen.name} · ${screen.mode.physicalWidth} × ${screen.mode.physicalHeight}")
            Pick("Launch", listOf("Full","Left","Right","Centered"), "Window position") { position ->
                runCatching {
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(screen.displayId)
                    val m = createDisplayContext(screen).resources.displayMetrics
                    val w = m.widthPixels
                    val h = m.heightPixels
                    options.launchBounds = when (position) {
                        "Left" -> Rect(0,0,w/2,h)
                        "Right" -> Rect(w/2,0,w,h)
                        "Centered" -> Rect(w/8,h/8,7*w/8,7*h/8)
                        else -> null
                    }
                    startActivity(requireNotNull(packageManager.getLaunchIntentForPackage(pkg)), options.toBundle())
                }.onFailure { Toast.makeText(this, "Display or app unavailable", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private suspend fun shellResult(cmd: String): String {
        val result = Root.run(cmd, 12)
        check(result.ok) { (result.err + result.out).take(350).ifBlank { "Unsupported or root access denied" } }
        return result.out.trim().ifEmpty { "Command completed" }
    }

    @Composable private fun Games(pkg: String, apps: List<String>, runAction: (suspend () -> String) -> Unit) {
        if (pkg !in apps || !ToolboxCore.validPackage(pkg)) return
        Text("Android Game Manager · requires root and a supported game. A custom FPS target replaces the current mode.")
        Action("Read available game modes") { runAction { shellResult("cmd game list-modes $pkg") } }
        Pick("Game profile", listOf("standard","performance","battery"), "Apply") { mode ->
            runAction { shellResult("cmd game mode $mode $pkg && cmd game list-modes $pkg") }
        }
        Pick("Custom FPS", listOf("30","40","60","90","120","0"), "0 disables cap") { fps ->
            runAction { shellResult("cmd game set --fps $fps $pkg && cmd game list-configs $pkg") }
        }
        Text("App refresh preference · applies where Android allows a lower rate. The global fingerprint mode stays unchanged.")
        Pick("Refresh", listOf("Lower","Default"), "Apply") { mode ->
            runAction {
                val setting = "display_manager high_refresh_rate_blacklist"
                val previous = shellResult("device_config get $setting")
                val next = ToolboxCore.rateList(previous, pkg, mode == "Lower")
                val cmd = if (next.isEmpty()) "device_config delete $setting" else "device_config put $setting ${Root.q(next)}"
                shellResult(cmd)
                check(shellResult("device_config get $setting") == next.ifEmpty { "null" }) { "Device policy did not accept preference" }
                "Refresh preference saved for $pkg"
            }
        }
        Action("Toggle priority notifications") { toggleQuiet() }
        Action("Start app FPS overlay · root") {
            if (!Settings.canDrawOverlays(this)) launchSafe(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            else startForegroundService(Intent(this, RoutineService::class.java).putExtra("overlay", pkg))
        }
        Text("Measures Android UI frames. Games using separate rendering surfaces may show no data.")
        Action("Stop overlay & routines") { stopService(Intent(this, RoutineService::class.java)) }
    }

    private fun toggleQuiet() {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) launchSafe(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        else {
            val active = pref("quiet") == "on"
            manager.setInterruptionFilter(if (active) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            storeTool("quiet", if (active) "off" else "on")
            Toast.makeText(this, if (active) "Priority mode off" else "Priority mode requested", Toast.LENGTH_SHORT).show()
        }
    }

    @Composable private fun Routines(pkg: String) {
        var kind by remember { mutableStateOf(pref("trigger","Charging")) }
        var action by remember { mutableStateOf(pref("action","Notify")) }
        var time by remember { mutableStateOf(pref("time","20:00")) }
        Text("Run one local routine until stopped. Starting replaces the previous session. App detection needs root. Bluetooth reacts to new connections.")
        Pick("When", listOf("Charging","Bluetooth","Time","App"), kind) { kind = it }
        if (kind == "Time") Action("Choose time · $time") {
            TimePickerDialog(this, { _, h, m -> time = java.util.Locale.ROOT.let { "%02d:%02d".format(it,h,m) } }, 20,0,true).show()
        }
        Pick("Then", listOf("Notify","Record health","Priority notifications"), action) { action = it }
        Action("Start routine") {
            val permissions = mutableListOf<String>()
            if (kind == "Bluetooth" && Build.VERSION.SDK_INT >= 31) permissions.add("android.permission.BLUETOOTH_CONNECT")
            if (Build.VERSION.SDK_INT >= 33) permissions.add("android.permission.POST_NOTIFICATIONS")
            val missing = permissions.filter { checkSelfPermission(it) != 0 }
            if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 81)
            else if (action == "Priority notifications" && !getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted)
                launchSafe(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            else {
                storeTool("trigger",kind); storeTool("action",action); storeTool("time",time); storeTool("target",pkg)
                startForegroundService(Intent(this, RoutineService::class.java))
                Toast.makeText(this, "Routine started", Toast.LENGTH_SHORT).show()
            }
        }
        Action("Stop routines & overlay") { stopService(Intent(this, RoutineService::class.java)) }
        Text("Last event  ·  ${pref("event","None")}")
    }
}
