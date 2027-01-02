// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val CalcEmerald = Color(0xFF16B870)
private val CalcEmeraldGlow = Color(0xFF2CE896)
private val CalcObsidian = Color(0xFF08080B)
private val CalcSurfaceTop = Color(0xFF191922)
private val CalcSurfaceBottom = Color(0xFF121218)
private val CalcKeyTop = Color(0xFF1E1F28)
private val CalcKeyBottom = Color(0xFF14151C)
private val CalcUtilityTop = Color(0xFF242632)
private val CalcUtilityBottom = Color(0xFF1A1B24)
private val CalcOperatorTop = Color(0xFF122C20)
private val CalcOperatorBottom = Color(0xFF0C1F17)
private val CalcClearAccent = Color(0xFFF0524F)
private val CalcBorderSubtle = Color(0xFF2A2B36)
private val CalcSpecular = Color(0x18FFFFFF)
private val CalcTextPrimary = Color(0xFFF0F3F1)
private val CalcTextSecondary = Color(0xFFA0A9A6)
private val CalcTextMuted = Color(0xFF6E7774)

@Composable
internal fun CalculatorTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = CalcEmerald,
            onPrimary = Color(0xFF040E09),
            background = CalcObsidian,
            onBackground = CalcTextPrimary,
            surface = CalcObsidian,
            onSurface = CalcTextPrimary,
            surfaceVariant = Color(0xFF1C1C24),
            onSurfaceVariant = CalcTextSecondary,
            outlineVariant = CalcBorderSubtle,
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0B7A4B),
            onPrimary = Color.White,
            background = Color(0xFFF4F6F7),
            surface = Color(0xFFF4F6F7),
            surfaceVariant = Color(0xFFE6EAEB),
            onSurfaceVariant = Color(0xFF4D5754),
            outlineVariant = Color(0xFFD0D7D5),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private val KEYS = listOf(
    listOf("C", "( )", "%", "÷"),
    listOf("7", "8", "9", "×"),
    listOf("4", "5", "6", "−"),
    listOf("1", "2", "3", "+"),
    listOf("0", ".", "⌫", "="),
)

private fun spoken(key: String) = when (key) {
    "C" -> "Clear"
    "( )" -> "Bracket"
    "÷" -> "Divide"
    "×" -> "Multiply"
    "−" -> "Minus"
    "⌫" -> "Delete"
    "." -> "Point"
    "=" -> "Equals"
    else -> key
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CalculatorScreen(state: CalcState, onEquals: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val dark = isSystemInDarkTheme()
    var showHistory by remember { mutableStateOf(false) }
    val wide = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }

    val displayShape = remember { RoundedCornerShape(24.dp) }
    val keyShape = remember { RoundedCornerShape(22.dp) }
    val pillShape = remember { RoundedCornerShape(12.dp) }

    val displayBg = remember(dark) {
        if (dark) Brush.verticalGradient(listOf(CalcSurfaceTop, CalcSurfaceBottom))
        else Brush.verticalGradient(listOf(Color.White, Color(0xFFF1F4F3)))
    }
    val displayBorder = remember(dark) {
        if (dark) Brush.verticalGradient(0f to CalcSpecular, 0.45f to CalcBorderSubtle, 1f to CalcBorderSubtle.copy(alpha = 0.85f))
        else Brush.verticalGradient(listOf(Color(0xFFD7DFDC), Color(0xFFCAD3D0)))
    }
    val displayHairline = remember(dark) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.35f to (if (dark) CalcEmerald.copy(alpha = 0.32f) else Color(0xFF0B7A4B).copy(alpha = 0.22f)),
            0.65f to (if (dark) CalcSpecular else Color.Transparent),
            1f to Color.Transparent,
        )
    }

    val digitBg = remember(dark) {
        if (dark) Brush.verticalGradient(listOf(CalcKeyTop, CalcKeyBottom))
        else Brush.verticalGradient(listOf(Color.White, Color(0xFFEDF1F0)))
    }
    val utilityBg = remember(dark) {
        if (dark) Brush.verticalGradient(listOf(CalcUtilityTop, CalcUtilityBottom))
        else Brush.verticalGradient(listOf(Color(0xFFE7ECEA), Color(0xFFDCE3E0)))
    }
    val operatorBg = remember(dark) {
        if (dark) Brush.verticalGradient(listOf(CalcOperatorTop, CalcOperatorBottom))
        else Brush.verticalGradient(listOf(Color(0xFFD8F3E5), Color(0xFFC7EBDA)))
    }
    val equalsBg = remember(dark) {
        if (dark) Brush.verticalGradient(listOf(Color(0xFF22D485), Color(0xFF129E5E)))
        else Brush.verticalGradient(listOf(Color(0xFF14A865), Color(0xFF0B7A4B)))
    }
    val digitBorder = remember(dark) {
        if (dark) Brush.verticalGradient(0f to CalcSpecular, 0.5f to CalcBorderSubtle, 1f to CalcBorderSubtle.copy(alpha = 0.8f))
        else Brush.verticalGradient(listOf(Color(0xFFD9E0DE), Color(0xFFCBD4D1)))
    }
    val operatorBorder = remember(dark) {
        if (dark) Brush.verticalGradient(0f to CalcEmerald.copy(alpha = 0.45f), 0.6f to CalcEmerald.copy(alpha = 0.18f), 1f to CalcBorderSubtle)
        else Brush.verticalGradient(listOf(Color(0xFF7CD3A9), Color(0xFF9ADBB9)))
    }
    val equalsBorder = remember(dark) {
        Brush.verticalGradient(0f to Color(0x66FFFFFF), 0.45f to CalcEmeraldGlow.copy(alpha = 0.6f), 1f to Color(0xFF0C7B48))
    }

    fun press(key: String) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (key) {
            "C" -> state.clear()
            "( )" -> state.bracket()
            "⌫" -> state.back()
            "=" -> onEquals()
            else -> state.type(key)
        }
    }

    @Composable
    fun Display(modifier: Modifier) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(displayShape)
                .background(displayBg)
                .border(1.dp, displayBorder, displayShape),
        ) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(displayHairline))
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.memory != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (dark) Color(0xFF0F3524) else Color(0xFFD6F1E3))
                                .border(
                                    1.dp,
                                    (if (dark) CalcEmerald else Color(0xFF0B7A4B)).copy(alpha = 0.45f),
                                    RoundedCornerShape(999.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                "M",
                                color = if (dark) CalcEmeraldGlow else Color(0xFF0B7A4B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                state.memory.orEmpty(),
                                color = if (dark) CalcTextPrimary else Color(0xFF0D281C),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    showHistory && dark -> Color(0xFF0F3524)
                                    showHistory -> Color(0xFFD6F1E3)
                                    dark -> Color(0xFF1F202A)
                                    else -> Color(0xFFE7ECEA)
                                },
                            )
                            .border(
                                1.dp,
                                if (showHistory) MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
                                else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(999.dp),
                            )
                            .clickable(role = Role.Button) { showHistory = !showHistory }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            if (showHistory) Icons.Filled.Close else Icons.Filled.History,
                            contentDescription = if (showHistory) "Close history" else "History",
                            tint = if (showHistory) (if (dark) CalcEmeraldGlow else Color(0xFF0B7A4B))
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            if (showHistory) "Close" else "History",
                            color = if (showHistory) (if (dark) CalcEmeraldGlow else Color(0xFF0B7A4B))
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (showHistory) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (dark) Color(0xFF0E0E13) else Color(0xFFF6F8F7))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        if (state.history.isEmpty()) {
                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                                Text(
                                    "No recent calculations",
                                    color = if (dark) CalcTextMuted else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }
                        } else {
                            LazyColumn(Modifier.fillMaxSize(), reverseLayout = true) {
                                items(state.history) { (sum, value) ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                if ('E' !in value) state.put(value)
                                                showHistory = false
                                            }
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.End,
                                    ) {
                                        Text(
                                            sum,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 13.5.sp,
                                            textAlign = TextAlign.End,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            value,
                                            color = if (dark) CalcEmeraldGlow else MaterialTheme.colorScheme.primary,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.End,
                                            maxLines = 1,
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                } else {
                    Spacer(Modifier.weight(1f))
                }

                BasicText(
                    text = state.expression.ifEmpty { "0" },
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                CalcCopy.copy(context, state.result.ifEmpty { state.expression })
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                        ),
                    style = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End,
                    ),
                    maxLines = 2,
                    autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 54.sp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = state.result.ifEmpty { " " },
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Medium,
                    color = when {
                        state.result == "Error" -> CalcClearAccent
                        dark -> CalcEmeraldGlow.copy(alpha = 0.88f)
                        else -> MaterialTheme.colorScheme.primary
                    },
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    @Composable
    fun MemoryPill(
        label: String,
        enabled: Boolean = true,
        highlighted: Boolean = false,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val bg = when {
            !enabled && dark -> Color(0xFF101015)
            !enabled -> Color(0xFFEDF0EF)
            highlighted && dark -> Color(0xFF11291E)
            highlighted -> Color(0xFFD8F3E5)
            dark -> Color(0xFF181922)
            else -> Color(0xFFE7ECEA)
        }
        val borderColor = when {
            !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            highlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.outlineVariant
        }
        val textColor = when {
            !enabled -> (if (dark) CalcTextMuted else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.55f)
            highlighted -> if (dark) CalcEmeraldGlow else Color(0xFF0B7A4B)
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Box(
            modifier = modifier
                .clip(pillShape)
                .background(bg)
                .border(1.dp, borderColor, pillShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    fun Keys(modifier: Modifier) {
        val hasMemory = state.memory != null
        Column(
            modifier = modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MemoryPill("MC", enabled = hasMemory, highlighted = hasMemory, modifier = Modifier.weight(1f)) { state.memoryClear() }
                MemoryPill("MR", enabled = hasMemory, highlighted = hasMemory, modifier = Modifier.weight(1f)) { state.memory?.let(state::put) }
                MemoryPill("M−", modifier = Modifier.weight(1f)) { state.memoryAdd("-") }
                MemoryPill("M+", modifier = Modifier.weight(1f)) { state.memoryAdd("+") }
            }
            for (row in KEYS) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (key in row) {
                        val isEquals = key == "="
                        val isOperator = key == "÷" || key == "×" || key == "−" || key == "+"
                        val isClear = key == "C"
                        val isUtility = key == "C" || key == "( )" || key == "%"
                        val isBackspace = key == "⌫"

                        val bg = when {
                            isEquals -> equalsBg
                            isOperator -> operatorBg
                            isUtility -> utilityBg
                            else -> digitBg
                        }
                        val border = when {
                            isEquals -> equalsBorder
                            isOperator -> operatorBorder
                            else -> digitBorder
                        }
                        val labelColor = when {
                            isEquals -> MaterialTheme.colorScheme.onPrimary
                            isClear -> if (dark) Color(0xFFFF7A70) else Color(0xFFC93430)
                            isOperator -> if (dark) CalcEmeraldGlow else Color(0xFF0B7A4B)
                            isUtility -> if (dark) Color(0xFF9FD8BE) else Color(0xFF1F5D42)
                            else -> MaterialTheme.colorScheme.onSurface
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(keyShape)
                                .background(bg)
                                .border(1.dp, border, keyShape)
                                .combinedClickable(
                                    onClick = { press(key) },
                                    onLongClick = { if (isBackspace) state.clear() else press(key) },
                                )
                                .semantics { contentDescription = spoken(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isBackspace) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                            } else {
                                Text(
                                    text = key,
                                    fontSize = if (isEquals || isOperator) 30.sp else if (key == "( )") 22.sp else 27.sp,
                                    fontWeight = if (isEquals || isOperator || isClear) FontWeight.SemiBold else FontWeight.Medium,
                                    color = labelColor,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (wide) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                Display(Modifier.weight(1f).fillMaxHeight())
                Keys(Modifier.weight(1.25f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Display(Modifier.weight(1.05f))
                Keys(Modifier.weight(1.95f))
            }
        }
    }
}

private object CalcCopy {
    fun copy(context: android.content.Context, text: String) {
        if (text.isEmpty()) return
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Result", text.replace('−', '-')))
    }
}
