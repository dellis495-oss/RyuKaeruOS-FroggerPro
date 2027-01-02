/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Modular Jetpack Compose hardware tool panels for KaeruGlyph:
 * - Live Offline Utility Matrix Modes (Countdown/Pomodoro, Marquee, Bubble Level, Metronome)
 * - Studio Procedural Stamps & Offline ASCII Art Import/Export
 * - Triggers Quiet Hours & Per-App Notification Cue Rules
 * - HAL Interactive LED Diagnostic Suite & Single-LED Probe
 */
package org.froggerpro.glyph

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import java.util.Locale

private enum class UtilityToolTab(val label: String) {
    TIMER("Timer"),
    MARQUEE("Marquee"),
    LEVEL("Level"),
    METRONOME("Metronome"),
}

internal val TRIGGER_PRESETS: List<GlyphPreset> = GlyphPreset.entries.filter { it != GlyphPreset.TORCH }

private val QUICK_APP_SUGGESTIONS: List<Pair<String, String>> = listOf(
    "Signal" to "org.thoughtcrime.securesms",
    "Molly" to "im.molly.app",
    "Briar" to "org.briarproject.briar.android",
    "Element" to "im.vector.app",
    "Messages" to "org.froggerpro.messages",
    "Thunderbird" to "net.thunderbird.android",
    "Phone" to "org.froggerpro.phone",
)

@Composable
internal fun StudioToggleChip(
    label: String,
    active: Boolean,
    accent: Color = KaeruTokens.Emerald,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, if (active) accent else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .semantics { if (active) selected = true }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
internal fun GlyphMatrixCanvas(
    grid: IntArray,
    interactive: Boolean,
    onionGrid: IntArray? = null,
    onPaintCell: ((Int, Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val n = GlyphHalClient.GRID_SIZE
    val latestOnPaint by rememberUpdatedState(onPaintCell)
    val gestureMod = if (interactive && onPaintCell != null) {
        modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val cellW = size.width / n.toFloat()
                    val cellH = size.height / n.toFloat()
                    val c = (offset.x / cellW).toInt().coerceIn(0, n - 1)
                    val r = (offset.y / cellH).toInt().coerceIn(0, n - 1)
                    latestOnPaint?.invoke(r, c)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val cellW = size.width / n.toFloat()
                    val cellH = size.height / n.toFloat()
                    val c = (change.position.x / cellW).toInt().coerceIn(0, n - 1)
                    val r = (change.position.y / cellH).toInt().coerceIn(0, n - 1)
                    latestOnPaint?.invoke(r, c)
                }
            }
    } else {
        modifier
    }

    val described = gestureMod.semantics {
        val lit = grid.count { it > 0 }
        contentDescription = if (interactive) {
            "Glyph drawing grid, $lit lights on. Tap or drag to paint."
        } else {
            "Glyph preview, $lit lights on"
        }
    }
    Canvas(modifier = described) {
        val step = minOf(size.width, size.height) / n.toFloat()
        val ox = (size.width - step * n) / 2f
        val oy = (size.height - step * n) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = (step * n) / 2f

        // Sleek circular OLED Glyph Matrix bezel
        drawCircle(
            color = Color(0xFF04070A),
            radius = radius,
            center = center,
        )
        drawCircle(
            color = Color(0xFF0D0D11),
            radius = radius * 0.96f,
            center = center,
        )
        drawCircle(
            color = Color(0xFF2A2B33),
            radius = radius,
            center = center,
            style = Stroke(width = 2.2f),
        )

        val dotR = step * 0.36f
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val idx = r * n + c
                val v = grid.getOrElse(idx) { 0 }.coerceIn(0, 255)
                val onion = onionGrid?.getOrElse(idx) { 0 }?.coerceIn(0, 255) ?: 0
                val cx = ox + (c + 0.5f) * step
                val cy = oy + (r + 0.5f) * step
                if (v > 0) {
                    val f = v / 255f
                    // Soft wide OLED phosphor halo
                    drawCircle(
                        color = KaeruTokens.Emerald.copy(alpha = 0.16f * f),
                        radius = dotR * 1.95f,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = KaeruTokens.Emerald.copy(alpha = 0.32f * f),
                        radius = dotR * 1.38f,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = Color(
                            red = (0.28f + 0.72f * f).coerceIn(0f, 1f),
                            green = (0.88f + 0.12f * f).coerceIn(0f, 1f),
                            blue = (0.56f + 0.42f * f).coerceIn(0f, 1f),
                            alpha = (0.40f + 0.60f * f).coerceIn(0f, 1f),
                        ),
                        radius = dotR,
                        center = Offset(cx, cy),
                    )
                } else if (onion > 0) {
                    val of = onion / 255f
                    drawCircle(
                        color = KaeruTokens.Cyan.copy(alpha = 0.16f + 0.26f * of),
                        radius = dotR * 0.92f,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = KaeruTokens.Cyan.copy(alpha = 0.48f * of),
                        radius = dotR * 0.92f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5f),
                    )
                } else {
                    drawCircle(
                        color = Color(0xFF141E2A),
                        radius = dotR * 0.84f,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = Color(0xFF2A2B33).copy(alpha = 0.55f),
                        radius = dotR * 0.84f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 0.8f),
                    )
                }
            }
        }
    }
}

// =============================================================================
// LIVE TAB: Offline Utility Matrix Modes Card
// =============================================================================

@Composable
internal fun LiveUtilityModesCard(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var selectedTool by remember { mutableStateOf(UtilityToolTab.TIMER) }
    var timerMinutes by remember { mutableIntStateOf(5) }
    var customTimerMode by remember { mutableStateOf(false) }
    var marqueeText by remember { mutableStateOf(GlyphPrefs.getMarqueeText(ctx)) }
    var marqueeSpeed by remember { mutableStateOf(GlyphPrefs.getMarqueeSpeed(ctx)) }
    var metronomeBpm by remember { mutableFloatStateOf(GlyphPrefs.getMetronomeBpm(ctx).toFloat()) }

    val toolActive = uiState.utilityMode in setOf(
        LiveUtilityMode.COUNTDOWN,
        LiveUtilityMode.MARQUEE,
        LiveUtilityMode.BUBBLE_LEVEL,
        LiveUtilityMode.METRONOME,
    )

    KaeruCard(accent = if (toolActive) KaeruTokens.Cyan else KaeruTokens.Emerald.copy(alpha = 0.45f)) {
        SectionHeader(
            title = stringResource(R.string.utility_modes_title),
            accent = KaeruTokens.Cyan,
        ) {
            if (toolActive) {
                StatusPill(uiState.utilityMode.name.replace('_', ' '), KaeruTokens.Cyan)
            } else {
                StatusPill("137-LED TOOLS", KaeruTokens.SlateMuted)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            UtilityToolTab.entries.forEach { mode ->
                StudioToggleChip(mode.label, selectedTool == mode, KaeruTokens.Cyan) {
                    selectedTool = mode
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when (selectedTool) {
            UtilityToolTab.TIMER -> {
                val presets = listOf(1, 5, 10, 15, 25, 45)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { mins ->
                        StudioToggleChip("${mins}m", !customTimerMode && timerMinutes == mins, KaeruTokens.Emerald) {
                            customTimerMode = false
                            timerMinutes = mins
                        }
                    }
                    StudioToggleChip("Custom", customTimerMode, KaeruTokens.Amber) {
                        customTimerMode = true
                    }
                }
                if (customTimerMode) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Custom Duration: ${timerMinutes} min",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = KaeruTokens.Amber,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioToggleChip("-1m", false) { timerMinutes = (timerMinutes - 1).coerceAtLeast(1) }
                            StudioToggleChip("+1m", false) { timerMinutes = (timerMinutes + 1).coerceAtMost(99) }
                            StudioToggleChip("+5m", false) { timerMinutes = (timerMinutes + 5).coerceAtMost(99) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val inCountdown = uiState.utilityMode == LiveUtilityMode.COUNTDOWN
                val remSec = if (inCountdown) uiState.countdownRemainingSec else timerMinutes * 60
                val displayClock = String.format(Locale.US, "%02d:%02d", remSec / 60, remSec % 60)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            displayClock,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (uiState.countdownCompleted) KaeruTokens.Crimson else KaeruTokens.Emerald,
                        )
                        Text(
                            when {
                                uiState.countdownCompleted -> "Complete · Red LED pulsing"
                                inCountdown && uiState.countdownRunning -> "Arc shrinking on rear matrix"
                                inCountdown -> "Paused"
                                else -> "Ready · Pomodoro & countdown"
                            },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                if (inCountdown && !uiState.countdownCompleted) {
                                    GlyphEngine.pauseResumeCountdown(ctx)
                                } else {
                                    GlyphEngine.startCountdown(ctx, timerMinutes * 60)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (inCountdown && uiState.countdownRunning) KaeruTokens.Amber else KaeruTokens.Emerald,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Text(
                                when {
                                    !inCountdown || uiState.countdownCompleted -> "START"
                                    uiState.countdownRunning -> "PAUSE"
                                    else -> "RESUME"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }
                        if (inCountdown) {
                            OutlinedButton(onClick = { GlyphEngine.resetCountdown(ctx) }) {
                                Text("RESET", fontSize = 13.sp, color = KaeruTokens.Crimson)
                            }
                        }
                    }
                }
            }

            UtilityToolTab.MARQUEE -> {
                OutlinedTextField(
                    value = marqueeText,
                    onValueChange = { marqueeText = it.take(32) },
                    label = { Text("Scrolling Matrix Text (A-Z, 0-9)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("BUSY", "TOR ON", "404", "KAERU", "SHIELD").forEach { phrase ->
                        StudioToggleChip(phrase, marqueeText.equals(phrase, ignoreCase = true), KaeruTokens.Amber) {
                            marqueeText = phrase
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MarqueeSpeed.entries.forEach { spd ->
                            StudioToggleChip(spd.label, marqueeSpeed == spd, KaeruTokens.Cyan) {
                                marqueeSpeed = spd
                                if (uiState.utilityMode == LiveUtilityMode.MARQUEE) {
                                    GlyphEngine.startMarquee(ctx, marqueeText, spd)
                                }
                            }
                        }
                    }
                    val running = uiState.utilityMode == LiveUtilityMode.MARQUEE
                    Button(
                        onClick = {
                            if (running) GlyphEngine.clearAll(ctx)
                            else GlyphEngine.startMarquee(ctx, marqueeText, marqueeSpeed)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (running) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(if (running) "STOP" else "SCROLL", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }

            UtilityToolTab.LEVEL -> {
                val running = uiState.utilityMode == LiveUtilityMode.BUBBLE_LEVEL
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                String.format(Locale.US, "%.1f°", uiState.levelAngleDeg),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = if (running && uiState.levelFlat) KaeruTokens.Emerald else KaeruTokens.Cyan,
                            )
                            if (running) {
                                StatusPill(
                                    if (uiState.levelFlat) "FLAT ±2°" else "TILTING",
                                    if (uiState.levelFlat) KaeruTokens.Emerald else KaeruTokens.Amber,
                                )
                            }
                        }
                        Text(
                            "Gravity / Accelerometer bubble + crosshair on 13×13 matrix. Center ring lights up when flat within ±2°.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (running) GlyphEngine.stopBubbleLevelIfActive(ctx)
                            else GlyphEngine.startBubbleLevel(ctx)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (running) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(if (running) "STOP" else "START", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }

            UtilityToolTab.METRONOME -> {
                val running = uiState.utilityMode == LiveUtilityMode.METRONOME
                val bpmInt = metronomeBpm.toInt().coerceIn(40, 180)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "$bpmInt BPM",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = KaeruTokens.Emerald,
                    )
                    Button(
                        onClick = {
                            if (running) GlyphEngine.clearAll(ctx)
                            else GlyphEngine.startMetronome(ctx, bpmInt)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (running) KaeruTokens.Crimson else KaeruTokens.Emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(if (running) "STOP" else "PULSE", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                Slider(
                    value = metronomeBpm,
                    onValueChange = {
                        metronomeBpm = it
                        val b = it.toInt().coerceIn(40, 180)
                        GlyphPrefs.setMetronomeBpm(ctx, b)
                        if (running) GlyphEngine.updateMetronomeBpm(b)
                    },
                    valueRange = 40f..180f,
                    colors = SliderDefaults.colors(thumbColor = KaeruTokens.Cyan, activeTrackColor = KaeruTokens.Cyan),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(60, 80, 100, 120, 140, 160).forEach { presetBpm ->
                        StudioToggleChip("$presetBpm", bpmInt == presetBpm, KaeruTokens.Cyan) {
                            metronomeBpm = presetBpm.toFloat()
                            GlyphPrefs.setMetronomeBpm(ctx, presetBpm)
                            if (running) GlyphEngine.updateMetronomeBpm(presetBpm)
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// STUDIO TAB: Procedural Pattern Stamps & Offline ASCII Art Cards
// =============================================================================

@Composable
internal fun StudioStampsCard(
    brushLevel: Int,
    onApplyStamp: (IntArray, Boolean) -> Unit,
) {
    var overlayMode by remember { mutableStateOf(true) }
    var showCharPicker by remember { mutableStateOf(false) }
    var stampChar by remember { mutableStateOf("K") }

    KaeruCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "PROCEDURAL STAMPS",
                color = KaeruTokens.Cyan,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            StudioToggleChip(if (overlayMode) "OVERLAY" else "REPLACE", overlayMode, KaeruTokens.Amber) {
                overlayMode = !overlayMode
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioStamp.entries.forEach { stamp ->
                val isText = stamp == StudioStamp.TEXT_CHAR
                StudioToggleChip(stamp.label, isText && showCharPicker, KaeruTokens.Cyan) {
                    if (isText) {
                        showCharPicker = !showCharPicker
                    } else {
                        val rendered = GlyphMatrixTools.renderStamp(stamp, brushLevel)
                        onApplyStamp(rendered, overlayMode)
                    }
                }
            }
        }
        if (showCharPicker) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = stampChar,
                    onValueChange = { stampChar = it.takeLast(1).uppercase() },
                    label = { Text("Char") },
                    singleLine = true,
                    modifier = Modifier.width(84.dp),
                )
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("K", "R", "X", "!", "?", "0", "4", "7", "@").forEach { ch ->
                        StudioToggleChip(ch, stampChar == ch, KaeruTokens.Emerald) {
                            stampChar = ch
                        }
                    }
                }
                Button(
                    onClick = {
                        val c = stampChar.firstOrNull() ?: 'K'
                        val rendered = GlyphMatrixTools.renderStamp(StudioStamp.TEXT_CHAR, brushLevel, c)
                        onApplyStamp(rendered, overlayMode)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Cyan, contentColor = MaterialTheme.colorScheme.onPrimary),
                ) {
                    Text("STAMP", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
internal fun StudioAsciiCard(
    currentFrame: IntArray,
    frames: List<IntArray>,
    fps: Float,
    onImportFrame: (IntArray) -> Unit,
    onImportTimeline: (List<IntArray>, Float?) -> Unit,
) {
    val ctx = LocalContext.current
    var showImportBox by remember { mutableStateOf(false) }
    var asciiInput by remember { mutableStateOf("") }

    KaeruCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "OFFLINE ASCII ART (# o : .)",
                color = KaeruTokens.Emerald,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            StatusPill("CLIPBOARD", KaeruTokens.SlateMuted)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = {
                val art = GlyphMatrixTools.exportFrameAscii(currentFrame)
                copyText(ctx, "Glyph Frame ASCII", art)
                Toast.makeText(ctx, "Copied 13×13 frame ASCII", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy Frame", fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                val art = GlyphMatrixTools.exportTimelineAscii(frames, fps)
                copyText(ctx, "Glyph Timeline ASCII", art)
                Toast.makeText(ctx, "Copied ${frames.size}-frame ASCII timeline", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy Slot (${frames.size}f)", fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                showImportBox = !showImportBox
                if (showImportBox && asciiInput.isBlank()) {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    if (clip.isNotBlank()) asciiInput = clip
                }
            }) {
                Icon(Icons.Filled.ContentPaste, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (showImportBox) "Hide Import" else "Paste / Import", fontSize = 13.sp)
            }
        }
        if (showImportBox) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = asciiInput,
                onValueChange = { asciiInput = it },
                label = { Text("Paste 13×13 ASCII (#, o, :, .) or --- frames") },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        asciiInput = clip
                    },
                ) {
                    Text("Clipboard", fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        if (asciiInput.contains("---")) {
                            val (importedFrames, importedFps) = GlyphMatrixTools.importTimelineAscii(asciiInput)
                            onImportTimeline(importedFrames, importedFps)
                            Toast.makeText(ctx, "Imported ${importedFrames.size} frames", Toast.LENGTH_SHORT).show()
                        } else {
                            val imported = GlyphMatrixTools.importFrameAscii(asciiInput)
                            onImportFrame(imported)
                            Toast.makeText(ctx, "Imported ASCII frame", Toast.LENGTH_SHORT).show()
                        }
                        showImportBox = false
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Cyan, contentColor = MaterialTheme.colorScheme.onPrimary),
                ) {
                    Text("APPLY ASCII ART", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}

// =============================================================================
// TRIGGERS TAB: Quiet Hours / Bedtime & Per-App Notification Cue Rules
// =============================================================================

@Composable
internal fun QuietHoursCard() {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(GlyphPrefs.isQuietHoursEnabled(ctx)) }
    var startHour by remember { mutableIntStateOf(GlyphPrefs.getQuietStartHour(ctx)) }
    var endHour by remember { mutableIntStateOf(GlyphPrefs.getQuietEndHour(ctx)) }
    var action by remember { mutableStateOf(GlyphPrefs.getQuietAction(ctx)) }
    val activeNow = enabled && GlyphPrefs.isQuietHoursNow(ctx)

    KaeruCard(accent = if (enabled) KaeruTokens.Violet else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background((if (enabled) KaeruTokens.Violet else KaeruTokens.SlateMuted).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Bedtime,
                        null,
                        tint = if (enabled) KaeruTokens.Violet else KaeruTokens.SlateMuted,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.quiet_hours_title), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        if (activeNow) StatusPill("ACTIVE NOW", KaeruTokens.Violet)
                    }
                    Text(
                        "Automatically mute or dim Glyph cues during bedtime schedule.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    GlyphPrefs.setQuietHoursEnabled(ctx, it)
                    GlyphEngine.refresh()
                },
                colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = KaeruTokens.Violet),
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HourStepperRow(
                label = "Start",
                hour = startHour,
                onChange = { next ->
                    startHour = next
                    GlyphPrefs.setQuietStartHour(ctx, next)
                    GlyphEngine.refresh()
                },
            )
            HourStepperRow(
                label = "End",
                hour = endHour,
                onChange = { next ->
                    endHour = next
                    GlyphPrefs.setQuietEndHour(ctx, next)
                    GlyphEngine.refresh()
                },
            )
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(22 to 7, 23 to 6, 0 to 8).forEach { (s, e) ->
                val lbl = String.format(Locale.US, "%02d:00–%02d:00", s, e)
                StudioToggleChip(lbl, startHour == s && endHour == e, KaeruTokens.Violet) {
                    startHour = s
                    endHour = e
                    GlyphPrefs.setQuietStartHour(ctx, s)
                    GlyphPrefs.setQuietEndHour(ctx, e)
                    GlyphEngine.refresh()
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietHoursAction.entries.forEach { act ->
                StudioToggleChip(act.label, action == act, KaeruTokens.Amber) {
                    action = act
                    GlyphPrefs.setQuietAction(ctx, act)
                    GlyphEngine.refresh()
                }
            }
        }
    }
}

@Composable
private fun HourStepperRow(
    label: String,
    hour: Int,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(
            onClick = { onChange((hour + 23) % 24) },
            modifier = Modifier.size(28.dp),
        ) {
            Icon(Icons.Filled.Remove, null, modifier = Modifier.size(16.dp))
        }
        Text(
            String.format(Locale.US, "%02d:00", hour),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = KaeruTokens.Violet,
        )
        IconButton(
            onClick = { onChange((hour + 1) % 24) },
            modifier = Modifier.size(28.dp),
        ) {
            Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun PerAppRulesCard() {
    val ctx = LocalContext.current
    var rules by remember { mutableStateOf(GlyphPrefs.getAppCueRules(ctx)) }
    var pkgInput by remember { mutableStateOf("") }
    var selectedPresetId by remember { mutableStateOf(GlyphPreset.FROG.id) }
    var redFlash by remember { mutableStateOf(false) }

    KaeruCard(accent = KaeruTokens.Cyan) {
        SectionHeader(
            title = stringResource(R.string.per_app_cues_title),
            count = rules.size,
            accent = KaeruTokens.Cyan,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Map specific app packages to a custom Glyph preset + optional Red Alert LED flash.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))

        // Quick privacy / messaging app package chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QUICK_APP_SUGGESTIONS.forEach { (label, pkg) ->
                StudioToggleChip(label, pkgInput.equals(pkg, ignoreCase = true), KaeruTokens.Cyan) {
                    pkgInput = pkg
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = pkgInput,
            onValueChange = { pkgInput = it.trim() },
            label = { Text("Package Name (e.g. org.thoughtcrime.securesms)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(8.dp))
        Text("Preset for package", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Emerald)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TRIGGER_PRESETS.forEach { p ->
                StudioToggleChip(p.title, selectedPresetId == p.id, KaeruTokens.Emerald) {
                    selectedPresetId = p.id
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Red Alert LED Flash", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Switch(
                    checked = redFlash,
                    onCheckedChange = { redFlash = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = KaeruTokens.Crimson),
                )
            }
            Button(
                onClick = {
                    val pkg = pkgInput.trim()
                    if (pkg.isEmpty() || !pkg.contains('.')) {
                        Toast.makeText(ctx, "Enter a valid package name (e.g. com.app.name)", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    rules = GlyphPrefs.upsertAppCueRule(ctx, AppCueRule(pkg, selectedPresetId, redFlash))
                    pkgInput = ""
                    Toast.makeText(ctx, "Saved cue rule for $pkg", Toast.LENGTH_SHORT).show()
                },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Cyan, contentColor = MaterialTheme.colorScheme.onPrimary),
            ) {
                Text("SAVE RULE", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }

        if (rules.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rules.forEach { rule ->
                    val presetTitle = GlyphPreset.entries.find { it.id == rule.presetId }?.title ?: rule.presetId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0E151E))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background((if (rule.redAlertFlash) KaeruTokens.Crimson else KaeruTokens.Cyan).copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.NotificationsActive,
                                null,
                                tint = if (rule.redAlertFlash) KaeruTokens.Crimson else KaeruTokens.Cyan,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                rule.packageName,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill(presetTitle, KaeruTokens.Emerald)
                                if (rule.redAlertFlash) StatusPill("RED LED", KaeruTokens.Crimson)
                            }
                        }
                        IconButton(onClick = { GlyphEngine.playAppCueRulePreview(ctx, rule) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Test", tint = KaeruTokens.Emerald)
                        }
                        IconButton(onClick = { rules = GlyphPrefs.removeAppCueRule(ctx, rule.packageName) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = KaeruTokens.Crimson)
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// HAL TAB: Interactive LED Hardware Diagnostic Suite
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HalDiagSuiteCard(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var probeLed by remember { mutableIntStateOf(0) }
    val activePattern = uiState.activeDiagPattern
    val (probeRow, probeCol) = GlyphHalClient.PHYSICAL_COORDS[probeLed.coerceIn(0, GlyphHalClient.PHYSICAL_COORDS.lastIndex)]

    KaeruCard(accent = if (activePattern != null) KaeruTokens.Emerald else KaeruTokens.Violet) {
        SectionHeader(
            title = stringResource(R.string.hal_diag_suite_title),
            accent = KaeruTokens.Violet,
        ) {
            StatusPill(
                activePattern?.label?.uppercase() ?: "STANDBY",
                if (activePattern != null) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
            )
        }
        Spacer(Modifier.height(8.dp))

        // Live Diagnostic Matrix Preview + Red LED dot
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.size(104.dp)) {
                GlyphMatrixCanvas(
                    grid = uiState.liveGrid,
                    interactive = false,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.redLedLevel > 0) {
                                KaeruTokens.Crimson.copy(alpha = (uiState.redLedLevel / 255f).coerceIn(0.25f, 1f))
                            } else Color(0xFF2B1A1D)
                        )
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.45f), CircleShape),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    activePattern?.label ?: "Hardware Self-Test",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                Text(
                    activePattern?.subtitle ?: "Select a pattern below to verify every physical LED, scan order, and Red Alert channel.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (activePattern != null) {
                    OutlinedButton(onClick = { GlyphEngine.clearAll(ctx) }) {
                        Icon(Icons.Filled.PowerSettingsNew, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("STOP TEST", fontSize = 13.sp, color = KaeruTokens.Crimson)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HalDiagPattern.entries.forEach { pat ->
                StudioToggleChip(pat.label, activePattern == pat, KaeruTokens.Emerald) {
                    GlyphEngine.startHalDiag(ctx, pat, probeLed)
                }
            }
        }

        // Single LED Index Probe Slider (0..136)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Build, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(15.dp))
                Text(
                    "LED #$probeLed · Row $probeRow, Col $probeCol",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = KaeruTokens.Cyan,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioToggleChip("-1", false) {
                    probeLed = (probeLed - 1).coerceAtLeast(0)
                    GlyphEngine.updateHalDiagProbe(ctx, probeLed)
                }
                StudioToggleChip("+1", false) {
                    probeLed = (probeLed + 1).coerceAtMost(GlyphHalClient.PHYSICAL_LEDS - 1)
                    GlyphEngine.updateHalDiagProbe(ctx, probeLed)
                }
            }
        }
        Slider(
            value = probeLed.toFloat(),
            onValueChange = {
                probeLed = it.toInt().coerceIn(0, GlyphHalClient.PHYSICAL_LEDS - 1)
                GlyphEngine.updateHalDiagProbe(ctx, probeLed)
            },
            valueRange = 0f..(GlyphHalClient.PHYSICAL_LEDS - 1).toFloat(),
            colors = SliderDefaults.colors(thumbColor = KaeruTokens.Cyan, activeTrackColor = KaeruTokens.Cyan),
        )
    }
}

/**
 * Hardware Posture & Signal Triggers card binding security modes and alerts (`dark`, `hardened`,
 * `rf`, `ids_alert`, `rogue_ap`, `voice_rec`) to AW20144 matrix frame generators with JSON export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PostureTriggersCard() {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf(PostureSignal.DARK) }
    var vuPreview by remember { mutableFloatStateOf(0.72f) }
    var tick by remember { mutableIntStateOf(0) }

    KaeruCard(accent = if (selected.usesRedLed) KaeruTokens.Crimson else KaeruTokens.Emerald) {
        SectionHeader("Security patterns", accent = if (selected.usesRedLed) KaeruTokens.Crimson else KaeruTokens.Emerald)
        Text(
            "Try light patterns for security modes, alerts and recording. You start them here: they don't switch on by themselves yet. Kaeru Glyph on Ryu Arch can import the JSON.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PostureSignal.entries.forEach { sig ->
                StudioToggleChip(sig.label, selected == sig) {
                    selected = sig
                    tick++
                    GlyphEngine.previewPostureTrigger(ctx, sig, tick = tick, vuLevel = vuPreview)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(selected.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selected == PostureSignal.VOICE_REC) {
            Slider(
                value = vuPreview,
                onValueChange = {
                    vuPreview = it
                    GlyphEngine.previewPostureTrigger(ctx, PostureSignal.VOICE_REC, tick = tick, vuLevel = it)
                },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(thumbColor = KaeruTokens.Emerald, activeTrackColor = KaeruTokens.Emerald),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                tick++
                GlyphEngine.previewPostureTrigger(ctx, selected, tick = tick, vuLevel = vuPreview)
            }) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Step frame")
            }
            OutlinedButton(onClick = {
                copyText(ctx, "Glyph Posture Triggers JSON", PostureTriggers.exportConfigJson())
                Toast.makeText(ctx, "Posture trigger JSON copied", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy JSON")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TelemetryHudCard() {
    val ctx = LocalContext.current
    var posture by remember { mutableStateOf(TelemetryPosture.DARK) }
    var mic by remember { mutableStateOf(false) }
    var cam by remember { mutableStateOf(false) }
    var ssh by remember { mutableStateOf(false) }
    var ncm by remember { mutableStateOf(false) }
    var idsAlert by remember { mutableStateOf(false) }
    var tacticalAlert by remember { mutableStateOf(TacticalAlert.NONE) }
    var transferPct by remember { mutableFloatStateOf(0.5f) }
    var sdrPct by remember { mutableFloatStateOf(0.35f) }
    var tick by remember { mutableIntStateOf(0) }

    fun push() {
        tick++
        GlyphEngine.updateTelemetry(
            ctx,
            TelemetryState(
                posture = posture,
                micActive = mic,
                cameraActive = cam,
                sshActive = ssh,
                usbNcmActive = ncm,
                idsAlert = idsAlert,
                transferProgressPct = (transferPct * 100f).toInt(),
                sdrSignalPct = (sdrPct * 100f).toInt(),
                tick = tick,
                tacticalAlert = tacticalAlert,
            ),
            respectPrefs = false,
        )
    }

    KaeruCard(accent = if (idsAlert || (tacticalAlert.isActive && !tacticalAlert.covert)) KaeruTokens.Crimson else KaeruTokens.Cyan) {
        SectionHeader("Live Telemetry HUD", accent = if (idsAlert || (tacticalAlert.isActive && !tacticalAlert.covert)) KaeruTokens.Crimson else KaeruTokens.Cyan)
        Text(
            "Preview posture, Mic/Camera/SSH/USB-NCM indicator LEDs, IDS/tactical alerts, KaeruDrop progress, and KaeruSDR signal bars.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TelemetryPosture.entries.forEach { p ->
                StudioToggleChip(p.label, posture == p, KaeruTokens.Cyan) { posture = p; push() }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioToggleChip("Mic", mic, KaeruTokens.Crimson) { mic = !mic; push() }
            StudioToggleChip("Camera", cam, KaeruTokens.Crimson) { cam = !cam; push() }
            StudioToggleChip("SSH", ssh, KaeruTokens.Emerald) { ssh = !ssh; push() }
            StudioToggleChip("USB-NCM", ncm, KaeruTokens.Emerald) { ncm = !ncm; push() }
            StudioToggleChip("IDS Alert", idsAlert, KaeruTokens.Crimson) { idsAlert = !idsAlert; push() }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TacticalAlert.entries.forEach { alert ->
                val chipAccent = when {
                    alert == TacticalAlert.NONE -> KaeruTokens.SlateMuted
                    alert.covert -> KaeruTokens.Violet
                    alert == TacticalAlert.RF_ANOMALY -> KaeruTokens.Amber
                    else -> KaeruTokens.Crimson
                }
                StudioToggleChip(alert.label, tacticalAlert == alert, chipAccent) { tacticalAlert = alert; push() }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Drop Transfer: ${(transferPct * 100f).toInt()}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = transferPct, onValueChange = { transferPct = it; push() }, valueRange = 0f..1f)
        Text("SDR Signal: ${(sdrPct * 100f).toInt()}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = sdrPct, onValueChange = { sdrPct = it; push() }, valueRange = 0f..1f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { push() }) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Push HUD frame")
            }
        }
    }
}

/**
 * Preview & trigger controls for the 5 tactical alert Glyph patterns:
 * EVIL_TWIN, BLE_TRACKER, RF_ANOMALY, DURESS_COVERT, and KILLSWITCH_TRIP.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TacticalAlertsCard() {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf(TacticalAlert.EVIL_TWIN) }
    var tick by remember { mutableIntStateOf(0) }
    val previewFrame = remember(selected, tick) { GlyphTelemetryHud.renderTacticalAlert(selected, tick) }
    val accent = when {
        selected.covert -> KaeruTokens.Violet
        selected == TacticalAlert.RF_ANOMALY -> KaeruTokens.Amber
        else -> KaeruTokens.Crimson
    }

    KaeruCard(accent = accent) {
        SectionHeader("Tactical Alerts", accent = accent) {
            StatusPill(
                if (selected.covert) "COVERT" else "P${selected.priority}",
                accent,
            )
        }
        Text(
            "Distinct AW20144 alert patterns emitted by Recon, SDR, Killswitch, and Duress triggers. Covert Duress stays ultra-dim with zero Red LED.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TacticalAlert.ALERT_STATES.forEach { alert ->
                val chipAccent = when {
                    alert.covert -> KaeruTokens.Violet
                    alert == TacticalAlert.RF_ANOMALY -> KaeruTokens.Amber
                    else -> KaeruTokens.Crimson
                }
                StudioToggleChip(alert.label, selected == alert, chipAccent) {
                    selected = alert
                    tick = 0
                    GlyphEngine.previewTacticalAlert(ctx, alert, tick = 0)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.size(84.dp)) {
                GlyphMatrixCanvas(
                    grid = previewFrame.grid,
                    interactive = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(selected.name, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = accent)
                Text(selected.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill("${selected.cadenceMs}ms", KaeruTokens.Cyan)
                    StatusPill(
                        if (selected.usesRedLed) "RED LED" else "NO RED LED",
                        if (selected.usesRedLed) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { GlyphEngine.triggerTacticalAlert(ctx, selected, durationMs = 3600L) },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = MaterialTheme.colorScheme.onPrimary),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Trigger Pulse", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                tick++
                GlyphEngine.previewTacticalAlert(ctx, selected, tick = tick)
            }) {
                Text("Step Frame", fontSize = 13.sp)
            }
            OutlinedButton(onClick = { GlyphEngine.clearAll(ctx) }) {
                Text("Clear", fontSize = 13.sp, color = KaeruTokens.SlateMuted)
            }
        }
    }
}
