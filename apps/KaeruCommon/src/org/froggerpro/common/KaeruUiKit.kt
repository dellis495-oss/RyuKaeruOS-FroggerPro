// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Shared UI Kit: data visualizations (ScoreRing, SpectrumChart, PolarRadarPlot,
// SparklineChart, SegmentedBar, SignalBars), dashboard cards, pills, and cross-app Suite intents.
package org.froggerpro.common

import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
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
    val Obsidian = Color(0xFF08080B)
    val NavBarSurface = Color(0xFF0D0D11)
    val Surface = Color(0xFF14141A)
    val CardSheenTop = Color(0xFF191922)
    val CardSheenBottom = Color(0xFF121218)
    val CodeSurface = Color(0xFF050507)
    val ActivePill = Color(0xFF0F3524)
    val Emerald = Color(0xFF16B870)
    val EmeraldGlow = Color(0xFF2CE896)
    /** Second green, for things that must differ from [Emerald] without meaning anything else. */
    val Cyan = Color(0xFF9FD8BE)
    val Amber = Color(0xFFF59E0B)
    val Crimson = Color(0xFFF0524F)
    /** Neutral light grey, the third shade in charts and lists. */
    val Violet = Color(0xFFC6CDCA)
    val TextPrimary = Color(0xFFF0F3F1)
    val TextSecondary = Color(0xFFA0A9A6)
    val TextMuted = Color(0xFF6E7774)
    val SlateMuted = Color(0xFFA0A9A6)
    val SurfaceElevated = Color(0xFF1C1C24)
    val SurfaceHighest = Color(0xFF252630)
    val BorderSubtle = Color(0xFF2A2B36)
    /** Crisp specular top edge highlight: rgba(255,255,255,0.08). */
    val SpecularHighlight = Color(0x14FFFFFF)

    /** Cached layered obsidian vertical sheen for cards and tiles (#191922 -> #121218). */
    val CardSheenBrush: Brush = Brush.verticalGradient(listOf(CardSheenTop, CardSheenBottom))

    /** Cached default vertical specular-top border brush. */
    val DefaultSpecularBorderBrush: Brush = Brush.verticalGradient(
        0f to SpecularHighlight,
        0.45f to BorderSubtle,
        1f to BorderSubtle.copy(alpha = 0.85f),
    )

    /** Cached top bar vertical backdrop sheen. */
    val TopBarBgBrush: Brush = Brush.verticalGradient(
        listOf(Obsidian, Color(0xFF0A0C0E), Obsidian),
    )

    /** Cached console header bar gradient. */
    val ConsoleHeaderBrush: Brush = Brush.verticalGradient(
        listOf(Color(0xFF1F1F29), Color(0xFF16161E)),
    )

    /** Cached radial emerald halo brush for empty-state badges. */
    val EmptyHaloBrush: Brush = Brush.radialGradient(
        listOf(Emerald.copy(alpha = 0.24f), Emerald.copy(alpha = 0.06f)),
    )

    /** Layered obsidian vertical sheen for cards and tiles (#191922 -> #121218). */
    fun cardSheenBrush(): Brush = CardSheenBrush

    /** Vertical border brush combining a specular top highlight with the obsidian edge. */
    fun specularBorderBrush(accent: Color? = null): Brush = if (accent != null) {
        Brush.verticalGradient(
            0f to accent.copy(alpha = 0.62f),
            0.35f to accent.copy(alpha = 0.34f),
            1f to BorderSubtle,
        )
    } else {
        DefaultSpecularBorderBrush
    }
}

/** App header with tinted obsidian-emerald icon squircle, emerald hairline sheen, optional pulsing live dot, and FLAG_SECURE switch. */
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
    val badgeShape = remember { RoundedCornerShape(11.dp) }
    val topHairline = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.5f to accent.copy(alpha = 0.36f),
            1f to Color.Transparent,
        )
    }
    val bottomHairline = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.25f to accent.copy(alpha = 0.28f),
            0.5f to accent.copy(alpha = 0.50f),
            0.75f to accent.copy(alpha = 0.28f),
            1f to Color.Transparent,
        )
    }
    val badgeBg = remember(accent) {
        Brush.verticalGradient(
            listOf(
                lerp(KaeruTokens.CardSheenTop, accent, 0.20f),
                KaeruTokens.CardSheenBottom,
            ),
        )
    }
    val badgeBorder = remember(accent) {
        Brush.verticalGradient(
            listOf(accent.copy(alpha = 0.55f), accent.copy(alpha = 0.18f)),
        )
    }
    val iconTint = remember(accent) { lerp(accent, KaeruTokens.EmeraldGlow, 0.35f) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(KaeruTokens.TopBarBgBrush),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .align(Alignment.TopCenter)
                .background(topHairline),
        )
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
                        .size(38.dp)
                        .clip(badgeShape)
                        .background(badgeBg)
                        .border(1.dp, badgeBorder, badgeShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title.uppercase(),
                            fontWeight = FontWeight.Bold,
                            fontSize = 23.sp,
                            lineHeight = 25.sp,
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                        )
                        if (liveDot) {
                            Spacer(Modifier.width(7.dp))
                            LiveStatusDot(KaeruTokens.EmeraldGlow)
                        }
                    }
                    Text(
                        subtitle,
                        fontSize = 12.5.sp,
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
                    .background(KaeruTokens.BorderSubtle),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(bottomHairline),
            )
        }
    }
}

@Composable
private fun LiveStatusDot(color: Color) {
    val staticMode = LocalInspectionMode.current
    val haloScale: Float
    val haloAlpha: Float
    if (staticMode) {
        haloScale = 1.35f
        haloAlpha = 0.25f
    } else {
        val pulse = rememberInfiniteTransition(label = "liveDotPulse")
        val s by pulse.animateFloat(
            initialValue = 1f,
            targetValue = 1.9f,
            animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
            label = "haloScale",
        )
        val a by pulse.animateFloat(
            initialValue = 0.55f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
            label = "haloAlpha",
        )
        haloScale = s
        haloAlpha = a
    }
    Spacer(
        modifier = Modifier
            .size(14.dp)
            .drawWithCache {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseR = 3.5.dp.toPx()
                val ringR = 5.dp.toPx()
                val coreR = 3.1.dp.toPx()
                val specR = 1.1.dp.toPx()
                val specOffset = center + Offset(-0.7.dp.toPx(), -0.7.dp.toPx())
                val midColor = color.copy(alpha = 0.28f)
                val specColor = Color.White.copy(alpha = 0.72f)
                onDrawBehind {
                    drawCircle(color.copy(alpha = haloAlpha), radius = baseR * haloScale, center = center)
                    drawCircle(midColor, radius = ringR, center = center)
                    drawCircle(color, radius = coreR, center = center)
                    drawCircle(specColor, radius = specR, center = specOffset)
                }
            },
    )
}

/** Small label for a state, category or severity with smooth color transitions. */
@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val staticMode = LocalInspectionMode.current
    val animatedColor = if (staticMode) color else {
        val c by animateColorAsState(color, animationSpec = tween(220), label = "pillColor")
        c
    }
    val pillShape = remember { RoundedCornerShape(6.dp) }
    val bgBrush = remember(animatedColor) {
        Brush.verticalGradient(
            listOf(animatedColor.copy(alpha = 0.20f), animatedColor.copy(alpha = 0.11f)),
        )
    }
    Box(
        modifier = modifier
            .clip(pillShape)
            .background(bgBrush)
            .border(1.dp, animatedColor.copy(alpha = 0.32f), pillShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = animatedColor,
            fontSize = 11.5.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One number with its name, for dashboards. */
@Composable
fun MetricTile(
    label: String,
    value: String,
    accent: Color = KaeruTokens.Emerald,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = MaterialTheme.shapes.large
    val iconShape = remember { RoundedCornerShape(5.dp) }
    val topHairline = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.45f to accent.copy(alpha = 0.42f),
            1f to Color.Transparent,
        )
    }
    val iconBg = remember(accent) { accent.copy(alpha = 0.14f) }
    val clickableMod = if (onClick != null) modifier.clip(shape).clickable(role = Role.Button, onClick = onClick) else modifier
    Box(
        modifier = clickableMod
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(topHairline),
        )
        Spacer(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    val glow = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.10f), Color.Transparent),
                        center = Offset(size.width * 0.18f, size.height * 0.14f),
                        radius = (size.maxDimension * 0.9f).coerceAtLeast(1f),
                    )
                    onDrawBehind { drawRect(glow) }
                },
        )
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                value,
                fontSize = 20.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(iconShape)
                            .background(iconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(11.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    label,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The suite's card. [accent] outlines it and adds an ambient top glow when it needs attention.
 * [flat] is for long result lists: no box, only a line under each entry, so more fits on the screen.
 */
@Composable
fun KaeruCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    onClick: (() -> Unit)? = null,
    flat: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = if (flat) RoundedCornerShape(0.dp) else MaterialTheme.shapes.large
    val wide = modifier.fillMaxWidth()
    val cardMod = if (onClick != null) wide.clip(shape).clickable(role = Role.Button, onClick = onClick) else wide
    if (flat) {
        Column(cardMod) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                if (accent != null) Box(Modifier.width(3.dp).fillMaxHeight().padding(vertical = 10.dp).background(accent))
                Column(Modifier.weight(1f).padding(horizontal = if (accent != null) 11.dp else 4.dp, vertical = 12.dp), content = content)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        }
        return
    }
    val borderBrush = remember(accent) { KaeruTokens.specularBorderBrush(accent) }
    val ambientGlow = remember(accent) {
        accent?.let {
            Brush.verticalGradient(0f to it.copy(alpha = 0.09f), 0.42f to Color.Transparent)
        }
    }
    val topHairline = remember(accent) {
        accent?.let {
            Brush.horizontalGradient(
                0f to Color.Transparent,
                0.35f to it.copy(alpha = 0.72f),
                0.65f to it.copy(alpha = 0.48f),
                1f to Color.Transparent,
            )
        }
    }
    Box(
        modifier = cardMod
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, borderBrush, shape),
    ) {
        if (ambientGlow != null && topHairline != null) {
            Box(Modifier.matchParentSize().background(ambientGlow))
            Box(Modifier.fillMaxWidth().height(1.dp).background(topHairline))
        }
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
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(KaeruTokens.EmptyHaloBrush)
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.30f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(25.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(12.dp))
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
    val borderColor = KaeruTokens.BorderSubtle
    val brightTip = lerp(color, Color.White, 0.32f)
    val deepBase = lerp(color, Color.Black, 0.24f)
    Box(
        modifier = modifier.size(size).clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp)
                .drawWithCache {
                    val stroke = 9.dp.toPx()
                    val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    val center = Offset(cx, cy)
                    val outerR = this.size.minDimension / 2f
                    val midR = arcSize.width / 2f
                    val ambientBrush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = 0.10f), Color.Transparent),
                        center = center,
                        radius = outerR,
                    )
                    val sweepBrush = Brush.sweepGradient(
                        0.0f to color,
                        0.38f to brightTip,
                        0.68f to deepBase,
                        1.0f to color,
                        center = center,
                    )
                    val trackStyle = Stroke(width = stroke, cap = StrokeCap.Round)
                    val outerGlowStyle = Stroke(width = stroke + 11.dp.toPx(), cap = StrokeCap.Round)
                    val innerGlowStyle = Stroke(width = stroke + 5.dp.toPx(), cap = StrokeCap.Round)
                    val outerGlowColor = color.copy(alpha = 0.10f)
                    val innerGlowColor = color.copy(alpha = 0.24f)
                    val tickOnColor = color.copy(alpha = 0.55f)
                    val tickOffColor = borderColor.copy(alpha = 0.65f)
                    val majorW = 1.4.dp.toPx()
                    val minorW = 0.9.dp.toPx()
                    val tipR = 2.6.dp.toPx()
                    val tipColor = Color.White.copy(alpha = 0.80f)
                    val tickCount = 24
                    val rOut = outerR - 0.5.dp.toPx()
                    val majorLen = 4.5.dp.toPx()
                    val minorLen = 2.2.dp.toPx()
                    val ticks = Array(tickCount + 1) { t ->
                        val deg = 135f + 270f * (t.toFloat() / tickCount)
                        val rad = deg * PI / 180.0
                        val rIn = rOut - (if (t % 6 == 0) majorLen else minorLen)
                        val c = cos(rad).toFloat()
                        val s = sin(rad).toFloat()
                        Triple(
                            Offset(cx + rIn * c, cy + rIn * s),
                            Offset(cx + rOut * c, cy + rOut * s),
                            deg to (if (t % 6 == 0) majorW else minorW),
                        )
                    }
                    onDrawBehind {
                        drawCircle(brush = ambientBrush, radius = outerR, center = center)
                        val sweep = 270f * animatedFraction
                        val activeEndDeg = 135f + sweep
                        for ((start, end, meta) in ticks) {
                            drawLine(
                                color = if (meta.first <= activeEndDeg) tickOnColor else tickOffColor,
                                start = start,
                                end = end,
                                strokeWidth = meta.second,
                            )
                        }
                        drawArc(
                            color = track,
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = trackStyle,
                        )
                        if (animatedFraction > 0.005f) {
                            drawArc(
                                color = outerGlowColor,
                                startAngle = 135f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = outerGlowStyle,
                            )
                            drawArc(
                                color = innerGlowColor,
                                startAngle = 135f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = innerGlowStyle,
                            )
                            drawArc(
                                brush = sweepBrush,
                                startAngle = 135f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = trackStyle,
                            )
                            val tipRad = activeEndDeg * PI / 180.0
                            val tipOffset = Offset(cx + (midR * cos(tipRad)).toFloat(), cy + (midR * sin(tipRad)).toFloat())
                            drawCircle(tipColor, radius = tipR, center = tipOffset)
                        }
                    }
                },
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$score",
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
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

/** 4-bar visual RSSI signal strength indicator with subtle emerald gradient glow. */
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
    val activeTop = lerp(activeColor, Color.White, 0.25f)
    val idle = MaterialTheme.colorScheme.outlineVariant
    Spacer(
        modifier = modifier
            .semantics { contentDescription = "Signal $level of 4, $rssiDbm dBm" }
            .drawWithCache {
                val barCount = 4
                val gap = 2.dp.toPx()
                val pad = 0.8.dp.toPx()
                val barW = (size.width - gap * (barCount - 1)) / barCount
                val glowColor = activeColor.copy(alpha = 0.22f)
                val glowR = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                val barR = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                val bars = Array(barCount) { i ->
                    val frac = (i + 1).toFloat() / barCount
                    val barH = size.height * (0.28f + 0.72f * frac)
                    val x = i * (barW + gap)
                    val y = size.height - barH
                    Triple(
                        Offset(x, y),
                        Size(barW, barH),
                        Brush.verticalGradient(listOf(activeTop, activeColor), startY = y, endY = y + barH),
                    )
                }
                onDrawBehind {
                    for (i in 0 until barCount) {
                        val (tl, sz, brush) = bars[i]
                        if (i < level) {
                            drawRoundRect(
                                color = glowColor,
                                topLeft = Offset(tl.x - pad, tl.y - pad),
                                size = Size(sz.width + pad * 2f, sz.height + pad * 2f),
                                cornerRadius = glowR,
                            )
                            drawRoundRect(brush = brush, topLeft = tl, size = sz, cornerRadius = barR)
                        } else {
                            drawRoundRect(color = idle, topLeft = tl, size = sz, cornerRadius = barR)
                        }
                    }
                }
            },
    )
}

/** Smooth filled-area sparkline chart with soft outer glow and specular live endpoint dot. */
@Composable
fun SparklineChart(
    values: List<Float>,
    color: Color = KaeruTokens.Emerald,
    minVal: Float = -100f,
    maxVal: Float = -25f,
    modifier: Modifier = Modifier.fillMaxWidth().height(64.dp),
    description: String? = null,
) {
    val gridColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val spoken = description ?: ChartText.series(values)
    Spacer(
        modifier = modifier
            .semantics { contentDescription = spoken }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val vPad = 10.dp.toPx()
                val bPad = 5.dp.toPx()
                val range = (maxVal - minVal).coerceAtLeast(1f)
                val pts = values.mapIndexed { idx, v ->
                    val x = if (values.size == 1) w / 2f else idx.toFloat() / (values.size - 1) * w
                    val norm = ((v - minVal) / range).coerceIn(0f, 1f)
                    Offset(x, h - norm * (h - vPad) - bPad)
                }
                val fillPath = if (pts.size >= 2) Path().apply {
                    moveTo(pts.first().x, h)
                    pts.forEach { lineTo(it.x, it.y) }
                    lineTo(pts.last().x, h)
                    close()
                } else null
                val linePath = if (pts.size >= 2) Path().apply {
                    moveTo(pts.first().x, pts.first().y)
                    pts.drop(1).forEach { lineTo(it.x, it.y) }
                } else null
                val fillBrush = Brush.verticalGradient(
                    0f to color.copy(alpha = 0.36f),
                    0.55f to color.copy(alpha = 0.12f),
                    1f to Color.Transparent,
                )
                val glowStroke = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round)
                val mainStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                val glowColor = color.copy(alpha = 0.24f)
                val lineColor = lerp(color, Color.White, 0.14f)
                val dotOuterR = 9.dp.toPx()
                val dotMidR = 5.2.dp.toPx()
                val dotCoreR = 3.2.dp.toPx()
                val dotSpecR = 1.25.dp.toPx()
                val dotOuterC = color.copy(alpha = 0.18f)
                val dotMidC = color.copy(alpha = 0.42f)
                val dotSpecC = Color.White.copy(alpha = 0.85f)
                onDrawBehind {
                    for (g in 1..3) {
                        val gy = h * g / 4f
                        drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    }
                    if (pts.isEmpty()) return@onDrawBehind
                    if (fillPath != null && linePath != null) {
                        drawPath(path = fillPath, brush = fillBrush)
                        drawPath(linePath, color = glowColor, style = glowStroke)
                        drawPath(linePath, color = lineColor, style = mainStroke)
                    }
                    val last = pts.last()
                    drawCircle(dotOuterC, radius = dotOuterR, center = last)
                    drawCircle(dotMidC, radius = dotMidR, center = last)
                    drawCircle(color, radius = dotCoreR, center = last)
                    drawCircle(dotSpecC, radius = dotSpecR, center = last)
                }
            },
    )
}

data class BarSegment(
    val label: String,
    val value: Float,
    val color: Color,
    val displayValue: String = "",
)

/** Horizontal proportional stacked bar with specular segment sheen and compact color-coded legend. */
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
        val visibleSegments = remember(segments) { segments.filter { it.value > 0f } }
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                // The legend already reads the same values out.
                .then(if (showLegend) Modifier else Modifier.semantics { contentDescription = spoken })
                .drawWithCache {
                    val gap = 1.8.dp.toPx()
                    val minW = 2.dp.toPx()
                    val sheenH = 1.dp.toPx()
                    val sheenColor = Color.White.copy(alpha = 0.24f)
                    var x = 0f
                    val rects = visibleSegments.map { seg ->
                        val segW = ((seg.value / total) * size.width - gap).coerceAtLeast(minW)
                        val brush = Brush.verticalGradient(
                            listOf(lerp(seg.color, Color.White, 0.22f), seg.color),
                            startY = 0f,
                            endY = size.height,
                        )
                        val item = Triple(Offset(x, 0f), Size(segW, size.height), brush)
                        x += segW + gap
                        item
                    }
                    onDrawBehind {
                        for ((tl, sz, brush) in rects) {
                            drawRect(brush = brush, topLeft = tl, size = sz)
                            drawRect(color = sheenColor, topLeft = tl, size = Size(sz.width, sheenH))
                        }
                    }
                },
        )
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

/** Overlapping Gaussian-style Wi-Fi channel spectrum graph with glowing gradient fills. */
@Composable
fun SpectrumChart(
    peaks: List<SpectrumPeak>,
    minChannel: Float,
    maxChannel: Float,
    modifier: Modifier = Modifier.fillMaxWidth().height(128.dp),
    description: String? = null,
) {
    val gridColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val baseColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.72f)
    val spoken = description ?: ChartText.spectrum(peaks.map { Triple(it.label, it.channel, it.rssiDbm) })
    Spacer(
        modifier = modifier
            .semantics { contentDescription = spoken }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val bottomPad = 14.dp.toPx()
                val topPad = 10.dp.toPx()
                val plotH = h - bottomPad
                val span = (maxChannel - minChannel).coerceAtLeast(1f)
                val steps = 96
                val glowStroke = Stroke(width = 4.6.dp.toPx(), cap = StrokeCap.Round)
                val mainStroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                val apexGlowR = 4.2.dp.toPx()
                val apexCoreR = 1.6.dp.toPx()
                val apexCoreColor = Color.White.copy(alpha = 0.80f)
                val cachedPeaks = peaks.take(18).mapNotNull { peak ->
                    val normHeight = ((peak.rssiDbm + 100f) / 70f).coerceIn(0.08f, 1f)
                    val sigma = peak.halfWidthChannels.coerceAtLeast(1.2f)
                    val fillPath = Path()
                    val strokePath = Path()
                    var started = false
                    var apexOffset: Offset? = null
                    var minApexY = Float.MAX_VALUE
                    for (s in 0..steps) {
                        val ch = minChannel + span * (s.toFloat() / steps)
                        val dx = (ch - peak.channel) / sigma
                        val bell = exp(-0.5 * dx * dx).toFloat()
                        if (bell < 0.015f) continue
                        val x = ((ch - minChannel) / span) * w
                        val y = plotH - bell * normHeight * (plotH - topPad)
                        if (y < minApexY) {
                            minApexY = y
                            apexOffset = Offset(x, y)
                        }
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
                    if (!started) null else {
                        val endCh = (peak.channel + sigma * 2.8f).coerceAtMost(maxChannel)
                        fillPath.lineTo(((endCh - minChannel) / span) * w, plotH)
                        fillPath.close()
                        val fillBrush = Brush.verticalGradient(
                            0f to peak.color.copy(alpha = 0.28f),
                            0.65f to peak.color.copy(alpha = 0.08f),
                            1f to Color.Transparent,
                            startY = 0f,
                            endY = plotH,
                        )
                        Triple(
                            fillPath to fillBrush,
                            strokePath to Pair(peak.color.copy(alpha = 0.26f), lerp(peak.color, Color.White, 0.14f)),
                            apexOffset to peak.color.copy(alpha = 0.30f),
                        )
                    }
                }
                onDrawBehind {
                    for (i in 0..3) {
                        val y = plotH * i / 3f
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    }
                    for ((fill, stroke, apex) in cachedPeaks) {
                        drawPath(fill.first, brush = fill.second)
                        drawPath(stroke.first, color = stroke.second.first, style = glowStroke)
                        drawPath(stroke.first, color = stroke.second.second, style = mainStroke)
                        apex.first?.let { pt ->
                            drawCircle(apex.second, radius = apexGlowR, center = pt)
                            drawCircle(apexCoreColor, radius = apexCoreR, center = pt)
                        }
                    }
                    drawLine(baseColor, Offset(0f, plotH), Offset(w, plotH), strokeWidth = 1.5f)
                }
            },
    )
}

data class RadarBlip(
    val id: String,
    val angleDeg: Float, // 0 = North/top, clockwise
    val radiusFraction: Float, // 0 = center, 1 = outer ring
    val color: Color,
    val emphasized: Boolean = false,
)

/** Concentric polar radar / GNSS sky-plot Canvas with radial degree ticks, cardinal markers, and glowing blips. */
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
    Spacer(
        modifier = modifier
            .semantics { contentDescription = spoken }
            .drawWithCache {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val center = Offset(cx, cy)
                val maxR = size.minDimension / 2f - 10.dp.toPx()
                val discBrush = Brush.radialGradient(
                    0f to sweepColor.copy(alpha = 0.14f),
                    0.55f to sweepColor.copy(alpha = 0.04f),
                    1f to discBase,
                    center = center,
                    radius = maxR,
                )
                val cardinalLen = 6.dp.toPx()
                val majorLen = 4.dp.toPx()
                val minorLen = 2.dp.toPx()
                val cardinalExt = 2.5.dp.toPx()
                val cardinalW = 1.6.dp.toPx()
                val minorW = 1.dp.toPx()
                val cardinalColor = sweepColor.copy(alpha = 0.72f)
                val majorColor = ringColor.copy(alpha = 0.90f)
                val minorColor = ringColor.copy(alpha = 0.50f)
                val outerRingColor = sweepColor.copy(alpha = 0.34f)
                val innerRingColor = ringColor.copy(alpha = 0.85f)
                val outerRingStroke = Stroke(width = 1.3.dp.toPx())
                val innerRingStroke = Stroke(width = 1.dp.toPx())
                val crossColor = ringColor.copy(alpha = 0.70f)
                val ticks = (0 until 360 step 10).map { deg ->
                    val rad = (deg - 90f) * PI / 180.0
                    val cardinal = deg % 90 == 0
                    val major = deg % 30 == 0
                    val rStart = maxR - when {
                        cardinal -> cardinalLen
                        major -> majorLen
                        else -> minorLen
                    }
                    val rEnd = maxR + (if (cardinal) cardinalExt else 0f)
                    val c = cos(rad).toFloat()
                    val s = sin(rad).toFloat()
                    Triple(
                        Offset(cx + rStart * c, cy + rStart * s) to Offset(cx + rEnd * c, cy + rEnd * s),
                        if (cardinal) cardinalColor else if (major) majorColor else minorColor,
                        if (cardinal) cardinalW else minorW,
                    )
                }
                val northPath = Path().apply {
                    moveTo(cx, cy - maxR - 7.dp.toPx())
                    lineTo(cx - 3.5.dp.toPx(), cy - maxR - 1.5.dp.toPx())
                    lineTo(cx + 3.5.dp.toPx(), cy - maxR - 1.5.dp.toPx())
                    close()
                }
                val sweepTopLeft = Offset(cx - maxR, cy - maxR)
                val sweepSize = Size(maxR * 2f, maxR * 2f)
                val sweepBeamColor = lerp(sweepColor, Color.White, 0.30f).copy(alpha = 0.85f)
                val sweepBeamW = 1.8.dp.toPx()
                val fanSteps = 6
                val fanColors = Array(fanSteps) { f -> sweepColor.copy(alpha = 0.03f + 0.035f * (fanSteps - f)) }
                val empDotR = 5.5.dp.toPx()
                val normDotR = 3.8.dp.toPx()
                val specEmp = Color.White.copy(alpha = 0.90f)
                val specNorm = Color.White.copy(alpha = 0.55f)
                onDrawBehind {
                    drawCircle(brush = discBrush, radius = maxR, center = center)
                    for ((seg, col, w) in ticks) {
                        drawLine(color = col, start = seg.first, end = seg.second, strokeWidth = w)
                    }
                    for (i in 1..rings) {
                        val isOuter = i == rings
                        drawCircle(
                            color = if (isOuter) outerRingColor else innerRingColor,
                            radius = maxR * i / rings,
                            center = center,
                            style = if (isOuter) outerRingStroke else innerRingStroke,
                        )
                    }
                    drawLine(crossColor, Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1f)
                    drawLine(crossColor, Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1f)
                    drawPath(northPath, color = sweepColor)
                    if (sweepAngleDeg != null) {
                        for (f in 0 until fanSteps) {
                            drawArc(
                                color = fanColors[f],
                                startAngle = sweepAngleDeg - 90f - 7f * (f + 1),
                                sweepAngle = 7.5f,
                                useCenter = true,
                                topLeft = sweepTopLeft,
                                size = sweepSize,
                            )
                        }
                        val rad = (sweepAngleDeg - 90f) * PI / 180.0
                        drawLine(
                            color = sweepBeamColor,
                            start = center,
                            end = Offset(cx + (maxR * cos(rad)).toFloat(), cy + (maxR * sin(rad)).toFloat()),
                            strokeWidth = sweepBeamW,
                            cap = StrokeCap.Round,
                        )
                    }
                    blips.forEach { blip ->
                        val rad = (blip.angleDeg - 90f) * PI / 180.0
                        val r = maxR * blip.radiusFraction.coerceIn(0.05f, 0.96f)
                        val pt = Offset(cx + (r * cos(rad)).toFloat(), cy + (r * sin(rad)).toFloat())
                        val dotR = if (blip.emphasized) empDotR else normDotR
                        drawCircle(blip.color.copy(alpha = 0.14f), radius = dotR * 2.8f, center = pt)
                        drawCircle(blip.color.copy(alpha = 0.32f), radius = dotR * 1.8f, center = pt)
                        drawCircle(blip.color, radius = dotR, center = pt)
                        drawCircle(if (blip.emphasized) specEmp else specNorm, radius = dotR * 0.38f, center = pt)
                    }
                }
            },
    )
}

/** Item specification for [KaeruNavBar]. */
data class KaeruNavItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badgeCount: Int = 0,
)

/** Bottom navigation bar: obsidian deck with emerald hairline accent divider and luminous active capsule. */
@Composable
fun KaeruNavBar(
    items: List<KaeruNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    accent: Color = KaeruTokens.Emerald,
    indicatorColor: Color = accent,
    modifier: Modifier = Modifier,
) {
    val staticMode = LocalInspectionMode.current
    val dividerBrush = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.28f to accent.copy(alpha = 0.32f),
            0.5f to accent.copy(alpha = 0.62f),
            0.72f to accent.copy(alpha = 0.32f),
            1f to Color.Transparent,
        )
    }
    val selectedTextColor = remember(accent) { lerp(accent, KaeruTokens.EmeraldGlow, 0.25f) }
    val resolvedIndicator = remember(indicatorColor) { lerp(indicatorColor, KaeruTokens.EmeraldGlow, 0.14f) }
    Column(modifier = modifier.fillMaxWidth().background(KaeruTokens.NavBarSurface)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KaeruTokens.BorderSubtle),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerBrush),
        )
        NavigationBar(
            containerColor = KaeruTokens.NavBarSurface,
            tonalElevation = 0.dp,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val iconScale = if (staticMode) {
                    if (selected) 1.06f else 1f
                } else {
                    val s by animateFloatAsState(
                        targetValue = if (selected) 1.06f else 1f,
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        label = "navIconScale",
                    )
                    s
                }
                val itemIndicator = if (staticMode) resolvedIndicator else {
                    val c by animateColorAsState(
                        targetValue = if (selected) resolvedIndicator else Color.Transparent,
                        animationSpec = tween(durationMillis = 200),
                        label = "navIndicator",
                    )
                    c
                }
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(index) },
                    icon = {
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier.graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            },
                        ) {
                            Icon(
                                if (selected) item.selectedIcon else item.icon,
                                contentDescription = item.label,
                            )
                            if (item.badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) MaterialTheme.colorScheme.onPrimary else accent),
                                )
                            }
                        }
                    },
                    label = {
                        Text(
                            item.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                        selectedTextColor = selectedTextColor,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        indicatorColor = itemIndicator,
                    ),
                )
            }
        }
    }
}

/**
 * Structured console/output card with an Obsidian header bar, optional status pill,
 * copy/clear icon actions, and a dark `#050507` code surface.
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
    val shape = remember { RoundedCornerShape(16.dp) }
    val iconShape = remember { RoundedCornerShape(8.dp) }
    val iconBg = remember(accent) { accent.copy(alpha = 0.14f) }
    val iconBorder = remember(accent) { accent.copy(alpha = 0.28f) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KaeruTokens.ConsoleHeaderBrush)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(iconShape)
                        .background(iconBg)
                        .border(1.dp, iconBorder, iconShape),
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
