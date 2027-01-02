// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone

import android.app.KeyguardManager
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AddIcCall
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Headset
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.SimCard
import androidx.compose.material.icons.outlined.SwapCalls
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.Phase

internal val Green = KaeruTokens.Emerald
internal val Red = KaeruTokens.Crimson

/** The screen during a call, also above the lock screen. It shows nothing but the calls. */
class CallActivity : ComponentActivity() {
    private var ear: PowerManager.WakeLock? = null
    private var showing by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        enableEdgeToEdge()
        val power = getSystemService(PowerManager::class.java)
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) ear = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "phone:ear").apply { setReferenceCounted(false) }
        if (savedInstanceState == null) take(intent)
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) { Screen(this) } } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    private fun take(i: Intent) { if (i.action == "answer") Calls.front?.takeIf { it.phase == Phase.RINGING }?.let(Calls::answer); i.action = null }

    override fun onStart() { super.onStart(); showing = true }
    override fun onResume() { super.onResume(); Calls.open = true }
    override fun onPause() { Calls.open = false; super.onPause() }
    override fun onStop() { showing = false; if (!Calls.atEar) ear(false); super.onStop() }
    override fun onDestroy() { ear(false); super.onDestroy() }

    /** Dark screen while the phone is at the ear. */
    internal fun ear(on: Boolean) {
        val lock = ear ?: return
        if (on && showing && !lock.isHeld) lock.acquire(4 * 60 * 60_000L) else if (!on && lock.isHeld) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    internal fun keepOn(on: Boolean) { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    /** Everything beyond the calls needs the phone unlocked first. */
    internal fun openKeypad() {
        val open = { startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        val guard = getSystemService(KeyguardManager::class.java)
        if (!guard.isKeyguardLocked) open() else guard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() { override fun onDismissSucceeded() = open() })
    }
}

private fun phaseAccent(phase: Phase): Color = when (phase) {
    Phase.RINGING -> KaeruTokens.EmeraldGlow
    Phase.ACTIVE -> KaeruTokens.Emerald
    Phase.CALLING, Phase.CHOOSE -> KaeruTokens.Cyan
    Phase.HELD -> KaeruTokens.Amber
    Phase.ENDING, Phase.ENDED -> KaeruTokens.Crimson
}

@Composable
private fun Screen(a: CallActivity) {
    val turn = Calls.turn // read, so every change draws the screen again
    val front = Calls.front
    LaunchedEffect(turn) { a.ear(Calls.atEar); a.keepOn(front?.phase == Phase.RINGING) }
    LaunchedEffect(front == null) { if (front == null) { delay(if (Calls.ended != null) 3500 else 600); if (Calls.front == null) { Calls.ended = null; a.finishAndRemoveTask() } } }
    if (front == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .drawWithCache {
                    val glow = Brush.radialGradient(
                        colors = listOf(KaeruTokens.Crimson.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width / 2f, size.height * 0.44f),
                        radius = size.minDimension * 0.65f,
                    )
                    onDrawBehind { drawRect(glow) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(KaeruTokens.Crimson.copy(alpha = 0.16f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.40f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.CallEnd, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    Calls.ended ?: "Call ended",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KaeruTokens.TextPrimary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    val accent by animateColorAsState(phaseAccent(front.phase), animationSpec = tween(350), label = "callAccent")
    var pad by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(false) }
    BackHandler(pad || members) { pad = false; members = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .drawWithCache {
                val topAura = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.18f), accent.copy(alpha = 0.04f), Color.Transparent),
                    center = Offset(size.width / 2f, size.height * 0.26f),
                    radius = size.maxDimension * 0.58f,
                )
                onDrawBehind { drawRect(topAura) }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (o in Calls.top) if (o !== front && o.phase != Phase.ENDED) Other(o)
            Spacer(Modifier.weight(if (pad) 0.08f else 0.45f))
            Head(a, front, turn, small = pad, accent = accent)
            Spacer(Modifier.weight(if (pad) 0.08f else 0.75f))
            when {
                front.phase == Phase.CHOOSE -> SimChoice(a, front)
                front.phase == Phase.RINGING -> Ringing(a, front)
                else -> {
                    if (pad) Tones(front) else Buttons(a, front, { pad = true }, { members = true })
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (pad) {
                            Box(
                                modifier = Modifier
                                    .width(92.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(KaeruTokens.SurfaceElevated)
                                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                                    .clickable { pad = false }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Hide", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                            }
                        }
                        HangupButton { Calls.hangUp(front) }
                        if (pad) Spacer(Modifier.width(92.dp))
                    }
                }
            }
        }
    }

    if (members) Members(front) { members = false }
    Calls.lines.firstOrNull { it.waiting != null }?.let { l ->
        fun go(send: Boolean) { l.waiting = null; l.call.postDialContinue(send) }
        KaeruAlertDialog(
            onDismissRequest = {},
            confirmButton = { TextButton({ go(true) }) { Text("Send", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton({ go(false) }) { Text("Cancel") } },
            title = { Text("Send these tones?") },
            text = { Text(l.waiting.orEmpty(), style = TextStyle(fontFeatureSettings = "tnum")) },
        )
    }
}

@Composable
internal fun Face(who: Who?, title: String, size: Int) {
    val bg = remember { Brush.verticalGradient(listOf(KaeruTokens.SurfaceElevated, KaeruTokens.CardSheenBottom)) }
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, KaeruTokens.DefaultSpecularBorderBrush, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val face = who?.face
        if (face != null) Image(face.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(
            title.takeIf { who?.name != null }?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
            style = if (size > 60) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleMedium,
            color = KaeruTokens.EmeraldGlow,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun AvatarWithHalo(who: Who?, title: String, accent: Color, pulsing: Boolean) {
    val pulseFraction = if (pulsing) {
        val infinite = rememberInfiniteTransition(label = "callHalo")
        val p by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Restart),
            label = "haloPulse",
        )
        p
    } else 0f

    Box(
        modifier = Modifier
            .size(188.dp)
            .drawWithCache {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val center = Offset(cx, cy)
                val maxR = size.minDimension / 2f
                val avatarR = 62.dp.toPx()
                val staticHalo = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.30f), accent.copy(alpha = 0.10f), Color.Transparent),
                    center = center,
                    radius = maxR,
                )
                val ringStroke = Stroke(width = 1.5.dp.toPx())
                onDrawBehind {
                    drawCircle(brush = staticHalo, radius = maxR, center = center)
                    if (pulsing) {
                        val r1 = avatarR + (maxR - avatarR) * pulseFraction
                        val a1 = (1f - pulseFraction) * 0.50f
                        drawCircle(color = accent.copy(alpha = a1), radius = r1, center = center, style = ringStroke)
                        val p2 = (pulseFraction + 0.5f) % 1f
                        val r2 = avatarR + (maxR - avatarR) * p2
                        val a2 = (1f - p2) * 0.35f
                        drawCircle(color = accent.copy(alpha = a2), radius = r2, center = center, style = ringStroke)
                    } else {
                        drawCircle(color = accent.copy(alpha = 0.28f), radius = avatarR + 10.dp.toPx(), center = center, style = ringStroke)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(128.dp)
                .clip(CircleShape)
                .border(2.dp, accent.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Face(who, title, 124)
        }
    }
}

/** The name of the SIM card, when there is more than one. */
@Composable
private fun simName(a: CallActivity, h: PhoneAccountHandle?): String? = remember(h) {
    val t = a.getSystemService(TelecomManager::class.java)
    runCatching { if (h == null || t.callCapablePhoneAccounts.size < 2) null else t.getPhoneAccount(h)?.label?.toString() }.getOrNull()
}

@Composable
private fun Head(a: CallActivity, l: Line, turn: Int, small: Boolean, accent: Color) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(l, l.phase, turn) { while (l.phase == Phase.ACTIVE) { now = System.currentTimeMillis(); delay(1000 - (now - l.call.details.connectTimeMillis).mod(1000L)) } }
    val sim = simName(a, l.call.details.accountHandle)
    val state = when (l.phase) {
        Phase.CHOOSE -> "Which SIM card?"
        Phase.RINGING -> "Incoming call"
        Phase.CALLING -> if (l.call.details.state == Call.STATE_PULLING_CALL) "Fetching call…" else "Calling…"
        Phase.ACTIVE -> Dial.time((now - l.call.details.connectTimeMillis) / 1000)
        Phase.HELD -> "On hold"
        else -> "Call ended"
    }

    if (!small) {
        AvatarWithHalo(
            who = l.who,
            title = l.title,
            accent = accent,
            pulsing = l.phase == Phase.RINGING || l.phase == Phase.CALLING,
        )
    }
    Text(
        text = l.title,
        modifier = Modifier.padding(top = if (small) 6.dp else 10.dp),
        fontSize = if (small) 24.sp else 30.sp,
        fontWeight = FontWeight.Bold,
        color = KaeruTokens.TextPrimary,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (l.who?.name != null && l.number.isNotEmpty()) {
        Text(
            text = "${Names.pretty(l.number)}  ${l.who?.kind.orEmpty()}".trim(),
            modifier = Modifier.padding(top = 4.dp),
            fontSize = 14.sp,
            color = KaeruTokens.TextSecondary,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
    val network = l.call.details.callerDisplayName?.takeIf { it.isNotBlank() && l.who?.name == null && l.phase == Phase.RINGING && l.call.details.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED }
    if (network != null) {
        Text("Network ID: $network", modifier = Modifier.padding(top = 4.dp), fontSize = 13.sp, color = KaeruTokens.TextSecondary)
    }
    Row(
        modifier = Modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusPill(state.uppercase(), accent)
        if (sim != null) StatusPill(sim, KaeruTokens.SlateMuted)
    }
    if (l.phase == Phase.RINGING) {
        when (l.call.details.callerNumberVerificationStatus) {
            Connection.VERIFICATION_STATUS_FAILED -> {
                Spacer(Modifier.height(8.dp))
                StatusPill("UNVERIFIED · MAY BE SPOOFED", KaeruTokens.Crimson)
            }
            Connection.VERIFICATION_STATUS_PASSED -> {
                Spacer(Modifier.height(8.dp))
                StatusPill("NUMBER VERIFIED BY NETWORK", KaeruTokens.Emerald)
            }
        }
    }
}

@Composable
private fun Other(l: Line) {
    val accent = phaseAccent(l.phase)
    val label = when (l.phase) { Phase.HELD -> "ON HOLD"; Phase.ACTIVE -> "ACTIVE"; Phase.RINGING -> "RINGING"; else -> "" }
    KaeruCard(modifier = Modifier.padding(bottom = 8.dp), accent = accent) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(l.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = KaeruTokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (label.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    StatusPill(label, accent)
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(KaeruTokens.Crimson.copy(alpha = 0.16f))
                    .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { Calls.hangUp(l) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text("End", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.Crimson)
            }
        }
    }
}

@Composable
private fun Round(icon: ImageVector, what: String, color: Color, size: Int, iconTint: Color = Color.White, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size((size + 18).dp)
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = 0.34f), color.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(this.size.width / 2f, this.size.height / 2f),
                    radius = this.size.minDimension / 2f,
                )
                onDrawBehind { drawCircle(glow) }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                .clickable(role = Role.Button, onClickLabel = what, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, what, Modifier.size((size / 2).dp), tint = iconTint)
        }
    }
}

@Composable
private fun HangupButton(onClick: () -> Unit) {
    val fillBrush = remember {
        Brush.verticalGradient(listOf(Color(0xFFFF6360), KaeruTokens.Crimson))
    }
    Box(
        modifier = Modifier
            .size(90.dp)
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(KaeruTokens.Crimson.copy(alpha = 0.42f), KaeruTokens.Crimson.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.minDimension / 2f,
                )
                onDrawBehind { drawCircle(glow) }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(fillBrush)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Hang up", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.CallEnd, contentDescription = "Hang up", modifier = Modifier.size(32.dp), tint = Color.White)
        }
    }
}

@Composable
private fun SimChoice(a: CallActivity, l: Line) {
    val t = a.getSystemService(TelecomManager::class.java)
    val sims = remember(l) { runCatching { t.callCapablePhoneAccounts.map { it to (t.getPhoneAccount(it)?.label?.toString() ?: "SIM card") } }.getOrDefault(emptyList()) }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for ((h, name) in sims) {
            KaeruCard(accent = KaeruTokens.Emerald, onClick = { Calls.choose(l, h) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(KaeruTokens.ActivePill)
                            .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.SimCard, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(19.dp))
                    }
                    Text(name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                }
            }
        }
        TextButton({ l.call.disconnect() }, Modifier.padding(top = 4.dp)) { Text("Cancel", color = KaeruTokens.TextSecondary) }
    }
}

/** Answer by sliding, so a pocket can't do it. Screen readers get two plain buttons. */
@Composable
private fun Ringing(a: CallActivity, l: Line) {
    var writing by remember { mutableStateOf(false) }
    if (l.can(Call.Details.CAPABILITY_RESPOND_VIA_TEXT)) {
        val pillShape = remember { RoundedCornerShape(999.dp) }
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(KaeruTokens.CardSheenBrush)
                .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, pillShape)
                .clickable(role = Role.Button) { writing = true }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.AutoMirrored.Outlined.Message, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(18.dp))
            Text("Answer with a message", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.TextPrimary)
        }
    }
    val reader = remember { a.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled }
    if (reader) {
        Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.SpaceEvenly) {
            Round(Icons.Outlined.CallEnd, "Refuse", Red, 80, Color.White) { Calls.hangUp(l) }
            Round(Icons.Outlined.Call, "Answer", Green, 80, KaeruColors.onPrimary) { Calls.answer(l) }
        }
    } else {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp)
                .height(86.dp),
            contentAlignment = Alignment.Center,
        ) {
            val way = with(LocalDensity.current) { ((maxWidth - 86.dp) / 2).toPx() }.coerceAtLeast(1f)
            var x by remember(l) { mutableFloatStateOf(0f) }
            val progress = (x / way).coerceIn(-1f, 1f)
            val trackBorder = when {
                progress > 0.15f -> KaeruTokens.Emerald.copy(alpha = 0.45f + 0.45f * progress)
                progress < -0.15f -> KaeruTokens.Crimson.copy(alpha = 0.45f + 0.45f * abs(progress))
                else -> KaeruTokens.BorderSubtle
            }
            val knobColor = when {
                x > way / 3 -> KaeruTokens.Emerald
                x < -way / 3 -> KaeruTokens.Crimson
                else -> KaeruTokens.ActivePill
            }
            val knobTint = when {
                x > way / 3 -> KaeruColors.onPrimary
                x < -way / 3 -> Color.White
                else -> KaeruTokens.EmeraldGlow
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(KaeruTokens.CardSheenBrush)
                    .border(1.2.dp, trackBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.CallEnd, contentDescription = null, modifier = Modifier.size(26.dp), tint = KaeruTokens.Crimson)
                    if (abs(progress) < 0.25f) {
                        Text("Decline", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Crimson.copy(alpha = 0.85f))
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (abs(progress) < 0.25f) {
                        Text("Answer", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.EmeraldGlow.copy(alpha = 0.90f))
                    }
                    Icon(Icons.Outlined.Call, contentDescription = null, modifier = Modifier.size(26.dp), tint = KaeruTokens.EmeraldGlow)
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x.roundToInt(), 0) }
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(knobColor)
                        .border(1.5.dp, if (x < -way / 3) Color.White.copy(alpha = 0.30f) else KaeruTokens.EmeraldGlow.copy(alpha = 0.65f), CircleShape)
                        .semantics { contentDescription = "Slide right to answer, left to refuse" }
                        .draggable(
                            state = rememberDraggableState { x = (x + it).coerceIn(-way, way) },
                            orientation = Orientation.Horizontal,
                            onDragStopped = {
                                if (x > way * 0.75f) Calls.answer(l) else if (x < -way * 0.75f) Calls.hangUp(l)
                                x = 0f
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.PhoneInTalk, contentDescription = null, modifier = Modifier.size(32.dp), tint = knobTint)
                }
            }
        }
    }
    if (writing) {
        var own by remember { mutableStateOf("") }
        KaeruAlertDialog(
            onDismissRequest = { writing = false },
            confirmButton = { TextButton({ writing = false; Calls.refuse(l, own.trim()) }, enabled = own.isNotBlank()) { Text("Send", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton({ writing = false }) { Text("Cancel") } },
            title = { Text("Refuse and write") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (t in listOf("I can't talk now. What's up?", "I'll call you right back.", "I'll call you later.", "I can't talk now. Call me later?")) {
                        Text(
                            t,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { writing = false; Calls.refuse(l, t) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(own, { own = it.take(300) }, label = { Text("Your own words") }, modifier = Modifier.fillMaxWidth())
                }
            },
        )
    }
}

@Composable
private fun Key(icon: ImageVector, text: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val activeBg = remember { Brush.verticalGradient(listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald)) }
    val activeBorder = remember { KaeruTokens.specularBorderBrush(KaeruTokens.EmeraldGlow) }
    Column(Modifier.width(98.dp).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .clip(CircleShape)
                .background(if (on) activeBg else KaeruTokens.CardSheenBrush)
                .border(1.dp, if (on) activeBorder else KaeruTokens.DefaultSpecularBorderBrush, CircleShape)
                .clickable(enabled, onClickLabel = text, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = text; selected = on },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(27.dp),
                tint = (if (on) KaeruColors.onPrimary else KaeruTokens.TextPrimary).copy(alpha = if (enabled) 1f else 0.32f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = (if (on) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary).copy(alpha = if (enabled) 1f else 0.45f),
        )
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(a: CallActivity, l: Line, onPad: () -> Unit, onMembers: () -> Unit) {
    val s = Calls.service ?: return
    val audio = Calls.audio
    var routes by remember { mutableStateOf(false) }
    val route = audio?.route ?: CallAudioState.ROUTE_EARPIECE
    val many = (audio?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH != 0
    val held = l.phase == Phase.HELD
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, maxItemsInEachRow = 3) {
        Key(Icons.Outlined.MicOff, "Mute", audio?.isMuted == true) { s.setMuted(audio?.isMuted != true) }
        Key(Icons.Outlined.Dialpad, "Keypad", onClick = onPad)
        Key(
            when (route) {
                CallAudioState.ROUTE_BLUETOOTH -> Icons.Outlined.Bluetooth
                CallAudioState.ROUTE_WIRED_HEADSET -> if (many) Icons.Outlined.Headset else Icons.AutoMirrored.Outlined.VolumeUp
                else -> Icons.AutoMirrored.Outlined.VolumeUp
            },
            if (many) "Sound" else "Speaker",
            route == CallAudioState.ROUTE_SPEAKER || route == CallAudioState.ROUTE_BLUETOOTH,
        ) {
            if (many) routes = true else s.setAudioRoute(if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
        }
        val waiting = Calls.top.firstOrNull { it !== l && it.phase == Phase.HELD }
        if (waiting != null && !held) Key(Icons.Outlined.SwapCalls, "Swap") { waiting.call.unhold() }
        else Key(Icons.Outlined.Pause, "Hold", held, held || l.can(Call.Details.CAPABILITY_HOLD)) { if (held) l.call.unhold() else l.call.hold() }
        // Some networks name the partner on one of the two calls only.
        val partner = l.partners.firstOrNull() ?: Calls.top.firstOrNull { it !== l && l.call in it.partners }?.call
        if (partner != null || l.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) Key(Icons.AutoMirrored.Outlined.CallMerge, "Merge") { if (partner != null) l.call.conference(partner) else l.call.mergeConference() }
        else Key(Icons.Outlined.AddIcCall, "Add call") { a.openKeypad() }
        if (l.isGroup && l.members.isNotEmpty()) Key(Icons.Outlined.Groups, "People", onClick = onMembers)
    }
    if (routes && audio != null) {
        KaeruAlertDialog(
            onDismissRequest = { routes = false },
            confirmButton = { TextButton({ routes = false }) { Text("Close") } },
            title = { Text("Sound through") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    @Composable
                    fun choice(text: String, on: Boolean, go: () -> Unit) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (on) KaeruTokens.ActivePill else Color.Transparent)
                                .clickable { go(); routes = false }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text, Modifier.weight(1f), fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary)
                            if (on) StatusPill("ACTIVE", KaeruTokens.Emerald)
                        }
                    }
                    val mask = audio.supportedRouteMask
                    if (mask and CallAudioState.ROUTE_EARPIECE != 0) choice("Phone", route == CallAudioState.ROUTE_EARPIECE) { s.setAudioRoute(CallAudioState.ROUTE_EARPIECE) }
                    if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) choice("Headset", route == CallAudioState.ROUTE_WIRED_HEADSET) { s.setAudioRoute(CallAudioState.ROUTE_WIRED_HEADSET) }
                    choice("Speaker", route == CallAudioState.ROUTE_SPEAKER) { s.setAudioRoute(CallAudioState.ROUTE_SPEAKER) }
                    val devices = audio.supportedBluetoothDevices
                    if (devices.size < 2) choice(devices.firstOrNull()?.let(::nameOf) ?: "Bluetooth", route == CallAudioState.ROUTE_BLUETOOTH) { s.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH) }
                    else for (d in devices) choice(nameOf(d), route == CallAudioState.ROUTE_BLUETOOTH && audio.activeBluetoothDevice == d) { s.requestBluetoothAudio(d) }
                }
            },
        )
    }
}

private fun nameOf(d: BluetoothDevice): String = runCatching { d.alias ?: d.name }.getOrNull() ?: "Bluetooth"

@Composable
private fun Tones(l: Line) {
    val shape = remember { RoundedCornerShape(14.dp) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = l.typed.ifEmpty { "DTMF tones" },
            fontSize = if (l.typed.isEmpty()) 14.sp else 24.sp,
            fontWeight = if (l.typed.isEmpty()) FontWeight.Medium else FontWeight.Bold,
            color = if (l.typed.isEmpty()) KaeruTokens.TextMuted else KaeruTokens.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
    Spacer(Modifier.height(6.dp))
    Keypad({ c -> l.typed += c; l.call.playDtmfTone(c) }, { l.call.stopDtmfTone() })
}

@Composable
private fun Members(l: Line, onDone: () -> Unit) {
    Calls.turn
    KaeruAlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onDone) { Text("Close") } },
        title = { Text("In this call") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (child in l.members) {
                    val c = Calls.lines.firstOrNull { it.call == child } ?: continue
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        if (c.can(Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE)) TextButton({ child.splitFromConference() }) { Text("Split") }
                        if (c.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE)) TextButton({ child.disconnect() }) { Text("End", color = KaeruTokens.Crimson) }
                    }
                }
            }
        },
    )
}
