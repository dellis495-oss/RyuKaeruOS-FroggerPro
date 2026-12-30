// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.*
import android.text.format.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import org.froggerpro.common.SuiteApp

internal fun health(ctx: Context): String = buildString {
    val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    val cycles = battery?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
    val state = when (battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
        BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
        BatteryManager.BATTERY_HEALTH_DEAD -> "Service needed"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Overvoltage"
        else -> "Unreported"
    }
    val ram = ActivityManager.MemoryInfo()
    ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(ram)
    val power = ctx.getSystemService(PowerManager::class.java)
    val thermal = power?.currentThermalStatus ?: -1
    val grade = listOf("Normal", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown").getOrNull(thermal)
    fun size(bytes: Long) = Formatter.formatShortFileSize(ctx, bytes)
    appendLine(localPhoneStatus(ctx))
    appendLine("Health  $state")
    if (temp != null && temp != Int.MIN_VALUE) appendLine("Battery  ${temp / 10f} °C")
    if (cycles > 0) appendLine("Charge cycles  $cycles")
    appendLine("Thermal pressure  ${grade ?: "Unavailable"}")
    appendLine("Battery saver  ${if (power?.isPowerSaveMode == true) "On" else "Off"}")
    appendLine("RAM available  ${size(ram.availMem)} / ${size(ram.totalMem)}")
    appendLine("Storage free  ${size(ctx.filesDir.usableSpace)} / ${size(ctx.filesDir.totalSpace)}")
    val refreshHz = runCatching {
        ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate?.toInt()
    }.getOrNull() ?: runCatching { ctx.display?.refreshRate?.toInt() }.getOrNull() ?: 0
    append("Display  $refreshHz Hz")
}

internal fun exits(ctx: Context): String {
    val am = ctx.getSystemService(ActivityManager::class.java) ?: return "No activity service"
    val recent = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 20)
    return recent.filter { it.reason in listOf(ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY) }.joinToString("\n") {
        val cause = when (it.reason) {
            ApplicationExitInfo.REASON_ANR -> "Unresponsive"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            else -> "Crash"
        }
        "${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.timestamp))} · $cause · ${it.pss / 1024} MiB"
    }.ifBlank { "No crashes, ANRs or memory kills among recent Crybaby exits." }
}

/** Whether this is the app for other phones, which carries what the ROM would provide. */
internal val Context.standalone: Boolean get() = packageName.endsWith(SuiteApp.SUFFIX)

/** The installed name of a suite app in this app's flavour. */
internal fun Context.suitePackage(name: String) = "org.froggerpro.$name" + if (standalone) SuiteApp.SUFFIX else ""

internal val packages = listOf("assistant", "launcher", "keyboard", "files", "glyph", "privacyaudit", "ryuheart", "dolphy", "osint", "recon")

/** Return only aggregate numeric counters. No logs, filenames, intent data or crash traces. */
internal suspend fun counters(ctx: Context, name: String): String = runInterruptible(Dispatchers.IO) {
    require(name in packages)
    val pkg = ctx.suitePackage(name)
    val result = KaeruAccess.exec("""
        dumpsys gfxinfo $pkg 2>/dev/null | grep -E '^(Total frames rendered|Janky frames|95th percentile):'
        dumpsys meminfo $pkg | grep 'TOTAL PSS:'
        dumpsys activity exit-info $pkg | grep -Eo 'reason=[0-9]+[(](CRASH|CRASH_NATIVE|ANR|LOW_MEMORY)[)]' | sort | uniq -c
        logcat -b events -d -s wm_activity_launch_time am_activity_launch_time | grep -F '$pkg/' | tail -1 | grep -Eo '[0-9]+[]]$'
    """.trimIndent(), timeoutSec = 12, maxOut = 2048)
    result.text.lineSequence().map { it.trim() }.mapNotNull {
        when {
            it.matches(Regex("""[0-9]+\]""")) -> "Last launch  " + it.dropLast(1) + " ms"
            it.startsWith("TOTAL PSS:") -> it.substringBefore("TOTAL RSS").trim()
            it.matches(Regex("""[0-9]+ reason=\d+\([A-Z_]+\)""")) -> it.replace(Regex("reason=\\d+"), "")
            it.matches(Regex("""(Total frames rendered|Janky frames|95th percentile): [0-9.% ()ms]+""")) -> it
            else -> null
        }
    }.joinToString("\n").ifBlank { "No counters available. Open the app first. ${KaeruAccess.HINT}" }
}

// JEDEC UFS lifetime buckets. A zero value means that the controller has no estimate.
internal suspend fun storageWear(): String = runInterruptible(Dispatchers.IO) {
    val result = KaeruRoot.exec("""
        cd /sys/bus/platform/devices/1d84000.ufshc/health_descriptor || exit 1
        cat life_time_estimation_a life_time_estimation_b eol_info
    """.trimIndent(), timeoutSec = 5, maxOut = 128)
    val values = result.text.lines().mapNotNull { it.trim().removePrefix("0x").toIntOrNull(16) }
    if (!result.ok || values.size != 3) return@runInterruptible "Storage health unavailable."
    fun range(v: Int) = when (v) {
        in 1..10 -> "${(v - 1) * 10}–${v * 10}%"
        11 -> "Above rated lifetime"
        else -> "Unknown"
    }
    val reserve = listOf("Unknown", "Normal", "Warning", "Urgent").getOrNull(values[2]) ?: "Unknown"
    "Estimated lifetime used · A ${range(values[0])} · B ${range(values[1])}\nReserve status · $reserve"
}

/** Optional root per-app background activity & estimated battery drain attribution. */
internal suspend fun backgroundTrends(): String = runInterruptible(Dispatchers.IO) {
    val result = KaeruAccess.exec(
        """
        echo "Top battery consumers (since charge):"
        dumpsys batterystats --charged 2>/dev/null | awk '
            /Estimated power use \(mAh\):/ { in_sec=1; next }
            in_sec && /^$/ { exit }
            in_sec && /Uid [a-z0-9_]+:/ { print }
        ' | head -8
        echo ""
        echo "Top background memory / processes (3h):"
        dumpsys procstats --hours 3 2>/dev/null | grep -E '^\s*\*\s+[a-zA-Z0-9._]+\s*/' | head -8
        """.trimIndent(),
        timeoutSec = 10,
        maxOut = 4096,
    )
    if (!result.ok || result.text.isBlank()) {
        return@runInterruptible "${KaeruAccess.HINT} Or use Battery usage by app below."
    }
    result.text.lines()
        .map { it.trimEnd() }
        .filter { it.isNotBlank() }
        .joinToString("\n")
        .ifBlank { "No background drain samples recorded since last charge." }
}
