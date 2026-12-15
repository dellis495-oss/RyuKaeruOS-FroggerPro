// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.froggerpro.common.*

@Composable internal fun HealthPanel(model: AppModel) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(true) }
    fun settings(action: String) {
        runCatching { context.startActivity(Intent(action)) }
            .onFailure { model.message.value = "This settings page is unavailable." }
    }
    KaeruCard(accent = KaeruTokens.Emerald) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SuiteMenu()
            Text("Device health", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Collapse" else "Show") }
        }
        if (expanded) {
            DevicePulse()
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val count = Sessions.sessions.size
            Text(if (count == 0) "No open sessions" else "Open sessions · $count")
            if (count == 0) {
                Text("Session controls appear when you open a terminal.", style = MaterialTheme.typography.bodySmall)
            } else {
                val finished = Sessions.sessions.count { it.finished.value }
                Text("${count - finished} active · $finished finished", style = MaterialTheme.typography.bodySmall)
            }
            var diagnostics by remember { mutableStateOf(false) }
            if (diagnostics) {
                val info = remember { android.os.Debug.MemoryInfo() }
                var report by remember { mutableStateOf("Reading process memory…") }
                LaunchedEffect(Unit) {
                    report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        android.os.Debug.getMemoryInfo(info)
                        val runtime = Runtime.getRuntime()
                        val heap = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
                        val uptime = android.os.SystemClock.elapsedRealtime() / 60000
                        "RyuHeart · ${info.totalPss / 1024} MiB PSS · $heap MiB Java heap\nDevice uptime · ${uptime / 60} h ${uptime % 60} min"
                    }
                }
                Text(report, style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { diagnostics = !diagnostics }) { Text(if (diagnostics) "Hide diagnostics" else "Diagnostics") }
                if (count > 0) TextButton(onClick = { model.tab.value = Tab.TERMINAL }) { Text("Manage sessions") }
                TextButton(onClick = { settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }) { Text("Notification services") }
                TextButton(onClick = { settings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) { Text("Accessibility") }
                TextButton(onClick = { settings(Intent.ACTION_POWER_USAGE_SUMMARY) }) { Text("Battery usage") }
            }
        }
    }
}
