// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Shared UI Kit, part 2: landing hero with the dot-matrix motif, feature tiles,
// scan pipeline steps, entropy meter, key/value rows and section headers. Strings are passed in
// by the caller so each app keeps its copy in its own strings.xml.
package org.froggerpro.common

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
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

/**
 * Landing panel shown before a tool has results: a layered Obsidian card with a soft accent
 * highlight, pill eyebrow badge, bold title, readable summary, and caller-provided actions/gauges.
 */
@Composable
fun HeroPanel(
    eyebrow: String,
    title: String,
    body: String,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.surfaceContainer,
                        MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ),
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        Column(Modifier.padding(18.dp)) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    eyebrow.uppercase(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    letterSpacing = 0.9.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 26.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                body,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/** Faint dot grid that fades out toward the left, drawn behind hero content. */
@Composable
fun DotMatrix(color: Color = KaeruTokens.Emerald, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val step = 11.dp.toPx()
        val dot = 2.2.dp.toPx()
        val bottom = size.height
        // One draw call per column: every dot in a column has the same fade.
        var x = step / 2f
        while (x < size.width) {
            val fade = (x / size.width).coerceIn(0f, 1f)
            val column = buildList {
                var y = step / 2f
                while (y < bottom) {
                    add(Offset(x, y))
                    y += step
                }
            }
            drawPoints(column, PointMode.Points, color.copy(alpha = 0.10f * fade * fade), strokeWidth = dot, cap = StrokeCap.Round)
            x += step
        }
    }
}

/** Tappable capability tile for landing grids: icon badge, title, subtitle, chevron. */
@Composable
fun FeatureTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    val m = if (onClick != null) modifier.clip(shape).clickable(role = Role.Button, onClick = onClick) else modifier
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = shape,
        modifier = m,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 16.sp,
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
    val shape = RoundedCornerShape(14.dp)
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
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = if (enabled) 0.14f else 0.06f)),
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
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = 12.sp,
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

/** Small-caps section label with an optional count badge and trailing actions. */
@Composable
fun SectionHeader(
    title: String,
    count: Int? = null,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(accent))
        Spacer(Modifier.width(8.dp))
        Text(
            title.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            Text(key, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    val pulse = rememberInfiniteTransition(label = "pipelinePulse")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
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
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val gap = 4.dp.toPx()
            val segW = (size.width - gap * 4) / 5f
            for (i in 0 until 5) {
                val x = i * (segW + gap)
                val on = (i + 1) / 5f <= fill + 0.001f
                drawRoundRect(
                    color = if (on) color else track,
                    topLeft = Offset(x, 0f),
                    size = Size(segW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }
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
    val shape = RoundedCornerShape(16.dp)
    val clickableMod = if (onClick != null) {
        modifier.clip(shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        modifier
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (enabled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            1.dp,
            if (enabled && accent != KaeruTokens.Emerald) accent.copy(alpha = 0.28f) else KaeruTokens.BorderSubtle,
        ),
        shape = shape,
        modifier = clickableMod,
    ) {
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
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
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
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .semantics { contentDescription = "$label: $valueText" },
        ) {
            val r = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = track, size = size, cornerRadius = r)
            val fillW = (size.width * animated).coerceAtLeast(if (animated > 0f) size.height else 0f)
            if (fillW > 0f) {
                drawRoundRect(
                    color = accent.copy(alpha = 0.28f),
                    size = Size(fillW, size.height),
                    cornerRadius = r,
                )
                drawRoundRect(
                    color = accent,
                    size = Size(fillW, size.height),
                    cornerRadius = r,
                )
            }
        }
    }
}
