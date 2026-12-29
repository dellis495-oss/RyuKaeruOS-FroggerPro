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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.FeatureTile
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
                fontSize = 15.sp,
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
                        label = { Text(brand, fontSize = 13.sp) },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Tactile Obsidian remote housing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF08080B))
                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top 2-column primary pad: Power & Mute
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IrPadButton(
                    label = "POWER",
                    subtitle = pwr?.protocol ?: "N/A",
                    icon = Icons.Default.PowerSettingsNew,
                    accent = KaeruTokens.Crimson,
                    enabled = pwr != null,
                    modifier = Modifier.weight(1f),
                    onClick = { pwr?.let(onSend) },
                )
                IrPadButton(
                    label = "MUTE",
                    subtitle = mute?.protocol ?: "N/A",
                    icon = Icons.Default.VolumeOff,
                    accent = KaeruTokens.Amber,
                    enabled = mute != null,
                    modifier = Modifier.weight(1f),
                    onClick = { mute?.let(onSend) },
                )
            }
            // Source & Menu 2-column pad
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IrPadButton(
                    label = "SOURCE",
                    subtitle = input?.name ?: "HDMI / AV",
                    icon = Icons.Default.Input,
                    accent = KaeruTokens.Cyan,
                    enabled = input != null,
                    modifier = Modifier.weight(1f),
                    onClick = { input?.let(onSend) },
                )
                IrPadButton(
                    label = "MENU",
                    subtitle = menu?.name ?: "Home / Menu",
                    icon = Icons.Default.Menu,
                    accent = KaeruTokens.Violet,
                    enabled = menu != null,
                    modifier = Modifier.weight(1f),
                    onClick = { menu?.let(onSend) },
                )
            }
            // Rockers: VOL +/- and CH +/-
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF16161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("VOLUME", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = KaeruTokens.SlateMuted)
                    OutlinedButton(enabled = volUp != null, onClick = { volUp?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.VolumeUp, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("VOL +", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    OutlinedButton(enabled = volDn != null, onClick = { volDn?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.VolumeDown, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("VOL −", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF16161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("CHANNEL", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = KaeruTokens.SlateMuted)
                    OutlinedButton(enabled = chUp != null, onClick = { chUp?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.KeyboardArrowUp, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("CH +", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    OutlinedButton(enabled = chDn != null, onClick = { chDn?.let(onSend) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("CH −", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }
        val extraKeys = profileSignals.filter { s ->
            s !== pwr && s !== mute && s !== volUp && s !== volDn && s !== chUp && s !== chDn && s !== input && s !== menu
        }
        if (extraKeys.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("MORE KEYS (${extraKeys.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = KaeruTokens.SlateMuted)
            Spacer(Modifier.height(6.dp))
            extraKeys.take(12).chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { sig ->
                        FeatureTile(
                            icon = Icons.Default.SettingsRemote,
                            title = sig.name,
                            subtitle = "${sig.protocol} · ${sig.frequencyHz / 1000} kHz",
                            accent = KaeruTokens.Amber,
                            modifier = Modifier.weight(1f),
                            onClick = { onSend(sig) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun IrPadButton(
    label: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (enabled) accent.copy(alpha = 0.14f) else Color(0xFF16161C)
    val brd = if (enabled) accent.copy(alpha = 0.42f) else KaeruTokens.BorderSubtle
    OutlinedButton(
        enabled = enabled,
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = bg,
            contentColor = if (enabled) accent else KaeruTokens.SlateMuted,
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, brd),
        modifier = modifier.height(58.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.Start) {
            Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            Text(subtitle, fontSize = 12.sp, color = KaeruTokens.SlateMuted, maxLines = 1)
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
                .height(124.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF050507))
                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), RoundedCornerShape(14.dp))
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
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                StatusPill("BT HID TOUCHPAD", KaeruTokens.Emerald)
                Text("Drag anywhere to move host cursor", fontSize = 13.sp, color = KaeruTokens.SlateMuted)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onLeftClick, modifier = Modifier.weight(1f)) { Text("Left Click", fontSize = 14.sp) }
            OutlinedButton(onClick = onRightClick, modifier = Modifier.weight(1f)) { Text("Right Click", fontSize = 14.sp) }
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
