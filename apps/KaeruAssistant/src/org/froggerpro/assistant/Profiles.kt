// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.app.ActivityManager
import android.app.job.*
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.*
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.froggerpro.assistant.core.PerformancePolicy
import org.froggerpro.common.ActionTileRow
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.StatusPill
import java.util.concurrent.TimeUnit

private const val JOB = 28621
internal enum class Profile(val threads: Int, val output: Int) {
    Daily(3, 384), Gaming(1, 192), Travel(2, 256), Saver(1, 128)
}

private fun toLocalProfile(p: PerformancePolicy.SystemProfile): Profile = when (p) {
    PerformancePolicy.SystemProfile.DAILY -> Profile.Daily
    PerformancePolicy.SystemProfile.GAMING -> Profile.Gaming
    PerformancePolicy.SystemProfile.TRAVEL -> Profile.Travel
    PerformancePolicy.SystemProfile.SAVER -> Profile.Saver
}

private fun isGamePackage(pm: PackageManager, pkg: String): Boolean = runCatching {
    val info = if (Build.VERSION.SDK_INT >= 33) {
        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.getApplicationInfo(pkg, 0)
    }
    @Suppress("DEPRECATION")
    info.category == ApplicationInfo.CATEGORY_GAME || (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
}.getOrDefault(false)

/** Detects whether the active foreground window belongs to a game package (optional root). */
internal fun detectForegroundGame(ctx: Context): String? {
    val res = KaeruAccess.exec(
        "dumpsys window displays 2>/dev/null | grep -m1 -E 'mCurrentFocus=Window\\{' | grep -Eo '[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+/' | head -1",
        timeoutSec = 3,
        maxOut = 256,
    )
    if (!res.ok) return null
    val pkg = res.text.trim().removeSuffix("/")
    if (pkg.isBlank() || pkg == ctx.packageName) return null
    return pkg.takeIf { isGamePackage(ctx.packageManager, it) }
}

internal fun profile(ctx: Context, foregroundIsGame: Boolean = false): Profile {
    val power = ctx.getSystemService(PowerManager::class.java)
    val battery = ctx.getSystemService(BatteryManager::class.java)
    val selected = ctx.getSharedPreferences("assistant", 0).getString("profile", "Auto")
    val resolved = PerformancePolicy.resolveProfile(
        selected = selected,
        signals = PerformancePolicy.Signals(
            thermalStatus = power?.currentThermalStatus ?: 0,
            powerSave = power?.isPowerSaveMode == true,
            batteryPct = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
            charging = battery?.isCharging == true,
            foregroundIsGame = foregroundIsGame,
        ),
    )
    return toLocalProfile(resolved)
}

/**
 * Applies the selected system-wide profile using soft frame-rate hints and Android Game Mode.
 * Never modifies physical panel refresh rate (keeps 120 Hz intact for optical fingerprint timing)
 * and never touches charging sysfs.
 */
internal suspend fun applySystemProfile(ctx: Context, selected: String): String = runInterruptible(Dispatchers.IO) {
    val appCtx = ctx.applicationContext
    val prefs = appCtx.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    val safeSelected = if (selected == "Auto" || PerformancePolicy.SystemProfile.fromId(selected) != null) selected else "Auto"
    prefs.edit().putString("profile", safeSelected).apply()
    val fgGame = if (safeSelected == "Auto") detectForegroundGame(appCtx) else null
    val effective = PerformancePolicy.resolveProfile(
        selected = safeSelected,
        signals = PerformancePolicy.Signals(
            thermalStatus = appCtx.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0,
            powerSave = appCtx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
            batteryPct = appCtx.getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
            charging = appCtx.getSystemService(BatteryManager::class.java)?.isCharging == true,
            foregroundIsGame = fgGame != null,
        ),
    )
    val gameCmd = if (fgGame != null) {
        "\ncmd game mode ${effective.gameMode} ${KaeruRoot.q(fgGame)} 2>/dev/null"
    } else ""
    val sync = KaeruAccess.exec(
        "settings put global kaeru_perf_profile ${KaeruRoot.q(effective.id)}$gameCmd",
        timeoutSec = 5,
        maxOut = 256,
    )
    when {
        fgGame != null && sync.ok -> "Auto detected game ($fgGame) · applied ${effective.id} (${effective.gameMode} game mode)."
        sync.ok -> "Applied ${effective.id} system-wide across Kaeru soft frame-rate hints."
        else -> "Saved ${effective.id} locally (system-wide sync needs App access or root)."
    }
}

internal suspend fun syncPerAppRefreshOverrides(
    ctx: Context,
    overrides: Map<String, PerformancePolicy.RefreshHint>,
): String = runInterruptible(Dispatchers.IO) {
    val appCtx = ctx.applicationContext
    val encoded = PerformancePolicy.encodeOverrides(overrides)
    appCtx.getSharedPreferences("assistant", Context.MODE_PRIVATE)
        .edit().putString("fps_overrides", encoded).apply()
    val cmd = buildString {
        appendLine("settings put global kaeru_fps_overrides ${KaeruRoot.q(encoded)}")
        for (name in packages) {
            val pkg = appCtx.suitePackage(name)
            val hint = overrides[pkg] ?: PerformancePolicy.RefreshHint.AUTO
            if (hint == PerformancePolicy.RefreshHint.AUTO || hint.softFps <= 0) {
                appendLine("cmd game reset ${KaeruRoot.q(pkg)} 2>/dev/null || true")
            } else {
                appendLine("cmd game set --fps ${hint.softFps} ${KaeruRoot.q(pkg)} 2>/dev/null || true")
            }
        }
    }
    val sync = KaeruAccess.exec(cmd, timeoutSec = 8, maxOut = 512)
    if (sync.ok) "Synced per-app soft frame-rate hints (120 Hz panel timing preserved)."
    else "Saved per-app hints locally (system-wide sync needs App access or root)."
}

/** Periodic, opportunistic counters. No wake locks or exact alarms. */
class HealthJob : JobService() {
    @Volatile private var worker: Thread? = null
    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            try {
                val p = getSharedPreferences("samples", MODE_PRIVATE)
                val power = getSystemService(PowerManager::class.java) ?: return@Thread
                val battery = getSystemService(BatteryManager::class.java) ?: return@Thread
                val info = ActivityManager.MemoryInfo()
                getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
                val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (level !in 0..100) return@Thread
                val sample = listOf(System.currentTimeMillis(), level, info.availMem / 1048576,
                    if (power.isInteractive) 1 else 0, if (battery.isCharging) 1 else 0,
                    power.currentThermalStatus).joinToString(",")
                val rows = p.getString("rows", "").orEmpty().lines().filter { it.isNotBlank() }
                if (!Thread.currentThread().isInterrupted &&
                    getSharedPreferences("assistant", 0).getBoolean("monitor", false)) {
                    p.edit().putString("rows", (rows.takeLast(95) + sample).joinToString("\n")).apply()
                }
            } finally {
                if (!Thread.currentThread().isInterrupted) jobFinished(params, false)
            }
        }.also { it.start() }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return false
    }
}

@Composable internal fun PowerProfiles() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("assistant", 0) }
    var selected by remember { mutableStateOf(prefs.getString("profile", "Auto") ?: "Auto") }
    var syncStatus by remember { mutableStateOf("") }
    var overrides by remember {
        mutableStateOf(PerformancePolicy.decodeOverrides(prefs.getString("fps_overrides", "")))
    }
    var hintPkg by remember { mutableStateOf("assistant") }
    var hintMenu by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("monitor", false)) }
    val samples = remember { ctx.getSharedPreferences("samples", 0) }
    var rows by remember { mutableStateOf(samples.getString("rows", "").orEmpty()) }
    DisposableEffect(samples) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, _ ->
            rows = store.getString("rows", "").orEmpty()
        }
        samples.registerOnSharedPreferenceChangeListener(listener)
        onDispose { samples.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val budget = profile(ctx)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Active", budget.name, KaeruTokens.Emerald, Icons.Filled.Bolt, modifier = Modifier.weight(1f))
            MetricTile("Threads", "${budget.threads} CPU", KaeruTokens.Cyan, Icons.Filled.Memory, modifier = Modifier.weight(1f))
            MetricTile("Budget", "${budget.output} tok", KaeruTokens.Violet, Icons.Filled.Speed, modifier = Modifier.weight(1f))
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf("Auto") + Profile.entries.map { it.name }).forEach { name ->
                FilterChip(
                    selected = selected == name,
                    onClick = {
                        selected = name
                        scope.launch { syncStatus = applySystemProfile(ctx, name) }
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        selectedContainerColor = KaeruTokens.Emerald.copy(alpha = 0.18f),
                        selectedLabelColor = KaeruTokens.Emerald,
                    ),
                    label = { Text(name, fontSize = 14.sp) },
                )
            }
        }

        Text(
            "Heat or battery saver takes priority. Auto detects foreground games when App access or root is allowed. Physical display stays at 120 Hz for optical fingerprint timing.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (syncStatus.isNotBlank()) {
            StatusPill(syncStatus, KaeruTokens.Emerald)
        }

        HorizontalDivider(color = KaeruTokens.BorderSubtle)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Per-app soft frame-rate hints",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (overrides.isNotEmpty()) StatusPill("${overrides.size} SET", KaeruTokens.Cyan)
        }
        Box {
            OutlinedButton(onClick = { hintMenu = true }, shape = RoundedCornerShape(12.dp)) {
                Text("${ctx.suitePackage(hintPkg)}  ▾", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            DropdownMenu(hintMenu, { hintMenu = false }) {
                packages.forEach { name ->
                    DropdownMenuItem(text = { Text(ctx.suitePackage(name)) }, onClick = { hintPkg = name; hintMenu = false })
                }
            }
        }
        val fullPkg = ctx.suitePackage(hintPkg)
        val currentHint = overrides[fullPkg] ?: PerformancePolicy.RefreshHint.AUTO
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PerformancePolicy.RefreshHint.entries.forEach { hint ->
                FilterChip(
                    selected = currentHint == hint,
                    onClick = {
                        val updated = overrides.toMutableMap()
                        if (hint == PerformancePolicy.RefreshHint.AUTO) updated.remove(fullPkg) else updated[fullPkg] = hint
                        overrides = updated
                        scope.launch { syncStatus = syncPerAppRefreshOverrides(ctx, updated) }
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        selectedContainerColor = KaeruTokens.Cyan.copy(alpha = 0.18f),
                        selectedLabelColor = KaeruTokens.Cyan,
                    ),
                    label = { Text(hint.label, fontSize = 14.sp) },
                )
            }
        }
        if (overrides.isNotEmpty()) {
            TextButton(onClick = {
                overrides = emptyMap()
                scope.launch { syncStatus = syncPerAppRefreshOverrides(ctx, emptyMap()) }
            }) { Text("Reset all per-app refresh hints", fontSize = 14.sp) }
        }

        HorizontalDivider(color = KaeruTokens.BorderSubtle)
        ActionTileRow(
            icon = Icons.Filled.Tune,
            title = "Device profiles and triggers",
            subtitle = "System-level profile automation settings",
            accent = KaeruTokens.Cyan,
            onClick = {
                runCatching { ctx.startActivity(Intent(ctx.getString(R.string.profile_settings_action))) }
                    .onFailure { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            },
        )
        ActionTileRow(
            icon = if (enabled) Icons.Filled.MonitorHeart else Icons.Filled.BatteryChargingFull,
            title = if (enabled) "Stop monitoring and delete samples" else "Monitor battery and RAM every 30 minutes",
            subtitle = if (enabled) "Sampling active (up to 96 local entries)" else "Opportunistic JobScheduler telemetry · zero wake locks",
            accent = if (enabled) KaeruTokens.Amber else KaeruTokens.Emerald,
            onClick = {
                val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return@ActionTileRow
                if (enabled) {
                    scheduler.cancel(JOB)
                    enabled = false
                    prefs.edit().putBoolean("monitor", false).apply()
                    samples.edit().clear().apply()
                    rows = ""
                } else {
                    val job = JobInfo.Builder(JOB, ComponentName(ctx, HealthJob::class.java))
                        .setPeriodic(TimeUnit.MINUTES.toMillis(30)).setPersisted(true).build()
                    enabled = scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
                    prefs.edit().putBoolean("monitor", enabled).apply()
                }
            },
        )
        if (enabled) {
            val summary = remember(rows) { org.froggerpro.assistant.core.AssistantStats.summarizeHealthSamples(rows) }
            Text(
                summary?.headline() ?: "Up to 96 local samples. Android may defer sampling while idle.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                rows.lines().takeLast(6).forEach { row ->
                    val f = row.split(',')
                    val ts = f.getOrNull(0)?.toLongOrNull()
                    if (f.size == 6 && ts != null) {
                        val at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(ts))
                        val thermalInt = f[5].toIntOrNull() ?: 0
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(at, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.SlateMuted)
                            StatusPill("${f[1]}%", if (f[4] == "1") KaeruTokens.Emerald else KaeruTokens.Cyan)
                            Text(
                                "${f[2]} MiB · ${if (f[3] == "0") "idle" else "active"}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            StatusPill(
                                "T${f[5]}",
                                when {
                                    thermalInt >= 3 -> KaeruTokens.Crimson
                                    thermalInt >= 2 -> KaeruTokens.Amber
                                    else -> KaeruTokens.SlateMuted
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
