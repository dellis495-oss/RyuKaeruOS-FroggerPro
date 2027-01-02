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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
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
        Box(
            Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            Alignment.Center,
        ) {
            EmptyStateCard(
                icon = Icons.Filled.Lock,
                title = "Messages Locked",
                subtitle = "Authenticate with your fingerprint or screen lock to read your conversations.",
                actionLabel = "Unlock Messages",
                onAction = { a.unlock() },
            )
        }
        return
    }
    if (!a.role) {
        Column(
            Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .navigationBarsPadding(),
        ) {
            KaeruTopBar(
                title = "Messages",
                subtitle = "Private SMS & MMS",
                icon = Icons.Filled.Forum,
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                Alignment.Center,
            ) {
                EmptyStateCard(
                    icon = Icons.Filled.Sms,
                    title = "Default SMS App",
                    subtitle = "Android gives your messages only to the app you choose for them. Messages has no internet access. Pictures are sent and fetched by Android over the mobile network.",
                    actionLabel = "Use for messages",
                    onAction = { a.requestRole() },
                )
            }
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
private fun Tool(
    icon: ImageVector,
    what: String,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    onClick: () -> Unit,
) = IconButton(onClick, enabled = enabled) {
    val resolvedTint = when {
        tint != Color.Unspecified -> tint
        enabled -> KaeruTokens.TextPrimary
        else -> KaeruTokens.TextMuted
    }
    Icon(icon, what, tint = resolvedTint)
}

private fun shortTime(time: Long): String = DateUtils.formatSameDayTime(time, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT).toString()

@Composable
private fun AvatarBadge(
    label: String,
    size: Dp = 46.dp,
    highlighted: Boolean = false,
) {
    val ringBrush = remember(highlighted) {
        Brush.verticalGradient(
            if (highlighted) listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald)
            else listOf(KaeruTokens.Emerald.copy(alpha = 0.65f), KaeruTokens.Emerald.copy(alpha = 0.25f)),
        )
    }
    val fillBrush = remember(highlighted) {
        Brush.verticalGradient(
            if (highlighted) listOf(Color(0xFF143828), Color(0xFF0E2018))
            else listOf(KaeruTokens.SurfaceElevated, KaeruTokens.CardSheenBottom),
        )
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(fillBrush)
            .border(if (highlighted) 1.75.dp else 1.25.dp, ringBrush, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = if (size >= 44.dp) 16.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (highlighted) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    count: Int? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg = if (selected) KaeruTokens.ActivePill else KaeruTokens.Surface
    val border = if (selected) KaeruTokens.Emerald.copy(alpha = 0.60f) else KaeruTokens.BorderSubtle
    val textColor = if (selected) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
        if (count != null && count > 0) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "$count",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted,
            )
        }
    }
}

@Composable
private fun ObsidianHeaderChrome(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val bottomHairline = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.25f to KaeruTokens.Emerald.copy(alpha = 0.28f),
            0.5f to KaeruTokens.Emerald.copy(alpha = 0.50f),
            0.75f to KaeruTokens.Emerald.copy(alpha = 0.28f),
            1f to Color.Transparent,
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(KaeruTokens.TopBarBgBrush)
            .statusBarsPadding(),
    ) {
        content()
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Box(Modifier.fillMaxWidth().height(1.dp).background(bottomHairline))
    }
}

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
    val activeCount = all?.count { !it.archived } ?: 0
    val archivedCount = all?.count { it.archived } ?: 0
    val unreadCount = all?.count { !it.archived && it.unread > 0 } ?: 0
    val headerTitle = if (a.carried != null) "Send to" else if (archive) "Archive" else "Messages"
    val headerSubtitle = when {
        a.carried != null -> "Choose a conversation"
        all == null -> "Loading conversations…"
        archive -> if (archivedCount == 1) "1 archived thread" else "$archivedCount archived threads"
        unreadCount > 0 -> "$activeCount conversations · $unreadCount unread"
        else -> if (activeCount == 1) "1 conversation" else "$activeCount conversations"
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            KaeruTopBar(
                title = headerTitle,
                subtitle = headerSubtitle,
                icon = if (archive) Icons.Filled.Archive else Icons.Filled.Forum,
                actions = {
                    Tool(
                        icon = if (searching) Icons.Outlined.Close else Icons.Outlined.Search,
                        what = if (searching) "Close search" else "Search",
                        tint = if (searching) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                    ) { searching = !searching; words = "" }
                    Box {
                        Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                        DropdownMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                            containerColor = KaeruTokens.SurfaceElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (archive) "All chats" else "Archive") },
                                leadingIcon = { Icon(if (archive) Icons.Filled.Forum else Icons.Filled.Archive, null, tint = KaeruTokens.Emerald) },
                                onClick = { archive = !archive; menu = false },
                            )
                            DropdownMenuItem(
                                text = { Text("Blocked numbers") },
                                leadingIcon = { Icon(Icons.Outlined.Block, null, tint = KaeruTokens.TextSecondary) },
                                onClick = { menu = false; a.go(a.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent()) },
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(Icons.Filled.Settings, null, tint = KaeruTokens.TextSecondary) },
                                onClick = { menu = false; onSettings() },
                            )
                        }
                    }
                },
            )
            if (searching) {
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = { Text("Name, number or words", color = KaeruTokens.TextMuted) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = KaeruTokens.Emerald) },
                    trailingIcon = if (words.isNotEmpty()) {
                        {
                            IconButton(onClick = { words = "" }) {
                                Icon(Icons.Outlined.Close, "Clear search", tint = KaeruTokens.TextSecondary)
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KaeruTokens.CardSheenTop,
                        unfocusedContainerColor = KaeruTokens.Surface,
                        focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
                        unfocusedBorderColor = KaeruTokens.BorderSubtle,
                        cursorColor = KaeruTokens.EmeraldGlow,
                    ),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterPill(
                    label = "All",
                    selected = !archive,
                    count = if (all != null) activeCount else null,
                    onClick = { archive = false },
                )
                FilterPill(
                    label = "Archive",
                    selected = archive,
                    count = if (all != null) archivedCount else null,
                    onClick = { archive = true },
                )
                if (a.carried != null) {
                    Spacer(Modifier.weight(1f))
                    StatusPill("Forwarding", KaeruTokens.Emerald)
                }
            }
            if (all == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = KaeruTokens.Emerald)
                }
                return@Column
            }
            val list = all.filter { c ->
                if (words.isBlank()) c.archived == archive else c.people.any { p -> p.label.contains(words.trim(), true) || (words.count(Char::isDigit) > 2 && words.filter(Char::isDigit) in p.address.filter(Char::isDigit)) }
            }
            if (list.isEmpty() && found.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                    when {
                        words.isNotBlank() -> EmptyStateCard(
                            icon = Icons.Outlined.Search,
                            title = "Nothing found",
                            subtitle = "No conversations or messages match \"${words.trim()}\".",
                            actionLabel = "Clear search",
                            onAction = { words = "" },
                        )
                        archive -> EmptyStateCard(
                            icon = Icons.Filled.Archive,
                            title = "Archive is empty",
                            subtitle = "Archived conversations stay out of your inbox until you bring them back.",
                            actionLabel = "View all chats",
                            onAction = { archive = false },
                        )
                        else -> EmptyStateCard(
                            icon = Icons.AutoMirrored.Outlined.Message,
                            title = "No messages yet",
                            subtitle = "Start a private SMS or MMS conversation right from this device.",
                            actionLabel = "New message",
                            onAction = { a.writing = true },
                        )
                    }
                }
                return@Column
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list, { "c${it.id}" }) { c ->
                    ChatRow(
                        c = c,
                        onClick = { a.openChat(c.id) },
                        onLongClick = { held = c },
                    )
                }
                if (found.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "In messages",
                            count = found.size,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
                        )
                    }
                }
                items(found, { it.key }) { m ->
                    KaeruCard(onClick = { a.openChat(m.chat, m.key) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                all.firstOrNull { it.id == m.chat }?.title ?: m.from?.label.orEmpty(),
                                Modifier.weight(1f),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = KaeruTokens.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(shortTime(m.date), fontSize = 11.5.sp, color = KaeruTokens.TextMuted)
                        }
                        Spacer(Modifier.height(4.dp))
                        val at = m.text.indexOf(words.trim(), ignoreCase = true).coerceAtLeast(0)
                        Text(
                            (if (at > 30) "…" else "") + m.text.drop(if (at > 30) at - 30 else 0).take(200).replace('\n', ' '),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.5.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { a.writing = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = KaeruTokens.Emerald,
            contentColor = KaeruTokens.Obsidian,
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
        ) {
            Icon(Icons.Outlined.Add, "New message")
        }
    }
    held?.let { c -> ChatMenu(a, c.id, c.title, c.people, c.pinned, c.muted, c.archived) { held = null } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(c: Chat, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val unread = c.unread > 0
    val borderBrush = remember(unread) {
        KaeruTokens.specularBorderBrush(if (unread) KaeruTokens.Emerald else null)
    }
    val avatarLabel = if (c.people.size > 1) "${c.people.size}" else c.people.firstOrNull()?.name?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#"
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, borderBrush, shape)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick),
    ) {
        if (unread) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.3f to KaeruTokens.Emerald.copy(alpha = 0.72f),
                            0.7f to KaeruTokens.EmeraldGlow.copy(alpha = 0.45f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarBadge(label = avatarLabel, size = 46.dp, highlighted = unread)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = c.title,
                        modifier = Modifier.weight(1f),
                        fontSize = 15.5.sp,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                        color = KaeruTokens.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = shortTime(c.date),
                        fontSize = 11.5.sp,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                        color = if (unread) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (c.draft.isNotBlank()) "Draft: ${c.draft}" else c.snippet.replace('\n', ' '),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.5.sp,
                        fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            c.draft.isNotBlank() -> KaeruTokens.Emerald
                            unread -> KaeruTokens.TextPrimary
                            else -> KaeruTokens.TextSecondary
                        },
                    )
                    if (c.pinned || c.muted || unread) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (c.pinned) {
                                Icon(
                                    Icons.Filled.PushPin,
                                    contentDescription = "Pinned",
                                    tint = KaeruTokens.Emerald.copy(alpha = 0.85f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            if (c.muted) {
                                Icon(
                                    Icons.Filled.NotificationsOff,
                                    contentDescription = "Muted",
                                    tint = KaeruTokens.TextMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            if (unread) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            Brush.verticalGradient(listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald)),
                                        )
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${c.unread}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = KaeruTokens.Obsidian,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(
    text: String,
    icon: ImageVector? = null,
    tint: Color = KaeruTokens.TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ChatMenu(a: MainActivity, id: Long, title: String, people: List<Person>, pinned: Boolean, muted: Boolean, archived: Boolean, onDone: () -> Unit) {
    var sure by remember { mutableStateOf<String?>(null) }
    fun mark(what: String, on: Boolean) { Store.mark(a, what, id, on); a.refresh(); onDone() }
    val one = people.singleOrNull()
    if (sure != null) {
        KaeruAlertDialog(
            onDismissRequest = onDone,
            confirmButton = {
                TextButton({
                    val block = sure == "block"
                    a.io({
                        if (block) a.contentResolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI, android.content.ContentValues().apply { put("original_number", one!!.address) })
                        else Store.deleteChat(a, id)
                    }, { a.refresh() }) { if (block) a.say("Blocked") else if (a.open == id) { a.text = ""; a.closeChat() } }
                    onDone()
                }) { Text(if (sure == "block") "Block" else "Delete", color = KaeruTokens.Crimson) }
            },
            dismissButton = { TextButton(onDone) { Text("Cancel") } },
            title = { Text(if (sure == "block") "Block $title?" else "Delete this chat?") },
            text = { Text(if (sure == "block") "Calls and messages from this number will no longer reach you. Android keeps the list, so it counts for all apps." else "All messages in it are deleted from the phone. This can't be undone.") },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onDone) { Text("Close") } },
        containerColor = KaeruTokens.SurfaceElevated,
        title = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Choice(if (pinned) "Unpin" else "Pin to the top", Icons.Filled.PushPin, KaeruTokens.Emerald) { mark("pinned", !pinned) }
                Choice(if (muted) "Notifications on" else "Mute", if (muted) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsOff) { mark("muted", !muted) }
                Choice(if (archived) "Take out of the archive" else "Archive", if (archived) Icons.Filled.Restore else Icons.Filled.Archive) { mark("archived", !archived) }
                if (one != null) {
                    Choice("Copy number", Icons.Filled.ContentCopy) { a.copy(one.address); onDone() }
                    if (one.name == null) Choice("Add to contacts", Icons.Outlined.PersonAdd, KaeruTokens.Emerald) {
                        a.go(Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, one.address)); onDone()
                    }
                    Choice("Block", Icons.Outlined.Block, KaeruTokens.Crimson) { sure = "block" }
                }
                Choice("Delete", Icons.Filled.Delete, KaeruTokens.Crimson) { sure = "delete" }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewMessage(a: MainActivity) {
    var chosen by remember { mutableStateOf<List<Person>>(emptyList()) }
    var typed by remember { mutableStateOf("") }
    val hits by produceState(emptyList<Pair<Person, String>>(), typed) { delay(120); value = withContext(Dispatchers.IO) { contacts(a, typed.trim()) } }
    val number = Texts.recipient(typed)
    fun add(p: Person) { if (chosen.none { Texts.sameNumber(it.address, p.address) }) chosen = chosen + p; typed = "" }
    Column(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ObsidianHeaderChrome {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { a.writing = false; a.carried = null }
                Text(
                    "New message",
                    Modifier.weight(1f).padding(start = 4.dp),
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = KaeruTokens.TextPrimary,
                )
                val ready = chosen.isNotEmpty() || number != null
                Button(
                    onClick = { a.start(chosen.map { it.address } + listOfNotNull(number)) },
                    enabled = ready,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KaeruTokens.Emerald,
                        contentColor = KaeruTokens.Obsidian,
                        disabledContainerColor = KaeruTokens.SurfaceElevated,
                        disabledContentColor = KaeruTokens.TextMuted,
                    ),
                ) { Text("Next", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(4.dp))
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (chosen.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (p in chosen) {
                        InputChip(
                            selected = true,
                            onClick = { chosen = chosen - p },
                            label = { Text(p.label, color = KaeruTokens.EmeraldGlow) },
                            trailingIcon = { Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp), tint = KaeruTokens.EmeraldGlow) },
                            shape = RoundedCornerShape(999.dp),
                            colors = InputChipDefaults.inputChipColors(
                                selectedContainerColor = KaeruTokens.ActivePill,
                                selectedLabelColor = KaeruTokens.EmeraldGlow,
                            ),
                        )
                    }
                }
            }
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Name, number or e-mail", color = KaeruTokens.TextMuted) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = KaeruTokens.Emerald) },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = KaeruTokens.CardSheenTop,
                    unfocusedContainerColor = KaeruTokens.Surface,
                    focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
                    unfocusedBorderColor = KaeruTokens.BorderSubtle,
                    cursorColor = KaeruTokens.EmeraldGlow,
                ),
            )
            if (chosen.size > 1) {
                Text(
                    "Everybody sees all numbers and all answers.",
                    Modifier.padding(top = 6.dp, start = 4.dp),
                    fontSize = 12.sp,
                    color = KaeruTokens.TextSecondary,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (number != null) item { Choice2("Use $number", "Direct recipient", "#") { add(Person(number, null)) } }
            items(hits) { (p, kind) ->
                Choice2(
                    title = p.label,
                    below = "${p.address}  $kind",
                    initial = p.label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
                ) { add(p) }
            }
        }
    }
}

@Composable
private fun Choice2(title: String, below: String, initial: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarBadge(label = initial, size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KaeruTokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (below.isNotBlank()) Text(below, fontSize = 12.5.sp, color = KaeruTokens.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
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
    val avatarLabel = if (people.size > 1) "${people.size}" else people.firstOrNull()?.name?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#"
    Column(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ObsidianHeaderChrome {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { a.closeChat() }
                AvatarBadge(label = avatarLabel, size = 38.dp, highlighted = true)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        people.joinToString { it.label }.ifEmpty { "Conversation" },
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val below = if (one != null) one.address.takeIf { one.name != null } else if (people.isEmpty()) null else "${people.size} people"
                    if (below != null) {
                        Text(
                            below,
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (one != null && canAnswer && '@' !in one.address) {
                    Tool(Icons.Outlined.Call, "Call", tint = KaeruTokens.EmeraldGlow) {
                        a.go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", one.address, null)))
                    }
                }
                Tool(Icons.Outlined.MoreVert, "More") { menu = true }
            }
        }
        val list = rememberLazyListState()
        val newest = items?.firstOrNull()?.key
        LaunchedEffect(newest) { if (a.focus == null && (list.firstVisibleItemIndex <= 2 || items?.firstOrNull()?.mine == true)) list.scrollToItem(0) }
        LaunchedEffect(a.focus, items != null) { a.focus?.let { f -> items?.indexOfFirst { it.key == f }?.takeIf { it >= 0 }?.let { list.scrollToItem(it) } } }
        val atEnd by remember(items) { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= (items?.size ?: 0) - 5 } }
        LaunchedEffect(atEnd, items?.size) { if (atEnd && items != null) a.more() }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            itemsIndexed(items.orEmpty(), { _, m -> m.key }) { i, m ->
                val older = items.orEmpty().getOrNull(i + 1)
                Column(Modifier.fillMaxWidth()) {
                    if (older == null || m.date - older.date > 60 * 60_000) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 14.dp, bottom = 6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(KaeruTokens.Surface)
                                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                DateUtils.formatDateTime(a, m.date, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = KaeruTokens.TextMuted,
                            )
                        }
                    }
                    val name = m.from?.label.takeIf { !m.mine && people.size > 1 && (older == null || older.mine || older.from?.address != m.from?.address) }
                    if (name != null) {
                        Text(
                            name,
                            Modifier.padding(start = 10.dp, top = 6.dp, bottom = 2.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = KaeruTokens.EmeraldGlow,
                        )
                    }
                    Bubble(a, m, m.key == a.focus, { held = m }, { link = it }, { picture = it })
                    val failed = m.state == State.FAILED || m.state == State.UNSURE
                    if (m.mine && (i == 0 || m.state == State.SENDING || failed)) {
                        Text(
                            when (m.state) {
                                State.SENDING -> "Sending…"
                                State.FAILED -> "Not sent. Tap to try again."
                                State.UNSURE -> "No confirmation from the network. It may have arrived. Tap to send again."
                                State.DELIVERED -> "Delivered"
                                else -> "Sent"
                            },
                            Modifier
                                .align(Alignment.End)
                                .then(if (failed) Modifier.clickable { a.io({ Transport.again(a, m) }, { a.refresh() }) } else Modifier)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            fontSize = 11.sp,
                            fontWeight = if (failed || m.state == State.DELIVERED) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                failed -> KaeruTokens.Crimson
                                m.state == State.DELIVERED -> KaeruTokens.EmeraldGlow
                                else -> KaeruTokens.TextMuted
                            },
                        )
                    }
                }
            }
        }
        if (items == null) Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(color = KaeruTokens.Emerald) }
        if (canAnswer) {
            Writer(a)
        } else if (people.isNotEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(KaeruTokens.NavBarSurface)
                    .border(1.dp, KaeruTokens.BorderSubtle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                Alignment.Center,
            ) {
                Text("This sender can't be answered.", fontSize = 13.sp, color = KaeruTokens.TextSecondary)
            }
        }
    }
    if (menu) a.open?.let { id ->
        ChatMenu(a, id, people.joinToString { it.label }, people, Store.isMarked(a, "pinned", id), Store.isMarked(a, "muted", id), Store.isMarked(a, "archived", id)) { menu = false }
    }
    held?.let { m -> ItemMenu(a, m) { held = null } }
    link?.let { l ->
        KaeruAlertDialog(
            onDismissRequest = { link = null },
            confirmButton = {
                TextButton({ link = null; a.go(Intent(Intent.ACTION_VIEW, Uri.parse(l.address)).addCategory(Intent.CATEGORY_BROWSABLE)) }) {
                    Text("Open", color = KaeruTokens.EmeraldGlow)
                }
            },
            dismissButton = {
                Row {
                    TextButton({ a.copy(l.address); link = null }) { Text("Copy") }
                    TextButton({ link = null }) { Text("Cancel") }
                }
            },
            title = { Text(l.host) },
            text = {
                Column {
                    l.warning?.let { Text("$it Open it only if you expected it.", Modifier.padding(bottom = 8.dp), color = KaeruTokens.Crimson) }
                    Text(l.address, maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
            },
        )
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
    val bubbleShape = remember(m.mine) {
        if (m.mine) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
        else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }
    val bubbleBrush = remember(m.mine, marked) {
        when {
            marked -> Brush.verticalGradient(listOf(Color(0xFF3A2C12), Color(0xFF281E0C)))
            m.mine -> Brush.linearGradient(listOf(Color(0xFF146442), Color(0xFF0C402B)))
            else -> KaeruTokens.CardSheenBrush
        }
    }
    val borderBrush = remember(m.mine, marked) {
        when {
            marked -> KaeruTokens.specularBorderBrush(KaeruTokens.Amber)
            m.mine -> Brush.verticalGradient(
                0f to KaeruTokens.EmeraldGlow.copy(alpha = 0.50f),
                0.5f to KaeruTokens.Emerald.copy(alpha = 0.30f),
                1f to Color(0xFF0A3020),
            )
            else -> KaeruTokens.DefaultSpecularBorderBrush
        }
    }
    val front = if (m.mine) Color(0xFFF3FBF7) else KaeruTokens.TextPrimary
    val linkColor = if (m.mine) KaeruTokens.EmeraldGlow else KaeruTokens.Cyan
    Box(
        Modifier.fillMaxWidth().padding(vertical = 2.5.dp),
        if (m.mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 304.dp)
                .clip(bubbleShape)
                .background(bubbleBrush)
                .border(1.dp, borderBrush, bubbleShape)
                .combinedClickable(onLongClick = onHold) {
                    if (m.state == State.WAITING) a.io({ Transport.fetch(a, m.id, 9) }, { a.refresh() })
                },
        ) {
            when (m.state) {
                State.WAITING -> Text(
                    if (m.expires in 1 until System.currentTimeMillis() / 1000) "This picture message is no longer available." else "Picture message" + (if (m.size > 0) ", ${(m.size + 1023) / 1024} KB" else "") + ". Tap to fetch it.",
                    Modifier.padding(14.dp, 10.dp),
                    color = front,
                    fontSize = 14.sp,
                )
                State.FETCHING -> Text("Fetching picture message…", Modifier.padding(14.dp, 10.dp), color = front, fontSize = 14.sp)
                else -> Unit
            }
            for (p in m.parts) {
                val shown by produceState<Bitmap?>(null, p.id) { if (p.type.startsWith("image/")) value = withContext(Dispatchers.IO) { Attachments.thumb(a, p) } }
                val b = shown
                if (b != null) {
                    Image(
                        b.asImageBitmap(),
                        "Picture",
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .combinedClickable(onLongClick = onHold) { onPicture(p) },
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    val isMedia = p.type.substringBefore('/') in setOf("video", "audio")
                    val partLabel = when (p.type.substringBefore('/')) {
                        "image" -> "Picture"
                        "video" -> "Video"
                        "audio" -> "Sound"
                        else -> if (p.type.endsWith("vcard")) "Contact" else "File: ${p.name}"
                    }
                    Row(
                        modifier = Modifier
                            .combinedClickable(onLongClick = onHold) { a.openPart(p) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isMedia) Icons.Filled.PlayArrow else Icons.Outlined.AttachFile,
                            contentDescription = null,
                            tint = linkColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(partLabel, color = front, textDecoration = TextDecoration.Underline, fontSize = 14.sp)
                    }
                }
            }
            if (m.text.isNotEmpty()) {
                Text(
                    remember(m.text, linkColor) { withLinks(m.text, linkColor, onLink) },
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = front,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                )
            }
            if (!m.mine) {
                remember(m.text) { Texts.code(m.text) }?.let { code ->
                    val pillShape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                            .clip(pillShape)
                            .background(KaeruTokens.ActivePill)
                            .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.60f), pillShape)
                            .clickable { a.copy(code); a.say("Code copied") }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy code",
                            tint = KaeruTokens.EmeraldGlow,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "Copy $code",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = KaeruTokens.EmeraldGlow,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemMenu(a: MainActivity, m: Item, onDone: () -> Unit) {
    var page by remember { mutableStateOf("") }
    when (page) {
        "delete" -> KaeruAlertDialog(
            onDismissRequest = onDone,
            confirmButton = {
                TextButton({ a.io({ Store.delete(a, m) }, { a.refresh() }); onDone() }) {
                    Text("Delete", color = KaeruTokens.Crimson)
                }
            },
            dismissButton = { TextButton(onDone) { Text("Cancel") } },
            title = { Text("Delete this message?") },
            text = { Text("Only on this phone. This can't be undone.") },
        )
        "details" -> AlertDialog(
            onDismissRequest = onDone,
            confirmButton = { TextButton(onDone) { Text("Close") } },
            containerColor = KaeruTokens.SurfaceElevated,
            title = { Text("Details") },
            text = {
                Text(listOfNotNull(
                    if (m.mms) "Picture or group message" else "Text message",
                    m.from?.takeIf { !m.mine }?.let { "From ${it.address}" },
                    DateFormat.getDateTimeInstance().format(Date(m.date)),
                    Transport.sims(a).takeIf { it.size > 1 }?.firstOrNull { it.subscriptionId == m.sub }?.let { "SIM: ${it.displayName}" },
                    "Not encrypted: networks can read text and picture messages.",
                ).joinToString("\n"))
            },
        )
        else -> AlertDialog(
            onDismissRequest = onDone,
            confirmButton = { TextButton(onDone) { Text("Close") } },
            containerColor = KaeruTokens.SurfaceElevated,
            title = { Text("Message") },
            text = {
                Column {
                    if (m.text.isNotEmpty()) Choice("Copy text", Icons.Filled.ContentCopy) { a.copy(m.text); onDone() }
                    for (p in m.parts) Choice("Save ${p.name.ifEmpty { "attachment" }}", Icons.Filled.Download) { a.savePart(p); onDone() }
                    if (m.text.isNotEmpty() || m.parts.isNotEmpty()) Choice("Pass on", Icons.Filled.Share) {
                        onDone()
                        a.io({ m.parts.map { Attachments.read(a, it.uri, Transport.maxMms(a, -1), own = true) } }) { a.closeChat(); a.carried = m.text to it }
                    }
                    if (!m.mine) Choice("Mark as unread", Icons.AutoMirrored.Outlined.Message) { onDone(); a.closeChat(); a.io({ Store.setUnread(a, m) }) }
                    if (m.state == State.FAILED || m.state == State.UNSURE) Choice("Try again", Icons.Filled.Refresh, KaeruTokens.EmeraldGlow) { a.io({ Transport.again(a, m) }, { a.refresh() }); onDone() }
                    Choice("Details", Icons.Filled.Info) { page = "details" }
                    Choice("Delete", Icons.Filled.Delete, KaeruTokens.Crimson) { page = "delete" }
                }
            },
        )
    }
}

@Composable
private fun Writer(a: MainActivity) {
    val sims = remember(a.open) { Transport.sims(a) }
    val canSend = a.text.isNotBlank() || a.attached.isNotEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KaeruTokens.NavBarSurface),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        if (a.attached.isNotEmpty()) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (f in a.attached.take(4)) {
                    val thumbShape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(thumbShape)
                            .background(KaeruTokens.SurfaceElevated)
                            .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), thumbShape)
                            .clickable { a.attached = a.attached - f },
                        Alignment.Center,
                    ) {
                        if (f.picture != null) Image(f.picture.asImageBitmap(), "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Text(f.name, Modifier.padding(6.dp), fontSize = 11.sp, color = KaeruTokens.TextSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC08080B)),
                            Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Close, "Remove", Modifier.size(13.dp), tint = Color.White)
                        }
                    }
                }
                if (a.attached.size > 4) StatusPill("+${a.attached.size - 4}", KaeruTokens.Emerald)
            }
            Text(
                if (a.attached.all { it.picture != null }) "Sent without location and camera details." else "Photos are sent without location and camera details. Other files are sent as they are.",
                Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                fontSize = 11.sp,
                color = KaeruTokens.TextMuted,
            )
        }
        if (sims.size > 1) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    containerColor = KaeruTokens.Surface,
                    labelColor = KaeruTokens.TextSecondary,
                    selectedContainerColor = KaeruTokens.ActivePill,
                    selectedLabelColor = KaeruTokens.EmeraldGlow,
                )
                for (s in sims) {
                    FilterChip(
                        selected = a.sim == s.subscriptionId,
                        onClick = { a.sim = s.subscriptionId },
                        label = { Text(s.displayName?.toString() ?: "SIM ${s.simSlotIndex + 1}") },
                        shape = RoundedCornerShape(999.dp),
                        colors = chipColors,
                    )
                }
            }
        }
        val pillShape = RoundedCornerShape(26.dp)
        val pillBorder = remember(canSend) {
            KaeruTokens.specularBorderBrush(if (canSend) KaeruTokens.Emerald.copy(alpha = 0.70f) else null)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(pillShape)
                    .background(KaeruTokens.SurfaceElevated)
                    .border(1.dp, pillBorder, pillShape)
                    .padding(start = 4.dp, end = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IconButton(
                    onClick = { a.pickFiles() },
                    modifier = Modifier.padding(bottom = 4.dp),
                ) {
                    Icon(Icons.Outlined.AttachFile, "Attach", tint = KaeruTokens.Emerald)
                }
                Column(Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = a.text,
                        onValueChange = { a.text = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Message", color = KaeruTokens.TextMuted) },
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            cursorColor = KaeruTokens.EmeraldGlow,
                        ),
                    )
                    val count = remember(a.text) { if (a.text.length < 60) null else SmsMessage.calculateLength(a.text, false) }
                    if (count != null && a.attached.isEmpty() && a.people.size == 1 && (count[0] > 1 || count[2] < 20)) {
                        Text(
                            "${count[2]} left, ${count[0]} text${if (count[0] > 1) "s" else ""}",
                            Modifier.padding(start = 12.dp, bottom = 6.dp),
                            fontSize = 11.sp,
                            color = KaeruTokens.TextMuted,
                        )
                    }
                }
            }
            if (a.busy) {
                Box(Modifier.size(48.dp), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (canSend) Brush.verticalGradient(listOf(KaeruTokens.EmeraldGlow, KaeruTokens.Emerald))
                            else Brush.verticalGradient(listOf(KaeruTokens.SurfaceHighest, KaeruTokens.SurfaceElevated)),
                        )
                        .border(
                            1.dp,
                            if (canSend) KaeruTokens.EmeraldGlow.copy(alpha = 0.65f) else KaeruTokens.BorderSubtle,
                            CircleShape,
                        )
                        .clickable(enabled = canSend) { a.send() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) KaeruTokens.Obsidian else KaeruTokens.TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PictureScreen(a: MainActivity, p: PartRow, onClose: () -> Unit) {
    BackHandler { onClose() }
    val b by produceState<Result<Bitmap?>?>(null, p.id) { value = withContext(Dispatchers.IO) { runCatching { Attachments.full(a, p) } } }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF050507))
            .navigationBarsPadding(),
    ) {
        val shown = b?.getOrNull()
        if (shown != null) Image(shown.asImageBitmap(), "Picture", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = KaeruTokens.Emerald)
        else Text("This picture can't be shown.", Modifier.align(Alignment.Center), color = KaeruTokens.TextPrimary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0xCC08080B))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Color.White, onClick = onClose)
            Text(
                text = p.name.substringAfterLast('/').ifBlank { "Picture" },
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Tool(Icons.Filled.Download, "Save", tint = KaeruTokens.EmeraldGlow) { a.savePart(p) }
            Tool(Icons.Filled.Share, "Open in another app", tint = Color.White) { a.openPart(p) }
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
    Column(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ObsidianHeaderChrome {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onClose)
                val badgeShape = RoundedCornerShape(10.dp)
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(badgeShape)
                        .background(KaeruTokens.ActivePill)
                        .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f), badgeShape),
                    Alignment.Center,
                ) {
                    Icon(Icons.Filled.Settings, null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Settings", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                    Text("Messages privacy & carrier options", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "Privacy & Security", icon = Icons.Filled.Lock) {
                Option(
                    "Lock Messages",
                    "Asks for your fingerprint or screen lock, and hides the app's picture in the list of recent apps.",
                    lock,
                ) {
                    if (it && !a.canLock()) a.say("Set a screen lock in Android's settings first")
                    else { lock = it; a.prefs.edit().putBoolean("lock", it).apply(); a.hideFromRecents() }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                Group("Notifications show", listOf("Everything", "Only the name", "Nothing"), hide) {
                    hide = it; a.prefs.edit().putInt("hide", it).apply()
                }
            }
            SectionCard(title = "Messaging & MMS", icon = Icons.Filled.Sms) {
                Option(
                    "Delivery reports",
                    "The network tells you when a text arrived. Some networks charge for it.",
                    reports,
                ) {
                    reports = it; a.prefs.edit().putBoolean("reports", it).apply()
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                Group("Fetch picture messages", listOf("Always", "From contacts", "When I tap"), fetch) {
                    fetch = it; a.prefs.edit().putInt("fetch", it).apply()
                }
            }
            SectionCard(title = "SIM & Group Identity", icon = Icons.Filled.PhoneAndroid) {
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it; a.prefs.edit().putString("number", Texts.recipient(it).orEmpty()).apply() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("My number") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KaeruTokens.CardSheenTop,
                        unfocusedContainerColor = KaeruTokens.Surface,
                        focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
                        unfocusedBorderColor = KaeruTokens.BorderSubtle,
                        cursorColor = KaeruTokens.EmeraldGlow,
                    ),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Only needed if you appear as a member of your own group chats, because your SIM doesn't know its number.",
                    fontSize = 12.sp,
                    color = KaeruTokens.TextSecondary,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Option(title: String, below: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .clickable { onChange(!on) }
        .padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KaeruTokens.TextPrimary)
        Spacer(Modifier.height(2.dp))
        Text(below, fontSize = 12.5.sp, color = KaeruTokens.TextSecondary)
    }
    Switch(
        checked = on,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = KaeruTokens.Obsidian,
            checkedTrackColor = KaeruTokens.Emerald,
            uncheckedThumbColor = KaeruTokens.TextSecondary,
            uncheckedTrackColor = KaeruTokens.SurfaceElevated,
            uncheckedBorderColor = KaeruTokens.BorderSubtle,
        ),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, choices: List<String>, now: Int, onChange: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KaeruTokens.TextPrimary)
    Spacer(Modifier.height(8.dp))
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = KaeruTokens.Surface,
        labelColor = KaeruTokens.TextSecondary,
        selectedContainerColor = KaeruTokens.ActivePill,
        selectedLabelColor = KaeruTokens.EmeraldGlow,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        choices.forEachIndexed { i, c ->
            FilterChip(
                selected = now == i,
                onClick = { onChange(i) },
                label = { Text(c) },
                shape = RoundedCornerShape(999.dp),
                colors = chipColors,
            )
        }
    }
}
