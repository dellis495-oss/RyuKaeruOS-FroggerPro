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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Obsidian and Emerald dark scheme, the colours of Ryu Recovery. Red is for erasing and danger only. Shared across all Ryū KaeruOS apps,
 * aligned with the Linux GTK4 stylesheet (`ryukaeru-gtk4.css`) and Android Settings/SystemUI overlays.
 * The apps are dark-only by design; use this scheme in every app, including RyuHeart.
 */
val KaeruColors = darkColorScheme(
    primary = Color(0xFF16B870),
    onPrimary = Color(0xFF040E09),
    primaryContainer = Color(0xFF0F3524),
    onPrimaryContainer = Color(0xFF8FE8BD),
    secondary = Color(0xFF9FD8BE),
    onSecondary = Color(0xFF06170F),
    secondaryContainer = Color(0xFF1B2A24),
    onSecondaryContainer = Color(0xFFD5F3E5),
    tertiary = Color(0xFFF0524F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF3A1416),
    onTertiaryContainer = Color(0xFFFFDAD6),
    background = Color(0xFF08080B),
    onBackground = Color(0xFFF0F3F1),
    surface = Color(0xFF08080B),
    onSurface = Color(0xFFF0F3F1),
    surfaceVariant = Color(0xFF1C1C24),
    onSurfaceVariant = Color(0xFFA0A9A6),
    surfaceContainerLowest = Color(0xFF050507),
    surfaceContainerLow = Color(0xFF0D0D11),
    surfaceContainer = Color(0xFF14141A),
    surfaceContainerHigh = Color(0xFF1C1C24),
    surfaceContainerHighest = Color(0xFF252630),
    outline = Color(0xFF4A4D5A),
    outlineVariant = Color(0xFF2A2B36),
    error = Color(0xFFF0524F),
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
    onSurfaceVariant = Color(0xFFB3BCB9),
)

/** Barlow, the lettering of Ryu Recovery. Two weights: Medium for text, Bold for titles. */
val KaeruFont = FontFamily(Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_bold, FontWeight.Bold))

/** Material sizes in Barlow with firm titles, so headings stand out on the dark surfaces. */
val KaeruTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = KaeruFont),
        displayMedium = displayMedium.copy(fontFamily = KaeruFont),
        displaySmall = displaySmall.copy(fontFamily = KaeruFont),
        headlineLarge = headlineLarge.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
        bodyLarge = bodyLarge.copy(fontFamily = KaeruFont, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontFamily = KaeruFont, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(fontFamily = KaeruFont, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
        labelMedium = labelMedium.copy(fontFamily = KaeruFont, letterSpacing = 0.sp),
        labelSmall = labelSmall.copy(fontFamily = KaeruFont, letterSpacing = 0.sp),
        headlineSmall = headlineSmall.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
        titleSmall = titleSmall.copy(fontFamily = KaeruFont, fontWeight = FontWeight.Bold),
    )
}

/** Corner sizes shared by cards, chips, buttons and dialogs. */
val KaeruShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

/** The one theme every Kaeru app wraps its content in. */
@Composable
fun KaeruTheme(colorScheme: ColorScheme = KaeruColors, content: @Composable () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val uri = remember(ctx) {
        val host = if (ctx.packageName.endsWith(".standalone")) "org.froggerpro.ryuheart.standalone" else "org.froggerpro.ryuheart"
        android.net.Uri.parse("content://$host.appearance/style")
    }
    val style = androidx.compose.runtime.produceState("", ctx) {
        val signal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val observer = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { signal.trySend(Unit) }
        }
        runCatching { ctx.contentResolver.registerContentObserver(uri, false, observer) }
        signal.trySend(Unit)
        try {
            for (event in signal) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.query(uri, null, null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else ""
                        }
                    }.getOrNull().orEmpty()
                }
            }
        } finally {
            ctx.contentResolver.unregisterContentObserver(observer)
            signal.close()
        }
    }.value
    val palette = when (style.substringBefore('|')) {
        "Sky" -> colorScheme.copy(primary = Color(0xFF82D6FF), onPrimary = Color.Black)
        "Amber" -> colorScheme.copy(primary = Color(0xFFFFCB78), onPrimary = Color.Black)
        "Wallpaper" -> if (android.os.Build.VERSION.SDK_INT >= 31)
            androidx.compose.material3.dynamicDarkColorScheme(ctx) else colorScheme
        else -> colorScheme
    }
    val colors = if ("|black|" in style) palette.copy(background = Color.Black, surface = Color.Black) else palette
    val type = remember(style) {
        when (style.substringAfterLast('|')) {
            "System" -> Typography()
            "Mono" -> KaeruTypography.copy(
                bodyLarge = KaeruTypography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                bodyMedium = KaeruTypography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                bodySmall = KaeruTypography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            else -> KaeruTypography
        }
    }
    MaterialTheme(colorScheme = colors, shapes = KaeruShapes, typography = type, content = content)
}

/** Titled card for one section, with an optional icon well and a slot at the end of the title row. */
@Composable
fun SectionCard(
    title: String,
    icon: ImageVector? = null,
    accent: Color = KaeruTokens.Emerald,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val hairlineBrush = remember(accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.28f to accent.copy(alpha = 0.28f),
            0.72f to KaeruTokens.SpecularHighlight,
            1f to Color.Transparent,
        )
    }
    val iconWellBrush = remember(accent) {
        Brush.verticalGradient(
            listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.08f)),
        )
    }
    val iconBorderColor = remember(accent) { accent.copy(alpha = 0.30f) }
    val iconShape = remember { RoundedCornerShape(9.dp) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(hairlineBrush),
        )
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(iconShape)
                            .background(iconWellBrush)
                            .border(1.dp, iconBorderColor, iconShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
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
