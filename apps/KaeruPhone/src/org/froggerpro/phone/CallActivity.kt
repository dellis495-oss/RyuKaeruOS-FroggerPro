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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.SwapCalls
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.froggerpro.common.KaeruTheme
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.Phase

internal val Green = Color(0xFF17A566)
internal val Red = Color(0xFFD13438)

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
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { Screen(this) } } }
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

@Composable
private fun Screen(a: CallActivity) {
    val turn = Calls.turn // read, so every change draws the screen again
    val front = Calls.front
    LaunchedEffect(turn) { a.ear(Calls.atEar); a.keepOn(front?.phase == Phase.RINGING) }
    LaunchedEffect(front == null) { if (front == null) { delay(if (Calls.ended != null) 3500 else 600); if (Calls.front == null) { Calls.ended = null; a.finishAndRemoveTask() } } }
    if (front == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(Calls.ended ?: "Call ended", Modifier.padding(32.dp), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center) }
        return
    }
    var pad by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(false) }
    BackHandler(pad || members) { pad = false; members = false }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp, 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for (o in Calls.top) if (o !== front && o.phase != Phase.ENDED) Other(o)
        Spacer(Modifier.weight(if (pad) 0.1f else 0.6f))
        Head(a, front, turn, small = pad)
        Spacer(Modifier.weight(if (pad) 0.1f else 1f))
        when {
            front.phase == Phase.CHOOSE -> SimChoice(a, front)
            front.phase == Phase.RINGING -> Ringing(a, front)
            else -> {
                if (pad) Tones(front) else Buttons(a, front, { pad = true }, { members = true })
                Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    if (pad) TextButton({ pad = false }, Modifier.width(90.dp)) { Text("Hide") }
                    Round(Icons.Outlined.CallEnd, "Hang up", Red, 72) { Calls.hangUp(front) }
                    if (pad) Spacer(Modifier.width(90.dp))
                }
            }
        }
    }
    if (members) Members(front) { members = false }
    Calls.lines.firstOrNull { it.waiting != null }?.let { l ->
        fun go(send: Boolean) { l.waiting = null; l.call.postDialContinue(send) }
        AlertDialog({}, { TextButton({ go(true) }) { Text("Send") } }, dismissButton = { TextButton({ go(false) }) { Text("Cancel") } }, title = { Text("Send these tones?") }, text = { Text(l.waiting.orEmpty()) })
    }
}

@Composable
internal fun Face(who: Who?, title: String, size: Int) = Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
    val face = who?.face
    if (face != null) Image(face.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Text(title.takeIf { who?.name != null }?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#", style = if (size > 60) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleMedium)
}

/** The name of the SIM card, when there is more than one. */
@Composable
private fun simName(a: CallActivity, h: PhoneAccountHandle?): String? = remember(h) {
    val t = a.getSystemService(TelecomManager::class.java)
    runCatching { if (h == null || t.callCapablePhoneAccounts.size < 2) null else t.getPhoneAccount(h)?.label?.toString() }.getOrNull()
}

@Composable
private fun Head(a: CallActivity, l: Line, turn: Int, small: Boolean) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(l, l.phase, turn) { while (l.phase == Phase.ACTIVE) { now = System.currentTimeMillis(); delay(1000 - (now - l.call.details.connectTimeMillis).mod(1000L)) } }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (!small) Face(l.who, l.title, 120)
    Text(l.title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (l.who?.name != null && l.number.isNotEmpty()) Text("${Names.pretty(l.number)}  ${l.who?.kind.orEmpty()}", color = muted)
    val network = l.call.details.callerDisplayName?.takeIf { it.isNotBlank() && l.who?.name == null && l.phase == Phase.RINGING && l.call.details.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED }
    if (network != null) Text("The network says: $network", color = muted)
    val state = when (l.phase) {
        Phase.CHOOSE -> "Which SIM card?"
        Phase.RINGING -> "Incoming call"
        Phase.CALLING -> if (l.call.details.state == Call.STATE_PULLING_CALL) "Fetching the call…" else "Calling…"
        Phase.ACTIVE -> Dial.time((now - l.call.details.connectTimeMillis) / 1000)
        Phase.HELD -> "On hold"
        else -> "Call ended"
    }
    Text(listOfNotNull(state, simName(a, l.call.details.accountHandle)).joinToString(" · "), Modifier.padding(top = 6.dp), color = muted)
    when (l.call.details.callerNumberVerificationStatus) {
        Connection.VERIFICATION_STATUS_FAILED -> if (l.phase == Phase.RINGING) Text("The network says this number may be faked", Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.error)
        Connection.VERIFICATION_STATUS_PASSED -> if (l.phase == Phase.RINGING) Text("Number confirmed by the network", Modifier.padding(top = 6.dp), color = muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Other(l: Line) = Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(l.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(when (l.phase) { Phase.HELD -> "On hold"; Phase.ACTIVE -> "Active"; Phase.RINGING -> "Ringing"; else -> "" }, style = MaterialTheme.typography.bodySmall)
    TextButton({ Calls.hangUp(l) }) { Text("End") }
}

@Composable
private fun Round(icon: ImageVector, what: String, color: Color, size: Int, onClick: () -> Unit) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(color).clickable(role = Role.Button, onClickLabel = what, onClick = onClick), Alignment.Center) { Icon(icon, what, Modifier.size((size / 2).dp), tint = Color.White) }

@Composable
private fun SimChoice(a: CallActivity, l: Line) {
    val t = a.getSystemService(TelecomManager::class.java)
    val sims = remember(l) { runCatching { t.callCapablePhoneAccounts.map { it to (t.getPhoneAccount(it)?.label?.toString() ?: "SIM card") } }.getOrDefault(emptyList()) }
    for ((h, name) in sims) TextButton({ Calls.choose(l, h) }, Modifier.fillMaxWidth()) { Text(name, style = MaterialTheme.typography.titleLarge) }
    TextButton({ l.call.disconnect() }, Modifier.padding(bottom = 24.dp)) { Text("Cancel") }
}

/** Answer by sliding, so a pocket can't do it. Screen readers get two plain buttons. */
@Composable
private fun Ringing(a: CallActivity, l: Line) {
    var writing by remember { mutableStateOf(false) }
    if (l.can(Call.Details.CAPABILITY_RESPOND_VIA_TEXT)) TextButton({ writing = true }) { Icon(Icons.AutoMirrored.Outlined.Message, null); Text("Answer with a message", Modifier.padding(start = 8.dp)) }
    val reader = remember { a.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled }
    if (reader) Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.SpaceEvenly) {
        Round(Icons.Outlined.CallEnd, "Refuse", Red, 84) { Calls.hangUp(l) }
        Round(Icons.Outlined.Call, "Answer", Green, 84) { Calls.answer(l) }
    } else BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 24.dp).height(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        val way = with(LocalDensity.current) { ((maxWidth - 84.dp) / 2).toPx() }
        var x by remember(l) { mutableFloatStateOf(0f) }
        Icon(Icons.Outlined.CallEnd, null, Modifier.align(Alignment.CenterStart).padding(start = 26.dp).size(32.dp), tint = Red)
        Icon(Icons.Outlined.Call, null, Modifier.align(Alignment.CenterEnd).padding(end = 26.dp).size(32.dp), tint = Green)
        Box(
            Modifier.offset { IntOffset(x.roundToInt(), 0) }.size(84.dp).clip(CircleShape).background(if (x > way / 3) Green else if (x < -way / 3) Red else MaterialTheme.colorScheme.primary)
                .semantics { contentDescription = "Slide right to answer, left to refuse" }
                .draggable(rememberDraggableState { x = (x + it).coerceIn(-way, way) }, Orientation.Horizontal, onDragStopped = { if (x > way * 0.75f) Calls.answer(l) else if (x < -way * 0.75f) Calls.hangUp(l); x = 0f }),
            Alignment.Center,
        ) { Icon(Icons.Outlined.PhoneInTalk, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimary) }
    }
    if (writing) {
        var own by remember { mutableStateOf("") }
        AlertDialog({ writing = false }, { TextButton({ writing = false; Calls.refuse(l, own.trim()) }, enabled = own.isNotBlank()) { Text("Send") } }, dismissButton = { TextButton({ writing = false }) { Text("Cancel") } },
            title = { Text("Refuse and write") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (t in listOf("I can't talk now. What's up?", "I'll call you right back.", "I'll call you later.", "I can't talk now. Call me later?")) Text(t, Modifier.fillMaxWidth().clickable { writing = false; Calls.refuse(l, t) }.padding(vertical = 12.dp))
                    OutlinedTextField(own, { own = it.take(300) }, label = { Text("Your own words") })
                }
            })
    }
}

@Composable
private fun Key(icon: ImageVector, text: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.width(96.dp).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(if (on) c.primary else c.surfaceVariant).clickable(enabled, onClickLabel = text, role = Role.Button, onClick = onClick).semantics { contentDescription = text; selected = on },
            Alignment.Center,
        ) { Icon(icon, null, Modifier.size(28.dp), tint = (if (on) c.onPrimary else c.onSurface).copy(alpha = if (enabled) 1f else 0.35f)) }
        Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.onSurface.copy(alpha = if (enabled) 1f else 0.5f))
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
            when (route) { CallAudioState.ROUTE_BLUETOOTH -> Icons.Outlined.Bluetooth; CallAudioState.ROUTE_WIRED_HEADSET -> if (many) Icons.Outlined.Headset else Icons.AutoMirrored.Outlined.VolumeUp; else -> Icons.AutoMirrored.Outlined.VolumeUp },
            if (many) "Sound" else "Speaker", route == CallAudioState.ROUTE_SPEAKER || route == CallAudioState.ROUTE_BLUETOOTH,
        ) { if (many) routes = true else s.setAudioRoute(if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) }
        val waiting = Calls.top.firstOrNull { it !== l && it.phase == Phase.HELD }
        if (waiting != null && !held) Key(Icons.Outlined.SwapCalls, "Swap") { waiting.call.unhold() }
        else Key(Icons.Outlined.Pause, "Hold", held, held || l.can(Call.Details.CAPABILITY_HOLD)) { if (held) l.call.unhold() else l.call.hold() }
        // Some networks name the partner on one of the two calls only.
        val partner = l.partners.firstOrNull() ?: Calls.top.firstOrNull { it !== l && l.call in it.partners }?.call
        if (partner != null || l.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) Key(Icons.AutoMirrored.Outlined.CallMerge, "Merge") { if (partner != null) l.call.conference(partner) else l.call.mergeConference() }
        else Key(Icons.Outlined.AddIcCall, "Add call") { a.openKeypad() }
        if (l.isGroup && l.members.isNotEmpty()) Key(Icons.Outlined.Groups, "People", onClick = onMembers)
    }
    if (routes && audio != null) AlertDialog({ routes = false }, { TextButton({ routes = false }) { Text("Close") } }, title = { Text("Sound through") }, text = {
        Column {
            @Composable fun choice(text: String, on: Boolean, go: () -> Unit) = Text(if (on) "$text  ✓" else text, Modifier.fillMaxWidth().clickable { go(); routes = false }.padding(vertical = 13.dp))
            val mask = audio.supportedRouteMask
            if (mask and CallAudioState.ROUTE_EARPIECE != 0) choice("Phone", route == CallAudioState.ROUTE_EARPIECE) { s.setAudioRoute(CallAudioState.ROUTE_EARPIECE) }
            if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) choice("Headset", route == CallAudioState.ROUTE_WIRED_HEADSET) { s.setAudioRoute(CallAudioState.ROUTE_WIRED_HEADSET) }
            choice("Speaker", route == CallAudioState.ROUTE_SPEAKER) { s.setAudioRoute(CallAudioState.ROUTE_SPEAKER) }
            val devices = audio.supportedBluetoothDevices
            if (devices.size < 2) choice(devices.firstOrNull()?.let(::nameOf) ?: "Bluetooth", route == CallAudioState.ROUTE_BLUETOOTH) { s.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH) }
            else for (d in devices) choice(nameOf(d), route == CallAudioState.ROUTE_BLUETOOTH && audio.activeBluetoothDevice == d) { s.requestBluetoothAudio(d) }
        }
    })
}

private fun nameOf(d: BluetoothDevice): String = runCatching { d.alias ?: d.name }.getOrNull() ?: "Bluetooth"

@Composable
private fun Tones(l: Line) {
    Text(l.typed.ifEmpty { " " }, Modifier.padding(8.dp), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.StartEllipsis)
    Keypad({ c -> l.typed += c; l.call.playDtmfTone(c) }, { l.call.stopDtmfTone() })
}

@Composable
private fun Members(l: Line, onDone: () -> Unit) {
    Calls.turn
    AlertDialog(onDone, { TextButton(onDone) { Text("Close") } }, title = { Text("In this call") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (child in l.members) {
                val c = Calls.lines.firstOrNull { it.call == child } ?: continue
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (c.can(Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE)) TextButton({ child.splitFromConference() }) { Text("Talk alone") }
                    if (c.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE)) TextButton({ child.disconnect() }) { Text("End") }
                }
            }
        }
    })
}
