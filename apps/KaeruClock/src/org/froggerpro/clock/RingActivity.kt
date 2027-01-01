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
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.froggerpro.clock.core.Say
import org.froggerpro.common.KaeruTheme

/** What is shown while something rings, also above the lock screen. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        Clock.load(this)
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { RingScreen(this) } } }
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
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(0.7f))
        if (top.what == "timer") Text(Clock.timer(top.id)?.let { Say.left(it.left(Clock.times())) }.orEmpty(), fontSize = 76.sp) else Text(Notices.time(a, now), fontSize = 76.sp, maxLines = 1)
        Text(title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, maxLines = 4)
        Text(text, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (all.size > 1) Text("and ${all.size - 1} more", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        if (alarm) FilledTonalButton({ Ring.snooze(a) }, Modifier.fillMaxWidth().height(96.dp)) { Text("Snooze for ${Clock.snooze} min", style = MaterialTheme.typography.titleLarge) }
        else if (top.what == "timer") TextButton({ Clock.change(top.id) { it.more(Clock.times()) } }, Modifier.height(64.dp)) { Text("+1 minute", style = MaterialTheme.typography.titleLarge) }
        Spacer(Modifier.height(28.dp))
        val reader = remember { a.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
        if (reader || !alarm) Button({ Ring.stop(a) }, Modifier.fillMaxWidth().height(84.dp)) { Text("Stop", style = MaterialTheme.typography.titleLarge) } else Slide { Ring.stop(a) }
        Spacer(Modifier.height(24.dp))
    }
}

/** Stopping needs a slide, so that nobody does it asleep. */
@Composable
private fun Slide(onDone: () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().height(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
    val way = with(LocalDensity.current) { (maxWidth - 84.dp).toPx() }
    var x by remember { mutableFloatStateOf(0f) }
    Text("Slide to stop", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(
        Modifier.align(Alignment.CenterStart).offset { IntOffset(x.roundToInt(), 0) }.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).semantics { contentDescription = "Slide right to stop" }
            .draggable(rememberDraggableState { x = (x + it).coerceIn(0f, way) }, Orientation.Horizontal, onDragStopped = { if (x > way * 0.8f) onDone(); x = 0f }),
        Alignment.Center,
    ) { Icon(Icons.Outlined.Alarm, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimary) }
}
