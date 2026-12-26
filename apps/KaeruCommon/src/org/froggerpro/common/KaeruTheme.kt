// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS shared theme and building blocks.
package org.froggerpro.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Obsidian + Slate + Emerald + Dragon Crimson dark scheme shared across all Ryū KaeruOS apps,
 * aligned with the Linux GTK4 stylesheet (`ryukaeru-gtk4.css`) and Android Settings/SystemUI overlays.
 * The apps are dark-only by design; use this scheme in every app, including RyuHeart.
 */
val KaeruColors = darkColorScheme(
    primary = Color(0xFF3DDC84),
    onPrimary = Color(0xFF041D10),
    primaryContainer = Color(0xFF143524),
    onPrimaryContainer = Color(0xFFA7F7C8),
    secondary = Color(0xFF8AB4F8),
    onSecondary = Color(0xFF081B33),
    secondaryContainer = Color(0xFF182A42),
    onSecondaryContainer = Color(0xFFD0E4FF),
    tertiary = Color(0xFFE83B30),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF3A1416),
    onTertiaryContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0A0F14),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0A0F14),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF161F2A),
    onSurfaceVariant = Color(0xFF8C9BAE),
    surfaceContainerLowest = Color(0xFF070B0F),
    surfaceContainerLow = Color(0xFF0E141C),
    surfaceContainer = Color(0xFF121A24),
    surfaceContainerHigh = Color(0xFF161F2A),
    surfaceContainerHighest = Color(0xFF1D2836),
    outline = Color(0xFF3B4D61),
    outlineVariant = Color(0xFF1F2D3E),
    error = Color(0xFFE83B30),
    onError = Color.White,
    errorContainer = Color(0xFF3A1416),
    onErrorContainer = Color(0xFFFFDAD6),
)

/**
 * [KaeruColors] with a lighter red and grey for screens that set small text in them. The suite's
 * red is slightly too dark for text on these surfaces (4.4:1).
 */
val KaeruReadableColors = KaeruColors.copy(
    error = Color(0xFFFF7A70),
    onError = Color(0xFF3A0A08),
    tertiary = Color(0xFFFF7A70),
    onTertiary = Color(0xFF3A0A08),
    onSurfaceVariant = Color(0xFFA3B1C2),
)

/** Material sizes with firmer titles, so headings stand out on the dark surfaces. */
val KaeruTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Corner sizes shared by cards, chips, buttons and dialogs. */
val KaeruShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** The one theme every Kaeru app wraps its content in. */
@Composable
fun KaeruTheme(colorScheme: ColorScheme = KaeruColors, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorScheme, shapes = KaeruShapes, typography = KaeruTypography, content = content)
}

/** Titled Obsidian card used for result sections, with optional icon badge, accent tint, and trailing header slot. */
@Composable
fun SectionCard(
    title: String,
    icon: ImageVector? = null,
    accent: Color = KaeruTokens.Emerald,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (accent == KaeruTokens.Emerald) KaeruTokens.BorderSubtle else accent.copy(alpha = 0.28f),
        ),
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.06f), Color.Transparent, Color.Transparent),
                    ),
                )
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.14f))
                            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(9.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(width = 3.dp, height = 14.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(accent),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
