// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ClipboardManager
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsMessage
import android.text.format.DateUtils
import android.view.WindowManager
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTheme
import org.froggerpro.messages.core.Link
import org.froggerpro.messages.core.Texts

class MainActivity : ComponentActivity() {
    internal var role by mutableStateOf(false)
    internal var chats by mutableStateOf<List<Chat>?>(null)
    internal var open by mutableStateOf<Long?>(null)
    internal var people by mutableStateOf<List<Person>>(emptyList())
    internal var items by mutableStateOf<List<Item>?>(null)
    internal var focus by mutableStateOf<String?>(null)
    internal var writing by mutableStateOf(false)
    internal var locked by mutableStateOf(false)
    internal var busy by mutableStateOf(false)
    internal var text by mutableStateOf("")
    internal var attached by mutableStateOf<List<Attachment>>(emptyList())
    internal var sim by mutableIntStateOf(-1)

    /** Shared from another app or passed on, until a chat is chosen for it. */
    internal var carried by mutableStateOf<Pair<String, List<Attachment>>?>(null)
    private var limit = PAGE
    private var loading: Job? = null
    private var leftAt = 0L
    private var asking = false

    internal val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val pick = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { attach(it) }
    private var saving: PartRow? = null
    private val save = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { target ->
        val part = saving ?: return@registerForActivityResult
        if (target != null) io({ contentResolver.openOutputStream(target, "wt")!!.use { it.write(Store.data(this, part)) } }) { say("Saved") }
    }

    private val changes = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        locked = prefs.getBoolean("lock", false)
        hideFromRecents()
        saving = null
        if (savedInstanceState == null) take(intent) else {
            savedInstanceState.getLong("open").takeIf { it != 0L }?.let { openChat(it) }
        }
        contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, changes)
        lifecycleScope.launch(Dispatchers.IO) { Transport.sweep(this@MainActivity) }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { App(this) } } }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putLong("open", open ?: 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onStart() {
        super.onStart()
        if (prefs.getBoolean("lock", false) && SystemClock.elapsedRealtime() - leftAt > 30_000) locked = true
        hideFromRecents()
        if (locked) unlock()
        Store.forgetNames()
        seen()
        refresh()
    }

    override fun onStop() {
        keepDraft()
        Notices.open = 0
        if (!asking) leftAt = SystemClock.elapsedRealtime()
        super.onStop()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(changes)
        super.onDestroy()
    }

    // ---- lock ----

    internal fun hideFromRecents() {
        setRecentsScreenshotEnabled(!prefs.getBoolean("lock", false))
        if (locked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    internal fun canLock() = getSystemService(KeyguardManager::class.java).isDeviceSecure

    internal fun unlock() {
        if (!canLock()) { locked = false; seen(); hideFromRecents(); return } // without a screen lock there is nothing to ask for
        if (asking) return
        asking = true
        BiometricPrompt.Builder(this).setTitle("Open Messages")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    asking = false
                    leftAt = SystemClock.elapsedRealtime()
                    locked = false
                    hideFromRecents()
                    seen()
                }
                override fun onAuthenticationError(code: Int, text: CharSequence) { asking = false }
            })
    }

    // ---- what other apps ask for ----

    /** Other apps can fill in a message, never send one. */
    private fun take(intent: Intent) {
        // Android hands over the same request again when it restarts the app. Each one counts once.
        setIntent(Intent(Intent.ACTION_MAIN))
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            "open" -> intent.data?.schemeSpecificPart?.toLongOrNull()?.let { openChat(it) }
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> {
                val (to, body) = Texts.smsAddress(intent.dataString.orEmpty())
                val words = body.ifEmpty { intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty() }.take(10_000)
                if (to.isEmpty()) { closeChat(); carried = words to emptyList(); writing = true } else start(to.take(50), words)
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (intent.action == Intent.ACTION_SEND) listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
                    else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty().take(10)
                closeChat()
                carried = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(10_000) to emptyList()
                // The right to read the files ends with this activity, so read them now.
                if (uris.isNotEmpty()) io({ val max = Transport.maxMms(this, -1); uris.map { Attachments.read(this, it, max) } }) { carried = (carried?.first ?: "") to it }
            }
        }
    }

    // ---- chats ----

    internal fun refresh() {
        role = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS)
        if (!role) return
        loading?.cancel()
        loading = lifecycleScope.launch {
            delay(80) // changes often come in groups
            val chat = open
            val shown = withContext(Dispatchers.IO) {
                runCatching {
                    if (chat == null) null else {
                        var list = Store.items(this@MainActivity, chat, limit)
                        // A message found by search can lie far back.
                        while (focus != null && list.none { it.key == focus } && list.size == limit && limit < 6400) { limit *= 2; list = Store.items(this@MainActivity, chat, limit) }
                        Store.peopleOf(this@MainActivity, chat) to list
                    }
                }.getOrNull()
            }
            if (shown != null && open == chat) {
                if (shown.first.isNotEmpty()) people = shown.first
                items = shown.second
                if (sim == -1) sim = withContext(Dispatchers.IO) { Transport.sim(this@MainActivity, shown.second.firstOrNull()?.sub ?: -1) }
                if (shown.second.any { it.unread && !it.mine }) seen()
            }
            chats = withContext(Dispatchers.IO) { runCatching { Store.chats(this@MainActivity) }.getOrNull() } ?: chats ?: emptyList()
        }
    }

    /** The open chat counts as read only while its owner can really see it. */
    private fun seen() {
        val chat = open ?: return
        if (locked || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        Notices.open = chat
        lifecycleScope.launch(Dispatchers.IO) { Store.setRead(this@MainActivity, chat); Notices.clear(this@MainActivity, chat) }
    }

    private fun keepDraft() { open?.let { Store.setDraft(this, it, text) } }

    internal fun openChat(chat: Long, find: String? = null) {
        keepDraft()
        open = chat; items = null; people = emptyList(); focus = find; limit = PAGE; sim = -1; writing = false
        text = Store.draft(this, chat); attached = emptyList()
        carried?.let { (words, files) -> if (words.isNotEmpty()) text = words; attached = files }
        carried = null
        seen()
        refresh()
    }

    internal fun closeChat() {
        keepDraft()
        open = null; items = null; people = emptyList(); text = ""; attached = emptyList(); Notices.open = 0
        refresh()
    }

    internal fun start(to: List<String>, words: String? = null) {
        if (words != null) carried = words to emptyList()
        io({ Store.chatWith(this, to) }) { openChat(it) }
    }

    internal fun more() { if ((items?.size ?: 0) >= limit) { limit += PAGE; refresh() } }

    internal fun attach(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val sub = sim
        io({ val max = Transport.maxMms(this, sub); uris.take(10).map { Attachments.read(this, it, max) } }) { attached = attached + it }
    }

    internal fun pickFiles() = runCatching { pick.launch("*/*") }

    internal fun send() {
        val words = text.trim()
        val files = attached
        val to = people.map { it.address }
        val sub = sim
        if (busy || to.isEmpty() || (words.isEmpty() && files.isEmpty())) return
        busy = true
        focus = null
        io({
            if (to.size == 1 && files.isEmpty()) Transport.sendText(this, sub, to[0], words)
            else Transport.sendMms(this, sub, to, Attachments.parts(words, files, Transport.maxMms(this, sub)))
        }, { busy = false; refresh() }) { text = ""; attached = emptyList(); keepDraft() }
    }

    internal fun savePart(part: PartRow) {
        saving = part
        runCatching { save.launch(part.name.substringAfterLast('/').ifBlank { "attachment" }) }.onFailure { say("This did not work") }
    }

    /** Only kinds that are shown, never ones that could be installed or run. */
    internal fun openPart(part: PartRow) {
        val safe = part.type.substringBefore('/') in setOf("image", "video", "audio") || part.type in setOf("text/x-vcard", "text/vcard")
        if (!safe) { savePart(part); return }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(part.uri, part.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { say("No app can open this. You can save it instead.") }
    }

    internal fun requestRole() = askRole.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_SMS))
    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    internal fun go(intent: Intent) { runCatching { startActivity(intent) }.onFailure { say("No app can do this") } }
    internal fun copy(text: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(secret(text)) }

    internal fun <T> io(work: () -> T, after: () -> Unit = {}, done: (T) -> Unit = {}) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            r.onSuccess(done).onFailure { say((it as? IllegalArgumentException)?.message ?: (it as? IllegalStateException)?.message ?: "This did not work") }
            after()
        }
    }

    private companion object { const val PAGE = 100 }
}

@Composable
private fun App(a: MainActivity) {
    if (a.locked) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Button({ a.unlock() }) { Text("Unlock Messages") } }
        return
    }
    if (!a.role) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Android gives your messages only to the app you choose for them. Messages has no internet access. Pictures are sent and fetched by Android over the mobile network.")
            Button({ a.requestRole() }, Modifier.padding(top = 16.dp)) { Text("Use for messages") }
        }
        return
    }
    var settings by remember { mutableStateOf(false) }
    BackHandler(settings || a.open != null || a.writing || a.carried != null) {
        when {
            settings -> settings = false
            a.open != null -> a.closeChat()
            a.writing -> { a.writing = false; a.carried = null }
            else -> a.carried = null
        }
    }
    when {
        settings -> Settings(a) { settings = false }
        a.open != null -> ChatScreen(a)
        a.writing -> NewMessage(a)
        else -> ChatList(a) { settings = true }
    }
}

@Composable
private fun Tool(icon: ImageVector, what: String, enabled: Boolean = true, onClick: () -> Unit) = IconButton(onClick, enabled = enabled) { Icon(icon, what) }

private fun shortTime(time: Long): String = DateUtils.formatSameDayTime(time, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT).toString()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatList(a: MainActivity, onSettings: () -> Unit) {
    var searching by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    var archive by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Chat?>(null) }
    BackHandler(searching || archive) { if (searching) { searching = false; words = "" } else archive = false }
    val found by produceState(emptyList<Item>(), words, a.chats) {
        value = if (words.trim().length < 2) emptyList() else { delay(200); withContext(Dispatchers.IO) { runCatching { Store.search(a, words.trim()) }.getOrDefault(emptyList()) } }
    }
    val all = a.chats
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) OutlinedTextField(words, { words = it }, Modifier.weight(1f), label = { Text("Name, number or words") }, singleLine = true)
                else Text(if (a.carried != null) "Send to" else if (archive) "Archive" else "Messages", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Tool(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "Close search" else "Search") { searching = !searching; words = "" }
                Box {
                    Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(if (archive) "All chats" else "Archive") }, { archive = !archive; menu = false })
                        DropdownMenuItem({ Text("Blocked numbers") }, { menu = false; a.go(a.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent()) })
                        DropdownMenuItem({ Text("Settings") }, { menu = false; onSettings() })
                    }
                }
            }
            if (all == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
            val list = all.filter { c ->
                if (words.isBlank()) c.archived == archive else c.people.any { p -> p.label.contains(words.trim(), true) || (words.count(Char::isDigit) > 2 && words.filter(Char::isDigit) in p.address.filter(Char::isDigit)) }
            }
            if (list.isEmpty() && found.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text(if (words.isNotBlank()) "Nothing found" else "No messages") }; return@Column }
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, { "c${it.id}" }) { c -> ChatRow(c, Modifier.combinedClickable(onLongClick = { held = c }) { a.openChat(c.id) }) }
                if (found.isNotEmpty()) item { Text("In messages", Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                items(found, { it.key }) { m ->
                    Column(Modifier.fillMaxWidth().clickable { a.openChat(m.chat, m.key) }.padding(16.dp, 10.dp)) {
                        Row {
                            Text(all.firstOrNull { it.id == m.chat }?.title ?: m.from?.label.orEmpty(), Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shortTime(m.date), style = MaterialTheme.typography.bodySmall)
                        }
                        val at = m.text.indexOf(words.trim(), ignoreCase = true).coerceAtLeast(0)
                        Text((if (at > 30) "…" else "") + m.text.drop(if (at > 30) at - 30 else 0).take(200).replace('\n', ' '), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                item { Spacer(Modifier.size(88.dp)) }
            }
        }
        FloatingActionButton({ a.writing = true }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.Add, "New message") }
    }
    held?.let { c -> ChatMenu(a, c.id, c.title, c.people, c.pinned, c.muted, c.archived) { held = null } }
}

@Composable
private fun ChatRow(c: Chat, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
            Text(if (c.people.size > 1) "${c.people.size}" else c.people.firstOrNull()?.name?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#")
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(c.title, fontWeight = if (c.unread > 0) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (c.draft.isNotBlank()) "Draft: ${c.draft}" else c.snippet.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (c.unread > 0) FontWeight.Bold else null,
                color = if (c.draft.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(shortTime(c.date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val marks = listOfNotNull("pinned".takeIf { c.pinned }, "muted".takeIf { c.muted }).joinToString()
            if (c.unread > 0) Text("${c.unread}", Modifier.padding(top = 2.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 7.dp), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
            else if (marks.isNotEmpty()) Text(marks, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Choice(text: String, onClick: () -> Unit) = Text(text, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp))

@Composable
private fun ChatMenu(a: MainActivity, id: Long, title: String, people: List<Person>, pinned: Boolean, muted: Boolean, archived: Boolean, onDone: () -> Unit) {
    var sure by remember { mutableStateOf<String?>(null) }
    fun mark(what: String, on: Boolean) { Store.mark(a, what, id, on); a.refresh(); onDone() }
    val one = people.singleOrNull()
    if (sure != null) {
        AlertDialog(onDone, {
            TextButton({
                val block = sure == "block"
                a.io({
                    if (block) a.contentResolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI, android.content.ContentValues().apply { put("original_number", one!!.address) })
                    else Store.deleteChat(a, id)
                }, { a.refresh() }) { if (block) a.say("Blocked") else if (a.open == id) { a.text = ""; a.closeChat() } }
                onDone()
            }) { Text(if (sure == "block") "Block" else "Delete") }
        }, dismissButton = { TextButton(onDone) { Text("Cancel") } },
            title = { Text(if (sure == "block") "Block $title?" else "Delete this chat?") },
            text = { Text(if (sure == "block") "Calls and messages from this number will no longer reach you. Android keeps the list, so it counts for all apps." else "All messages in it are deleted from the phone. This can't be undone.") })
        return
    }
    AlertDialog(onDone, { TextButton(onDone) { Text("Close") } }, title = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Choice(if (pinned) "Unpin" else "Pin to the top") { mark("pinned", !pinned) }
            Choice(if (muted) "Notifications on" else "Mute") { mark("muted", !muted) }
            Choice(if (archived) "Take out of the archive" else "Archive") { mark("archived", !archived) }
            if (one != null) {
                Choice("Copy number") { a.copy(one.address); onDone() }
                if (one.name == null) Choice("Add to contacts") {
                    a.go(Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, one.address)); onDone()
                }
                Choice("Block") { sure = "block" }
            }
            Choice("Delete") { sure = "delete" }
        }
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewMessage(a: MainActivity) {
    var chosen by remember { mutableStateOf<List<Person>>(emptyList()) }
    var typed by remember { mutableStateOf("") }
    val hits by produceState(emptyList<Pair<Person, String>>(), typed) { delay(120); value = withContext(Dispatchers.IO) { contacts(a, typed.trim()) } }
    val number = Texts.recipient(typed)
    fun add(p: Person) { if (chosen.none { Texts.sameNumber(it.address, p.address) }) chosen = chosen + p; typed = "" }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { a.writing = false; a.carried = null }
            Text("New message", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ a.start(chosen.map { it.address } + listOfNotNull(number)) }, enabled = chosen.isNotEmpty() || number != null) { Text("Next") }
        }
        FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
            for (p in chosen) InputChip(true, { chosen = chosen - p }, { Text(p.label) }, trailingIcon = { Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp)) })
        }
        OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp), label = { Text("Name, number or e-mail") }, singleLine = true)
        if (chosen.size > 1) Text("Everybody sees all numbers and all answers.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxSize()) {
            if (number != null) item { Choice2("Use $number", "") { add(Person(number, null)) } }
            items(hits) { (p, kind) -> Choice2(p.label, "${p.address}  $kind") { add(p) } }
        }
    }
}

@Composable
private fun Choice2(title: String, below: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp)) {
    Text(title)
    if (below.isNotBlank()) Text(below, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun contacts(a: MainActivity, words: String): List<Pair<Person, String>> = runCatching {
    val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    val uri = if (words.isEmpty()) phone else Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(words))
    a.contentResolver.query(uri, arrayOf("display_name", "data1", "data2", "data3"), null, null, "sort_key")?.use { q ->
        buildList {
            while (q.moveToNext() && size < 200) {
                val n = Texts.recipient(q.getString(1).orEmpty()) ?: continue
                add(Person(n, q.getString(0)) to ContactsContract.CommonDataKinds.Phone.getTypeLabel(a.resources, q.getInt(2), q.getString(3)).toString())
            }
        }.distinctBy { it.first.address }
    }
}.getOrNull().orEmpty()

@Composable
private fun ChatScreen(a: MainActivity) {
    var menu by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Item?>(null) }
    var link by remember { mutableStateOf<Link?>(null) }
    var picture by remember { mutableStateOf<PartRow?>(null) }
    picture?.let { PictureScreen(a, it) { picture = null }; return }
    val people = a.people
    val items = a.items
    val one = people.singleOrNull()
    val canAnswer = people.isNotEmpty() && people.all { Texts.recipient(it.address) != null }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { a.closeChat() }
            Column(Modifier.weight(1f)) {
                Text(people.joinToString { it.label }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val below = if (one != null) one.address.takeIf { one.name != null } else if (people.isEmpty()) null else "${people.size} people"
                if (below != null) Text(below, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (one != null && canAnswer && '@' !in one.address) Tool(Icons.Outlined.Call, "Call") { a.go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", one.address, null))) }
            Tool(Icons.Outlined.MoreVert, "More") { menu = true }
        }
        val list = rememberLazyListState()
        val newest = items?.firstOrNull()?.key
        LaunchedEffect(newest) { if (a.focus == null && (list.firstVisibleItemIndex <= 2 || items?.firstOrNull()?.mine == true)) list.scrollToItem(0) }
        LaunchedEffect(a.focus, items != null) { a.focus?.let { f -> items?.indexOfFirst { it.key == f }?.takeIf { it >= 0 }?.let { list.scrollToItem(it) } } }
        val atEnd by remember(items) { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= (items?.size ?: 0) - 5 } }
        LaunchedEffect(atEnd, items?.size) { if (atEnd && items != null) a.more() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp), list, reverseLayout = true) {
            itemsIndexed(items.orEmpty(), { _, m -> m.key }) { i, m ->
                val older = items.orEmpty().getOrNull(i + 1)
                Column(Modifier.fillMaxWidth()) {
                    if (older == null || m.date - older.date > 60 * 60_000) Text(
                        DateUtils.formatDateTime(a, m.date, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL),
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val name = m.from?.label.takeIf { !m.mine && people.size > 1 && (older == null || older.mine || older.from?.address != m.from?.address) }
                    if (name != null) Text(name, Modifier.padding(start = 12.dp, top = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Bubble(a, m, m.key == a.focus, { held = m }, { link = it }, { picture = it })
                    val failed = m.state == State.FAILED || m.state == State.UNSURE
                    if (m.mine && (i == 0 || m.state == State.SENDING || failed)) Text(
                        when (m.state) { State.SENDING -> "Sending…"; State.FAILED -> "Not sent. Tap to try again."; State.UNSURE -> "No confirmation from the network. It may have arrived. Tap to send again."; State.DELIVERED -> "Delivered"; else -> "Sent" },
                        Modifier.align(Alignment.End).then(if (failed) Modifier.clickable { a.io({ Transport.again(a, m) }, { a.refresh() }) } else Modifier).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (items == null) Box(Modifier.fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
        if (canAnswer) Writer(a) else if (people.isNotEmpty()) Text("This sender can't be answered.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (menu) a.open?.let { id ->
        ChatMenu(a, id, people.joinToString { it.label }, people, Store.isMarked(a, "pinned", id), Store.isMarked(a, "muted", id), Store.isMarked(a, "archived", id)) { menu = false }
    }
    held?.let { m -> ItemMenu(a, m) { held = null } }
    link?.let { l ->
        AlertDialog({ link = null }, { TextButton({ link = null; a.go(Intent(Intent.ACTION_VIEW, Uri.parse(l.address)).addCategory(Intent.CATEGORY_BROWSABLE)) }) { Text("Open") } },
            dismissButton = { Row { TextButton({ a.copy(l.address); link = null }) { Text("Copy") }; TextButton({ link = null }) { Text("Cancel") } } },
            title = { Text(l.host) }, text = {
                Column {
                    l.warning?.let { Text("$it Open it only if you expected it.", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.error) }
                    Text(l.address, maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
            })
    }
}

private fun withLinks(text: String, color: Color, onLink: (Link) -> Unit): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (l in Texts.links(text)) {
        append(text, at, l.start)
        withLink(LinkAnnotation.Clickable("link", TextLinkStyles(SpanStyle(color, textDecoration = TextDecoration.Underline))) { onLink(l) }) { append(text, l.start, l.end) }
        at = l.end
    }
    append(text, at, text.length)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(a: MainActivity, m: Item, marked: Boolean, onHold: () -> Unit, onLink: (Link) -> Unit, onPicture: (PartRow) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val back = if (m.mine) colors.primaryContainer else colors.surfaceVariant
    val front = if (m.mine) colors.onPrimaryContainer else colors.onSurface
    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), if (m.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(if (marked) colors.tertiaryContainer else back).combinedClickable(onLongClick = onHold) {
                if (m.state == State.WAITING) a.io({ Transport.fetch(a, m.id, 9) }, { a.refresh() })
            },
        ) {
            when (m.state) {
                State.WAITING -> Text(
                    if (m.expires in 1 until System.currentTimeMillis() / 1000) "This picture message is no longer available." else "Picture message" + (if (m.size > 0) ", ${(m.size + 1023) / 1024} KB" else "") + ". Tap to fetch it.",
                    Modifier.padding(12.dp, 8.dp), front,
                )
                State.FETCHING -> Text("Fetching picture message…", Modifier.padding(12.dp, 8.dp), front)
                else -> Unit
            }
            for (p in m.parts) {
                val shown by produceState<Bitmap?>(null, p.id) { if (p.type.startsWith("image/")) value = withContext(Dispatchers.IO) { Attachments.thumb(a, p) } }
                val b = shown
                if (b != null) Image(b.asImageBitmap(), "Picture", Modifier.fillMaxWidth().heightIn(max = 360.dp).combinedClickable(onLongClick = onHold) { onPicture(p) }, contentScale = ContentScale.Crop)
                else Text(
                    when (p.type.substringBefore('/')) { "image" -> "Picture"; "video" -> "▶ Video"; "audio" -> "▶ Sound"; else -> if (p.type.endsWith("vcard")) "Contact" else "File: ${p.name}" },
                    Modifier.combinedClickable(onLongClick = onHold) { a.openPart(p) }.padding(12.dp, 10.dp), front, textDecoration = TextDecoration.Underline,
                )
            }
            if (m.text.isNotEmpty()) Text(remember(m.text, front) { withLinks(m.text, front, onLink) }, Modifier.padding(12.dp, 8.dp), front)
            if (!m.mine) remember(m.text) { Texts.code(m.text) }?.let { code ->
                TextButton({ a.copy(code); a.say("Code copied") }) { Text("Copy $code") }
            }
        }
    }
}

@Composable
private fun ItemMenu(a: MainActivity, m: Item, onDone: () -> Unit) {
    var page by remember { mutableStateOf("") }
    when (page) {
        "delete" -> AlertDialog(onDone, { TextButton({ a.io({ Store.delete(a, m) }, { a.refresh() }); onDone() }) { Text("Delete") } },
            dismissButton = { TextButton(onDone) { Text("Cancel") } }, title = { Text("Delete this message?") }, text = { Text("Only on this phone. This can't be undone.") })
        "details" -> AlertDialog(onDone, { TextButton(onDone) { Text("Close") } }, title = { Text("Details") }, text = {
            Text(listOfNotNull(
                if (m.mms) "Picture or group message" else "Text message",
                m.from?.takeIf { !m.mine }?.let { "From ${it.address}" },
                DateFormat.getDateTimeInstance().format(Date(m.date)),
                Transport.sims(a).takeIf { it.size > 1 }?.firstOrNull { it.subscriptionId == m.sub }?.let { "SIM: ${it.displayName}" },
                "Not encrypted: networks can read text and picture messages.",
            ).joinToString("\n"))
        })
        else -> AlertDialog(onDone, { TextButton(onDone) { Text("Close") } }, title = { Text("Message") }, text = {
            Column {
                if (m.text.isNotEmpty()) Choice("Copy text") { a.copy(m.text); onDone() }
                for (p in m.parts) Choice("Save ${p.name.ifEmpty { "attachment" }}") { a.savePart(p); onDone() }
                if (m.text.isNotEmpty() || m.parts.isNotEmpty()) Choice("Pass on") {
                    onDone()
                    a.io({ m.parts.map { Attachments.read(a, it.uri, Transport.maxMms(a, -1), own = true) } }) { a.closeChat(); a.carried = m.text to it }
                }
                if (!m.mine) Choice("Mark as unread") { onDone(); a.closeChat(); a.io({ Store.setUnread(a, m) }) }
                if (m.state == State.FAILED || m.state == State.UNSURE) Choice("Try again") { a.io({ Transport.again(a, m) }, { a.refresh() }); onDone() }
                Choice("Details") { page = "details" }
                Choice("Delete") { page = "delete" }
            }
        })
    }
}

@Composable
private fun Writer(a: MainActivity) {
    val sims = remember(a.open) { Transport.sims(a) }
    if (a.attached.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (f in a.attached.take(4)) Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { a.attached = a.attached - f }, Alignment.Center) {
            if (f.picture != null) Image(f.picture.asImageBitmap(), "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Text(f.name, Modifier.padding(4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.Close, "Remove", Modifier.align(Alignment.TopEnd).background(Color(0xAA000000), CircleShape).size(20.dp), Color.White)
        }
        if (a.attached.size > 4) Text("+${a.attached.size - 4}")
    }
    if (a.attached.isNotEmpty()) Text(
        if (a.attached.all { it.picture != null }) "Sent without location and camera details." else "Photos are sent without location and camera details. Other files are sent as they are.",
        Modifier.padding(horizontal = 14.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (sims.size > 1) Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        for (s in sims) FilterChip(a.sim == s.subscriptionId, { a.sim = s.subscriptionId }, { Text(s.displayName?.toString() ?: "SIM ${s.simSlotIndex + 1}") })
    }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.Bottom) {
        Tool(Icons.Outlined.AttachFile, "Attach") { a.pickFiles() }
        Column(Modifier.weight(1f)) {
            OutlinedTextField(a.text, { a.text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Message") }, maxLines = 6, shape = RoundedCornerShape(22.dp), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            val count = remember(a.text) { if (a.text.length < 60) null else SmsMessage.calculateLength(a.text, false) }
            if (count != null && a.attached.isEmpty() && a.people.size == 1 && (count[0] > 1 || count[2] < 20)) Text("${count[2]} left, ${count[0]} text${if (count[0] > 1) "s" else ""}", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.labelSmall)
        }
        if (a.busy) CircularProgressIndicator(Modifier.padding(10.dp).size(28.dp))
        else Tool(Icons.AutoMirrored.Outlined.Send, "Send", a.text.isNotBlank() || a.attached.isNotEmpty()) { a.send() }
    }
}

@Composable
private fun PictureScreen(a: MainActivity, p: PartRow, onClose: () -> Unit) {
    BackHandler { onClose() }
    val b by produceState<Result<Bitmap?>?>(null, p.id) { value = withContext(Dispatchers.IO) { runCatching { Attachments.full(a, p) } } }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        val shown = b?.getOrNull()
        if (shown != null) Image(shown.asImageBitmap(), "Picture", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center)) else Text("This picture can't be shown.", Modifier.align(Alignment.Center), Color.White)
        Row(Modifier.align(Alignment.TopStart).background(Color(0x99000000))) {
            TextButton(onClose) { Text("Back") }
            TextButton({ a.savePart(p) }) { Text("Save") }
            TextButton({ a.openPart(p) }) { Text("Open in another app") }
        }
    }
}

@Composable
private fun Settings(a: MainActivity, onClose: () -> Unit) {
    var lock by remember { mutableStateOf(a.prefs.getBoolean("lock", false)) }
    var reports by remember { mutableStateOf(a.prefs.getBoolean("reports", false)) }
    var hide by remember { mutableIntStateOf(a.prefs.getInt("hide", 0)) }
    var fetch by remember { mutableIntStateOf(a.prefs.getInt("fetch", 0)) }
    var number by remember { mutableStateOf(a.prefs.getString("number", "").orEmpty()) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onClose)
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        Option("Lock Messages", "Asks for your fingerprint or screen lock, and hides the app's picture in the list of recent apps.", lock) {
            if (it && !a.canLock()) a.say("Set a screen lock in Android's settings first") else { lock = it; a.prefs.edit().putBoolean("lock", it).apply(); a.hideFromRecents() }
        }
        Option("Delivery reports", "The network tells you when a text arrived. Some networks charge for it.", reports) { reports = it; a.prefs.edit().putBoolean("reports", it).apply() }
        Group("Notifications show", listOf("Everything", "Only the name", "Nothing"), hide) { hide = it; a.prefs.edit().putInt("hide", it).apply() }
        Group("Fetch picture messages", listOf("Always", "From contacts", "When I tap"), fetch) { fetch = it; a.prefs.edit().putInt("fetch", it).apply() }
        OutlinedTextField(number, { number = it; a.prefs.edit().putString("number", Texts.recipient(it).orEmpty()).apply() }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), label = { Text("My number") }, singleLine = true)
        Text("Only needed if you appear as a member of your own group chats, because your SIM doesn't know its number.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Option(title: String, below: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title)
        Text(below, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, onChange)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, choices: List<String>, now: Int, onChange: (Int) -> Unit) = Column(Modifier.padding(16.dp, 10.dp)) {
    Text(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { choices.forEachIndexed { i, c -> FilterChip(now == i, { onChange(i) }, { Text(c) }) } }
}
