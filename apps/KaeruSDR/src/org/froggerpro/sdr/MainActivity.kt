// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruSDR: Tactical RF Spectrum & Waterfall Viewer (Obsidian + Emerald/Cyan/Amber Compose UI).
package org.froggerpro.sdr

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
import org.froggerpro.sdr.core.Bookmark
import org.froggerpro.sdr.core.Peak
import org.froggerpro.sdr.core.SdrDsp
import org.froggerpro.sdr.core.SdrPresets
import org.froggerpro.sdr.core.WaterfallBuffer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            KaeruTheme {
                SdrApp()
            }
        }
    }
}

private fun wfColor(norm: Float): Color {
    val t = norm.coerceIn(0f, 1f)
    return when {
        t < 0.25f -> {
            val u = t / 0.25f
            Color(0.03f + 0.02f * u, 0.03f + 0.14f * u, 0.04f + 0.09f * u)
        }
        t < 0.55f -> {
            val u = (t - 0.25f) / 0.30f
            Color(0.05f + 0.04f * u, 0.17f + 0.55f * u, 0.13f + 0.31f * u)
        }
        t < 0.82f -> {
            val u = (t - 0.55f) / 0.27f
            Color(0.09f + 0.09f * u, 0.72f + 0.20f * u, 0.44f + 0.16f * u)
        }
        else -> {
            val u = (t - 0.82f) / 0.18f
            Color(0.18f + 0.78f * u, 0.92f - 0.30f * u, 0.60f - 0.55f * u)
        }
    }
}

@Composable
private fun SdrApp() {
    var tab by remember { mutableIntStateOf(0) }
    var preset by remember { mutableStateOf(SdrPresets.ALL.first()) }
    var running by remember { mutableStateOf(true) }
    var frameIdx by remember { mutableIntStateOf(0) }
    val wf = remember(preset) { WaterfallBuffer(512, rows = 48) }
    var psd by remember(preset) { mutableStateOf(FloatArray(512) { -80f }) }
    var wfRows by remember(preset) { mutableStateOf(emptyList<FloatArray>()) }
    var peaks by remember(preset) { mutableStateOf(emptyList<Peak>()) }
    var bookmarks by remember { mutableStateOf(listOf(Bookmark("ISM Default", 433_920_000L, "ASK/FSK"))) }
    var bmLabel by remember { mutableStateOf("") }

    LaunchedEffect(preset, running) {
        while (running) {
            val (re, im) = SdrDsp.generateSyntheticIq(512, preset.sampleRateHz.toDouble(), frameIdx)
            val next = SdrDsp.computePsdDb(re, im, 512)
            wf.push(next)
            psd = next
            wfRows = wf.matrix()
            peaks = SdrDsp.detectPeaks(next, preset.centerHz.toDouble(), preset.sampleRateHz.toDouble(), 10f)
            frameIdx += 1
            delay(180)
        }
    }

    val navItems = remember {
        listOf(
            KaeruNavItem("Spectrum", Icons.Rounded.GraphicEq),
            KaeruNavItem("Bands", Icons.Rounded.Tune),
            KaeruNavItem("Bookmarks", Icons.Rounded.Bookmark),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                KaeruTopBar(
                    title = "Kaeru SDR",
                    subtitle = "${preset.name} · ${SdrPresets.formatFreqMhz(preset.centerHz.toDouble())}",
                    icon = Icons.Rounded.Sensors,
                    accent = KaeruTokens.Emerald,
                    liveDot = running,
                )
            }
        },
        bottomBar = {
            KaeruNavBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> {
                    val topPeak = peaks.firstOrNull()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("Center", String.format("%.2f", preset.centerHz / 1e6), KaeruTokens.EmeraldGlow, modifier = Modifier.weight(1f))
                        MetricTile("Peak SNR", if (topPeak != null) "+${topPeak.snrDb.toInt()} dB" else "--", KaeruTokens.Amber, modifier = Modifier.weight(1f))
                        MetricTile("Mode", preset.modulation, KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                    }
                    SectionCard(
                        "Spectrum & Waterfall",
                        Icons.Rounded.GraphicEq,
                        trailing = { StatusPill(if (running) "SYNTH LIVE" else "PAUSED", if (running) KaeruTokens.EmeraldGlow else KaeruTokens.Amber) },
                    ) {
                        SpectrumWaterfallCanvas(
                            binsDb = psd,
                            waterfall = wfRows,
                            peaks = peaks,
                            modifier = Modifier.fillMaxWidth().height(260.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { running = !running }, modifier = Modifier.weight(1f)) {
                                Text(if (running) "Pause" else "Resume")
                            }
                            Button(
                                onClick = { bookmarks = bookmarks + Bookmark(preset.name, preset.centerHz, preset.modulation) },
                                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Bookmark")
                            }
                        }
                    }
                    SectionCard("Detected Peaks", Icons.Rounded.Sensors, trailing = { StatusPill("${peaks.size}", KaeruTokens.Amber) }) {
                        if (peaks.isEmpty()) {
                            Text("No peaks above threshold.", color = KaeruTokens.TextSecondary)
                        } else {
                            for (pk in peaks.take(5)) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(SdrPresets.formatFreqMhz(pk.freqHz), fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                    Text("${pk.powerDb} dBFS  (+${pk.snrDb} dB)", fontSize = 12.sp, color = KaeruTokens.Cyan)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    for (p in SdrPresets.ALL) {
                        KaeruCard(
                            accent = if (p.id == preset.id) KaeruTokens.EmeraldGlow else null,
                            onClick = {
                                preset = p
                                tab = 0
                            },
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(p.name, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                StatusPill(p.modulation, KaeruTokens.EmeraldGlow)
                            }
                            Text(
                                "${SdrPresets.formatFreqMhz(p.centerHz.toDouble())} · ${p.description}",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                        }
                    }
                }
                else -> {
                    SectionCard("Add Bookmark", Icons.Rounded.Bookmark) {
                        OutlinedTextField(
                            value = bmLabel,
                            onValueChange = { bmLabel = it },
                            label = { Text("Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                bookmarks = bookmarks + Bookmark(bmLabel.ifBlank { preset.name }, preset.centerHz, preset.modulation)
                                bmLabel = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save ${SdrPresets.formatFreqMhz(preset.centerHz.toDouble())}")
                        }
                    }
                    for (b in bookmarks) {
                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(b.label, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                StatusPill(b.modulation, KaeruTokens.Cyan)
                            }
                            Text(SdrPresets.formatFreqMhz(b.freqHz.toDouble()), fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpectrumWaterfallCanvas(
    binsDb: FloatArray,
    waterfall: List<FloatArray>,
    peaks: List<Peak>,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier
            .background(KaeruTokens.CodeSurface, MaterialTheme.shapes.medium)
            .drawWithCache {
                val specH = size.height * 0.46f
                val wfY = specH + 6f
                val wfH = size.height - wfY
                val fillBrush = Brush.verticalGradient(
                    listOf(KaeruTokens.EmeraldGlow.copy(alpha = 0.28f), KaeruTokens.Emerald.copy(alpha = 0.02f)),
                    startY = 0f,
                    endY = specH,
                )
                val linePath = Path()
                val fillPath = Path()
                if (binsDb.size > 1) {
                    fun toY(db: Float): Float = specH - ((db + 95f) / 95f).coerceIn(0f, 1f) * (specH - 10f) - 4f
                    val step = size.width / (binsDb.size - 1)
                    fillPath.moveTo(0f, specH)
                    linePath.moveTo(0f, toY(binsDb[0]))
                    for (i in binsDb.indices) {
                        val x = i * step
                        val y = toY(binsDb[i])
                        fillPath.lineTo(x, y)
                        if (i > 0) linePath.lineTo(x, y)
                    }
                    fillPath.lineTo(size.width, specH)
                    fillPath.close()
                }
                onDrawBehind {
                    for (f in listOf(0.25f, 0.5f, 0.75f)) {
                        drawLine(KaeruTokens.BorderSubtle, Offset(0f, specH * f), Offset(size.width, specH * f), 1f)
                        drawLine(KaeruTokens.BorderSubtle, Offset(size.width * f, 0f), Offset(size.width * f, specH), 1f)
                    }
                    if (binsDb.size > 1) {
                        drawPath(fillPath, fillBrush)
                        drawPath(linePath, KaeruTokens.EmeraldGlow, style = Stroke(width = 2.2f))
                        for (pk in peaks.take(5)) {
                            val px = pk.binIndex.toFloat() * size.width / (binsDb.size - 1)
                            val py = specH - ((pk.powerDb + 95f) / 95f).coerceIn(0f, 1f) * (specH - 10f) - 4f
                            drawCircle(KaeruTokens.Amber, radius = 5f, center = Offset(px, py))
                        }
                    }
                    if (waterfall.isNotEmpty()) {
                        val rows = waterfall.size
                        val rowH = (wfH / rows.coerceAtLeast(24)).coerceAtLeast(2f)
                        val cols = 96
                        val colW = size.width / cols
                        for (r in waterfall.indices) {
                            val y = wfY + r * rowH
                            if (y > size.height) break
                            val row = waterfall[r]
                            val binStep = (row.size / cols).coerceAtLeast(1)
                            for (c in 0 until cols) {
                                var peak = -120f
                                val start = c * binStep
                                val end = (start + binStep).coerceAtMost(row.size)
                                for (k in start until end) if (row[k] > peak) peak = row[k]
                                drawRect(wfColor((peak + 85f) / 70f), Offset(c * colW, y), Size(colW + 0.6f, rowH + 0.6f))
                            }
                        }
                    }
                }
            },
    )
}
