// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone

import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallMissed
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Voicemail
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.ActionTileRow
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.StatusPill
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.History
import org.froggerpro.phone.core.Past
import org.froggerpro.phone.core.Phase
import org.froggerpro.phone.core.Typed

enum class Tab { FAVOURITES, RECENT, KEYPAD }

class MainActivity : ComponentActivity() {
    internal var role by mutableStateOf(false)
    internal var tab by mutableStateOf(Tab.KEYPAD)
    internal var typed by mutableStateOf("")
    internal var people by mutableStateOf<List<Entry>?>(null)
    internal var past by mutableStateOf<List<List<Past>>?>(null)
    private var limit = 300
    private var watching = false
    private var loading: Job? = null
    private var tones: ToneGenerator? = null
    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val changes = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) = refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent) else { tab = Tab.entries[savedInstanceState.getInt("tab")]; typed = savedInstanceState.getString("typed").orEmpty() }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) { App(this) } } }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab.ordinal); out.putString("typed", typed) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    override fun onStart() {
        super.onStart()
        refresh()
        val audible = Settings.System.getInt(contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1 && getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL
        tones = if (audible) runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 70) }.getOrNull() else null
    }

    override fun onResume() { super.onResume(); if (!role) refresh() }

    override fun onStop() {
        contentResolver.unregisterContentObserver(changes)
        watching = false
        tones?.release(); tones = null
        super.onStop()
    }

    /** Other apps can fill in a number. Only the owner calls it. */
    private fun take(i: Intent) {
        // Android hands over the same request again when it restarts the app. Each one counts once.
        setIntent(Intent(Intent.ACTION_MAIN))
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val data = i.data
        when {
            i.action == Intent.ACTION_CALL_BUTTON || i.action == "com.android.phone.action.RECENT_CALLS" || i.type == CallLog.Calls.CONTENT_TYPE || (data != null && data.authority == CallLog.AUTHORITY) -> if (Calls.front != null) CallService.show(this) else tab = Tab.RECENT
            i.action == Intent.ACTION_DIAL || i.action == Intent.ACTION_VIEW || i.action == "com.android.phone.action.TOUCH_DIALER" -> {
                tab = Tab.KEYPAD
                if (data?.scheme == "tel") typed = Dial.fromTel(data.schemeSpecificPart.orEmpty())
                else if (data?.scheme == "voicemail") voicemail()
            }
        }
    }

    internal fun refresh() {
        role = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)
        if (!role) return
        if (!watching) runCatching {
            contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, changes)
            contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, changes)
            watching = true
        }
        loading?.cancel()
        loading = lifecycleScope.launch {
            delay(if (past == null) 0 else 150) // changes often come in groups
            Names.forget()
            val (calls, all) = withContext(Dispatchers.IO) { runCatching { Names.past(this@MainActivity, limit) }.getOrNull() to runCatching { Names.entries(this@MainActivity) }.getOrNull() }
            past = calls?.let(History::group) ?: past ?: emptyList()
            people = all ?: people ?: emptyList()
            if (tab == Tab.RECENT) seen()
        }
    }

    internal fun more() { if ((past?.sumOf { it.size } ?: 0) >= limit) { limit *= 2; refresh() } }
    internal fun seen() { if (role) lifecycleScope.launch(Dispatchers.IO) { runCatching { Names.seen(this@MainActivity) } } }
    internal fun requestRole() = askRole.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_DIALER))

    internal fun call(number: String) {
        when (val t = Dial.typed(number)) {
            Typed.Nothing -> if ('@' in number) place(Uri.fromParts("sip", number, null))
            Typed.Serial -> { typed = ""; go(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
            is Typed.Secret -> { typed = ""; runCatching { getSystemService(TelephonyManager::class.java).sendDialerSpecialCode(t.code) }.onFailure { say("This code does not work here") } }
            is Typed.Number -> place(Uri.fromParts("tel", t.number, null))
        }
    }

    internal fun voicemail() {
        if (getSystemService(TelephonyManager::class.java).let { runCatching { it.voiceMailNumber }.getOrNull().isNullOrEmpty() }) say("No voicemail number is set") else place(Uri.fromParts("voicemail", "", null))
    }

    private fun place(uri: Uri) = runCatching { getSystemService(TelecomManager::class.java).placeCall(uri, Bundle()); typed = "" }.onFailure { say("The call did not work") }

    internal fun press(c: Char) {
        typed += c
        val tone = when (c) { '*' -> ToneGenerator.TONE_DTMF_S; '#' -> ToneGenerator.TONE_DTMF_P; else -> ToneGenerator.TONE_DTMF_0 + (c - '0') }
        runCatching { tones?.startTone(tone, 150) }
        // Codes of the system work without the green button, as everywhere.
        when (Dial.typed(typed)) { is Typed.Secret, Typed.Serial -> call(typed); else -> Unit }
    }

    internal fun paste() {
        val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val n = Dial.clean(text.take(200))
        if (n.any(Char::isDigit)) typed = n else say("There is no number to paste")
    }

    internal fun io(work: () -> Unit) { lifecycleScope.launch { withContext(Dispatchers.IO) { runCatching(work) }.onFailure { say("This did not work") }; refresh() } }
    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    internal fun go(intent: Intent) { runCatching { startActivity(intent) }.onFailure { say("No app can do this") } }
    internal fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("number", text))
    internal fun message(number: String) = go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))
    internal fun openContacts() = go(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    internal fun addContact(number: String) = go(Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, number))
}

@Composable
private fun App(a: MainActivity) {
    if (!a.role) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .safeDrawingPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            EmptyStateCard(
                icon = Icons.Outlined.Call,
                title = "Default Phone App",
                subtitle = "Android gives your calls only to the app you choose for them. Phone has no internet access. Emergency calls always work, also without this choice.",
                actionLabel = "Use for calls",
                onAction = { a.requestRole() },
            )
        }
        return
    }
    BackHandler(a.tab == Tab.KEYPAD && a.typed.isNotEmpty()) { a.typed = "" }
    var recentMenu by remember { mutableStateOf(false) }
    var onlyMissed by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    Calls.turn
    val activeCall = Calls.front
    val newMissed = remember(a.past) {
        a.past?.flatten()?.count { it.isNew && it.type == CallLog.Calls.MISSED_TYPE } ?: 0
    }
    val tabIcon = when (a.tab) {
        Tab.FAVOURITES -> Icons.Outlined.Star
        Tab.RECENT -> Icons.Outlined.History
        Tab.KEYPAD -> Icons.Outlined.Dialpad
    }
    val tabTitle = when (a.tab) {
        Tab.FAVOURITES -> "Favourites"
        Tab.RECENT -> if (onlyMissed) "Missed Calls" else "Recent Calls"
        Tab.KEYPAD -> "Phone"
    }
    val tabSubtitle = when (a.tab) {
        Tab.FAVOURITES -> {
            val count = a.people?.filter { it.starred }?.map { it.contact }?.distinct()?.size ?: 0
            if (count == 0) "Quick-dial starred contacts" else "$count starred ${if (count == 1) "contact" else "contacts"}"
        }
        Tab.RECENT -> {
            val total = a.past?.size ?: 0
            if (onlyMissed) "Filtered to missed calls" else "$total recent ${if (total == 1) "entry" else "entries"}"
        }
        Tab.KEYPAD -> if (activeCall != null) "Call in progress" else "Direct offline dialer"
    }

    val navItems = remember(newMissed) {
        listOf(
            KaeruNavItem("Favourites", Icons.Outlined.Star, Icons.Filled.Star),
            KaeruNavItem("Recent", Icons.Outlined.History, Icons.Filled.History, badgeCount = newMissed),
            KaeruNavItem("Keypad", Icons.Outlined.Dialpad, Icons.Filled.Dialpad),
            KaeruNavItem("Contacts", Icons.Outlined.People, Icons.Filled.People),
        )
    }

    Column(Modifier.fillMaxSize().background(KaeruTokens.Obsidian)) {
        KaeruTopBar(
            title = tabTitle,
            subtitle = tabSubtitle,
            icon = tabIcon,
            liveDot = activeCall != null,
            actions = {
                if (a.tab == Tab.RECENT) {
                    Box {
                        IconButton(onClick = { recentMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More", tint = KaeruTokens.TextSecondary)
                        }
                        DropdownMenu(
                            expanded = recentMenu,
                            onDismissRequest = { recentMenu = false },
                            containerColor = KaeruTokens.SurfaceElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text("Blocked numbers") },
                                onClick = { recentMenu = false; a.go(a.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent()) },
                            )
                            DropdownMenuItem(
                                text = { Text("Call settings") },
                                onClick = { recentMenu = false; a.go(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)) },
                            )
                            if (!a.past.isNullOrEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Clear call history", color = KaeruTokens.Crimson) },
                                    onClick = { recentMenu = false; clearing = true },
                                )
                            }
                        }
                    }
                }
            },
        )
        activeCall?.let { live ->
            LiveCallBanner(live) { CallService.show(a) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (a.tab) {
                Tab.FAVOURITES -> Favourites(a)
                Tab.RECENT -> Recent(a, onlyMissed = onlyMissed, onToggleMissed = { onlyMissed = it })
                Tab.KEYPAD -> KeypadScreen(a)
            }
        }
        KaeruNavBar(
            items = navItems,
            selectedIndex = a.tab.ordinal,
            onSelect = { idx ->
                if (idx == 3) {
                    a.openContacts()
                } else {
                    val chosen = Tab.entries[idx]
                    a.tab = chosen
                    if (chosen == Tab.RECENT) a.seen()
                }
            },
        )
    }

    if (clearing) {
        KaeruAlertDialog(
            onDismissRequest = { clearing = false },
            confirmButton = {
                TextButton(onClick = { clearing = false; a.io { Names.deleteAll(a) } }) {
                    Text("Clear", color = KaeruTokens.Crimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { clearing = false }) { Text("Cancel") }
            },
            title = { Text("Clear the whole list?") },
            text = { Text("This removes all recent call records and cannot be undone.") },
        )
    }
}

@Composable
private fun LiveCallBanner(l: Line, onReturn: () -> Unit) {
    val shape = remember { RoundedCornerShape(14.dp) }
    val bannerBg = remember {
        Brush.horizontalGradient(
            listOf(
                KaeruTokens.ActivePill,
                KaeruTokens.Emerald.copy(alpha = 0.28f),
                KaeruTokens.ActivePill,
            ),
        )
    }
    val stateLabel = when (l.phase) {
        Phase.RINGING -> "RINGING"
        Phase.HELD -> "ON HOLD"
        Phase.CALLING -> "CALLING"
        else -> "LIVE"
    }
    val pillColor = if (l.phase == Phase.HELD) KaeruTokens.Amber else KaeruTokens.EmeraldGlow
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(shape)
            .background(bannerBg)
            .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.55f), shape)
            .clickable(role = Role.Button, onClick = onReturn)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(KaeruTokens.Emerald.copy(alpha = 0.22f))
                .border(1.dp, KaeruTokens.EmeraldGlow.copy(alpha = 0.50f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.PhoneInTalk, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "Return to call",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = KaeruTokens.EmeraldGlow,
            )
            Text(
                text = l.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatusPill(stateLabel, pillColor)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Small(a: MainActivity, name: String, photo: String?, accent: Color = KaeruTokens.Emerald) {
    val face by produceState<android.graphics.Bitmap?>(null, photo) { value = withContext(Dispatchers.IO) { Names.face(a, photo) } }
    val bg = remember(accent) {
        Brush.verticalGradient(listOf(KaeruTokens.SurfaceElevated, KaeruTokens.CardSheenBottom))
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.34f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        face?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } ?: Text(
            text = name.firstOrNull { it.isLetter() }?.uppercase() ?: "#",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = accent,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRow(a: MainActivity, e: Entry, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
            .combinedClickable(onLongClick = onHold, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Small(a, e.name, e.photo)
            Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
                Text(
                    e.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = KaeruTokens.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        Names.pretty(e.number),
                        fontSize = 13.sp,
                        color = KaeruTokens.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    if (e.kind.isNotBlank()) {
                        StatusPill(e.kind, KaeruTokens.SlateMuted)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(KaeruTokens.ActivePill)
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Call, contentDescription = "Call ${e.name}", tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun Favourites(a: MainActivity) = Column(Modifier.fillMaxSize()) {
    var which by remember { mutableStateOf<List<Entry>?>(null) }
    val stars = a.people?.filter { it.starred }?.groupBy { it.contact }?.values?.toList()
    if (stars == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator(color = KaeruTokens.Emerald)
        }
    } else if (stars.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
            EmptyStateCard(
                icon = Icons.Outlined.Star,
                title = "No Favourites Yet",
                subtitle = "Contacts with a star appear here for one-tap calling.",
                actionLabel = "Open Contacts",
                onAction = { a.openContacts() },
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        ) {
            items(stars, { it[0].contact }) { n ->
                val e = n.firstOrNull { it.first } ?: n[0]
                PersonRow(a, e, { if (n.size > 1) which = n }) {
                    if (n.size > 1 && n.none { it.first }) which = n else a.call(e.number)
                }
            }
        }
    }
    which?.let { n ->
        KaeruAlertDialog(
            onDismissRequest = { which = null },
            confirmButton = { TextButton({ which = null }) { Text("Cancel") } },
            title = { Text(n[0].name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (e in n) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { which = null; a.call(e.number) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                Names.pretty(e.number),
                                Modifier.weight(1f),
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (e.kind.isNotBlank()) StatusPill(e.kind, KaeruTokens.Emerald)
                        }
                    }
                }
            },
        )
    }
}

// ---- finished calls ----

private fun kindOf(t: Int) = when (t) {
    CallLog.Calls.INCOMING_TYPE -> "Incoming"
    CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
    CallLog.Calls.MISSED_TYPE -> "Missed"
    CallLog.Calls.REJECTED_TYPE -> "Refused"
    CallLog.Calls.BLOCKED_TYPE -> "Blocked"
    CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"
    CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> "Answered elsewhere"
    else -> "Call"
}

private fun iconOf(t: Int) = when (t) {
    CallLog.Calls.OUTGOING_TYPE -> Icons.AutoMirrored.Outlined.CallMade
    CallLog.Calls.MISSED_TYPE -> Icons.AutoMirrored.Outlined.CallMissed
    CallLog.Calls.BLOCKED_TYPE, CallLog.Calls.REJECTED_TYPE -> Icons.Outlined.Block
    CallLog.Calls.VOICEMAIL_TYPE -> Icons.Outlined.Voicemail
    else -> Icons.AutoMirrored.Outlined.CallReceived
}

private fun colorOf(t: Int): Color = when (t) {
    CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> KaeruTokens.Emerald
    CallLog.Calls.OUTGOING_TYPE -> KaeruTokens.Cyan
    CallLog.Calls.MISSED_TYPE -> KaeruTokens.Crimson
    CallLog.Calls.BLOCKED_TYPE, CallLog.Calls.REJECTED_TYPE -> KaeruTokens.Amber
    CallLog.Calls.VOICEMAIL_TYPE -> KaeruTokens.Violet
    else -> KaeruTokens.SlateMuted
}

private fun hiddenName(p: Past): String? = when (p.hidden) {
    CallLog.Calls.PRESENTATION_RESTRICTED -> "Hidden number"
    CallLog.Calls.PRESENTATION_PAYPHONE -> "Payphone"
    CallLog.Calls.PRESENTATION_UNKNOWN -> "Unknown number"
    else -> if (p.number.isEmpty()) "Unknown number" else null
}

@Composable
private fun FilterPill(
    label: String,
    count: Int,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(999.dp) }
    val bg by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.20f) else KaeruTokens.Surface,
        animationSpec = tween(180),
        label = "filterBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.60f) else KaeruTokens.BorderSubtle,
        animationSpec = tween(180),
        label = "filterBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) accent else KaeruTokens.TextSecondary,
        animationSpec = tween(180),
        label = "filterText",
    )
    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textColor)
        Text(
            "$count",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor.copy(alpha = 0.85f),
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun Recent(a: MainActivity, onlyMissed: Boolean, onToggleMissed: (Boolean) -> Unit) {
    var open by remember { mutableStateOf<List<Past>?>(null) }
    val all = a.past
    Column(Modifier.fillMaxSize()) {
        if (all == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(color = KaeruTokens.Emerald)
            }
            return@Column
        }
        val missedGroups = remember(all) {
            all.map { g -> g.filter { it.type == CallLog.Calls.MISSED_TYPE } }.filter { it.isNotEmpty() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterPill("All", all.size, !onlyMissed, KaeruTokens.Emerald) { onToggleMissed(false) }
            FilterPill("Missed", missedGroups.size, onlyMissed, KaeruTokens.Crimson) { onToggleMissed(true) }
        }
        val shown = if (onlyMissed) missedGroups else all
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                EmptyStateCard(
                    icon = if (onlyMissed) Icons.AutoMirrored.Outlined.CallMissed else Icons.Outlined.History,
                    title = if (onlyMissed) "No Missed Calls" else "No Recent Calls",
                    subtitle = if (onlyMissed) "You have no unanswered calls in your call log." else "Incoming, outgoing, and missed calls will appear here.",
                    actionLabel = if (onlyMissed) "Show All Calls" else "Open Keypad",
                    onAction = { if (onlyMissed) onToggleMissed(false) else a.tab = Tab.KEYPAD },
                )
            }
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(shown, { it[0].id }) { g -> PastRow(a, g) { open = g } }
            item { LaunchedEffect(all.size) { a.more() } }
        }
    }
    open?.let { g -> PastDialog(a, g) { open = null } }
}

@Composable
private fun whoOf(a: MainActivity, p: Past): Who? = produceState<Who?>(null, p.number, a.past) {
    if (p.number.isNotEmpty() && hiddenName(p) == null) value = withContext(Dispatchers.IO) { runCatching { Names.of(a, p.number) }.getOrNull() }
}.value

@Composable
private fun PastRow(a: MainActivity, g: List<Past>, onOpen: () -> Unit) {
    val p = g[0]
    val who = whoOf(a, p)
    val name = hiddenName(p) ?: who?.name ?: Names.pretty(p.number)
    val missed = p.type == CallLog.Calls.MISSED_TYPE
    val typeColor = colorOf(p.type)
    KaeruCard(
        accent = if (missed) KaeruTokens.Crimson else null,
        onClick = onOpen,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Small(a, who?.name.orEmpty(), who?.photo, accent = typeColor)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (missed) KaeruTokens.Crimson else KaeruTokens.TextPrimary,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (g.size > 1) {
                        StatusPill("${g.size}", typeColor)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(typeColor.copy(alpha = 0.16f))
                            .border(1.dp, typeColor.copy(alpha = 0.36f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(iconOf(p.type), contentDescription = kindOf(p.type), tint = typeColor, modifier = Modifier.size(12.dp))
                    }
                    Text(
                        text = kindOf(p.type),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = typeColor,
                    )
                    Text("·", fontSize = 12.sp, color = KaeruTokens.TextMuted)
                    Text(
                        text = DateUtils.formatSameDayTime(p.at, System.currentTimeMillis(), DateFormat.MEDIUM, DateFormat.SHORT).toString(),
                        fontSize = 12.sp,
                        color = KaeruTokens.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            if (hiddenName(p) == null) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(KaeruTokens.ActivePill)
                        .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.42f), CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Call $name") { a.call(p.number) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Call, contentDescription = "Call $name", tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}

@Composable
private fun PastDialog(a: MainActivity, g: List<Past>, onDone: () -> Unit) {
    val p = g[0]
    val who = whoOf(a, p)
    val can = hiddenName(p) == null
    var blocked by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(p) { if (can) blocked = withContext(Dispatchers.IO) { Names.isBlocked(a, p.number) } }
    KaeruAlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onDone) { Text("Close") } },
        title = {
            Column {
                Text(hiddenName(p) ?: who?.name ?: Names.pretty(p.number), fontWeight = FontWeight.Bold)
                if (who?.name != null) {
                    Text(
                        "${Names.pretty(p.number)}  ${who.kind}".trim(),
                        fontSize = 13.sp,
                        color = KaeruTokens.TextSecondary,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (c in g.take(10)) {
                    val col = colorOf(c.type)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(iconOf(c.type), contentDescription = null, tint = col, modifier = Modifier.size(14.dp))
                        Text(
                            "${kindOf(c.type)}, ${DateUtils.formatDateTime(a, c.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)}" + if (c.seconds > 0) ", ${Dial.time(c.seconds)}" else "",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                    }
                }
                if (g.size > 10) Text("and ${g.size - 10} more", fontSize = 12.sp, color = KaeruTokens.TextMuted)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Spacer(Modifier.height(2.dp))
                if (can) {
                    ActionTileRow(Icons.Outlined.Call, "Call", accent = KaeruTokens.Emerald) { onDone(); a.call(p.number) }
                    ActionTileRow(Icons.AutoMirrored.Outlined.Message, "Message", accent = KaeruTokens.Cyan) { onDone(); a.message(p.number) }
                    ActionTileRow(Icons.Outlined.Edit, "Edit before calling", accent = KaeruTokens.SlateMuted) { onDone(); a.typed = Dial.clean(p.number); a.tab = Tab.KEYPAD }
                    ActionTileRow(Icons.Outlined.ContentCopy, "Copy number", accent = KaeruTokens.SlateMuted) { onDone(); a.copy(p.number) }
                    if (who?.contact != null) {
                        ActionTileRow(Icons.Outlined.People, "Show contact", accent = KaeruTokens.Emerald) { onDone(); a.go(Intent(Intent.ACTION_VIEW, who.contact)) }
                    } else if (who != null) {
                        ActionTileRow(Icons.Outlined.PersonAdd, "Save to contacts", accent = KaeruTokens.Emerald) { onDone(); a.addContact(p.number) }
                    }
                    blocked?.let { b ->
                        ActionTileRow(Icons.Outlined.Block, if (b) "Unblock" else "Block", accent = KaeruTokens.Amber) {
                            onDone()
                            a.io { Names.block(a, p.number, !b) }
                            a.say(if (b) "Unblocked" else "Blocked")
                        }
                    }
                }
                ActionTileRow(
                    Icons.Outlined.Delete,
                    if (g.size > 1) "Delete these ${g.size} calls" else "Delete",
                    accent = KaeruTokens.Crimson,
                ) { onDone(); a.io { Names.delete(a, g) } }
            }
        },
    )
}

// ---- keypad ----

@Composable
private fun KeypadScreen(a: MainActivity) {
    val hits = remember(a.typed, a.people) {
        if (a.typed.isEmpty()) emptyList() else a.people.orEmpty().map { it to Dial.fits(it.name, it.number, a.typed) }.filter { it.second >= 0 }.sortedWith(compareBy({ it.second }, { !it.first.starred })).take(30).map { it.first }
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 6.dp),
        ) {
            items(hits) { e -> PersonRow(a, e) { a.call(e.number) } }
            if (hits.isEmpty() && a.typed.count(Char::isDigit) > 2 && !Dial.isCode(a.typed)) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        QuickDialActionCard(
                            icon = Icons.Outlined.PersonAdd,
                            label = "Save Contact",
                            accent = KaeruTokens.Emerald,
                            modifier = Modifier.weight(1f),
                            onClick = { a.addContact(a.typed) },
                        )
                        QuickDialActionCard(
                            icon = Icons.AutoMirrored.Outlined.Message,
                            label = "Send Message",
                            accent = KaeruTokens.Cyan,
                            modifier = Modifier.weight(1f),
                            onClick = { a.message(a.typed) },
                        )
                    }
                }
            }
        }
        NumberLine(a)
        Spacer(Modifier.height(6.dp))
        Keypad({ a.press(it) }, {}) { c ->
            when (c) {
                '0' -> { a.typed = a.typed.dropLast(1) + "+"; true }
                '1' -> if (a.typed == "1") { a.typed = ""; a.voicemail(); true } else false
                '*' -> { a.typed = a.typed.dropLast(1) + ","; true }
                '#' -> { a.typed = a.typed.dropLast(1) + ";"; true }
                else -> false
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CallFab {
                // An empty keypad brings back the number called last.
                if (a.typed.isNotEmpty()) a.call(a.typed)
                else a.past?.flatten()?.firstOrNull { it.type == CallLog.Calls.OUTGOING_TYPE && it.number.isNotEmpty() }?.let { a.typed = Dial.clean(it.number) }
            }
        }
    }
}

@Composable
private fun QuickDialActionCard(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    KaeruCard(modifier = modifier, accent = accent, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(9.dp))
            Text(
                label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CallFab(onClick: () -> Unit) {
    val fillBrush = remember {
        Brush.verticalGradient(listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald))
    }
    Box(
        modifier = Modifier
            .size(86.dp)
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(KaeruTokens.EmeraldGlow.copy(alpha = 0.34f), KaeruTokens.Emerald.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.minDimension / 2f,
                )
                onDrawBehind { drawCircle(glow) }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(fillBrush)
                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Call", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Call, contentDescription = "Call", modifier = Modifier.size(30.dp), tint = KaeruColors.onPrimary)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberLine(a: MainActivity) {
    val shape = remember { RoundedCornerShape(16.dp) }
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
            .height(60.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(44.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .combinedClickable(onLongClick = { menu = true }, onClickLabel = "Copy or paste") { menu = true },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = a.typed.ifEmpty { "Enter number" },
                fontSize = if (a.typed.isEmpty()) 17.sp else 30.sp,
                fontWeight = if (a.typed.isEmpty()) FontWeight.Medium else FontWeight.Bold,
                color = if (a.typed.isEmpty()) KaeruTokens.TextMuted else KaeruTokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                containerColor = KaeruTokens.SurfaceElevated,
            ) {
                if (a.typed.isNotEmpty()) DropdownMenuItem({ Text("Copy") }, { menu = false; a.copy(a.typed) })
                DropdownMenuItem({ Text("Paste") }, { menu = false; a.paste() })
            }
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(
                    if (a.typed.isEmpty()) Modifier
                    else Modifier
                        .background(KaeruTokens.SurfaceElevated)
                        .border(1.dp, KaeruTokens.BorderSubtle, CircleShape)
                        .combinedClickable(onLongClick = { a.typed = "" }) { a.typed = a.typed.dropLast(1) },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (a.typed.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = "Delete", tint = KaeruTokens.TextSecondary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private val KEYS = listOf(
    "1" to "", "2" to "ABC", "3" to "DEF",
    "4" to "GHI", "5" to "JKL", "6" to "MNO",
    "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    "*" to "", "0" to "+", "#" to "",
)

/** [onLong] says whether holding a key meant something. */
@Composable
internal fun Keypad(onDown: (Char) -> Unit, onUp: () -> Unit, onLong: (Char) -> Boolean = { false }) {
    val view = LocalView.current
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val long by rememberUpdatedState(onLong)
    val pressedBorder = remember { KaeruTokens.specularBorderBrush(KaeruTokens.Emerald) }
    val pressedBg = remember {
        Brush.verticalGradient(listOf(KaeruTokens.ActivePill, KaeruTokens.CardSheenBottom))
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in KEYS.chunked(3)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                for ((key, letters) in row) {
                    var pressed by remember(key) { mutableStateOf(false) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier
                                .size(66.dp)
                                .clip(CircleShape)
                                .background(if (pressed) pressedBg else KaeruTokens.CardSheenBrush)
                                .border(1.dp, if (pressed) pressedBorder else KaeruTokens.DefaultSpecularBorderBrush, CircleShape)
                                .semantics { contentDescription = key; onClick { down(key[0]); up(); true } }
                                .pointerInput(key) {
                                    detectTapGestures(
                                        onLongPress = { if (long(key[0])) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) },
                                        onPress = {
                                            pressed = true
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            down(key[0])
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                pressed = false
                                                up()
                                            }
                                        },
                                    )
                                },
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = key,
                                fontSize = 26.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (pressed) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (letters.isNotEmpty()) {
                                Text(
                                    text = letters,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.4.sp,
                                    color = if (key == "0") KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
