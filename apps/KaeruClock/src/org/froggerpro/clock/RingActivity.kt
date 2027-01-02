// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AlarmOff
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.froggerpro.clock.core.Say
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

/** What is shown while something rings, also above the lock screen. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        Clock.load(this)
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) { RingScreen(this) } } }
    }

    /** Half asleep, the volume keys are easier to find than a button. They never stop an alarm for good. */
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(code, e)
        if (e.repeatCount == 0) { if (Ring.ringing("alarm").isNotEmpty()) Ring.snooze(this) else Ring.stop(this) }
        return true
    }
}

@Composable
private fun RingScreen(a: RingActivity) {
    val all = Ring.now
    LaunchedEffect(all.isEmpty()) { if (all.isEmpty()) { delay(150); if (Ring.now.isEmpty()) a.finishAndRemoveTask() } }
    val top = all.lastOrNull() ?: return
    BackHandler {} // going back must not hide a ringing alarm
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val (title, text) = Notices.title(a, top)
    val alarm = Ring.ringing("alarm").isNotEmpty()
    val isTimer = top.what == "timer"
    val auraAccent = if (isTimer) KaeruTokens.Crimson else KaeruTokens.EmeraldGlow

    val pulse = rememberInfiniteTransition(label = "ringPulse")
    val wave by pulse.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "ringWave",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .drawWithCache {
                val center = Offset(size.width / 2f, size.height * 0.34f)
                val maxR = size.maxDimension * 0.56f
                val bgAura = Brush.radialGradient(
                    colors = listOf(auraAccent.copy(alpha = 0.24f), auraAccent.copy(alpha = 0.07f), Color.Transparent),
                    center = center,
                    radius = maxR,
                )
                val stroke = Stroke(width = 1.6.dp.toPx())
                val minR = 54.dp.toPx()
                val spreadR = size.minDimension * 0.44f
                onDrawBehind {
                    drawRect(bgAura)
                    val r1 = minR + spreadR * wave
                    drawCircle(color = auraAccent.copy(alpha = (1f - wave) * 0.42f), radius = r1, center = center, style = stroke)
                    val w2 = (wave + 0.5f) % 1f
                    val r2 = minR + spreadR * w2
                    drawCircle(color = auraAccent.copy(alpha = (1f - w2) * 0.28f), radius = r2, center = center, style = stroke)
                }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.55f))
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(auraAccent.copy(alpha = 0.16f))
                    .border(1.5.dp, auraAccent.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isTimer) Icons.Outlined.HourglassEmpty else Icons.Outlined.Alarm,
                    contentDescription = null,
                    tint = auraAccent,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            StatusPill(
                text = if (isTimer) "TIMER COMPLETE" else "ALARM RINGING",
                color = auraAccent,
            )
            Spacer(Modifier.height(18.dp))
            val timeDisplay = if (isTimer) Clock.timer(top.id)?.let { Say.left(it.left(Clock.times())) }.orEmpty() else Notices.time(a, now)
            Text(
                text = timeDisplay,
                fontSize = if (timeDisplay.length > 7) 56.sp else 74.sp,
                lineHeight = 78.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = title,
                modifier = Modifier.padding(top = 12.dp),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (text.isNotBlank()) {
                Text(
                    text = text,
                    modifier = Modifier.padding(top = 6.dp),
                    fontSize = 15.sp,
                    color = KaeruTokens.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (all.size > 1) {
                Spacer(Modifier.height(10.dp))
                StatusPill("+${all.size - 1} MORE RINGING", KaeruTokens.Amber)
            }
            Spacer(Modifier.weight(1f))

            if (alarm) {
                val snoozeShape = remember { RoundedCornerShape(24.dp) }
                val snoozeBg = remember {
                    Brush.verticalGradient(listOf(KaeruTokens.ActivePill, KaeruTokens.CardSheenBottom))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                        .clip(snoozeShape)
                        .background(snoozeBg)
                        .border(1.5.dp, KaeruTokens.EmeraldGlow.copy(alpha = 0.65f), snoozeShape)
                        .clickable(role = Role.Button) { Ring.snooze(a) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Snooze, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Snooze", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                        Text("${Clock.snooze} min · Press volume keys anytime", fontSize = 12.5.sp, color = KaeruTokens.EmeraldGlow)
                    }
                }
            } else if (isTimer) {
                val plusShape = remember { RoundedCornerShape(24.dp) }
                val plusBg = remember {
                    Brush.verticalGradient(listOf(KaeruTokens.ActivePill, KaeruTokens.CardSheenBottom))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .clip(plusShape)
                        .background(plusBg)
                        .border(1.5.dp, KaeruTokens.Emerald.copy(alpha = 0.60f), plusShape)
                        .clickable(role = Role.Button) { Clock.change(top.id) { it.more(Clock.times()) } },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("+1 minute", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.EmeraldGlow)
                }
            }

            Spacer(Modifier.height(22.dp))
            val reader = remember { a.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
            if (reader || !alarm) {
                val dismissShape = remember { RoundedCornerShape(999.dp) }
                val dismissBg = remember {
                    Brush.verticalGradient(listOf(Color(0xFFFF6360), KaeruTokens.Crimson))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp)
                        .clip(dismissShape)
                        .background(dismissBg)
                        .border(1.dp, Color.White.copy(alpha = 0.25f), dismissShape)
                        .clickable(role = Role.Button) { Ring.stop(a) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.AlarmOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Dismiss", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            } else {
                Slide { Ring.stop(a) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Stopping needs a slide, so that nobody does it asleep. */
@Composable
private fun Slide(onDone: () -> Unit) = BoxWithConstraints(
    modifier = Modifier
        .fillMaxWidth()
        .height(84.dp)
        .clip(CircleShape)
        .background(KaeruTokens.CardSheenBrush)
        .border(1.2.dp, KaeruTokens.Crimson.copy(alpha = 0.55f), CircleShape),
    contentAlignment = Alignment.Center,
) {
    val way = with(LocalDensity.current) { (maxWidth - 84.dp).toPx() }.coerceAtLeast(1f)
    var x by remember { mutableFloatStateOf(0f) }
    val progress = (x / way).coerceIn(0f, 1f)
    val knobBrush = remember {
        Brush.verticalGradient(listOf(Color(0xFFFF6360), KaeruTokens.Crimson))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Crimson.copy(alpha = 0.08f + 0.16f * progress)),
    )
    Text(
        text = "Slide to dismiss",
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = KaeruTokens.Crimson.copy(alpha = (0.90f - 0.5f * progress).coerceAtLeast(0.25f)),
    )
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .offset { IntOffset(x.roundToInt(), 0) }
            .padding(4.dp)
            .size(76.dp)
            .clip(CircleShape)
            .background(knobBrush)
            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .semantics { contentDescription = "Slide right to dismiss" }
            .draggable(
                state = rememberDraggableState { x = (x + it).coerceIn(0f, way) },
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    if (x > way * 0.8f) onDone()
                    x = 0f
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.AlarmOff, contentDescription = null, modifier = Modifier.size(32.dp), tint = Color.White)
    }
}
