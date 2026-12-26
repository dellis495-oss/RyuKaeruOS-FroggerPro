// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

private fun symbolIcon(symbol: String): ImageVector = when (symbol) {
    "assistant" -> Icons.Filled.SmartToy
    "files" -> Icons.Filled.Folder
    "privacyaudit" -> Icons.Filled.Shield
    "glyph" -> Icons.Filled.AutoAwesome
    "osint" -> Icons.Filled.Language
    "recon" -> Icons.Filled.Radar
    "dolphy" -> Icons.Filled.DeveloperBoard
    "camera" -> Icons.Filled.CameraAlt
    "qr" -> Icons.Filled.QrCodeScanner
    "keyboard" -> Icons.Filled.Keyboard
    "launcher" -> Icons.Filled.Home
    else -> Icons.Filled.Terminal
}

private fun symbolAccent(symbol: String, fallback: Color): Color = when (symbol) {
    "assistant" -> KaeruTokens.Cyan
    "files" -> KaeruTokens.Emerald
    "privacyaudit" -> KaeruTokens.Emerald
    "glyph" -> KaeruTokens.Violet
    "osint" -> KaeruTokens.Cyan
    "recon" -> KaeruTokens.Amber
    "dolphy" -> KaeruTokens.Violet
    "camera" -> KaeruTokens.Emerald
    "qr" -> KaeruTokens.Cyan
    "keyboard" -> KaeruTokens.SlateMuted
    "launcher" -> KaeruTokens.Emerald
    else -> fallback
}

/** Modern rounded vector emblem badge shared by the Ryū KaeruOS suite. */
@Composable
fun KaeruMark(color: Color = KaeruTokens.Emerald, symbol: String = "frog") {
    val tint = if (symbol == "frog") color else symbolAccent(symbol, color)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.08f)),
                ),
            )
            .border(1.dp, tint.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = symbolIcon(symbol),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

private data class Pulse(val used: Float, val battery: Int, val heat: String, val free: Long)

private fun samplePulse(ctx: Context): Pulse {
    val mem = ActivityManager.MemoryInfo()
    requireNotNull(ctx.getSystemService(ActivityManager::class.java)).getMemoryInfo(mem)
    val power = ctx.getSystemService(PowerManager::class.java)
    val heat = if (Build.VERSION.SDK_INT >= 29) when (power?.currentThermalStatus) {
        0 -> "Normal"
        1 -> "Light"
        2 -> "Moderate"
        null -> "Unknown"
        else -> "Warm"
    } else "Unknown"
    return Pulse(
        100f * (mem.totalMem - mem.availMem) / mem.totalMem.coerceAtLeast(1),
        ctx.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
        heat,
        ctx.filesDir.usableSpace / 1073741824L,
    )
}

@Composable
fun DevicePulse(compact: Boolean = false) {
    val view = LocalView.current
    val points = remember { mutableStateListOf<Pulse>() }
    LaunchedEffect(view) {
        while (isActive) {
            if (view.isShown && view.hasWindowFocus()) {
                val point = withContext(Dispatchers.IO) { runCatching { samplePulse(view.context) }.getOrNull() }
                if (point != null) {
                    points.add(point)
                    if (points.size > 60) points.removeAt(0)
                }
            }
            delay(5000)
        }
    }
    val last = points.lastOrNull()
    if (last == null) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                "Reading device telemetry…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val battPct = if (last.battery in 0..100) last.battery else null
    val battColor = when {
        battPct == null -> KaeruTokens.SlateMuted
        battPct <= 20 -> KaeruTokens.Crimson
        battPct <= 45 -> KaeruTokens.Amber
        else -> KaeruTokens.Emerald
    }
    val ramPct = last.used.toInt().coerceIn(0, 100)
    val ramColor = when {
        ramPct >= 88 -> KaeruTokens.Crimson
        ramPct >= 75 -> KaeruTokens.Amber
        else -> KaeruTokens.Cyan
    }
    val heatColor = when (last.heat) {
        "Normal" -> KaeruTokens.Emerald
        "Light" -> KaeruTokens.Cyan
        "Moderate" -> KaeruTokens.Amber
        "Warm" -> KaeruTokens.Crimson
        else -> KaeruTokens.SlateMuted
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TelemetryMiniCard(
                label = "Battery",
                value = if (battPct != null) "$battPct%" else "—",
                icon = Icons.Filled.BatteryStd,
                accent = battColor,
                progress = battPct?.div(100f),
                modifier = Modifier.weight(1f),
            )
            TelemetryMiniCard(
                label = "Memory",
                value = "$ramPct%",
                icon = Icons.Filled.Memory,
                accent = ramColor,
                progress = ramPct / 100f,
                modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TelemetryMiniCard(
                label = "Thermal",
                value = last.heat,
                icon = Icons.Filled.Thermostat,
                accent = heatColor,
                progress = null,
                modifier = Modifier.weight(1f),
            )
            TelemetryMiniCard(
                label = "Free storage",
                value = "${last.free} GB",
                icon = Icons.Filled.Storage,
                accent = KaeruTokens.Violet,
                progress = null,
                modifier = Modifier.weight(1f),
            )
        }
        if (!compact && points.size >= 2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TelemetryChartCard(
                    title = "RAM usage",
                    badge = "$ramPct%",
                    values = points.map { it.used },
                    color = ramColor,
                    modifier = Modifier.weight(1f),
                )
                val battSeries = points.filter { it.battery in 0..100 }.map { it.battery.toFloat() }
                if (battSeries.isNotEmpty()) {
                    TelemetryChartCard(
                        title = "Battery",
                        badge = if (battPct != null) "$battPct%" else "—",
                        values = battSeries,
                        color = battColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniCard(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color,
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    value,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (progress != null) {
            val anim by animateFloatAsState(
                targetValue = progress.coerceIn(0f, 1f),
                animationSpec = tween(400, easing = FastOutSlowInEasing),
                label = "telemetryBar",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(anim)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(accent),
                )
            }
        }
    }
}

@Composable
private fun TelemetryChartCard(
    title: String,
    badge: String,
    values: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(badge, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = color)
        }
        SparklineChart(
            values = values,
            color = color,
            minVal = 0f,
            maxVal = 100f,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        )
    }
}

/**
 * Explicit, payload-free switches between the suite apps that are installed. Only our own package
 * names are looked up (see the queries in this library's manifest). No file grants.
 */
@Composable
fun SuiteMenu(accent: Color = KaeruTokens.Emerald) {
    val context = LocalView.current.context
    var show by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<SuiteApp>?>(null) }
    LaunchedEffect(show) {
        if (show) apps = withContext(Dispatchers.IO) { KaeruSuite.installedApps(context) }
    }
    Box {
        IconButton(onClick = { show = true }, modifier = Modifier.semantics { contentDescription = "Switch Kaeru apps" }) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Apps, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(
            expanded = show && apps != null,
            onDismissRequest = { show = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            if (apps.orEmpty().isEmpty()) {
                DropdownMenuItem(text = { Text("No other Kaeru apps installed") }, enabled = false, onClick = {})
            }
            for (app in apps.orEmpty()) {
                DropdownMenuItem(
                    text = { Text(app.label, fontWeight = FontWeight.Medium) },
                    leadingIcon = { KaeruMark(accent, app.mark) },
                    onClick = {
                        show = false
                        if (!KaeruSuite.launch(context, app)) {
                            android.widget.Toast.makeText(context, "${app.label} unavailable", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }
}
