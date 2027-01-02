// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameMillis
import org.froggerpro.common.KaeruTokens
import org.froggerpro.launcher.core.HoldToFire

/**
 * Hold-only Burn: fires after a continuous 1500 ms press (ring fills, haptic at start and on fire).
 * On a rooted phone RyuHeart then runs `kaeru-mode burn`, which erases Android and Linux, so the label says so.
 * Releasing early, sliding off the tile, or a cancelled gesture does nothing. Neither does a press
 * while another app's window covers any part of ours, even one that does not reach the finger.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BurnTile(onBurn: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var progress by remember { mutableFloatStateOf(0f) }
    val hold = remember { HoldToFire(HOLD_MS) }
    var covered by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val isActive = progress > 0f
    val borderBrush = remember(isActive) {
        Brush.verticalGradient(
            listOf(
                KaeruTokens.Crimson.copy(alpha = if (isActive) 0.95f else 0.60f),
                KaeruTokens.Crimson.copy(alpha = if (isActive) 0.72f else 0.30f),
            ),
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(BurnBgBrush, shape)
            .border(1.dp, borderBrush, shape)
            // Sees each event before the gesture below does, and consumes nothing.
            .motionEventSpy { ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) covered = false
                if (ev.flags and COVERED != 0) {
                    covered = true
                    if (!hold.fired) hold.cancel()
                }
            }
            .pointerInput(Unit) {
                coroutineScope {
                    val ui = this
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (covered) return@awaitEachGesture
                        val start = System.currentTimeMillis()
                        hold.down(0)
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        val ticker = ui.launch {
                            while (isActive && !hold.fired) {
                                withFrameMillis { }
                                progress = hold.tick(System.currentTimeMillis() - start)
                                if (hold.fired) {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    onBurn()
                                }
                            }
                        }
                        // Wait for the pointer to lift, leave the tile, add a finger, or be cancelled.
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            val outside = c.position.x < 0 || c.position.y < 0 ||
                                c.position.x > size.width || c.position.y > size.height
                            // A parent scroll that took the drag, or any drag past touch slop, is not a hold.
                            hold.move((c.position - down.position).getDistance(), viewConfiguration.touchSlop)
                            if (!c.pressed || outside || c.isConsumed || ev.changes.size > 1 || !hold.fired && !hold.isHeld) break
                            c.consume()
                        }
                        if (!hold.fired) hold.cancel()
                        ticker.cancel()
                        progress = 0f
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.18f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.40f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (progress > 0f) {
                        CircularProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = KaeruTokens.Crimson,
                        )
                    } else {
                        Icon(
                            Icons.Filled.DeleteForever,
                            contentDescription = null,
                            tint = KaeruTokens.Crimson,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Hold to erase Android and Linux",
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (covered) {
                            "Blocked: another app is drawing over the screen. Close it and hold again."
                        } else {
                            "With root this erases Android and Linux and factory resets the phone. It can take up to 16 minutes and cannot be undone. Linux must be flashed again. Without root it clears Kaeru session data."
                        },
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
            if (progress > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(BurnProgressBrush),
                )
            }
        }
    }
}

const val HOLD_MS = 1500L
private val BurnBgBrush = Brush.verticalGradient(listOf(Color(0xFF42171A), Color(0xFF2B1012)))
private val BurnProgressBrush = Brush.horizontalGradient(listOf(KaeruTokens.Crimson, Color(0xFFFF7A70)))
private const val COVERED =
    MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

