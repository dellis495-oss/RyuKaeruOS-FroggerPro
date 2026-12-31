// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Green = Color(0xFF17C27B)

@Composable
internal fun CalculatorTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Green, onPrimary = Color.Black, background = Color(0xFF08080B),
            surface = Color(0xFF08080B), surfaceVariant = Color(0xFF1B1D22))
    } else {
        lightColorScheme(primary = Color(0xFF0B7A4B), surfaceVariant = Color(0xFFE9ECEF))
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
    var showHistory by remember { mutableStateOf(false) }
    val wide = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }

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
        Column(modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.Bottom) {
            if (showHistory) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
                    items(state.history) { (sum, value) ->
                        Column(
                            Modifier.fillMaxWidth().clickable { if ('E' !in value) state.put(value); showHistory = false }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(sum, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
                            Text(value, fontSize = 20.sp, textAlign = TextAlign.End)
                        }
                    }
                }
            }
            BasicText(
                state.expression.ifEmpty { "0" },
                Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = {
                    CalcCopy.copy(context, state.result.ifEmpty { state.expression })
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }),
                style = TextStyle(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End),
                maxLines = 2,
                autoSize = TextAutoSize.StepBased(minFontSize = 22.sp, maxFontSize = 56.sp),
            )
            Text(
                state.result, Modifier.fillMaxWidth().padding(bottom = 8.dp), fontSize = 26.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1,
            )
        }
    }

    @Composable
    fun Keys(modifier: Modifier) {
        Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ showHistory = !showHistory }) { Text(if (showHistory) "Close" else "History") }
                TextButton({ state.memoryClear() }, enabled = state.memory != null) { Text("MC") }
                TextButton({ state.memory?.let(state::put) }, enabled = state.memory != null) { Text("MR") }
                TextButton({ state.memoryAdd("-") }) { Text("M−") }
                TextButton({ state.memoryAdd("+") }) { Text("M+") }
            }
            for (row in KEYS) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (key in row) {
                        val main = key == "="
                        val side = key in listOf("÷", "×", "−", "+", "C", "( )", "%")
                        Box(
                            Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(24.dp))
                                .background(if (main) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .combinedClickable(
                                    onClick = { press(key) },
                                    onLongClick = { if (key == "⌫") state.clear() else press(key) },
                                )
                                .semantics { contentDescription = spoken(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                key, fontSize = 28.sp,
                                color = when {
                                    main -> MaterialTheme.colorScheme.onPrimary
                                    side -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        if (wide) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) { Display(Modifier.weight(1f)); Keys(Modifier.weight(1.2f)) }
        } else {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) { Display(Modifier.weight(1f)); Keys(Modifier.weight(2f)) }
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
