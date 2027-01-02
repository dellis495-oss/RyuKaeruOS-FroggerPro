// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.Phase
import org.froggerpro.phone.core.Stage

/** One call, with what is known about the other side. */
class Line(val call: Call) {
    var who by mutableStateOf<Who?>(null)
    /** The rest of a number after a ";", waiting for the owner. */
    var waiting by mutableStateOf<String?>(null)
    var typed by mutableStateOf("")
    val number: String = call.details.handle?.takeIf { it.scheme == "tel" || it.scheme == "sip" }?.schemeSpecificPart.orEmpty()
    // Android changes the call in place. Reading the counter makes every part of the screen that looks at a call follow it.
    private val now: Call.Details get() { Calls.turn; return call.details }
    val isGroup get() = now.hasProperty(Call.Details.PROPERTY_CONFERENCE)
    fun can(what: Int) = now.can(what)
    val partners: List<Call> get() { Calls.turn; return call.conferenceableCalls }
    val members: List<Call> get() { Calls.turn; return call.children }

    val phase: Phase get() = when (now.state) {
        Call.STATE_SELECT_PHONE_ACCOUNT -> Phase.CHOOSE
        Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> Phase.RINGING
        Call.STATE_ACTIVE -> Phase.ACTIVE
        Call.STATE_HOLDING -> Phase.HELD
        Call.STATE_DISCONNECTING -> Phase.ENDING
        Call.STATE_DISCONNECTED -> Phase.ENDED
        else -> Phase.CALLING
    }

    val title: String get() = when {
        isGroup -> "Group call"
        call.details.handle?.scheme == "voicemail" -> "Voicemail"
        who?.name != null -> who!!.name!!
        call.details.handlePresentation == TelecomManager.PRESENTATION_RESTRICTED -> "Hidden number"
        call.details.handlePresentation == TelecomManager.PRESENTATION_PAYPHONE -> "Payphone"
        number.isNotEmpty() -> Names.pretty(number)
        else -> "Unknown number"
    }
}

/** The calls of this moment. Changed only on the main thread, by the service below. */
object Calls {
    var service: CallService? = null
    var lines by mutableStateOf<List<Line>>(emptyList())
    var audio by mutableStateOf<CallAudioState?>(null)
    /** Counts up with every change, so the screens read the calls anew. */
    var turn by mutableIntStateOf(0)
    /** Why the last call ended, when that matters. */
    var ended by mutableStateOf<String?>(null)

    /** The call screen is in front, so a notice need not pop up over it. */
    var open = false
        set(value) { if (field != value) { field = value; service?.changed() } }

    val top get() = lines.filter { it.call.parent == null }
    val front: Line? get() = Stage.front(top) { it.phase }
    val atEar get() = Stage.atEar(lines.map { it.phase }, audio?.route == CallAudioState.ROUTE_EARPIECE)

    fun answer(l: Line) = l.call.answer(VideoProfile.STATE_AUDIO_ONLY)
    fun hangUp(l: Line) { if (l.phase == Phase.RINGING) l.call.reject(false, null) else l.call.disconnect() }
    fun refuse(l: Line, text: String) = l.call.reject(true, text)
    fun choose(l: Line, sim: PhoneAccountHandle) = l.call.phoneAccountSelected(sim, false)
}

/**
 * Android hands calls to this service while this is the phone app. Emergency calls go to the phone app that
 * comes with the system, and so does any call during which this service breaks.
 */
class CallService : InCallService() {
    private val main = Handler(Looper.getMainLooper())
    private var fronted: List<Any>? = null

    private val watch = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = changed()
        override fun onDetailsChanged(call: Call, details: Call.Details) = changed()
        override fun onParentChanged(call: Call, parent: Call?) = changed()
        override fun onChildrenChanged(call: Call, children: List<Call>) = changed()
        override fun onConferenceableCallsChanged(call: Call, calls: List<Call>) = changed()
        override fun onPostDialWait(call: Call, remaining: String) { Calls.lines.firstOrNull { it.call == call }?.waiting = remaining; changed() }
    }

    override fun onCreate() {
        super.onCreate()
        Calls.service = this
        channels(this)
    }

    override fun onCallAdded(call: Call) {
        val line = Line(call)
        Calls.ended = null
        Calls.lines += line
        call.registerCallback(watch, main)
        if (line.number.isNotEmpty()) thread { val who = runCatching { Names.of(this, line.number) }.getOrNull(); main.post { line.who = who; changed() } }
        changed()
        // A call the owner starts shows at once. Android decides whether a ringing one may cover the screen.
        if (line.phase != Phase.RINGING) show(this)
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(watch)
        val cause = call.details.disconnectCause
        if (cause != null && cause.code in setOf(DisconnectCause.ERROR, DisconnectCause.BUSY, DisconnectCause.RESTRICTED, DisconnectCause.CONNECTION_MANAGER_NOT_SUPPORTED))
            Calls.ended = cause.description?.toString()?.ifBlank { null } ?: cause.label?.toString()?.ifBlank { null } ?: if (cause.code == DisconnectCause.BUSY) "Busy" else "The call did not work"
        Calls.lines = Calls.lines.filter { it.call != call }
        changed()
    }

    @Deprecated("Newer audio calls need Android 14, this one works everywhere")
    override fun onCallAudioStateChanged(state: CallAudioState) { Calls.audio = state; changed() }
    override fun onBringToForeground(showDialpad: Boolean) = show(this)
    override fun onSilenceRinger() = changed()

    override fun onDestroy() {
        Calls.service = null
        Calls.lines = emptyList()
        Calls.audio = null
        Calls.turn++
        super.onDestroy()
    }

    internal fun changed() {
        Calls.turn++
        val l = Calls.front
        if (l == null || l.phase == Phase.ENDED) { fronted = null; stopForeground(STOP_FOREGROUND_REMOVE); return }
        // Posting again only when something shown has changed, or a ringing call would jump about.
        val now = listOf(System.identityHashCode(l), l.phase, l.title, l.who?.face != null, Calls.open)
        if (now == fronted) return
        fronted = now
        runCatching { startForeground(1, notice(l), ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL) }
            .onFailure { Log.w("Phone", "No call notice: ${it.javaClass.name}"); show(this) } // without a notice the screen itself must show
    }

    private fun notice(l: Line): Notification {
        val ringing = l.phase == Phase.RINGING
        val open = PendingIntent.getActivity(this, 1, screen(this), PendingIntent.FLAG_IMMUTABLE)
        fun press(what: String) = PendingIntent.getBroadcast(this, 2, Intent(what, null, this, CallButtons::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Answering goes through the screen, so it is open afterwards.
        val answer = PendingIntent.getActivity(this, 3, screen(this).setAction("answer"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val person = Person.Builder().setName(l.title).setImportant(true).apply { l.who?.face?.let { setIcon(Icon.createWithBitmap(it)) } }.build()
        val b = Notification.Builder(this, if (ringing && !Calls.open) RINGING else ONGOING).setSmallIcon(R.drawable.ic_notice).setContentIntent(open).setOngoing(true).setCategory(Notification.CATEGORY_CALL)
            .setStyle(if (ringing) Notification.CallStyle.forIncomingCall(person, press("refuse"), answer) else Notification.CallStyle.forOngoingCall(person, press("hangup")))
            .setContentText(when (l.phase) { Phase.RINGING -> "Incoming call"; Phase.HELD -> "On hold"; Phase.CALLING -> "Calling…"; else -> "Call" })
        if (ringing && !Calls.open) b.setFullScreenIntent(open, true)
        if (l.phase == Phase.ACTIVE && l.call.details.connectTimeMillis > 0) b.setWhen(l.call.details.connectTimeMillis).setUsesChronometer(true).setShowWhen(true)
        return b.build()
    }

    companion object {
        private const val RINGING = "ringing"
        private const val ONGOING = "ongoing"
        fun screen(c: Context) = Intent(c, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        fun show(c: Context) { runCatching { c.startActivity(screen(c)) } }
        /** Android itself rings, so the notices stay silent. */
        private fun channels(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(RINGING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) },
            NotificationChannel(ONGOING, "Running calls", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false) },
        ))
    }
}

/** The buttons of the notice. */
class CallButtons : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val l = Calls.front ?: return
        // A late press on "refuse" must not end a call that was answered meanwhile.
        if (i.action == "refuse" && l.phase != Phase.RINGING) return
        Calls.hangUp(l)
    }
}
