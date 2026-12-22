// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameMillis
import org.froggerpro.launcher.core.HoldToFire

/**
 * Hold-only Burn: fires after a continuous 1500 ms press (ring fills, haptic at start and on fire).
 * On a rooted phone RyuHeart then runs `kaeru-mode burn`, which factory resets it, so the label says so.
 * Releasing early, sliding off the tile, or a cancelled gesture does nothing.
 */
@Composable
fun BurnTile(onBurn: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    var progress by remember { mutableFloatStateOf(0f) }
    val hold = remember { HoldToFire(HOLD_MS) }
    Box(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                coroutineScope {
                    val ui = this
                    awaitEachGesture {
                        val down = awaitFirstDown()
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
            }
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (progress > 0f) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            Column(Modifier.padding(start = 8.dp)) {
                Text(
                    "Hold to erase phone",
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "With root this factory resets the phone and cannot be undone. Without root it clears Kaeru session data.",
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

const val HOLD_MS = 1500L

