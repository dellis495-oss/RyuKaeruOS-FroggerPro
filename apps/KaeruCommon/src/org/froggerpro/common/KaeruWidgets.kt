// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Shared UI Kit, part 2: landing hero with the dot-matrix motif, feature tiles,
// scan pipeline steps, entropy meter, key/value rows and section headers. Strings are passed in
// by the caller so each app keeps its copy in its own strings.xml.
package org.froggerpro.common

import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.BiasAlignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.Image
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Which hero artwork and framing crop a screen displays. */
enum class HeroArt(internal val drawableRes: Int, internal val bias: Float) {
    FACE(R.drawable.kaeru_ronin, -0.92f),
    BLADE(R.drawable.kaeru_ronin, 0.22f),
    STANCE(R.drawable.kaeru_ronin, -0.10f),
    DRAGON(R.drawable.kaeru_dragon_banner, 0f),
}

/**
 * The panel at the top of a screen: what this screen is for, and its main actions. [art] puts the
 * ronin or dragon artwork behind the title; when [art] is null, an optional dot-matrix overlay and
 * radial accent glow give non-photo hero panels tactical depth.
 */
@Composable
fun HeroPanel(
    eyebrow: String,
    title: String,
    body: String,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    art: HeroArt? = null,
    showDotMatrix: Boolean = (art == null),
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val shape = MaterialTheme.shapes.large
    val fadeInto = KaeruTokens.CardSheenBottom
    val borderBrush = remember(accent, art) {
        if (art == null) KaeruTokens.specularBorderBrush(accent.copy(alpha = 0.55f))
        else KaeruTokens.DefaultSpecularBorderBrush
    }
    val topHairlineBrush = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.30f to accent.copy(alpha = 0.72f),
            0.70f to accent.copy(alpha = 0.45f),
            1f to Color.Transparent,
        )
    }
    val titleColor = remember(accent) {
        lerp(accent, KaeruTokens.EmeraldGlow, if (accent == KaeruTokens.Emerald) 0.18f else 0f)
    }
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, borderBrush, shape),
    ) {
        if (art == null) {
            Spacer(
                Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val glow = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.14f), Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.16f),
                            radius = (size.maxDimension * 0.65f).coerceAtLeast(1f),
                        )
                        onDrawBehind { drawRect(glow) }
                    },
            )
            if (showDotMatrix) {
                DotMatrix(color = accent, modifier = Modifier.matchParentSize())
            }
        }
        Column(Modifier.fillMaxWidth()) {
            if (art != null) {
                RoninPicture(art, fadeInto, accent = accent)
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.5.dp)
                        .background(topHairlineBrush),
                )
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (art == null) 16.dp else 2.dp, bottom = 16.dp)) {
                if (eyebrow.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            eyebrow,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                }
                Text(
                    title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 29.sp,
                    color = titleColor,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(body, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp)
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
    }
}

/** The hero artwork with multi-stop atmospheric scrim, obsidian vignette, and subtle rim-light. Decoration only. */
@Composable
fun RoninPicture(
    art: HeroArt,
    into: Color,
    modifier: Modifier = Modifier,
    accent: Color = KaeruTokens.Emerald,
) {
    val sideVignette = remember {
        Brush.horizontalGradient(
            0f to KaeruTokens.Obsidian.copy(alpha = 0.42f),
            0.18f to Color.Transparent,
            0.82f to Color.Transparent,
            1f to KaeruTokens.Obsidian.copy(alpha = 0.42f),
        )
    }
    val verticalScrim = remember(into) {
        Brush.verticalGradient(
            0f to KaeruTokens.Obsidian.copy(alpha = 0.24f),
            0.32f to Color.Transparent,
            0.68f to into.copy(alpha = 0.48f),
            0.90f to into.copy(alpha = 0.90f),
            1f to into,
        )
    }
    val rimLight = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.28f to accent.copy(alpha = 0.48f),
            0.5f to lerp(accent, Color.White, 0.22f).copy(alpha = 0.65f),
            0.72f to accent.copy(alpha = 0.48f),
            1f to Color.Transparent,
        )
    }
    Box(modifier.fillMaxWidth().height(172.dp)) {
        Image(
            painterResource(art.drawableRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = BiasAlignment(0f, art.bias),
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(sideVignette))
        Box(Modifier.fillMaxSize().background(verticalScrim))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .align(Alignment.TopCenter)
                .background(rimLight),
        )
    }
}

/** Faint dot grid that fades out toward the left, cached per-size for 120 Hz scrolling. */
@Composable
fun DotMatrix(color: Color = KaeruTokens.Emerald, modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier.drawWithCache {
            val step = 11.dp.toPx()
            val dot = 2.2.dp.toPx()
            val bottom = size.height
            val columns = mutableListOf<Pair<List<Offset>, Color>>()
            var x = step / 2f
            while (x < size.width) {
                val fade = (x / size.width).coerceIn(0f, 1f)
                val pts = mutableListOf<Offset>()
                var y = step / 2f
                while (y < bottom) {
                    pts.add(Offset(x, y))
                    y += step
                }
                if (pts.isNotEmpty()) {
                    columns.add(pts to color.copy(alpha = 0.10f * fade * fade))
                }
                x += step
            }
            onDrawBehind {
                for ((pts, col) in columns) {
                    drawPoints(pts, PointMode.Points, col, strokeWidth = dot, cap = StrokeCap.Round)
                }
            }
        },
    )
}

/** Tappable capability tile for landing grids: obsidian sheen, tinted icon well, title, subtitle, chevron. */
@Composable
fun FeatureTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    val iconShape = remember { RoundedCornerShape(11.dp) }
    val topHairline = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.4f to accent.copy(alpha = 0.28f),
            1f to Color.Transparent,
        )
    }
    val iconWellBrush = remember(accent) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.08f)))
    }
    val iconBorderColor = remember(accent) { accent.copy(alpha = 0.30f) }
    val m = if (onClick != null) modifier.clip(shape).clickable(role = Role.Button, onClick = onClick) else modifier
    Box(
        modifier = m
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
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(iconShape)
                    .background(iconWellBrush)
                    .border(1.dp, iconBorderColor, iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp,
                )
            }
            if (onClick != null) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Modern list-row action item with tinted leading icon badge, title, optional subtitle, and chevron. */
@Composable
fun ActionTileRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    accent: Color = KaeruTokens.Emerald,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    val iconShape = remember { RoundedCornerShape(10.dp) }
    val iconWellBrush = remember(accent, enabled) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (enabled) 0.20f else 0.08f),
                accent.copy(alpha = if (enabled) 0.08f else 0.04f),
            ),
        )
    }
    val iconBorderColor = remember(accent, enabled) { accent.copy(alpha = if (enabled) 0.28f else 0.10f) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(iconShape)
                .background(iconWellBrush)
                .border(1.dp, iconBorderColor, iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.8f else 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Section title with an optional count badge and trailing actions. */
@Composable
fun SectionHeader(
    title: String,
    count: Int? = null,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            StatusPill("$count", accent)
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** Key over value; optional copy button for values worth pasting. */
@Composable
fun KvRow(
    key: String,
    value: String,
    valueColor: Color = Color.Unspecified,
    onCopy: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(key, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(1.dp))
            Text(
                value,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                color = if (valueColor == Color.Unspecified) MaterialTheme.colorScheme.onSurface else valueColor,
            )
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy $key", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

enum class StepState { PENDING, RUNNING, DONE, FAILED }

data class ScanStep(val label: String, val state: StepState)

/**
 * Row of step chips for a multi-source scan, so the user sees which source is still running
 * and which failed instead of one anonymous progress bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanPipeline(steps: List<ScanStep>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        steps.forEach { step ->
            val color = when (step.state) {
                StepState.PENDING -> KaeruTokens.SlateMuted
                StepState.RUNNING -> KaeruTokens.Cyan
                StepState.DONE -> KaeruTokens.Emerald
                StepState.FAILED -> KaeruTokens.Crimson
            }
            val tint by animateColorAsState(color, label = "stepTint")
            Row(
                Modifier
                    .semantics(mergeDescendants = true) {
                        stateDescription = when (step.state) {
                            StepState.PENDING -> "Waiting"
                            StepState.RUNNING -> "Running"
                            StepState.DONE -> "Done"
                            StepState.FAILED -> "Failed"
                        }
                    }
                    .clip(RoundedCornerShape(999.dp))
                    .background(tint.copy(alpha = 0.12f))
                    .border(1.dp, tint.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (step.state) {
                    StepState.DONE -> Icon(Icons.Filled.Check, null, tint = tint, modifier = Modifier.size(12.dp))
                    StepState.FAILED -> Icon(Icons.Filled.Close, null, tint = tint, modifier = Modifier.size(12.dp))
                    StepState.RUNNING -> PulsingDot(tint)
                    StepState.PENDING -> Box(
                        Modifier.size(8.dp).clip(CircleShape).border(1.dp, tint, CircleShape),
                    )
                }
                Spacer(Modifier.width(5.dp))
                Text(step.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = tint)
            }
        }
    }
}

/** Animates only while it is on screen, so an idle pipeline never redraws. */
@Composable
private fun PulsingDot(tint: Color) {
    val staticMode = LocalInspectionMode.current
    val alpha = if (staticMode) 0.85f else {
        val pulse = rememberInfiniteTransition(label = "pipelinePulse")
        val a by pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "pulseAlpha",
        )
        a
    }
    Box(Modifier.size(8.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(tint))
}

/** Strength tier 0..4 for an entropy estimate in bits (NIST/zxcvbn-style rough bands). */
fun entropyTier(bits: Double): Int = when {
    bits < 40 -> 0
    bits < 60 -> 1
    bits < 80 -> 2
    bits < 110 -> 3
    else -> 4
}

/**
 * Five-segment entropy meter with an animated fill and a caller-supplied tier label
 * (e.g. "Strong · 128 bits").
 */
@Composable
fun StrengthMeter(bits: Double, label: String, modifier: Modifier = Modifier) {
    val tier = entropyTier(bits)
    val color = when (tier) {
        0 -> KaeruTokens.Crimson
        1 -> KaeruTokens.Amber
        2 -> KaeruTokens.Cyan
        else -> KaeruTokens.Emerald
    }
    val fill by animateFloatAsState((tier + 1) / 5f, tween(450), label = "strengthFill")
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val border = KaeruTokens.BorderSubtle
    Column(modifier.fillMaxWidth()) {
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .drawWithCache {
                    val gap = 4.dp.toPx()
                    val segW = (size.width - gap * 4) / 5f
                    val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    val padY = 1.dp.toPx()
                    val glowColor = color.copy(alpha = 0.24f)
                    val fillBrush = Brush.verticalGradient(listOf(lerp(color, Color.White, 0.22f), color))
                    val borderStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8.dp.toPx())
                    val xs = FloatArray(5) { i -> i * (segW + gap) }
                    onDrawBehind {
                        for (i in 0 until 5) {
                            val x = xs[i]
                            val on = (i + 1) / 5f <= fill + 0.001f
                            if (on) {
                                drawRoundRect(
                                    color = glowColor,
                                    topLeft = Offset(x, -padY),
                                    size = Size(segW, size.height + padY * 2f),
                                    cornerRadius = r,
                                )
                                drawRoundRect(
                                    brush = fillBrush,
                                    topLeft = Offset(x, 0f),
                                    size = Size(segW, size.height),
                                    cornerRadius = r,
                                )
                            } else {
                                drawRoundRect(color = track, topLeft = Offset(x, 0f), size = Size(segW, size.height), cornerRadius = r)
                                drawRoundRect(
                                    color = border,
                                    topLeft = Offset(x, 0f),
                                    size = Size(segW, size.height),
                                    cornerRadius = r,
                                    style = borderStroke,
                                )
                            }
                        }
                    }
                },
        )
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = color)
    }
}

/**
 * Compact grid action tile with tinted icon badge, title, optional subtitle, and optional badge pill.
 * Ideal for 2- or 3-column command grids and hardware control pads.
 */
@Composable
fun VisualActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    accent: Color = KaeruTokens.Emerald,
    badge: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    val lowBg = MaterialTheme.colorScheme.surfaceContainerLow
    val borderBrush = remember(accent, enabled, badge) {
        if (enabled && !badge.isNullOrBlank()) KaeruTokens.specularBorderBrush(accent.copy(alpha = 0.40f))
        else KaeruTokens.DefaultSpecularBorderBrush
    }
    val clickableMod = if (onClick != null) {
        modifier.clip(shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        modifier
    }
    Box(
        modifier = clickableMod
            .clip(shape)
            .then(
                if (enabled) Modifier.background(KaeruTokens.CardSheenBrush)
                else Modifier.background(lowBg),
            )
            .border(1.dp, borderBrush, shape),
    ) {
        if (enabled) {
            Spacer(
                Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val glow = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.09f), Color.Transparent),
                            center = Offset(size.width * 0.20f, size.height * 0.20f),
                            radius = (size.maxDimension * 0.85f).coerceAtLeast(1f),
                        )
                        onDrawBehind { drawRect(glow) }
                    },
            )
        }
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = if (enabled) 0.14f else 0.06f))
                        .border(1.dp, accent.copy(alpha = if (enabled) 0.28f else 0.10f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (!badge.isNullOrBlank()) {
                    StatusPill(badge, if (enabled) accent else KaeruTokens.SlateMuted)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 14.sp,
                )
            }
        }
    }
}

/**
 * Animated horizontal gauge row combining a leading icon badge, label, value pill,
 * optional subtitle, and smooth rounded progress track.
 */
@Composable
fun GaugeProgressRow(
    label: String,
    progress: Float,
    valueText: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    accent: Color = KaeruTokens.Emerald,
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 550),
        label = "gaugeProgress",
    )
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(valueText, accent)
        }
        Spacer(Modifier.height(6.dp))
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .border(0.75.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                .semantics { contentDescription = "$label: $valueText" }
                .drawWithCache {
                    val r = CornerRadius(size.height / 2f, size.height / 2f)
                    val glowColor = accent.copy(alpha = 0.28f)
                    val fillBrush = Brush.horizontalGradient(
                        listOf(lerp(accent, Color.Black, 0.14f), accent, lerp(accent, Color.White, 0.24f)),
                        startX = 0f,
                        endX = size.width.coerceAtLeast(1f),
                    )
                    onDrawBehind {
                        drawRoundRect(color = track, size = size, cornerRadius = r)
                        val fillW = (size.width * animated).coerceAtLeast(if (animated > 0f) size.height else 0f)
                        if (fillW > 0f) {
                            val fillSize = Size(fillW, size.height)
                            drawRoundRect(color = glowColor, size = fillSize, cornerRadius = r)
                            drawRoundRect(brush = fillBrush, size = fillSize, cornerRadius = r)
                        }
                    }
                },
        )
    }
}
