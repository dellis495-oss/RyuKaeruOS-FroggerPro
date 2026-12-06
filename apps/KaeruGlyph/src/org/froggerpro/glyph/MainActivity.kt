/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Ryū KaeruOS Native Glyph Matrix Studio & Controller UI (Jetpack Compose Material 3).
 */
package org.froggerpro.glyph

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruWindow
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ObsidianBg = Color(0xFF090D12)
private val CardBg = Color(0xFF111822)
private val CardBorder = Color(0xFF1E2B3B)
private val Emerald = Color(0xFF3DDC84)
private val Crimson = Color(0xFFFF4D4D)
private val TextPrimary = Color(0xFFEAEFF4)
private val TextMuted = Color(0xFF8C9BAE)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        GlyphBackgroundService.ensureRunning(this)
        GlyphEngine.refreshHalStatus(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Emerald,
                    secondary = Crimson,
                    background = ObsidianBg,
                    surface = CardBg,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary,
                )
            ) {
                KaeruGlyphApp()
            }
        }
    }
}

@Composable
private fun KaeruGlyphApp() {
    val ctx = LocalContext.current
    val uiState by GlyphEngine.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("LIVE", "STUDIO", "TRIGGERS", "HAL")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(stringResource(R.string.ry_kaeru_glyph),
                    color = Emerald,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp,
                )
                Text(stringResource(R.string.s_13_13_matrix_1_s_leds_2_s, uiState.pixelCount, uiState.statusText),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (uiState.halAvailable) Color(0x283DDC84) else Color(0x28FF4D4D))
                    .border(
                        1.dp,
                        if (uiState.halAvailable) Emerald else Crimson,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    if (uiState.halAvailable) "HAL OK" else "NO HAL",
                    color = if (uiState.halAvailable) Emerald else Crimson,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Tab pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEachIndexed { idx, label ->
                val active = selectedTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) Color(0x2E3DDC84) else CardBg)
                        .border(1.dp, if (active) Emerald else CardBorder, RoundedCornerShape(14.dp))
                        .clickable { selectedTab = idx }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (active) Emerald else TextMuted,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        when (selectedTab) {
            0 -> LiveControlTab(uiState)
            1 -> PixelStudioTab()
            2 -> TriggersTab(uiState)
            3 -> HalDiagTab(uiState)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun LiveControlTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var masterEnabled by remember { mutableStateOf(GlyphPrefs.isMasterEnabled(ctx)) }
    var brightness by remember { mutableFloatStateOf(GlyphPrefs.getBrightness(ctx)) }
    var redLed by remember { mutableFloatStateOf(uiState.redLedLevel / 255f) }

    LaunchedEffect(uiState.redLedLevel) {
        redLed = uiState.redLedLevel / 255f
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live circular 13x13 hardware preview + Red LED indicator
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CardBorder, RoundedCornerShape(20.dp)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(modifier = Modifier.size(210.dp)) {
                    GlyphMatrixCanvas(
                        grid = uiState.liveGrid,
                        interactive = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Red alert LED dot top-right
                    val redAlpha = (redLed.coerceIn(0f, 1f) * 0.85f + 0.15f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (uiState.redLedLevel > 0) Crimson.copy(alpha = redAlpha) else Color(0xFF2B1A1D))
                            .border(1.dp, Color(0x55FF4D4D), CircleShape)
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { GlyphEngine.startPresetLoop(ctx, GlyphPreset.FROG, 0L) },
                        colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = ObsidianBg),
                    ) {
                        Text(stringResource(R.string.frog_live), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { GlyphEngine.setTorch(ctx, !uiState.torchOn) },
                    ) {
                        Text(
                            if (uiState.torchOn) "TORCH ON" else "TORCH",
                            color = if (uiState.torchOn) Emerald else TextPrimary,
                            fontSize = 12.sp,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            GlyphEngine.toggleAlwaysOn(ctx, null)
                        },
                    ) {
                        Text(stringResource(R.string.off), color = Crimson, fontSize = 12.sp)
                    }
                }
            }
        }

        // Master Controls Card
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(stringResource(R.string.master_glyph_power), color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(stringResource(R.string.enable_matrix_animations_hardware_cues), color = TextMuted, fontSize = 11.5.sp)
                    }
                    Switch(
                        checked = masterEnabled,
                        onCheckedChange = {
                            masterEnabled = it
                            GlyphPrefs.setMasterEnabled(ctx, it)
                            if (!it) GlyphEngine.clearAll(ctx)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = Emerald),
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.matrix_brightness_1_s, (brightness * 100).toInt()),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Slider(
                    value = brightness,
                    onValueChange = {
                        brightness = it
                        GlyphPrefs.setBrightness(ctx, it)
                        GlyphEngine.refresh()
                    },
                    valueRange = 0.1f..1.0f,
                    colors = SliderDefaults.colors(thumbColor = Emerald, activeTrackColor = Emerald),
                )

                Text(stringResource(R.string.red_alert_led_1_s, (redLed * 100).toInt()),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Slider(
                    value = redLed,
                    onValueChange = {
                        redLed = it
                        GlyphEngine.setManualRedLed((it * 255).toInt())
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Crimson, activeTrackColor = Crimson),
                )
            }
        }

        // Preset Gallery
        Text(stringResource(R.string.glyph_presets_tap_to_play_long_press_or),
            color = Emerald,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            GlyphPreset.entries.forEach { preset ->
                val isActive = uiState.activePreset == preset
                val isAod = uiState.alwaysOnPresetId == preset.id
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isActive) Color(0x2E3DDC84) else CardBg)
                        .border(
                            1.dp,
                            when {
                                isAod -> Crimson
                                isActive -> Emerald
                                else -> CardBorder
                            },
                            RoundedCornerShape(14.dp),
                        )
                        .combinedClickable(
                            onClick = {
                                GlyphEngine.startPresetLoop(ctx, preset, 0L)
                            },
                            onLongClick = {
                                GlyphEngine.toggleAlwaysOn(ctx, if (isAod) null else preset)
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Column {
                        Text(
                            preset.title + if (isAod) " ★" else "",
                            color = if (isActive) Emerald else TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        )
                        Text(preset.subtitle, color = TextMuted, fontSize = 10.sp)
                    }
                }
            }
        }

        if (uiState.activePreset != null) {
            val active = uiState.activePreset
            val pinned = uiState.alwaysOnPresetId == active.id
            Button(
                onClick = {
                    if (pinned) {
                        GlyphEngine.toggleAlwaysOn(ctx, null)
                    } else {
                        GlyphEngine.toggleAlwaysOn(ctx, active)
                        Toast.makeText(ctx, "${active.title} pinned Always-On", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (pinned) Crimson else Emerald,
                    contentColor = ObsidianBg,
                ),
            ) {
                Text(
                    if (pinned) "UNPIN ALWAYS-ON (${active.title})" else "PIN '${active.title}' ALWAYS-ON",
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PixelStudioTab() {
    val ctx = LocalContext.current
    var activeSlot by remember { mutableIntStateOf(0) }
    var grid by remember { mutableStateOf(GlyphPrefs.loadCustomSlot(ctx, 0)) }
    var mirrorX by remember { mutableStateOf(true) }
    var eraser by remember { mutableStateOf(false) }
    var liveHardware by remember { mutableStateOf(true) }
    var brushLevel by remember { mutableIntStateOf(255) }

    fun applyPaint(row: Int, col: Int) {
        if (!GlyphHalClient.isValidCell(row, col)) return
        val next = grid.copyOf()
        val value = if (eraser) 0 else brushLevel
        next[row * GlyphHalClient.GRID_SIZE + col] = value
        if (mirrorX) {
            val mc = GlyphHalClient.GRID_SIZE - 1 - col
            if (GlyphHalClient.isValidCell(row, mc)) {
                next[row * GlyphHalClient.GRID_SIZE + mc] = value
            }
        }
        grid = next
        if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, next)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Slot selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in 0..2) {
                val sel = activeSlot == s
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (sel) Color(0x2E3DDC84) else CardBg)
                        .border(1.dp, if (sel) Emerald else CardBorder, RoundedCornerShape(12.dp))
                        .clickable {
                            activeSlot = s
                            grid = GlyphPrefs.loadCustomSlot(ctx, s)
                            if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.slot_1_s, s + 1),
                        color = if (sel) Emerald else TextMuted,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                    )
                }
            }
        }

        // Interactive 13x13 Circular LED Canvas
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .border(1.dp, CardBorder, RoundedCornerShape(22.dp)),
        ) {
            GlyphMatrixCanvas(
                grid = grid,
                interactive = true,
                onPaintCell = { r, c -> applyPaint(r, c) },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
            )
        }

        // Tools Row 1: Brush / Eraser / Mirror-X / Live Mirror
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioToggleChip("DRAW", !eraser) { eraser = false }
            StudioToggleChip("ERASE", eraser, Crimson) { eraser = true }
            StudioToggleChip("MIRROR X", mirrorX) { mirrorX = !mirrorX }
            StudioToggleChip("LIVE LED", liveHardware) {
                liveHardware = !liveHardware
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
            }
        }

        // Brush intensity pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(70 to "DIM 25%", 150 to "MID 60%", 255 to "MAX 100%").forEach { (lvl, lbl) ->
                StudioToggleChip(lbl, !eraser && brushLevel == lvl) {
                    eraser = false
                    brushLevel = lvl
                }
            }
        }

        // Template loaders + actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = {
                grid = GlyphArtLibrary.FROG_OPEN.copyOf()
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
            }) { Text(stringResource(R.string.load_frog), fontSize = 11.5.sp) }

            OutlinedButton(onClick = {
                grid = GlyphArtLibrary.SHIELD_ART.copyOf()
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
            }) { Text(stringResource(R.string.load_shield), fontSize = 11.5.sp) }

            OutlinedButton(onClick = {
                val inv = IntArray(GlyphHalClient.GRID_CELLS) { idx ->
                    val r = idx / GlyphHalClient.GRID_SIZE
                    val c = idx % GlyphHalClient.GRID_SIZE
                    if (!GlyphHalClient.isValidCell(r, c)) 0 else if (grid[idx] > 0) 0 else brushLevel
                }
                grid = inv
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
            }) { Text(stringResource(R.string.invert), fontSize = 11.5.sp) }

            OutlinedButton(onClick = {
                grid = IntArray(GlyphHalClient.GRID_CELLS)
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
            }) { Text(stringResource(R.string.clear), color = Crimson, fontSize = 11.5.sp) }
        }

        Button(
            onClick = {
                GlyphPrefs.saveCustomSlot(ctx, activeSlot, grid)
                GlyphEngine.sendLiveStudioFrame(ctx, grid)
                Toast.makeText(ctx, "Saved to Custom Slot ${activeSlot + 1}", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = ObsidianBg),
        ) {
            Text(stringResource(R.string.save_to_custom_slot_1_s_push_to_back, activeSlot + 1), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun StudioToggleChip(
    label: String,
    active: Boolean,
    accent: Color = Emerald,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) accent.copy(alpha = 0.2f) else CardBg)
            .border(1.dp, if (active) accent else CardBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = if (active) accent else TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TriggersTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var flipToGlyph by remember { mutableStateOf(GlyphPrefs.isFlipToGlyph(ctx)) }
    var chargingRing by remember { mutableStateOf(GlyphPrefs.isChargingRing(ctx)) }
    var securityCues by remember { mutableStateOf(GlyphPrefs.isSecurityCues(ctx)) }
    var callPreset by remember { mutableStateOf(GlyphPrefs.getCallPresetId(ctx)) }
    var notifPreset by remember { mutableStateOf(GlyphPrefs.getNotifPresetId(ctx)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TriggerSwitchCard(
            title = "Flip to Glyph",
            summary = "Place face-down to play a Frog confirmation cue on the Glyph Matrix" +
                if (uiState.flipFaceDown) " (FACE DOWN)" else "",
            checked = flipToGlyph,
        ) {
            flipToGlyph = it
            GlyphPrefs.setFlipToGlyph(ctx, it)
        }

        TriggerSwitchCard(
            title = "Charging Progress Ring",
            summary = "Show live circular battery % arc + lightning pulse on plug-in",
            checked = chargingRing,
        ) {
            chargingRing = it
            GlyphPrefs.setChargingRing(ctx, it)
        }

        TriggerSwitchCard(
            title = "Ryū Security Posture Cues",
            summary = "Hardware matrix + Red LED cues for Hardened, Dark, RF, Vault & Burn modes",
            checked = securityCues,
        ) {
            securityCues = it
            GlyphPrefs.setSecurityCues(ctx, it)
        }

        // Call & Notification animation pickers
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.incoming_call_animation), color = Emerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        GlyphPreset.CALL_WAVE,
                        GlyphPreset.DRAGON_RING,
                        GlyphPreset.FROG,
                        GlyphPreset.RF_RADAR,
                        GlyphPreset.CUSTOM_1,
                    ).forEach { p ->
                        StudioToggleChip(p.title, callPreset == p.id) {
                            callPreset = p.id
                            GlyphPrefs.setCallPresetId(ctx, p.id)
                            GlyphEngine.startPresetLoop(ctx, p, 2200L)
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.notification_pulse), color = Emerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        GlyphPreset.FROG,
                        GlyphPreset.TOR_ONION,
                        GlyphPreset.SHIELD,
                        GlyphPreset.DRAGON_RING,
                        GlyphPreset.CUSTOM_1,
                    ).forEach { p ->
                        StudioToggleChip(p.title, notifPreset == p.id) {
                            notifPreset = p.id
                            GlyphPrefs.setNotifPresetId(ctx, p.id)
                            GlyphEngine.startPresetLoop(ctx, p, 2000L)
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.grant_notification_listener_access), color = TextPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun TriggerSwitchCard(
    title: String,
    summary: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(summary, color = TextMuted, fontSize = 11.5.sp)
            }
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = Emerald),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HalDiagTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.hardware_hal_telemetry), color = Emerald, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.service_vendor_nukisystems_nanoglyph_ima), color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.matrix_available_1_s, uiState.halAvailable), color = TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.physical_leds_1_s_13_13_circular, uiState.pixelCount), color = TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.red_alert_led_supported_1_s, uiState.redLedSupported), color = TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.network_permission_none_100_offline), color = Emerald, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Text(stringResource(R.string.test_security_posture_cues_kaeru_glyph), color = Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("frog", "ops", "hardened", "dark", "rf", "tor", "vault", "charge", "warn", "burn").forEach { cue ->
                OutlinedButton(onClick = { GlyphEngine.playOneShotCue(ctx, cue) }) {
                    Text(cue.uppercase(), color = if (cue == "warn" || cue == "burn") Crimson else TextPrimary, fontSize = 11.5.sp)
                }
            }
        }

        Button(
            onClick = { GlyphEngine.refreshHalStatus(ctx) },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = ObsidianBg),
        ) {
            Text(stringResource(R.string.re_probe_glyph_hal), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun GlyphMatrixCanvas(
    grid: IntArray,
    interactive: Boolean,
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

    Canvas(modifier = gestureMod) {
        val step = minOf(size.width, size.height) / n.toFloat()
        val ox = (size.width - step * n) / 2f
        val oy = (size.height - step * n) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = (step * n) / 2f

        // Subtle circular Glyph Matrix bezel
        drawCircle(
            color = Color(0xFF070A0E),
            radius = radius,
            center = center,
        )
        drawCircle(
            color = Color(0xFF233244),
            radius = radius,
            center = center,
            style = Stroke(width = 2f),
        )

        val dotR = step * 0.36f
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!GlyphHalClient.isValidCell(r, c)) continue
                val v = grid.getOrElse(r * n + c) { 0 }.coerceIn(0, 255)
                val cx = ox + (c + 0.5f) * step
                val cy = oy + (r + 0.5f) * step
                if (v > 0) {
                    val f = v / 255f
                    // Glow halo
                    drawCircle(
                        color = Emerald.copy(alpha = 0.25f * f),
                        radius = dotR * 1.45f,
                        center = Offset(cx, cy),
                    )
                    // Bright LED core (warm white-emerald like real matrix)
                    drawCircle(
                        color = Color(
                            red = (0.24f + 0.76f * f).coerceIn(0f, 1f),
                            green = (0.86f + 0.14f * f).coerceIn(0f, 1f),
                            blue = (0.52f + 0.45f * f).coerceIn(0f, 1f),
                            alpha = (0.35f + 0.65f * f).coerceIn(0f, 1f),
                        ),
                        radius = dotR,
                        center = Offset(cx, cy),
                    )
                } else {
                    drawCircle(
                        color = Color(0xFF1A2431),
                        radius = dotR * 0.85f,
                        center = Offset(cx, cy),
                    )
                }
            }
        }
    }
}
