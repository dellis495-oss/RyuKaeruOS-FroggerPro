/*
 * SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
 * SPDX-License-Identifier: GPL-3.0-only
 * Ryū KaeruOS Native Glyph Matrix Studio & Controller UI (Jetpack Compose Material 3).
 */
package org.froggerpro.glyph

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.SuiteRoutes
import org.froggerpro.common.TabRequest
import org.froggerpro.common.copyText
import java.util.Locale

private enum class GlyphTab { LIVE, STUDIO, TRIGGERS, HAL }

class MainActivity : ComponentActivity() {
    private val secureFlag = mutableStateOf(true)
    private val incomingText = mutableStateOf<String?>(null)
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        GlyphBackgroundService.ensureRunning(this)
        GlyphEngine.refreshHalStatus(this)
        handleIntent(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(GlyphTab.LIVE.name, "Live controls"),
                KaeruShortcuts.Entry(GlyphTab.STUDIO.name, "Pixel studio"),
                KaeruShortcuts.Entry(GlyphTab.TRIGGERS.name, "Triggers"),
            ),
        )

        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KaeruGlyphApp(
                        incomingText = incomingText.value,
                        onConsumeText = { incomingText.value = null },
                        tabRequest = tabRequest,
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        tabRequest.read(intent)
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()?.trim() ?: return
        if (SuiteRoutes.fitsGlyph(text)) incomingText.value = text
        else Toast.makeText(this, "The matrix scrolls up to ${SuiteRoutes.MAX_GLYPH} plain characters", Toast.LENGTH_LONG).show()
    }

    override fun onStop() {
        super.onStop()
        GlyphEngine.stopBubbleLevelIfActive(this)
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
private fun KaeruGlyphApp(
    incomingText: String?,
    onConsumeText: () -> Unit,
    tabRequest: TabRequest,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    val uiState by GlyphEngine.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(GlyphTab.LIVE) }
    val ctx = LocalContext.current
    tabRequest.Handle { name -> GlyphTab.entries.firstOrNull { it.name == name }?.let { tab = it } }

    // Back returns to Live before it leaves the app. Studio is left out: closing that tab drops an
    // unsaved drawing, so a back gesture there must not discard it.
    BackHandler(enabled = tab != GlyphTab.LIVE && tab != GlyphTab.STUDIO) { tab = GlyphTab.LIVE }

    // Any app can share text here, so show it first and light nothing until the user agrees.
    if (incomingText != null) {
        AlertDialog(
            onDismissRequest = onConsumeText,
            containerColor = Color(0xFF16161C),
            title = { Text("Scroll this on the matrix?", fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF050507))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text(incomingText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = KaeruTokens.Emerald)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    GlyphEngine.startMarquee(ctx, incomingText, GlyphPrefs.getMarqueeSpeed(ctx))
                    tab = GlyphTab.LIVE
                    onConsumeText()
                }) { Text("Scroll", color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = onConsumeText) { Text("Cancel") } },
        )
    }

    val tabAccent = when (tab) {
        GlyphTab.LIVE -> KaeruTokens.Emerald
        GlyphTab.STUDIO -> KaeruTokens.Cyan
        GlyphTab.TRIGGERS -> KaeruTokens.Amber
        GlyphTab.HAL -> KaeruTokens.Violet
    }

    Scaffold(
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.ry_kaeru_glyph),
                subtitle = stringResource(R.string.s_13_13_matrix_1_s_leds_2_s, uiState.pixelCount, uiState.statusText),
                icon = Icons.Filled.BlurOn,
                accent = tabAccent,
                liveDot = uiState.halAvailable,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
                actions = {
                    StatusPill(
                        if (uiState.halAvailable) "HAL OK" else "NO HAL",
                        if (uiState.halAvailable) KaeruTokens.Emerald else KaeruTokens.Crimson,
                    )
                },
            )
        },
        bottomBar = {
            val navColors = NavigationBarItemDefaults.colors(
                selectedIconColor = KaeruTokens.Emerald,
                selectedTextColor = KaeruTokens.Emerald,
                indicatorColor = Color(0xFF0F3524),
                unselectedIconColor = KaeruTokens.SlateMuted,
                unselectedTextColor = KaeruTokens.SlateMuted,
            )
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(KaeruTokens.BorderSubtle),
                )
                NavigationBar(
                    containerColor = Color(0xFF0D0D11),
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = tab == GlyphTab.LIVE,
                        onClick = { tab = GlyphTab.LIVE },
                        icon = { Icon(Icons.Filled.AutoAwesome, null) },
                        label = { Text("Live", fontSize = 13.sp, fontWeight = if (tab == GlyphTab.LIVE) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == GlyphTab.STUDIO,
                        onClick = { tab = GlyphTab.STUDIO },
                        icon = { Icon(Icons.Filled.Brush, null) },
                        label = { Text("Studio", fontSize = 13.sp, fontWeight = if (tab == GlyphTab.STUDIO) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == GlyphTab.TRIGGERS,
                        onClick = { tab = GlyphTab.TRIGGERS },
                        icon = { Icon(Icons.Filled.Bolt, null) },
                        label = { Text("Triggers", fontSize = 13.sp, fontWeight = if (tab == GlyphTab.TRIGGERS) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == GlyphTab.HAL,
                        onClick = { tab = GlyphTab.HAL },
                        icon = { Icon(Icons.Filled.Memory, null) },
                        label = { Text("HAL", fontSize = 13.sp, fontWeight = if (tab == GlyphTab.HAL) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { pad ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            when (tab) {
                GlyphTab.LIVE -> LiveControlTab(uiState)
                GlyphTab.STUDIO -> PixelStudioTab()
                GlyphTab.TRIGGERS -> TriggersTab(uiState)
                GlyphTab.HAL -> HalDiagTab(uiState)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveControlTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var masterEnabled by remember { mutableStateOf(GlyphPrefs.isMasterEnabled(ctx)) }
    var brightness by remember { mutableFloatStateOf(GlyphPrefs.getBrightness(ctx)) }
    var redLed by remember { mutableFloatStateOf(uiState.redLedLevel / 255f) }
    val studioSlots = remember { GlyphPrefs.loadAllStudioSlots(ctx) }
    val customCovers = remember(studioSlots) {
        Array(3) { s -> studioSlots[s].frames.firstOrNull() ?: GlyphArtLibrary.EMPTY }
    }

    LaunchedEffect(uiState.redLedLevel) {
        redLed = uiState.redLedLevel / 255f
    }

    val litCount = remember(uiState.liveGrid) {
        var count = 0
        val n = GlyphHalClient.GRID_SIZE
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (GlyphHalClient.isValidCell(r, c) && uiState.liveGrid.getOrElse(r * n + c) { 0 } > 0) count++
            }
        }
        count
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Hardware OLED Bezel Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.radialGradient(
                        listOf(
                            KaeruTokens.Emerald.copy(alpha = if (litCount > 0) 0.18f else 0.06f),
                            Color(0xFF0E151E),
                            Color(0xFF050507),
                        ),
                    ),
                )
                .border(
                    1.dp,
                    if (uiState.torchOn) KaeruTokens.Emerald else KaeruTokens.BorderSubtle,
                    RoundedCornerShape(24.dp),
                )
                .padding(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        uiState.activePreset?.title?.uppercase()
                            ?: if (uiState.utilityMode != LiveUtilityMode.NONE) uiState.utilityMode.name.replace('_', ' ')
                            else "LIVE MATRIX",
                        if (litCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (uiState.quietHoursActive) {
                            StatusPill("QUIET", KaeruTokens.Violet)
                        }
                        if (uiState.alwaysOnPresetId.isNotBlank()) {
                            StatusPill("AOD PINNED", KaeruTokens.Crimson)
                        }
                        StatusPill("$litCount/${uiState.pixelCount} LED", KaeruTokens.Cyan)
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Rounded obsidian bezel housing around the 13x13 OLED matrix
                Box(
                    modifier = Modifier
                        .size(230.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0xFF05080B))
                        .border(
                            1.dp,
                            if (litCount > 0) KaeruTokens.Emerald.copy(alpha = 0.35f) else KaeruTokens.BorderSubtle,
                            RoundedCornerShape(28.dp),
                        )
                        .padding(8.dp),
                ) {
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
                            .padding(6.dp)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (uiState.redLedLevel > 0) KaeruTokens.Crimson.copy(alpha = redAlpha * 0.32f) else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (uiState.redLedLevel > 0) KaeruTokens.Crimson.copy(alpha = redAlpha) else Color(0xFF2B1A1D))
                                .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.50f), CircleShape),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Quick-pattern pills strip
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        GlyphPreset.FROG to "Frog",
                        GlyphPreset.SHIELD to "Shield",
                        GlyphPreset.RF_RADAR to "Radar",
                        GlyphPreset.BATTERY to "Charge",
                        GlyphPreset.DARK_EYE to "Stealth",
                    ).forEach { (preset, label) ->
                        val active = uiState.activePreset == preset
                        StudioToggleChip(label, active, if (preset == GlyphPreset.DARK_EYE) KaeruTokens.Violet else KaeruTokens.Emerald) {
                            GlyphEngine.startPresetLoop(ctx, preset, 0L)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { GlyphEngine.startPresetLoop(ctx, GlyphPreset.FROG, 0L) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = KaeruTokens.Emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(stringResource(R.string.frog_live), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { GlyphEngine.setTorch(ctx, !uiState.torchOn) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Filled.FlashlightOn,
                            null,
                            tint = if (uiState.torchOn) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (uiState.torchOn) "ON" else "TORCH",
                            color = if (uiState.torchOn) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(onClick = { GlyphEngine.toggleAlwaysOn(ctx, null) }) {
                        Icon(Icons.Filled.PowerSettingsNew, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.off), color = KaeruTokens.Crimson, fontSize = 14.sp)
                    }
                }
            }
        }

        // KPI Strip
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Lit LEDs", "$litCount", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            MetricTile("Brightness", "${(brightness * 100).toInt()}%", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
            MetricTile("Red LED", "${(redLed * 100).toInt()}%", if (uiState.redLedLevel > 0) KaeruTokens.Crimson else KaeruTokens.SlateMuted, modifier = Modifier.weight(1f))
        }

        // Master Controls Card
        KaeruCard(accent = if (masterEnabled) KaeruTokens.Emerald else null) {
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
                            .background((if (masterEnabled) KaeruTokens.Emerald else KaeruTokens.SlateMuted).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PowerSettingsNew,
                            null,
                            tint = if (masterEnabled) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(stringResource(R.string.master_glyph_power), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(stringResource(R.string.enable_matrix_animations_hardware_cues), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
                Switch(
                    checked = masterEnabled,
                    onCheckedChange = {
                        masterEnabled = it
                        GlyphPrefs.setMasterEnabled(ctx, it)
                        if (!it) GlyphEngine.clearAll(ctx)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = KaeruTokens.Emerald),
                )
            }

            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0E151E))
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.WbSunny, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.matrix_brightness_1_s, (brightness * 100).toInt()),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill("${(brightness * 100).toInt()}%", KaeruTokens.Emerald)
                    }
                    Slider(
                        value = brightness,
                        onValueChange = {
                            brightness = it
                            GlyphPrefs.setBrightness(ctx, it)
                            GlyphEngine.refresh()
                        },
                        valueRange = 0.1f..1.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = KaeruTokens.Emerald,
                            activeTrackColor = KaeruTokens.Emerald,
                            inactiveTrackColor = Color(0xFF2A2B33),
                        ),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0E151E))
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (redLed > 0.02f) KaeruTokens.Crimson else Color(0xFF3A1D20)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.red_alert_led_1_s, (redLed * 100).toInt()),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill("${(redLed * 100).toInt()}%", if (redLed > 0.02f) KaeruTokens.Crimson else KaeruTokens.SlateMuted)
                    }
                    Slider(
                        value = redLed,
                        onValueChange = {
                            redLed = it
                            GlyphEngine.setManualRedLed((it * 255).toInt())
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = KaeruTokens.Crimson,
                            activeTrackColor = KaeruTokens.Crimson,
                            inactiveTrackColor = Color(0xFF2A2B33),
                        ),
                    )
                }
            }
        }

        // Offline Utility Matrix Modes (Countdown, Marquee, Bubble Level, Metronome)
        LiveUtilityModesCard(uiState)

        // Visual Preset Gallery with Mini 13x13 Matrix Previews
        SectionHeader(
            title = "Preset Gallery",
            count = GlyphPreset.entries.size,
            accent = KaeruTokens.Emerald,
        ) {
            Text("Tap play · Hold pin", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            stringResource(R.string.glyph_presets_tap_to_play_long_press_or),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )

        GlyphPreset.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { preset ->
                    val isActive = uiState.activePreset == preset
                    val isAod = uiState.alwaysOnPresetId == preset.id
                    val cIdx = preset.customSlotIndex
                    val customSubtitle = if (cIdx != null) {
                        val slot = studioSlots[cIdx]
                        if (slot.frames.size > 1) {
                            "Studio · ${slot.frames.size}f @ ${slot.fps.toInt()}fps"
                        } else {
                            preset.subtitle
                        }
                    } else {
                        preset.subtitle
                    }
                    val previewGrid = remember(preset, customCovers) {
                        GlyphArtLibrary.renderFrame(
                            preset = preset,
                            tick = 6,
                            batteryPercent = 78,
                            charging = true,
                            customSlots = customCovers,
                        ).first
                    }
                    val borderColor = when {
                        isAod -> KaeruTokens.Crimson
                        isActive -> KaeruTokens.Emerald
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isActive) {
                                    Brush.linearGradient(listOf(Color(0xFF0F3524), Color(0xFF16161C)))
                                } else {
                                    Brush.linearGradient(listOf(Color(0xFF16161C), Color(0xFF16161C)))
                                },
                            )
                            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                            .semantics {
                                stateDescription = when {
                                    isAod -> "Always on"
                                    isActive -> "Playing"
                                    else -> "Off"
                                }
                            }
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = "Play",
                                onLongClickLabel = if (isAod) "Turn off always-on" else "Keep always on",
                                onClick = { GlyphEngine.startPresetLoop(ctx, preset, 0L) },
                                onLongClick = { GlyphEngine.toggleAlwaysOn(ctx, if (isAod) null else preset) },
                            )
                            .padding(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF050507))
                                    .border(
                                        1.dp,
                                        if (isActive) KaeruTokens.Emerald.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle,
                                        RoundedCornerShape(12.dp),
                                    )
                                    .padding(3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                GlyphMatrixCanvas(
                                    grid = previewGrid,
                                    interactive = false,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        preset.title + if (isAod) " ★" else "",
                                        color = if (isActive) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isActive) {
                                        Spacer(Modifier.width(4.dp))
                                        Box(Modifier.size(6.dp).clip(CircleShape).background(KaeruTokens.Emerald))
                                    }
                                }
                                Spacer(Modifier.height(1.dp))
                                Text(
                                    customSubtitle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 13.sp,
                                )
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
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
                    containerColor = if (pinned) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(Icons.Filled.PushPin, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (pinned) "UNPIN ALWAYS-ON (${active.title})" else "PIN '${active.title}' ALWAYS-ON",
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PixelStudioTab() {
    val ctx = LocalContext.current
    var activeSlot by remember { mutableIntStateOf(0) }
    val drafts = remember { mutableMapOf<Int, Pair<List<IntArray>, Float>>() }
    val frames = remember { mutableStateListOf<IntArray>().apply { addAll(GlyphPrefs.loadStudio(ctx, 0)) } }
    var activeFrame by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var fps by remember { mutableFloatStateOf(GlyphPrefs.studioFps(ctx, 0)) }
    val undoStack = remember { mutableStateListOf<IntArray>() }
    val redoStack = remember { mutableStateListOf<IntArray>() }
    var mirrorX by remember { mutableStateOf(true) }
    var mirrorY by remember { mutableStateOf(false) }
    var onionSkin by remember { mutableStateOf(true) }
    var fillMode by remember { mutableStateOf(false) }
    var eraser by remember { mutableStateOf(false) }
    var liveHardware by remember { mutableStateOf(true) }
    var brushLevel by remember { mutableIntStateOf(255) }

    LaunchedEffect(activeFrame, playing, frames.size) {
        undoStack.clear()
        redoStack.clear()
    }
    val grid = frames.getOrElse(activeFrame) { IntArray(GlyphHalClient.GRID_CELLS) }
    val onionGrid = if (onionSkin && !playing && activeFrame > 0) frames.getOrNull(activeFrame - 1) else null
    val litPixels = remember(grid) {
        var c = 0
        val sz = GlyphHalClient.GRID_SIZE
        for (r in 0 until sz) for (col in 0 until sz) {
            if (GlyphHalClient.isValidCell(r, col) && grid.getOrElse(r * sz + col) { 0 } > 0) c++
        }
        c
    }

    fun setGrid(next: IntArray, recordUndo: Boolean = true) {
        if (recordUndo) {
            undoStack.add(grid.copyOf())
            if (undoStack.size > 32) undoStack.removeAt(0)
            redoStack.clear()
        }
        if (activeFrame in frames.indices) frames[activeFrame] = next
        if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, next)
    }

    fun floodFill(startR: Int, startC: Int, targetVal: Int) {
        if (!GlyphHalClient.isValidCell(startR, startC)) return
        val sz = GlyphHalClient.GRID_SIZE
        val orig = grid[startR * sz + startC]
        if (orig == targetVal) return
        val next = grid.copyOf()
        val q = ArrayDeque<Pair<Int, Int>>()
        val seen = HashSet<Int>()
        q.add(startR to startC)
        while (q.isNotEmpty()) {
            val (r, c) = q.removeFirst()
            val idx = r * sz + c
            if (idx in seen || !GlyphHalClient.isValidCell(r, c) || next[idx] != orig) continue
            seen.add(idx)
            next[idx] = targetVal
            for ((dr, dc) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                val nr = r + dr
                val nc = c + dc
                if (nr in 0 until sz && nc in 0 until sz) q.add(nr to nc)
            }
        }
        setGrid(next)
    }

    fun applyPaint(row: Int, col: Int) {
        if (!GlyphHalClient.isValidCell(row, col)) return
        val value = if (eraser) 0 else brushLevel
        if (fillMode) {
            floodFill(row, col, value)
            return
        }
        val sz = GlyphHalClient.GRID_SIZE
        val next = grid.copyOf()
        val pts = mutableListOf(row to col)
        if (mirrorX) pts.add(row to (sz - 1 - col))
        if (mirrorY) pts.add((sz - 1 - row) to col)
        if (mirrorX && mirrorY) pts.add((sz - 1 - row) to (sz - 1 - col))
        var changed = false
        for ((r, c) in pts) {
            if (GlyphHalClient.isValidCell(r, c) && next[r * sz + c] != value) {
                next[r * sz + c] = value
                changed = true
            }
        }
        if (changed) setGrid(next)
    }

    fun nudge(dr: Int, dc: Int) {
        val sz = GlyphHalClient.GRID_SIZE
        val next = IntArray(GlyphHalClient.GRID_CELLS)
        for (r in 0 until sz) {
            for (c in 0 until sz) {
                val nr = r + dr
                val nc = c + dc
                if (nr in 0 until sz && nc in 0 until sz && GlyphHalClient.isValidCell(nr, nc)) {
                    next[nr * sz + nc] = grid[r * sz + c]
                }
            }
        }
        setGrid(next)
    }

    LaunchedEffect(playing, fps, frames.size) {
        while (playing && frames.size > 1) {
            activeFrame = (activeFrame + 1) % frames.size
            if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, frames[activeFrame])
            delay((1000f / fps.coerceIn(1f, 15f)).toLong())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SectionHeader("13×13 Pixel Studio", count = litPixels, accent = KaeruTokens.Cyan) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(
                    when {
                        eraser -> "ERASE"
                        fillMode -> "FILL"
                        else -> "DRAW"
                    },
                    if (eraser) KaeruTokens.Crimson else KaeruTokens.Cyan,
                )
                if (onionSkin && activeFrame > 0) StatusPill("ONION", KaeruTokens.Cyan)
                if (liveHardware) StatusPill("LIVE", KaeruTokens.Emerald)
            }
        }

        // Slot selector
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in 0..2) {
                val sel = activeSlot == s
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (sel) KaeruTokens.Cyan.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, if (sel) KaeruTokens.Cyan else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .selectable(selected = sel, role = Role.RadioButton) {
                            playing = false
                            if (s == activeSlot) return@selectable
                            drafts[activeSlot] = frames.map { it.copyOf() } to fps
                            activeSlot = s
                            val draft = drafts[s]
                            frames.clear()
                            frames.addAll(draft?.first ?: GlyphPrefs.loadStudio(ctx, s))
                            fps = draft?.second ?: GlyphPrefs.studioFps(ctx, s)
                            activeFrame = 0
                            undoStack.clear()
                            redoStack.clear()
                            if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, frames[0])
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.slot_1_s, s + 1),
                        color = if (sel) KaeruTokens.Cyan else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        // Interactive 13x13 Circular LED Canvas with Onion-Skinning
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF050507))
                .border(1.dp, if (playing) KaeruTokens.Emerald else KaeruTokens.Cyan.copy(alpha = 0.45f), RoundedCornerShape(26.dp))
                .padding(14.dp),
        ) {
            GlyphMatrixCanvas(
                grid = grid,
                interactive = !playing,
                onionGrid = onionGrid,
                onPaintCell = { r, c -> applyPaint(r, c) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Animation Frame Timeline
        KaeruCard(accent = if (playing) KaeruTokens.Emerald else null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "ANIMATION TIMELINE (${activeFrame + 1}/${frames.size})",
                    color = KaeruTokens.Emerald,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                StatusPill("${fps.toInt()} FPS", KaeruTokens.Cyan)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                frames.indices.forEach { idx ->
                    StudioToggleChip("F${idx + 1}", activeFrame == idx, KaeruTokens.Cyan) {
                        playing = false
                        activeFrame = idx
                        if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, frames[idx])
                    }
                }
                if (frames.size < 8) {
                    StudioToggleChip("+ DUP", false) {
                        playing = false
                        frames.add(grid.copyOf())
                        activeFrame = frames.lastIndex
                    }
                    StudioToggleChip("+ BLANK", false) {
                        playing = false
                        frames.add(IntArray(GlyphHalClient.GRID_CELLS))
                        activeFrame = frames.lastIndex
                    }
                }
                if (frames.size > 1) {
                    StudioToggleChip("DEL", false, KaeruTokens.Crimson) {
                        playing = false
                        frames.removeAt(activeFrame)
                        activeFrame = activeFrame.coerceIn(0, frames.lastIndex)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StudioToggleChip(if (playing) "STOP" else "PLAY LOOP", playing, if (playing) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                    if (frames.size > 1) playing = !playing
                    else Toast.makeText(ctx, "Add a 2nd frame (+ DUP / + BLANK) to animate", Toast.LENGTH_SHORT).show()
                }
                Slider(
                    value = fps,
                    onValueChange = { fps = it },
                    valueRange = 2f..12f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = KaeruTokens.Emerald, activeTrackColor = KaeruTokens.Emerald),
                )
            }
        }

        // Drawing, Transform & Onion-Skinning Tools Deck
        KaeruCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StudioToggleChip("DRAW", !eraser && !fillMode, KaeruTokens.Cyan) { eraser = false; fillMode = false }
                    StudioToggleChip("FILL", fillMode && !eraser, KaeruTokens.Cyan) { eraser = false; fillMode = !fillMode }
                    StudioToggleChip("ERASE", eraser, KaeruTokens.Crimson) { eraser = true; fillMode = false }
                    StudioToggleChip("MIRROR X", mirrorX) { mirrorX = !mirrorX }
                    StudioToggleChip("MIRROR Y", mirrorY) { mirrorY = !mirrorY }
                    StudioToggleChip("ONION", onionSkin, KaeruTokens.Cyan) { onionSkin = !onionSkin }
                    StudioToggleChip("LIVE LED", liveHardware) {
                        liveHardware = !liveHardware
                        if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StudioToggleChip("ROT 90°", false, KaeruTokens.Violet) {
                        setGrid(GlyphMatrixTools.rotate90Cw(grid))
                    }
                    StudioToggleChip("FLIP H", false, KaeruTokens.Violet) {
                        setGrid(GlyphMatrixTools.flipHorizontal(grid))
                    }
                    StudioToggleChip("FLIP V", false, KaeruTokens.Violet) {
                        setGrid(GlyphMatrixTools.flipVertical(grid))
                    }
                    StudioToggleChip("UNDO (${undoStack.size})", undoStack.isNotEmpty()) {
                        if (undoStack.isNotEmpty()) {
                            redoStack.add(grid.copyOf())
                            setGrid(undoStack.removeAt(undoStack.lastIndex), recordUndo = false)
                        }
                    }
                    StudioToggleChip("REDO", redoStack.isNotEmpty()) {
                        if (redoStack.isNotEmpty()) {
                            undoStack.add(grid.copyOf())
                            setGrid(redoStack.removeAt(redoStack.lastIndex), recordUndo = false)
                        }
                    }
                    StudioToggleChip("←", false) { nudge(0, -1) }
                    StudioToggleChip("→", false) { nudge(0, 1) }
                    StudioToggleChip("↑", false) { nudge(-1, 0) }
                    StudioToggleChip("↓", false) { nudge(1, 0) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(70 to "DIM 25%", 150 to "MID 60%", 255 to "MAX 100%").forEach { (lvl, lbl) ->
                        StudioToggleChip(lbl, !eraser && brushLevel == lvl, KaeruTokens.Amber) {
                            eraser = false
                            brushLevel = lvl
                        }
                    }
                }
            }
        }

        // Procedural Pattern Stamps
        StudioStampsCard(
            brushLevel = brushLevel,
            onApplyStamp = { stampGrid, overlay ->
                val next = if (overlay) GlyphMatrixTools.overlayGrid(grid, stampGrid) else stampGrid
                setGrid(next)
            },
        )

        // Offline ASCII Art Copy / Paste Import
        StudioAsciiCard(
            currentFrame = grid,
            frames = frames.toList(),
            fps = fps,
            onImportFrame = { imported -> setGrid(imported) },
            onImportTimeline = { importedFrames, importedFps ->
                playing = false
                frames.clear()
                frames.addAll(importedFrames.take(8))
                activeFrame = 0
                if (importedFps != null) fps = importedFps
                if (liveHardware && frames.isNotEmpty()) GlyphEngine.sendLiveStudioFrame(ctx, frames[0])
            },
        )

        // Template loaders + actions
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { setGrid(GlyphArtLibrary.FROG_OPEN.copyOf()) }) {
                Text(stringResource(R.string.load_frog), fontSize = 13.sp)
            }
            OutlinedButton(onClick = { setGrid(GlyphArtLibrary.SHIELD_ART.copyOf()) }) {
                Text(stringResource(R.string.load_shield), fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                val inv = IntArray(GlyphHalClient.GRID_CELLS) { idx ->
                    val r = idx / GlyphHalClient.GRID_SIZE
                    val c = idx % GlyphHalClient.GRID_SIZE
                    if (!GlyphHalClient.isValidCell(r, c)) 0 else if (grid[idx] > 0) 0 else brushLevel
                }
                setGrid(inv)
            }) { Text(stringResource(R.string.invert), fontSize = 13.sp) }

            OutlinedButton(onClick = { setGrid(IntArray(GlyphHalClient.GRID_CELLS)) }) {
                Text(stringResource(R.string.clear), color = KaeruTokens.Crimson, fontSize = 13.sp)
            }
        }

        Button(
            onClick = {
                playing = false
                GlyphPrefs.saveStudio(ctx, activeSlot, frames, activeFrame, fps)
                GlyphEngine.refresh()
                if (liveHardware) GlyphEngine.sendLiveStudioFrame(ctx, grid)
                Toast.makeText(ctx, "Saved ${frames.size} frames (${fps.toInt()}fps) · Custom ${activeSlot + 1}", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = MaterialTheme.colorScheme.onPrimary),
        ) {
            Text(
                if (frames.size > 1) "Save ${frames.size}-frame animation to Custom ${activeSlot + 1}"
                else "Save frame to Custom ${activeSlot + 1}",
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TriggersTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    var flipToGlyph by remember { mutableStateOf(GlyphPrefs.isFlipToGlyph(ctx)) }
    var flipPreset by remember { mutableStateOf(GlyphPrefs.getFlipPresetId(ctx)) }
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
        HeroPanel(
            eyebrow = "",
            title = "Glyph Triggers",
            body = "Drive the rear 137-LED matrix and Red Alert LED automatically from calls, notifications, charging, flip posture, Quiet Hours, per-app rules, and Ryū security mode changes.",
            accent = KaeruTokens.Amber,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(if (uiState.flipFaceDown) "FACE DOWN" else "FACE UP", if (uiState.flipFaceDown) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                StatusPill(if (securityCues) "POSTURE CUES ON" else "POSTURE CUES OFF", if (securityCues) KaeruTokens.Amber else KaeruTokens.SlateMuted)
                if (uiState.quietHoursActive) {
                    StatusPill("QUIET HOURS", KaeruTokens.Violet)
                }
            }
        }

        // Flip-to-Glyph Switch + Selectable Preset Picker (including Custom 1-3)
        KaeruCard(accent = if (flipToGlyph) KaeruTokens.Emerald.copy(alpha = 0.55f) else null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background((if (flipToGlyph) KaeruTokens.Emerald else KaeruTokens.SlateMuted).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.ScreenRotation,
                            null,
                            tint = if (flipToGlyph) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Flip to Glyph", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "Place face-down to play your chosen preset on the Glyph Matrix" +
                                if (uiState.flipFaceDown) " (FACE DOWN)" else "",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                }
                Switch(
                    checked = flipToGlyph,
                    onCheckedChange = {
                        flipToGlyph = it
                        GlyphPrefs.setFlipToGlyph(ctx, it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = KaeruTokens.Emerald),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("Flip-to-Glyph Preset", color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TRIGGER_PRESETS.forEach { p ->
                    StudioToggleChip(p.title, flipPreset == p.id) {
                        flipPreset = p.id
                        GlyphPrefs.setFlipPresetId(ctx, p.id)
                        GlyphEngine.startPresetLoop(ctx, p, 2200L)
                    }
                }
            }
        }

        TriggerSwitchCard(
            title = "Charging Progress Ring",
            summary = "Show live circular battery % arc + lightning pulse on plug-in",
            checked = chargingRing,
            icon = Icons.Filled.BatteryChargingFull,
            accent = KaeruTokens.Cyan,
        ) {
            chargingRing = it
            GlyphPrefs.setChargingRing(ctx, it)
        }

        TriggerSwitchCard(
            title = "Ryū Security Posture Cues",
            summary = "Hardware matrix + Red LED cues for Hardened, Dark, RF, Vault & Burn modes",
            checked = securityCues,
            icon = Icons.Filled.Shield,
            accent = KaeruTokens.Amber,
        ) {
            securityCues = it
            GlyphPrefs.setSecurityCues(ctx, it)
        }

        // Quiet Hours / Bedtime Schedule
        QuietHoursCard()

        // Call & Notification Full Preset Pickers (including Custom 1-3)
        KaeruCard(accent = KaeruTokens.Amber) {
            SectionHeader("Call & Notification Patterns", accent = KaeruTokens.Amber)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.PhoneInTalk, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.incoming_call_animation), color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TRIGGER_PRESETS.forEach { p ->
                    StudioToggleChip(p.title, callPreset == p.id) {
                        callPreset = p.id
                        GlyphPrefs.setCallPresetId(ctx, p.id)
                        GlyphEngine.startPresetLoop(ctx, p, 2200L)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Notifications, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.notification_pulse), color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TRIGGER_PRESETS.forEach { p ->
                    StudioToggleChip(p.title, notifPreset == p.id) {
                        notifPreset = p.id
                        GlyphPrefs.setNotifPresetId(ctx, p.id)
                        GlyphEngine.startPresetLoop(ctx, p, 2000L)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            // Notification cues need listener access; re-check whenever we come back from Settings.
            val listenerCn = remember { android.content.ComponentName(ctx, GlyphNotificationListener::class.java) }
            fun listenerGranted(): Boolean = runCatching {
                ctx.getSystemService(android.app.NotificationManager::class.java)
                    .isNotificationListenerAccessGranted(listenerCn)
            }.getOrDefault(false)
            var listenerOn by remember { mutableStateOf(listenerGranted()) }
            val hostLifecycle = (ctx as? androidx.activity.ComponentActivity)?.lifecycle
            androidx.compose.runtime.DisposableEffect(hostLifecycle) {
                val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                    if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) listenerOn = listenerGranted()
                }
                hostLifecycle?.addObserver(obs)
                onDispose { hostLifecycle?.removeObserver(obs) }
            }
            if (listenerOn) {
                Text("Notification access granted — notification & per-app cues are live.", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            } else {
                Text("Notification cues are off until Kaeru Glyph has notification access.", fontSize = 14.sp, color = MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = {
                        val detail = if (android.os.Build.VERSION.SDK_INT >= 30) {
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listenerCn.flattenToString())
                        } else null
                        val ok = detail != null && runCatching { ctx.startActivity(detail) }.isSuccess
                        if (!ok) runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.grant_notification_listener_access), fontSize = 14.sp)
                }
            }
        }

        // Hardware Posture & Signal Triggers
        PostureTriggersCard()

        // Live Telemetry & Security HUD
        TelemetryHudCard()

        // Tactical Alert Patterns (EVIL_TWIN, BLE_TRACKER, RF_ANOMALY, DURESS_COVERT, KILLSWITCH_TRIP)
        TacticalAlertsCard()

        // Per-App Notification Cue Rules
        PerAppRulesCard()

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TriggerSwitchCard(
    title: String,
    summary: String,
    checked: Boolean,
    icon: ImageVector = Icons.Filled.Bolt,
    accent: Color = KaeruTokens.Emerald,
    onChange: (Boolean) -> Unit,
) {
    KaeruCard(accent = if (checked) accent.copy(alpha = 0.55f) else null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background((if (checked) accent else KaeruTokens.SlateMuted).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        null,
                        tint = if (checked) accent else KaeruTokens.SlateMuted,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = accent),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HalDiagTab(uiState: GlyphUiState) {
    val ctx = LocalContext.current
    val lastMsLabel = String.format(Locale.US, "%.2f ms", uiState.halLastWriteMs)
    val avgMsLabel = String.format(Locale.US, "%.2f ms", uiState.halAvgWriteMs)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HeroPanel(
            eyebrow = "",
            title = if (uiState.halAvailable) "Matrix HAL Connected" else "Matrix HAL Offline",
            body = stringResource(R.string.network_permission_none_100_offline),
            accent = if (uiState.halAvailable) KaeruTokens.Violet else KaeruTokens.Crimson,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(if (uiState.halAvailable) "ONLINE" else "OFFLINE", if (uiState.halAvailable) KaeruTokens.Emerald else KaeruTokens.Crimson)
                StatusPill("${uiState.pixelCount} LEDS", KaeruTokens.Cyan)
                StatusPill(if (uiState.redLedSupported) "RED LED OK" else "NO RED LED", if (uiState.redLedSupported) KaeruTokens.Crimson else KaeruTokens.SlateMuted)
            }
        }

        // Frame Write Timing & Hardware KPI Strip
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Last Write", lastMsLabel, KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            MetricTile("Avg Write", avgMsLabel, KaeruTokens.Cyan, modifier = Modifier.weight(1f))
            MetricTile("Writes", "${uiState.halTotalWrites}", KaeruTokens.Violet, modifier = Modifier.weight(1f))
        }

        // Interactive LED Hardware Diagnostic Suite
        HalDiagSuiteCard(uiState)

        KaeruCard(accent = KaeruTokens.Violet) {
            SectionHeader(stringResource(R.string.hardware_hal_telemetry), accent = KaeruTokens.Violet)
            Spacer(Modifier.height(6.dp))
            KvRow(
                "AIDL Service",
                stringResource(R.string.service_vendor_nukisystems_nanoglyph_ima),
                onCopy = { copyText(ctx, "Glyph HAL", "vendor.nukisystems.nanoglyph.IMatrixLeds/default") },
            )
            KvRow("Matrix Status", stringResource(R.string.matrix_available_1_s, uiState.halAvailable))
            KvRow("Physical Grid", stringResource(R.string.physical_leds_1_s_13_13_circular, uiState.pixelCount))
            KvRow("Red Alert LED", stringResource(R.string.red_alert_led_supported_1_s, uiState.redLedSupported))
            KvRow("HAL Write Latency", "Last $lastMsLabel · Avg $avgMsLabel (${uiState.halTotalWrites} frames)")
            KvRow("Network Permission", "NONE (100% offline)")
        }

        SectionHeader("Security Posture Cue Tester", count = 10, accent = KaeruTokens.Amber)
        Text(stringResource(R.string.test_security_posture_cues_kaeru_glyph), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("frog", "ops", "hardened", "dark", "rf", "tor", "vault", "charge", "warn", "burn").forEach { cue ->
                val isAlert = cue == "warn" || cue == "burn"
                OutlinedButton(onClick = { GlyphEngine.playOneShotCue(ctx, cue) }) {
                    Text(
                        cue.uppercase(),
                        color = if (isAlert) KaeruTokens.Crimson else MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { GlyphEngine.refreshHalStatus(ctx) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = MaterialTheme.colorScheme.onPrimary),
            ) {
                Text(stringResource(R.string.re_probe_glyph_hal), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            OutlinedButton(onClick = { GlyphEngine.resetHalTimingStats() }) {
                Text("RESET TIMING", fontSize = 13.sp, color = KaeruTokens.Violet)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
