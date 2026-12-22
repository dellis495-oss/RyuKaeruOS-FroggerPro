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
 * Landing panel shown before a tool has results: a tinted card over a faint dot-matrix field
 * (the Nothing-style motif from the Ryū KaeruOS branding), an eyebrow, a title and a body.
 * [content] goes underneath, typically a row of [StatusPill]s or a [FeatureTile] grid.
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
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.16f), MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainerLow),
                )
            )
            .border(1.dp, accent.copy(alpha = 0.50f), RoundedCornerShape(16.dp)),
    ) {
        DotMatrix(color = accent, modifier = Modifier.matchParentSize())
        Column(Modifier.padding(16.dp)) {
            Text(
                eyebrow.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = accent,
                letterSpacing = 1.5.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 24.sp, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(6.dp))
            Text(body, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 17.sp)
            Spacer(Modifier.height(10.dp))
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

/** Tappable capability tile for landing grids: icon badge, title, one-line hint. */
@Composable
fun FeatureTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color = KaeruTokens.Emerald,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val m = if (onClick != null) modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick) else modifier
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
        shape = RoundedCornerShape(12.dp),
        modifier = m,
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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

/** Key over value, value in monospace; optional copy button for values worth pasting. */
@Composable
fun KvRow(
    key: String,
    value: String,
    valueColor: Color = Color.Unspecified,
    onCopy: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(key, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
            Text(value, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = valueColor)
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
