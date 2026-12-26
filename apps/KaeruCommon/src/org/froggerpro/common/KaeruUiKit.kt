// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Shared UI Kit: data visualizations (ScoreRing, SpectrumChart, PolarRadarPlot,
// SparklineChart, SegmentedBar, SignalBars), dashboard cards, pills, and cross-app Suite intents.
package org.froggerpro.common

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

object KaeruTokens {
    val Obsidian = Color(0xFF0A0F14)
    val NavBarSurface = Color(0xFF0E141C)
    val Surface = Color(0xFF121A24)
    val CodeSurface = Color(0xFF070B0F)
    val ActivePill = Color(0xFF143524)
    val Emerald = Color(0xFF3DDC84)
    val Cyan = Color(0xFF38BDF8)
    val Amber = Color(0xFFF59E0B)
    val Crimson = Color(0xFFE83B30)
    val Violet = Color(0xFFA78BFA)
    val SlateMuted = Color(0xFF8C9BAE)
    val SurfaceElevated = Color(0xFF161F2A)
    val BorderSubtle = Color(0xFF1F2D3E)
}

/** Polished Obsidian+Emerald top bar with tinted icon badge and optional FLAG_SECURE toggle. */
@Composable
fun KaeruTopBar(
    title: String,
    subtitle: String,
    icon: ImageVector,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    accent: Color = KaeruTokens.Emerald,
    liveDot: Boolean = false,
    flagSecure: Boolean? = null,
    onToggleFlagSecure: ((Boolean) -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                        )
                        if (liveDot) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(KaeruTokens.Emerald),
                            )
                        }
                    }
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SuiteMenu(accent)
                actions()
                if (flagSecure != null && onToggleFlagSecure != null) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .toggleable(value = flagSecure, role = Role.Switch, onValueChange = onToggleFlagSecure),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (flagSecure) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = "Block screen capture",
                            tint = if (flagSecure) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                accent.copy(alpha = 0.45f),
                                KaeruTokens.BorderSubtle,
                                Color.Transparent,
                            )
                        )
                    ),
            )
        }
    }
}

/** Compact rounded pill badge for severity, category, frequency band, or status. */
@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact KPI metric tile for app dashboards. */
@Composable
fun MetricTile(
    label: String,
    value: String,
    accent: Color = KaeruTokens.Emerald,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val clickableMod = if (onClick != null) modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick) else modifier
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (accent == KaeruTokens.Emerald) KaeruTokens.BorderSubtle else accent.copy(alpha = 0.30f),
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = clickableMod,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    label,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Elevated card with subtle slate border (or soft colored border when accent is specified). */
@Composable
fun KaeruCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardMod = if (onClick != null) modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick) else modifier.fillMaxWidth()
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            accent?.copy(alpha = 0.32f) ?: KaeruTokens.BorderSubtle,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = cardMod,
    ) {
        Column(Modifier.padding(14.dp), content = content)
    }
}

/** Friendly empty/onboarding state card with optional primary CTA. */
@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    KaeruCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(KaeruTokens.Emerald.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

/** Animated circular score ring gauge (e.g. Privacy Posture Score or Security Grade). */
@Composable
fun ScoreRing(
    score: Int,
    max: Int = 100,
    label: String,
    subtitle: String = "",
    color: Color = when {
        score >= 80 -> KaeruTokens.Emerald
        score >= 55 -> KaeruTokens.Amber
        else -> KaeruTokens.Crimson
    },
    size: Dp = 104.dp,
    modifier: Modifier = Modifier,
) {
    val spoken = listOf(label, "$score of $max", subtitle).filter { it.isNotBlank() }.joinToString(", ")
    val targetFraction = (score.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "scoreRing",
    )
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = modifier.size(size).clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val stroke = 9.dp.toPx()
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = Offset(stroke / 2f, stroke / 2f)
            // Track
            drawArc(
                color = track,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            // Glow
            drawArc(
                color = color.copy(alpha = 0.22f),
                startAngle = 135f,
                sweepAngle = 270f * animatedFraction,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke + 6.dp.toPx(), cap = StrokeCap.Round),
            )
            // Active arc
            drawArc(
                color = color,
                startAngle = 135f,
                sweepAngle = 270f * animatedFraction,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$score",
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                color = color,
            )
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle.isNotBlank()) {
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 4-bar visual RSSI signal strength indicator. */
@Composable
fun SignalBars(
    rssiDbm: Int,
    modifier: Modifier = Modifier.size(width = 22.dp, height = 16.dp),
) {
    val level = when {
        rssiDbm >= -55 -> 4
        rssiDbm >= -68 -> 3
        rssiDbm >= -80 -> 2
        rssiDbm >= -92 -> 1
        else -> 0
    }
    val activeColor = when (level) {
        4 -> KaeruTokens.Emerald
        3 -> KaeruTokens.Cyan
        2 -> KaeruTokens.Amber
        else -> KaeruTokens.Crimson
    }
    val idle = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier = modifier.semantics { contentDescription = "Signal $level of 4, $rssiDbm dBm" }) {
        val barCount = 4
        val gap = 2.dp.toPx()
        val barW = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val frac = (i + 1).toFloat() / barCount
            val barH = size.height * (0.28f + 0.72f * frac)
            val x = i * (barW + gap)
            val y = size.height - barH
            drawRoundRect(
                color = if (i < level) activeColor else idle,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
        }
    }
}

/** Smooth filled-area sparkline chart (e.g. RSSI signal history over time). */
@Composable
fun SparklineChart(
    values: List<Float>,
    color: Color = KaeruTokens.Emerald,
    minVal: Float = -100f,
    maxVal: Float = -25f,
    modifier: Modifier = Modifier.fillMaxWidth().height(64.dp),
    description: String? = null,
) {
    val gridColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val spoken = description ?: ChartText.series(values)
    Canvas(modifier = modifier.semantics { contentDescription = spoken }) {
        val w = size.width
        val h = size.height
        // Horizontal guide lines
        for (g in 1..3) {
            val gy = h * g / 4f
            drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
        }
        if (values.isEmpty()) return@Canvas
        val range = (maxVal - minVal).coerceAtLeast(1f)
        val pts = values.mapIndexed { idx, v ->
            val x = if (values.size == 1) w / 2f else idx.toFloat() / (values.size - 1) * w
            val norm = ((v - minVal) / range).coerceIn(0f, 1f)
            Offset(x, h - norm * (h - 8.dp.toPx()) - 4.dp.toPx())
        }
        if (pts.size >= 2) {
            val fillPath = Path().apply {
                moveTo(pts.first().x, h)
                pts.forEach { lineTo(it.x, it.y) }
                lineTo(pts.last().x, h)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(color.copy(alpha = 0.30f), Color.Transparent)),
            )
            val linePath = Path().apply {
                moveTo(pts.first().x, pts.first().y)
                pts.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(linePath, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
        val last = pts.last()
        drawCircle(color.copy(alpha = 0.3f), radius = 6.dp.toPx(), center = last)
        drawCircle(color, radius = 3.dp.toPx(), center = last)
    }
}

data class BarSegment(
    val label: String,
    val value: Float,
    val color: Color,
    val displayValue: String = "",
)

/** Horizontal proportional stacked bar with compact color-coded legend. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SegmentedBar(
    segments: List<BarSegment>,
    modifier: Modifier = Modifier.fillMaxWidth(),
    showLegend: Boolean = true,
) {
    val total = segments.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-6f)
    val spoken = segments.filter { it.value > 0f }.joinToString(", ") {
        "${it.label} ${it.displayValue.ifBlank { "${(it.value / total * 100).toInt()}%" }}"
    }
    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                // The legend already reads the same values out.
                .then(if (showLegend) Modifier else Modifier.semantics { contentDescription = spoken }),
        ) {
            var x = 0f
            val gap = 1.5.dp.toPx()
            segments.filter { it.value > 0f }.forEach { seg ->
                val segW = ((seg.value / total) * size.width - gap).coerceAtLeast(2.dp.toPx())
                drawRect(color = seg.color, topLeft = Offset(x, 0f), size = Size(segW, size.height))
                x += segW + gap
            }
        }
        if (showLegend && segments.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                segments.filter { it.value > 0f }.forEach { seg ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(seg.color))
                        Spacer(Modifier.width(4.dp))
                        val text = if (seg.displayValue.isNotBlank()) "${seg.label} (${seg.displayValue})" else seg.label
                        Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

data class SpectrumPeak(
    val label: String,
    val channel: Float,
    val halfWidthChannels: Float,
    val rssiDbm: Int,
    val color: Color,
)

/** Overlapping Gaussian-style Wi-Fi channel spectrum graph. */
@Composable
fun SpectrumChart(
    peaks: List<SpectrumPeak>,
    minChannel: Float,
    maxChannel: Float,
    modifier: Modifier = Modifier.fillMaxWidth().height(128.dp),
    description: String? = null,
) {
    val gridColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val baseColor = MaterialTheme.colorScheme.outline
    val spoken = description ?: ChartText.spectrum(peaks.map { Triple(it.label, it.channel, it.rssiDbm) })
    Canvas(modifier = modifier.semantics { contentDescription = spoken }) {
        val w = size.width
        val h = size.height
        val bottomPad = 14.dp.toPx()
        val plotH = h - bottomPad
        // dBm grid (-30, -50, -70, -90)
        for (i in 0..3) {
            val y = plotH * i / 3f
            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        val span = (maxChannel - minChannel).coerceAtLeast(1f)
        val steps = 96
        peaks.take(18).forEach { peak ->
            val normHeight = ((peak.rssiDbm + 100f) / 70f).coerceIn(0.08f, 1f)
            val sigma = peak.halfWidthChannels.coerceAtLeast(1.2f)
            val fillPath = Path()
            val strokePath = Path()
            var started = false
            for (s in 0..steps) {
                val ch = minChannel + span * (s.toFloat() / steps)
                val dx = (ch - peak.channel) / sigma
                val bell = exp(-0.5 * dx * dx).toFloat()
                if (bell < 0.015f) continue
                val x = ((ch - minChannel) / span) * w
                val y = plotH - bell * normHeight * (plotH - 8.dp.toPx())
                if (!started) {
                    fillPath.moveTo(x, plotH)
                    fillPath.lineTo(x, y)
                    strokePath.moveTo(x, y)
                    started = true
                } else {
                    fillPath.lineTo(x, y)
                    strokePath.lineTo(x, y)
                }
            }
            if (started) {
                val endCh = (peak.channel + sigma * 2.8f).coerceAtMost(maxChannel)
                fillPath.lineTo(((endCh - minChannel) / span) * w, plotH)
                fillPath.close()
                drawPath(fillPath, color = peak.color.copy(alpha = 0.16f))
                drawPath(strokePath, color = peak.color, style = Stroke(width = 1.8.dp.toPx()))
            }
        }
        // Baseline
        drawLine(baseColor, Offset(0f, plotH), Offset(w, plotH), strokeWidth = 1.5f)
    }
}

data class RadarBlip(
    val id: String,
    val angleDeg: Float, // 0 = North/top, clockwise
    val radiusFraction: Float, // 0 = center, 1 = outer ring
    val color: Color,
    val emphasized: Boolean = false,
)

/** Concentric polar radar / GNSS sky-plot Canvas. */
@Composable
fun PolarRadarPlot(
    blips: List<RadarBlip>,
    sweepAngleDeg: Float? = null,
    rings: Int = 3,
    ringColor: Color = MaterialTheme.colorScheme.outlineVariant,
    sweepColor: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier.size(180.dp),
    description: String? = null,
) {
    val discBase = MaterialTheme.colorScheme.surfaceContainerLow
    val spoken = description ?: ChartText.radar(blips.size, blips.count { it.emphasized })
    Canvas(modifier = modifier.semantics { contentDescription = spoken }) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension / 2f - 8.dp.toPx()

        // Background disc
        drawCircle(
            brush = Brush.radialGradient(
                listOf(sweepColor.copy(alpha = 0.08f), discBase),
                center = Offset(cx, cy),
                radius = maxR,
            ),
            radius = maxR,
            center = Offset(cx, cy),
        )
        // Concentric rings
        for (i in 1..rings) {
            drawCircle(
                color = ringColor,
                radius = maxR * i / rings,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        // Crosshairs
        drawLine(ringColor, Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1f)
        drawLine(ringColor, Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1f)

        // Optional radar sweep wedge
        if (sweepAngleDeg != null) {
            drawArc(
                color = sweepColor.copy(alpha = 0.16f),
                startAngle = sweepAngleDeg - 125f,
                sweepAngle = 35f,
                useCenter = true,
                topLeft = Offset(cx - maxR, cy - maxR),
                size = Size(maxR * 2f, maxR * 2f),
            )
            val rad = (sweepAngleDeg - 90f) * PI / 180.0
            drawLine(
                color = sweepColor.copy(alpha = 0.7f),
                start = Offset(cx, cy),
                end = Offset(cx + (maxR * cos(rad)).toFloat(), cy + (maxR * sin(rad)).toFloat()),
                strokeWidth = 1.6.dp.toPx(),
            )
        }

        // Blips
        blips.forEach { blip ->
            val rad = (blip.angleDeg - 90f) * PI / 180.0
            val r = maxR * blip.radiusFraction.coerceIn(0.05f, 0.96f)
            val px = cx + (r * cos(rad)).toFloat()
            val py = cy + (r * sin(rad)).toFloat()
            val dotR = if (blip.emphasized) 5.5.dp.toPx() else 3.8.dp.toPx()
            drawCircle(blip.color.copy(alpha = 0.28f), radius = dotR * 2.1f, center = Offset(px, py))
            drawCircle(blip.color, radius = dotR, center = Offset(px, py))
        }
    }
}

/** Item specification for [KaeruNavBar]. */
data class KaeruNavItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badgeCount: Int = 0,
)

/**
 * Obsidian bottom navigation bar with a top `#1F2D3E` hairline divider and `#143524` emerald
 * active indicator pill aligned across all Ryū KaeruOS apps.
 */
@Composable
fun KaeruNavBar(
    items: List<KaeruNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    accent: Color = KaeruTokens.Emerald,
    indicatorColor: Color = KaeruTokens.ActivePill,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().background(KaeruTokens.NavBarSurface)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KaeruTokens.BorderSubtle),
        )
        NavigationBar(
            containerColor = KaeruTokens.NavBarSurface,
            tonalElevation = 0.dp,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(index) },
                    icon = {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                if (selected) item.selectedIcon else item.icon,
                                contentDescription = item.label,
                            )
                            if (item.badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(accent),
                                )
                            }
                        }
                    },
                    label = {
                        Text(
                            item.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = accent,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        indicatorColor = indicatorColor,
                    ),
                )
            }
        }
    }
}

/**
 * Structured console/output card with an Obsidian header bar, optional status pill,
 * copy/clear icon actions, and a dark `#070B0F` code surface.
 */
@Composable
fun OutputConsoleCard(
    title: String,
    output: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.Terminal,
    accent: Color = KaeruTokens.Emerald,
    statusLabel: String? = null,
    statusColor: Color = accent,
    placeholder: String = "No output yet.",
    onCopy: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, KaeruTokens.BorderSubtle),
        shape = shape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KaeruTokens.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!statusLabel.isNullOrBlank()) {
                    StatusPill(statusLabel, statusColor)
                    Spacer(Modifier.width(4.dp))
                }
                if (onCopy != null) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy output",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (onClear != null) {
                    IconButton(onClick = onClear, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = "Clear output",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KaeruTokens.CodeSurface)
                    .padding(12.dp),
            ) {
                if (content != null) {
                    content()
                } else {
                    Text(
                        text = output.ifBlank { placeholder },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = if (output.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}

/** Cross-app Intent launcher helpers for the Kaeru Suite (supports both ROM and .standalone IDs). */
object KaeruIntents {
    private fun resolvePackage(ctx: Context, basePkg: String): String? = KaeruSuite.resolvePackage(ctx, basePkg)

    /** Send a domain, IP, URL, email, or handle directly into KaeruOSINT. */
    fun openInOsint(ctx: Context, target: String): Boolean {
        val pkg = resolvePackage(ctx, "org.froggerpro.osint") ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage(pkg)
            putExtra(Intent.EXTRA_TEXT, target)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    /** Send a host IP or query into KaeruDolphy (opens LAN/NetTools tab when supported). */
    fun openInDolphy(ctx: Context, targetHost: String): Boolean {
        val pkg = resolvePackage(ctx, "org.froggerpro.dolphy") ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            putExtra("kaeru_target_host", targetHost)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    /** Launch KaeruPrivacyAudit focused on an installed package. */
    fun openInPrivacyAudit(ctx: Context, packageName: String): Boolean {
        val pkg = resolvePackage(ctx, "org.froggerpro.privacyaudit") ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            putExtra("kaeru_audit_target", packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    /** Grant the auditor temporary read access to one APK selected in the file manager. */
    fun openApkInPrivacyAudit(ctx: Context, uri: android.net.Uri): Boolean {
        val pkg = resolvePackage(ctx, "org.froggerpro.privacyaudit") ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = android.content.ClipData.newRawUri("APK", uri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } ?: return false
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }

    /** Launch KaeruFiles focused on a directory path or Vaults tab. */
    fun openInFiles(ctx: Context, path: String? = null, openVaults: Boolean = false): Boolean {
        val pkg = resolvePackage(ctx, "org.froggerpro.files") ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            if (path != null) putExtra("kaeru_open_path", path)
            if (openVaults) putExtra("kaeru_open_vaults", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
    }
}
