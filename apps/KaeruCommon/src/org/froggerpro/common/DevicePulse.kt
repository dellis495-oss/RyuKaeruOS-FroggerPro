// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** A small pixel frog shared by the suite. One entrance animation per composition. */
@Composable fun KaeruMark(color: Color = KaeruTokens.Emerald, symbol: String = "frog") {
    val scale = remember { Animatable(0.75f) }
    LaunchedEffect(Unit) { scale.animateTo(1f) }
    val rows = remember(symbol) {
        when (symbol) {
            "assistant" -> listOf("011111110","100000001","101010101","100000001","011111110","001100000","001000000")
            "files" -> listOf("111100000","100111110","100000001","111111111","100000001","100000001","111111111")
            "privacyaudit" -> listOf("000111000","111000111","100000101","100101001","010010010","001000100","000111000")
            "glyph" -> listOf("001111100","010000010","100010001","100111001","100010001","010000010","001111100")
            "osint" -> listOf("001111000","010000100","100000010","100000010","010000100","001111010","000000001")
            "recon" -> listOf("001111100","010000010","100111001","101000101","100010001","000010000","000111000")
            "dolphy" -> listOf("000110000","001111000","011111100","110111111","111111110","011111000","000110000")
            "camera" -> listOf("000111000","111111111","100111001","101000101","101000101","100111001","111111111")
            "qr" -> listOf("111010111","101000101","111010111","000101000","111010101","101001010","111010011")
            "keyboard" -> listOf("111111111","100000001","101010101","100000001","101111101","100000001","111111111")
            "launcher" -> listOf("110110110","110110110","000000000","110110110","110110110","000000000","111111110")
            else -> listOf("011000110","111101111","101111101","111111111","011111110","010000010","001111100")
        }
    }
    Canvas(Modifier.size(30.dp)) {
        val unit = size.width / 10 * scale.value
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, bit ->
                if (bit == '1') drawCircle(color, unit * .45f,
                    Offset(center.x + (x - 4) * unit, center.y + (y - 3) * unit))
            }
        }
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
        null -> "Unavailable"
        else -> "High"
    } else "Unavailable"
    return Pulse(100f * (mem.totalMem - mem.availMem) / mem.totalMem.coerceAtLeast(1),
        ctx.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
        heat, ctx.filesDir.usableSpace / 1073741824L)
}

@Composable fun DevicePulse(compact: Boolean = false) {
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
        Text("Waiting for device readings…")
        return
    }
    val battery = if (last.battery in 0..100) "${last.battery}%" else "—"
    Row(verticalAlignment = Alignment.CenterVertically) {
        KaeruMark()
        Spacer(Modifier.width(10.dp))
        Text("Battery $battery  ·  RAM ${last.used.toInt()}% used", style = MaterialTheme.typography.titleSmall)
    }
    Text("Thermal · ${last.heat}     Storage · ${last.free} GiB free", style = MaterialTheme.typography.bodySmall)
    if (!compact && points.size >= 2) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f)) {
                Text("RAM used", style = MaterialTheme.typography.labelSmall)
                SparklineChart(points.map { it.used }, minVal = 0f, maxVal = 100f)
            }
            Column(Modifier.weight(1f)) {
                Text("Battery", style = MaterialTheme.typography.labelSmall)
                SparklineChart(points.filter { it.battery in 0..100 }.map { it.battery.toFloat() },
                    color = KaeruTokens.Cyan, minVal = 0f, maxVal = 100f)
            }
        }
        Text("Last ${points.size} samples · 5 s while active", style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Explicit, payload-free switches between the suite apps that are installed. Only our own package
 * names are looked up (see the queries in this library's manifest). No file grants.
 */
@Composable fun SuiteMenu(accent: Color = KaeruTokens.Emerald) {
    val context = LocalView.current.context
    var show by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<SuiteApp>?>(null) }
    LaunchedEffect(show) {
        if (show) apps = withContext(Dispatchers.IO) { KaeruSuite.installedApps(context) }
    }
    Box {
        IconButton(onClick = { show = true }, modifier = Modifier.semantics { contentDescription = "Switch Kaeru apps" }) {
            KaeruMark(accent)
        }
        DropdownMenu(expanded = show && apps != null, onDismissRequest = { show = false }) {
            if (apps.orEmpty().isEmpty()) {
                DropdownMenuItem(text = { Text("No other Kaeru apps installed") }, enabled = false, onClick = {})
            }
            for (app in apps.orEmpty()) {
                DropdownMenuItem(text = { Text(app.label) }, leadingIcon = { KaeruMark(accent, app.mark) }, onClick = {
                    show = false
                    if (!KaeruSuite.launch(context, app)) {
                        android.widget.Toast.makeText(context, "${app.label} unavailable", android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
    }
}
