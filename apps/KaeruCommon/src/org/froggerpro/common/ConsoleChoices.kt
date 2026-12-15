// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

object ConsoleChoices {
    val rates = listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600)
    val endings = linkedMapOf("CRLF" to "\r\n", "LF" to "\n", "CR" to "\r", "None" to "")
    val serial = listOf("help", "version", "status", "uptime", "?")
    val intervals = listOf(0, 1, 3, 5, 10)
    val diagnostics = linkedMapOf(
        "Battery" to "shell dumpsys battery",
        "Uptime" to "shell uptime",
        "Storage" to "shell df -h /data",
        "Android" to "shell getprop ro.build.version.release",
        "Display" to "shell wm size",
        "Connection" to "get-state",
    )
    const val PACKAGE_SCREEN = "org.froggerpro.console.package_screen"
    const val PRESET = "org.froggerpro.console.preset"
    const val PERIOD = "org.froggerpro.console.period"
}

@Composable private fun ChoiceStrip(items: List<String>, value: String, enabled: Boolean = true, pick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            FilterChip(selected = item == value, enabled = enabled, onClick = { pick(item) }, label = { Text(item) })
        }
    }
}

@Composable fun BaudPicker(baud: Int, enabled: Boolean, choose: (Int) -> Unit) {
    Text("Requested speed · $baud baud · 8N1", style = MaterialTheme.typography.labelLarge)
    ChoiceStrip(ConsoleChoices.rates.map { it.toString() }, baud.toString(), enabled) { choose(it.toInt()) }
}

@Composable fun LinePicker(ending: String, setEnding: (String) -> Unit, input: String, fill: (String) -> Unit) {
    Text("Line ending · $ending", style = MaterialTheme.typography.labelMedium)
    ChoiceStrip(ConsoleChoices.endings.keys.toList(), ending, pick = setEnding)
    Text("Preset · Review before sending", style = MaterialTheme.typography.labelMedium)
    ChoiceStrip(ConsoleChoices.serial, input, pick = fill)
}

@Composable fun AdbPicker(initial: String, period: Int, action: String, submit: (String, Int) -> Unit) {
    var selection by remember(initial) { mutableStateOf(initial) }
    var interval by remember(period) { mutableStateOf(period) }
    Text("ADB diagnostics", style = MaterialTheme.typography.titleMedium)
    ChoiceStrip(ConsoleChoices.diagnostics.keys.toList(), selection) { selection = it }
    Text("Sampling · USB and Wi-Fi negotiate link speed", style = MaterialTheme.typography.bodySmall)
    fun label(seconds: Int) = if (seconds == 0) "Once" else "3 × every ${seconds}s"
    ChoiceStrip(ConsoleChoices.intervals.map { label(it) }, label(interval)) { name ->
        interval = ConsoleChoices.intervals.first { label(it) == name }
    }
    Text("adb … " + ConsoleChoices.diagnostics.getValue(selection), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { submit(selection, interval) }) { Text(action) }
}
