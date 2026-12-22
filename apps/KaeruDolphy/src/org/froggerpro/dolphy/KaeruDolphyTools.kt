// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Interactive visual tools for KaeruDolphy: IR remote control keypad with active profile selector,
// BT HID touch trackpad, and live DuckyScript syntax/timing validator + snippet bar.
package org.froggerpro.dolphy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import kotlin.math.roundToInt

/** Visual remote-control keypad mapped onto the selected active brand/device profile. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IrRemoteKeypad(
    signals: List<IrSignal>,
    selectedProfile: String = "",
    onSelectProfile: (String) -> Unit = {},
    onSend: (IrSignal) -> Unit,
) {
    val profiles = remember(signals) { signals.map { it.brand }.distinct() }
    val activeProfile = remember(profiles, selectedProfile) {
        if (selectedProfile in profiles) selectedProfile else profiles.firstOrNull().orEmpty()
    }
    val profileSignals = remember(signals, activeProfile) {
        if (activeProfile.isEmpty()) signals else signals.filter { it.brand == activeProfile }
    }

    fun find(vararg keywords: String): IrSignal? =
        profileSignals.firstOrNull { s ->
            val hay = s.name.lowercase().replace(" ", "")
            keywords.any { kw -> hay.contains(kw.replace(" ", "")) }
        }

    val pwr = find("power", "pwr")
    val mute = find("mute", "blank")
    val volUp = find("vol+", "volup", "volumeup", "volume+")
    val volDn = find("vol-", "voldn", "voldown", "volumedown", "volume-")
    val chUp = find("ch+", "chup", "channelup", "channel+")
    val chDn = find("ch-", "chdn", "channeldown", "channel-")
    val input = find("input", "source", "hdmi", "av")
    val menu = find("menu", "home")

    KaeruCard(accent = KaeruTokens.Emerald) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (activeProfile.isNotEmpty()) "Remote Deck · $activeProfile" else "Universal IR Remote Deck",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = KaeruTokens.Emerald,
            )
            StatusPill("${profileSignals.size} KEYS", KaeruTokens.Cyan)
        }
        if (profiles.size > 1) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                profiles.forEach { brand ->
                    FilterChip(
                        selected = brand == activeProfile,
                        onClick = { onSelectProfile(brand) },
                        label = { Text(brand, fontSize = 11.sp) },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Top row: Power + Mute + Input + Menu
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                enabled = pwr != null,
                onClick = { pwr?.let(onSend) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson),
                modifier = Modifier.size(56.dp),
            ) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = "Power", modifier = Modifier.size(22.dp))
            }
            OutlinedButton(
                enabled = mute != null,
                onClick = { mute?.let(onSend) },
                shape = CircleShape,
                modifier = Modifier.size(52.dp),
            ) {
                Icon(Icons.Default.VolumeOff, contentDescription = "Mute", modifier = Modifier.size(18.dp))
            }
            OutlinedButton(
                enabled = input != null,
                onClick = { input?.let(onSend) },
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("SOURCE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                enabled = menu != null,
                onClick = { menu?.let(onSend) },
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("MENU", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(10.dp))
        // Rockers: VOL +/- and CH +/-
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(enabled = volUp != null, onClick = { volUp?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                    Text("VOL +", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(enabled = volDn != null, onClick = { volDn?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                    Text("VOL −", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(enabled = chUp != null, onClick = { chUp?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                    Text("CH +", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(enabled = chDn != null, onClick = { chDn?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                    Text("CH −", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Interactive finger-drag touchpad for Bluetooth HID mouse control. */
@Composable
internal fun HidTrackpadSurface(
    onMove: (dx: Int, dy: Int) -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(116.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .semantics { contentDescription = "Bluetooth touchpad. Drag to move the pointer on the connected host." }
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val dx = (dragAmount.x * 1.4f).roundToInt().coerceIn(-127, 127)
                        val dy = (dragAmount.y * 1.4f).roundToInt().coerceIn(-127, 127)
                        if (dx != 0 || dy != 0) onMove(dx, dy)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("BT HID TOUCHPAD", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = KaeruTokens.Emerald)
                Text("Drag to move host cursor", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onLeftClick, modifier = Modifier.weight(1f)) { Text("Left Click", fontSize = 12.sp) }
            OutlinedButton(onClick = onRightClick, modifier = Modifier.weight(1f)) { Text("Right Click", fontSize = 12.sp) }
        }
    }
}

private val VALID_DUCKY_OPS = setOf(
    "REM", "DELAY", "DEFAULT_DELAY", "DEFAULTDELAY", "PAUSE", "HOLD", "RELEASE",
    "STRING", "STRINGLN",
    "ENTER", "RETURN", "ESC", "ESCAPE", "TAB", "SPACE", "BACKSPACE", "DELETE", "DEL",
    "INSERT", "HOME", "END", "PAGEUP", "PAGEDOWN", "PRINTSCREEN",
    "UP", "DOWN", "LEFT", "RIGHT", "UPARROW", "DOWNARROW", "LEFTARROW", "RIGHTARROW",
    "GUI", "WINDOWS", "SUPER", "META", "CTRL", "CONTROL", "ALT", "SHIFT", "CAPSLOCK",
    "MEDIA_PLAY", "MEDIA_MUTE", "MEDIA_VOL_UP", "MEDIA_VOL_DOWN",
    "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "REPEAT",
)

/** Live DuckyScript timing/syntax bar + one-tap command insertion chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DuckyScriptHelperBar(
    script: String,
    onInsertSnippet: (String) -> Unit,
) {
    val analysis = remember(script) {
        val lines = script.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var delayMs = 0L
        val warnings = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val op = line.substringBefore(' ').uppercase()
            if (op == "DELAY") {
                val ms = line.substringAfter(' ', "").trim().toLongOrNull()
                if (ms != null) delayMs += ms else warnings.add("L${idx + 1}: bad DELAY")
            } else if (op == "PAUSE") {
                val rawArg = line.substringAfter(' ', "").trim()
                val ms = if (rawArg.isEmpty()) 500L else rawArg.toLongOrNull()
                if (ms != null) delayMs += ms else warnings.add("L${idx + 1}: bad PAUSE")
            } else if (op !in VALID_DUCKY_OPS && !op.contains('-')) {
                warnings.add("L${idx + 1}: unknown '$op'")
            }
        }
        Triple(lines.size, delayMs, warnings)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusPill("${analysis.first} LINES", KaeruTokens.Cyan)
            StatusPill("~${analysis.second} ms", KaeruTokens.Emerald)
            StatusPill(
                if (analysis.third.isEmpty()) "SYNTAX OK" else "${analysis.third.size} WARN",
                if (analysis.third.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
            )
        }
        if (analysis.third.isNotEmpty()) {
            Text(
                analysis.third.take(3).joinToString(" · "),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = KaeruTokens.Amber,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(
                "DELAY 500",
                "PAUSE 1000",
                "GUI r",
                "STRINGLN ",
                "HOLD SHIFT",
                "RELEASE",
                "PRINTSCREEN",
                "MEDIA_MUTE",
                "CTRL ALT t",
            ).forEach { snippet ->
                AssistChip(
                    onClick = { onInsertSnippet(snippet) },
                    label = { Text("+ $snippet", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                )
            }
        }
    }
}
