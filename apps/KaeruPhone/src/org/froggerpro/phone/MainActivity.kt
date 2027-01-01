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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallMissed
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Voicemail
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTheme
import org.froggerpro.phone.core.Dial
import org.froggerpro.phone.core.History
import org.froggerpro.phone.core.Past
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
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { App(this) } } }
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
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Android gives your calls only to the app you choose for them. Phone has no internet access. Emergency calls always work, also without this choice.")
            Button({ a.requestRole() }, Modifier.padding(top = 16.dp)) { Text("Use for calls") }
        }
        return
    }
    BackHandler(a.tab == Tab.KEYPAD && a.typed.isNotEmpty()) { a.typed = "" }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Calls.turn
        Calls.front?.let { l -> Text("Back to the call: ${l.title}", Modifier.fillMaxWidth().background(Green).clickable { CallService.show(a) }.padding(16.dp, 12.dp), color = androidx.compose.ui.graphics.Color.White) }
        Box(Modifier.weight(1f)) { when (a.tab) { Tab.FAVOURITES -> Favourites(a); Tab.RECENT -> Recent(a); Tab.KEYPAD -> KeypadScreen(a) } }
        NavigationBar(windowInsets = androidx.compose.foundation.layout.WindowInsets(0)) {
            @Composable fun tab(t: Tab, icon: ImageVector, name: String) = NavigationBarItem(a.tab == t, { a.tab = t; if (t == Tab.RECENT) a.seen() }, { Icon(icon, null) }, label = { Text(name, maxLines = 1) })
            tab(Tab.FAVOURITES, Icons.Outlined.Star, "Favourites"); tab(Tab.RECENT, Icons.Outlined.History, "Recent"); tab(Tab.KEYPAD, Icons.Outlined.Dialpad, "Keypad")
            NavigationBarItem(false, { a.openContacts() }, { Icon(Icons.Outlined.People, null) }, label = { Text("Contacts", maxLines = 1) })
        }
    }
}

@Composable
private fun Small(a: MainActivity, name: String, photo: String?) {
    val face by produceState<android.graphics.Bitmap?>(null, photo) { value = withContext(Dispatchers.IO) { Names.face(a, photo) } }
    Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        face?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Text(name.firstOrNull { it.isLetter() }?.uppercase() ?: "#")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRow(a: MainActivity, e: Entry, onHold: (() -> Unit)? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = onHold, onClick = onClick).padding(16.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Small(a, e.name, e.photo)
        Column(Modifier.padding(start = 14.dp)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Names.pretty(e.number)}  ${e.kind}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

@Composable
private fun Title(text: String, more: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall); more() }

@Composable
private fun Favourites(a: MainActivity) = Column(Modifier.fillMaxSize()) {
    var which by remember { mutableStateOf<List<Entry>?>(null) }
    Title("Favourites")
    val stars = a.people?.filter { it.starred }?.groupBy { it.contact }?.values?.toList()
    if (stars == null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    else if (stars.isEmpty()) Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Text("Contacts with a star appear here.", textAlign = TextAlign.Center) }
    else LazyColumn { items(stars, { it[0].contact }) { n -> val e = n.firstOrNull { it.first } ?: n[0]; PersonRow(a, e, { if (n.size > 1) which = n }) { if (n.size > 1 && n.none { it.first }) which = n else a.call(e.number) } } }
    which?.let { n ->
        AlertDialog({ which = null }, { TextButton({ which = null }) { Text("Cancel") } }, title = { Text(n[0].name) }, text = { Column { for (e in n) Text("${Names.pretty(e.number)}  ${e.kind}", Modifier.fillMaxWidth().clickable { which = null; a.call(e.number) }.padding(vertical = 13.dp)) } })
    }
}

// ---- finished calls ----

private fun kindOf(t: Int) = when (t) {
    CallLog.Calls.INCOMING_TYPE -> "Incoming"; CallLog.Calls.OUTGOING_TYPE -> "Outgoing"; CallLog.Calls.MISSED_TYPE -> "Missed"; CallLog.Calls.REJECTED_TYPE -> "Refused"
    CallLog.Calls.BLOCKED_TYPE -> "Blocked"; CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"; CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> "Answered elsewhere"; else -> "Call"
}

private fun iconOf(t: Int) = when (t) {
    CallLog.Calls.OUTGOING_TYPE -> Icons.AutoMirrored.Outlined.CallMade; CallLog.Calls.MISSED_TYPE -> Icons.AutoMirrored.Outlined.CallMissed
    CallLog.Calls.BLOCKED_TYPE, CallLog.Calls.REJECTED_TYPE -> Icons.Outlined.Block; CallLog.Calls.VOICEMAIL_TYPE -> Icons.Outlined.Voicemail; else -> Icons.AutoMirrored.Outlined.CallReceived
}

private fun hiddenName(p: Past): String? = when (p.hidden) { CallLog.Calls.PRESENTATION_RESTRICTED -> "Hidden number"; CallLog.Calls.PRESENTATION_PAYPHONE -> "Payphone"; CallLog.Calls.PRESENTATION_UNKNOWN -> "Unknown number"; else -> if (p.number.isEmpty()) "Unknown number" else null }

@Composable
private fun Recent(a: MainActivity) {
    var menu by remember { mutableStateOf(false) }
    var onlyMissed by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<List<Past>?>(null) }
    val all = a.past
    Column(Modifier.fillMaxSize()) {
        Title(if (onlyMissed) "Missed calls" else "Recent calls") {
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(if (onlyMissed) "All calls" else "Only missed calls") }, { menu = false; onlyMissed = !onlyMissed })
                    DropdownMenuItem({ Text("Blocked numbers") }, { menu = false; a.go(a.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent()) })
                    DropdownMenuItem({ Text("Call settings") }, { menu = false; a.go(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)) })
                    if (!all.isNullOrEmpty()) DropdownMenuItem({ Text("Clear the list") }, { menu = false; clearing = true })
                }
            }
        }
        if (all == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
        val shown = if (onlyMissed) all.map { g -> g.filter { it.type == CallLog.Calls.MISSED_TYPE } }.filter { it.isNotEmpty() } else all
        if (shown.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No calls") }; return@Column }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, { it[0].id }) { g -> PastRow(a, g) { open = g } }
            item { androidx.compose.runtime.LaunchedEffect(all.size) { a.more() } }
        }
    }
    open?.let { g -> PastDialog(a, g) { open = null } }
    if (clearing) AlertDialog({ clearing = false }, { TextButton({ clearing = false; a.io { Names.deleteAll(a) } }) { Text("Clear") } }, dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } }, title = { Text("Clear the whole list?") }, text = { Text("This can't be undone.") })
}

@Composable
private fun whoOf(a: MainActivity, p: Past): Who? = produceState<Who?>(null, p.number, a.past) { if (p.number.isNotEmpty() && hiddenName(p) == null) value = withContext(Dispatchers.IO) { runCatching { Names.of(a, p.number) }.getOrNull() } }.value

@Composable
private fun PastRow(a: MainActivity, g: List<Past>, onOpen: () -> Unit) {
    val p = g[0]
    val who = whoOf(a, p)
    val name = hiddenName(p) ?: who?.name ?: Names.pretty(p.number)
    val missed = p.type == CallLog.Calls.MISSED_TYPE
    val color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Small(a, who?.name.orEmpty(), who?.photo)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name + if (g.size > 1) "  (${g.size})" else "", maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(iconOf(p.type), kindOf(p.type), Modifier.size(15.dp), tint = color)
                Text(DateUtils.formatSameDayTime(p.at, System.currentTimeMillis(), DateFormat.MEDIUM, DateFormat.SHORT).toString(), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (hiddenName(p) == null) IconButton({ a.call(p.number) }) { Icon(Icons.Outlined.Call, "Call $name") }
    }
}

@Composable
private fun PastDialog(a: MainActivity, g: List<Past>, onDone: () -> Unit) {
    val p = g[0]
    val who = whoOf(a, p)
    val can = hiddenName(p) == null
    var blocked by remember { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(p) { if (can) blocked = withContext(Dispatchers.IO) { Names.isBlocked(a, p.number) } }
    @Composable fun line(text: String, go: () -> Unit) = Text(text, Modifier.fillMaxWidth().clickable { onDone(); go() }.padding(vertical = 12.dp))
    AlertDialog(onDone, { TextButton(onDone) { Text("Close") } }, title = { Text(hiddenName(p) ?: who?.name ?: Names.pretty(p.number)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (who?.name != null) Text("${Names.pretty(p.number)}  ${who.kind}", Modifier.padding(bottom = 8.dp))
            for (c in g.take(10)) Text(
                "${kindOf(c.type)}, ${DateUtils.formatDateTime(a, c.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)}" + if (c.seconds > 0) ", ${Dial.time(c.seconds)}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (g.size > 10) Text("and ${g.size - 10} more", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            if (can) {
                line("Call") { a.call(p.number) }
                line("Message") { a.message(p.number) }
                line("Change before calling") { a.typed = Dial.clean(p.number); a.tab = Tab.KEYPAD }
                line("Copy number") { a.copy(p.number) }
                if (who?.contact != null) line("Show contact") { a.go(Intent(Intent.ACTION_VIEW, who.contact)) } else if (who != null) line("Add to contacts") { a.addContact(p.number) }
                blocked?.let { b -> line(if (b) "Unblock" else "Block") { a.io { Names.block(a, p.number, !b) }; a.say(if (b) "Unblocked" else "Blocked") } }
            }
            line(if (g.size > 1) "Delete these ${g.size} calls" else "Delete") { a.io { Names.delete(a, g) } }
        }
    })
}

// ---- keypad ----

@Composable
private fun KeypadScreen(a: MainActivity) {
    val hits = remember(a.typed, a.people) {
        if (a.typed.isEmpty()) emptyList() else a.people.orEmpty().map { it to Dial.fits(it.name, it.number, a.typed) }.filter { it.second >= 0 }.sortedWith(compareBy({ it.second }, { !it.first.starred })).take(30).map { it.first }
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(hits) { e -> PersonRow(a, e) { a.call(e.number) } }
            if (hits.isEmpty() && a.typed.count(Char::isDigit) > 2 && !Dial.isCode(a.typed)) item {
                Text("Add to contacts", Modifier.fillMaxWidth().clickable { a.addContact(a.typed) }.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.primary)
                Text("Send a message", Modifier.fillMaxWidth().clickable { a.message(a.typed) }.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.primary)
            }
        }
        NumberLine(a)
        Keypad({ a.press(it) }, {}) { c ->
            when (c) { '0' -> { a.typed = a.typed.dropLast(1) + "+"; true }; '1' -> if (a.typed == "1") { a.typed = ""; a.voicemail(); true } else false; '*' -> { a.typed = a.typed.dropLast(1) + ","; true }; '#' -> { a.typed = a.typed.dropLast(1) + ";"; true }; else -> false }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp), Arrangement.Center) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(Green).clickable {
                // An empty keypad brings back the number called last.
                if (a.typed.isNotEmpty()) a.call(a.typed) else a.past?.flatten()?.firstOrNull { it.type == CallLog.Calls.OUTGOING_TYPE && it.number.isNotEmpty() }?.let { a.typed = Dial.clean(it.number) }
            }, Alignment.Center) { Icon(Icons.Outlined.Call, "Call", Modifier.size(34.dp), tint = androidx.compose.ui.graphics.Color.White) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberLine(a: MainActivity) = Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    var menu by remember { mutableStateOf(false) }
    Spacer(Modifier.width(48.dp))
    Box(Modifier.weight(1f).combinedClickable(onLongClick = { menu = true }, onClickLabel = "Copy or paste") { menu = true }, Alignment.Center) {
        Text(a.typed.ifEmpty { " " }, style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        DropdownMenu(menu, { menu = false }) {
            if (a.typed.isNotEmpty()) DropdownMenuItem({ Text("Copy") }, { menu = false; a.copy(a.typed) })
            DropdownMenuItem({ Text("Paste") }, { menu = false; a.paste() })
        }
    }
    Box(Modifier.size(48.dp).clip(CircleShape).then(if (a.typed.isEmpty()) Modifier else Modifier.combinedClickable(onLongClick = { a.typed = "" }) { a.typed = a.typed.dropLast(1) }), Alignment.Center) { if (a.typed.isNotEmpty()) Icon(Icons.AutoMirrored.Outlined.Backspace, "Delete") }
}

private val KEYS = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

/** [onLong] says whether holding a key meant something. */
@Composable
internal fun Keypad(onDown: (Char) -> Unit, onUp: () -> Unit, onLong: (Char) -> Boolean = { false }) {
    val view = LocalView.current
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val long by rememberUpdatedState(onLong)
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        for (row in KEYS.chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            for ((key, letters) in row) Column(
                Modifier.weight(1f).height(66.dp).clip(CircleShape).semantics { contentDescription = key; onClick { down(key[0]); up(); true } }.pointerInput(key) {
                    detectTapGestures(
                        onLongPress = { if (long(key[0])) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) },
                        onPress = { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); down(key[0]); tryAwaitRelease(); up() },
                    )
                },
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Text(key, style = MaterialTheme.typography.headlineMedium)
                if (letters.isNotEmpty()) Text(letters, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
