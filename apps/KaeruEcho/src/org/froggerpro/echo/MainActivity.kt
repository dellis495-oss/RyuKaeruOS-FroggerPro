// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTheme
import org.froggerpro.echo.core.Invite
import org.froggerpro.echo.core.Kind
import org.froggerpro.echo.core.Wire

internal sealed class Place {
    object Home : Place()
    object Add : Place()
    object Options : Place()
    class Chat(val who: String) : Place()
}

class MainActivity : ComponentActivity() {
    internal val echo by lazy { Echo.of(this) }
    internal var place by mutableStateOf<Place>(Place.Home)
    /** A link that was tapped somewhere. It is only used after a yes. */
    internal var link by mutableStateOf<Invite?>(null)
    private var photoFor: String? = null
    private var afterRight: (() -> Unit)? = null

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val who = photoFor ?: return@registerForActivityResult
        if (uri != null) io({ echo.send(who, Kind.PHOTO, Pictures.take(this, uri)) })
    }
    private val right = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) afterRight?.invoke() else say("This needs your permission"); afterRight = null }
    private val notices = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        photoFor = savedInstanceState?.getString("photo")
        secure()
        if (savedInstanceState == null) take(intent) else savedInstanceState.getString("chat")?.let { place = Place.Chat(it) }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { App(this) } } }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("photo", photoFor)
        (place as? Place.Chat)?.let { out.putString("chat", it.who) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    override fun onStart() { super.onStart(); if (echo.name.isNotEmpty()) begin() }
    override fun onStop() { echo.open = null; Pictures.forget(); lifecycleScope.launch(Dispatchers.IO) { echo.stop("app") }; super.onStop() }

    internal fun begin() { lifecycleScope.launch(Dispatchers.IO) { echo.start("app") }; EchoService.update(this) }

    private fun take(intent: Intent) {
        setIntent(Intent(Intent.ACTION_MAIN))
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            "open" -> place = intent.data?.schemeSpecificPart?.takeIf { it.isNotEmpty() }?.let { Place.Chat(it) } ?: Place.Home
            Intent.ACTION_VIEW -> code(intent.dataString.orEmpty())
        }
    }

    internal fun code(text: String) { link = Invite.parse(text).also { if (it == null) say("This is not a Kaeru Echo code") } }

    internal fun secure() { if (echo.prefs.getBoolean("secure", true)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    internal fun photo(who: String) { photoFor = who; runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
    internal fun with(permission: String, then: () -> Unit) {
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) then() else { afterRight = then; right.launch(permission) }
    }
    internal fun askNotices() { if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notices.launch(Manifest.permission.POST_NOTIFICATIONS) }
    internal fun sleeps() = !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    @SuppressLint("BatteryLife")
    internal fun askAwake() { runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } }

    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    internal fun copy(text: String, secret: Boolean) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text).apply {
        if (secret) description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    })
    internal fun share(text: String) { runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) } }

    internal fun <T> io(work: () -> T, done: (T) -> Unit = {}) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching(work) }.onSuccess(done).onFailure { say((it as? IllegalArgumentException)?.message ?: (it as? IllegalStateException)?.message ?: "This did not work") }
        }
    }
}

@Composable
private fun Tool(icon: ImageVector, what: String, enabled: Boolean = true, onClick: () -> Unit) = IconButton(onClick, enabled = enabled) { Icon(icon, what) }
private fun time(at: Long) = DateUtils.formatSameDayTime(at, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT).toString()
private val quiet @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/** Something read from the store, again after every change. */
@Composable
private fun <T> MainActivity.stored(first: T, vararg keys: Any?, read: (Echo) -> T): T {
    val n by echo.changes.collectAsState()
    val v by produceState(first, n, *keys) { value = withContext(Dispatchers.IO) { runCatching { read(echo) }.getOrDefault(value) } }
    return v
}

@Composable
private fun App(a: MainActivity) {
    var named by remember { mutableStateOf(a.echo.name.isNotEmpty()) }
    if (!named) { Welcome(a) { named = true }; return }
    BackHandler(a.place !is Place.Home) { a.place = Place.Home }
    when (val p = a.place) {
        is Place.Home -> Home(a)
        is Place.Add -> AddPerson(a)
        is Place.Options -> Options(a) { named = false; a.place = Place.Home }
        is Place.Chat -> Chat(a, p.who)
    }
    a.link?.let { invite ->
        AlertDialog({ a.link = null }, title = { Text("Add this person?") },
            text = { Text("Your phone will send your name \"${a.echo.name}\" and your secret address to them. Only go on if you know whose code this is.") },
            confirmButton = { TextButton({ a.link = null; a.io({ a.echo.accept(invite) }) { wrong -> if (wrong != null) a.say(wrong) else a.place = Place.Home } }) { Text("Add") } },
            dismissButton = { TextButton({ a.link = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack); Text(title, style = MaterialTheme.typography.titleLarge) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp), content = content)
}

@Composable
private fun Welcome(a: MainActivity, done: () -> Unit) {
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Text("Kaeru Echo", style = MaterialTheme.typography.headlineMedium)
        Text("Messages go straight from phone to phone through Tor. No phone number, no account and no server in between.")
        Text("Both phones have to be on and connected at the same moment. Until then a message waits on your phone.", color = quiet)
        Text("If you lose this phone, your address and chats are gone. Nobody can bring them back.", color = quiet)
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name that your contacts see") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words))
        Button({ a.echo.prefs.edit().putString("name", name.trim()).commit(); a.begin(); done() }, enabled = name.isNotBlank()) { Text("Start") }
    }
}

@Composable
private fun TorLine(a: MainActivity) {
    a.echo.changes.collectAsState().value
    val t = a.echo.tor
    if (t.percent < 100) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(t.problem ?: "Connecting to Tor: ${t.percent}%", color = if (t.problem != null) MaterialTheme.colorScheme.error else quiet, style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator({ t.percent / 100f }, Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}

private class Line(val f: Friend, val last: Note?, val fresh: Int, val asked: Boolean)

private fun short(n: Note) = when (n.kind) { null -> n.text.replace('\n', ' ').take(120); Kind.PHOTO -> "Photo"; Kind.VOICE -> "Voice note" }

@Composable
private fun Home(a: MainActivity) {
    val lines = a.stored<List<Line>?>(null) { e ->
        e.store.people().filter { it.bond != Bond.INVITED }.map { Line(it, e.store.last(it.id), e.store.fresh(it.id), e.prefs.getBoolean("asked ${it.id}", false)) }.sortedByDescending { it.last?.at ?: it.f.since }
    }
    var drop by remember { mutableStateOf<Friend?>(null) }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Kaeru Echo", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Tool(Icons.Outlined.Settings, "Settings") { a.place = Place.Options }
            }
            TorLine(a)
            LazyColumn(Modifier.fillMaxSize()) {
                items(lines.orEmpty(), key = { it.f.id }) { l ->
                    when (l.f.bond) {
                        Bond.WANTS -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("${l.f.name} used your code", fontWeight = FontWeight.Bold)
                            Text("Only say yes if this is the person you gave it to.", color = quiet)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ a.io({ a.echo.sayYes(l.f.id) }) }) { Text("Add") }; OutlinedButton({ a.io({ a.echo.remove(l.f.id) }) }) { Text("Refuse") } }
                        }
                        Bond.ASKING -> Column(Modifier.fillMaxWidth().clickable { drop = l.f }.padding(16.dp)) {
                            Text("New person", fontWeight = FontWeight.Bold)
                            Text(if (l.asked) "They have your request and still have to say yes." else "Looking for their phone. It has to be on, and a new code can take a minute to work.", color = quiet)
                        }
                        else -> Row(Modifier.fillMaxWidth().clickable { a.place = Place.Chat(l.f.id) }.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) { Text(l.f.name.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimaryContainer) }
                            Column(Modifier.weight(1f)) {
                                Text(l.f.name, fontWeight = if (l.fresh > 0) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(l.last?.let { (if (it.mine) "You: " else "") + short(it) } ?: "No messages yet", color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                l.last?.let { Text(time(it.at), style = MaterialTheme.typography.bodySmall, color = quiet) }
                                if (l.fresh > 0) Text("${l.fresh}", Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                }
                if (lines?.isEmpty() == true) item { Text("Nobody here yet. Add someone who has Kaeru Echo too: one of you shows a code, the other scans it.", Modifier.padding(24.dp), color = quiet) }
            }
        }
        FloatingActionButton({ a.place = Place.Add }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.PersonAdd, "Add a person") }
    }
    drop?.let { f ->
        AlertDialog({ drop = null }, title = { Text("Take back this request?") }, confirmButton = { TextButton({ drop = null; a.io({ a.echo.remove(f.id) }) }) { Text("Take back") } }, dismissButton = { TextButton({ drop = null }) { Text("Keep") } })
    }
}

@Composable
private fun AddPerson(a: MainActivity) {
    var mine by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    a.echo.changes.collectAsState().value
    Page("Add a person", { a.place = Place.Home }) {
        TorLine(a)
        if (scan) {
            Scanner(Modifier.fillMaxWidth().height(360.dp).clip(RoundedCornerShape(16.dp))) { scan = false; a.code(it) }
            TextButton({ scan = false }) { Text("Stop") }
        } else Button({ a.with(Manifest.permission.CAMERA) { scan = true } }, Modifier.fillMaxWidth()) { Text("Scan their code") }
        OutlinedTextField(pasted, { pasted = it.take(400) }, Modifier.fillMaxWidth(), label = { Text("Or paste their link") }, singleLine = true)
        if (pasted.isNotBlank()) Button({ a.code(pasted); pasted = "" }) { Text("Use this link") }
        val code = mine
        if (code == null) OutlinedButton({ a.io({ a.echo.invite()?.text() }) { mine = it; if (it == null) a.say("Wait until Tor is connected") } }, Modifier.fillMaxWidth()) { Text("Show my code") }
        else {
            val picture = remember(code) { Pictures.code(code).asImageBitmap() }
            Image(picture, "Your code", Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)))
            Text("For one person, for one day. Keep this phone on until they have used it. Whoever sees this code can ask to be added, so best show it in person.", color = quiet)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ a.copy(code, true); a.say("Copied") }) { Text("Copy link") }
                OutlinedButton({ a.share(code) }) { Text("Send link") }
            }
        }
    }
}

private val TIMES = listOf(0 to "Never", 300 to "5 minutes", 3600 to "1 hour", 86_400 to "1 day", 604_800 to "1 week")

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Chat(a: MainActivity, who: String) {
    var limit by remember(who) { mutableIntStateOf(100) }
    val shown = a.stored<Pair<Friend?, List<Note>>?>(null, who, limit) { it.store.person(who) to it.store.chat(who, limit) }
    val f = shown?.first
    LaunchedEffect(shown) { if (shown != null && (f == null || f.bond != Bond.FRIEND)) a.place = Place.Home }
    val version by a.echo.changes.collectAsState()
    DisposableEffect(who) { onDispose { if (a.echo.open == who) a.echo.open = null } }
    // Only what is really on the screen counts as read.
    LaunchedEffect(who, version) { if (a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { a.echo.open = who; withContext(Dispatchers.IO) { a.echo.looksAt(who) } } }
    if (f == null) return
    var text by remember(who) { mutableStateOf(a.echo.prefs.getString("draft $who", "").orEmpty()) }
    DisposableEffect(who) { onDispose { a.echo.prefs.edit().apply { if (text.isBlank()) remove("draft $who") else putString("draft $who", text) }.apply() } }
    var menu by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Note?>(null) }
    var big by remember { mutableStateOf<Note?>(null) }
    var playing by remember { mutableStateOf<Note?>(null) }
    val player = remember { Player { playing = null } }
    val recorder = remember { Recorder(a) }
    var recording by remember { mutableIntStateOf(-1) }
    DisposableEffect(who) { onDispose { player.stop(); recorder.stop() } }
    LaunchedEffect(recording >= 0) { while (recording >= 0) { delay(1000); if (recording >= 0) recording++ } }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { a.place = Place.Home }
            Column(Modifier.weight(1f)) {
                Text(f.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (f.seconds > 0) Text("Your messages are erased ${TIMES.firstOrNull { it.first == f.seconds }?.second ?: "soon"} after reading", style = MaterialTheme.typography.bodySmall, color = quiet)
            }
            Tool(Icons.Outlined.MoreVert, "More") { menu = true }
        }
        TorLine(a)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), reverseLayout = true) {
            items(shown.second, key = { "${it.id}" }) { n ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalAlignment = if (n.mine) Alignment.End else Alignment.Start) {
                    Box(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(if (n.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .combinedClickable(onLongClick = { held = n }) { if (n.kind == Kind.PHOTO) big = n }) {
                        when (n.kind) {
                            null -> Text(n.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                            Kind.PHOTO -> {
                                val b by produceState<android.graphics.Bitmap?>(null, n.id) { value = withContext(Dispatchers.IO) { Pictures.show(a.echo, n, 900) } }
                                b?.let { Image(it.asImageBitmap(), "Photo", Modifier.heightIn(max = 320.dp), contentScale = ContentScale.Fit) } ?: Text("Photo", Modifier.padding(40.dp))
                            }
                            Kind.VOICE -> Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                val on = playing?.id == n.id
                                Tool(if (on) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, if (on) "Stop" else "Play") {
                                    player.stop()
                                    if (on) playing = null else { playing = n; a.io({ a.echo.store.file(who, n.id).all() }) { if (playing?.id == n.id) runCatching { player.play(it) }.onFailure { playing = null; a.say("This can't be played") } } }
                                }
                                Text("Voice note")
                            }
                        }
                    }
                    val state = when (n.mark) { Mark.WAITING -> "waiting"; Mark.DELIVERED -> "delivered"; Mark.READ -> "read"; Mark.REFUSED -> "not taken"; else -> null }
                    Text(listOfNotNull(time(n.at), state).joinToString(" · "), Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.labelSmall, color = if (n.mark == Mark.REFUSED) MaterialTheme.colorScheme.error else quiet)
                }
            }
            if (shown.second.size == limit) item { TextButton({ limit += 200 }) { Text("Older messages") } }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (recording >= 0) {
                TextButton({ recorder.stop(); recording = -1 }) { Text("Throw away") }
                Text("%d:%02d".format(recording / 60, recording % 60), Modifier.weight(1f))
                Tool(Icons.AutoMirrored.Outlined.Send, "Send voice note") { recording = -1; recorder.stop()?.let { d -> a.io({ a.echo.send(who, Kind.VOICE, d) }) } ?: a.say("That was too short") }
            } else {
                Tool(Icons.Outlined.Image, "Photo") { a.photo(who) }
                OutlinedTextField(text, { if (it.toByteArray().size <= Wire.MAX_TEXT && it.length <= 5_000) text = it }, Modifier.weight(1f), label = { Text("Message") }, maxLines = 6, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                if (text.isBlank()) Tool(Icons.Outlined.Mic, "Voice note") { a.with(Manifest.permission.RECORD_AUDIO) { player.stop(); playing = null; runCatching { recorder.start() }.onSuccess { recording = 0 }.onFailure { a.say(it.message ?: "The microphone is not available") } } }
                else Tool(Icons.AutoMirrored.Outlined.Send, "Send") { val t = text.trim(); text = ""; a.io({ a.echo.send(who, t) }) }
            }
        }
    }

    held?.let { n ->
        AlertDialog({ held = null }, title = { Text("This message") }, text = { Text("Erasing it here does not erase it on the other phone.") },
            confirmButton = { TextButton({ held = null; a.io({ a.echo.store.erase(n.who, n.id); a.echo.refresh() }) }) { Text("Erase here") } },
            dismissButton = { Row { if (n.kind == null) TextButton({ held = null; a.copy(n.text, true) }) { Text("Copy") }; TextButton({ held = null }) { Text("Cancel") } } })
    }
    big?.let { n ->
        BackHandler { big = null }
        val b by produceState<android.graphics.Bitmap?>(null, n.id) { value = withContext(Dispatchers.IO) { Pictures.show(a.echo, n, 2400) } }
        Box(Modifier.fillMaxSize().background(Color.Black).clickable { big = null }, Alignment.Center) { b?.let { Image(it.asImageBitmap(), "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
    }
    if (menu) {
        var name by remember { mutableStateOf(f.name) }
        var remove by remember { mutableStateOf(false) }
        if (remove) AlertDialog({ menu = false }, title = { Text("Remove ${f.name}?") }, text = { Text("The chat is erased here. They can no longer write to you or see whether your phone is on.") },
            confirmButton = { TextButton({ menu = false; a.io({ a.echo.remove(who) }) { a.place = Place.Home } }) { Text("Remove") } }, dismissButton = { TextButton({ menu = false }) { Text("Cancel") } })
        else AlertDialog({ menu = false }, title = { Text(f.name) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name, only on this phone") }, singleLine = true)
                Text("Erase my messages on both phones after reading")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TIMES.forEach { (s, label) -> FilterChip(f.seconds == s, { a.io({ a.echo.change(who, seconds = s) }) }, { Text(label) }) } }
                Text("This counts for new messages. Nobody can stop a photo of the screen.", color = quiet, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("No notifications", Modifier.weight(1f)); Switch(f.muted, { a.io({ a.echo.change(who, muted = it) }) }) }
                TextButton({ remove = true }) { Text("Remove this person", color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton({ menu = false; if (name.isNotBlank() && name != f.name) a.io({ a.echo.change(who, name = name) }) }) { Text("Done") } })
    }
}

@Composable
private fun Options(a: MainActivity, erased: () -> Unit) {
    val p = a.echo.prefs
    var n by remember { mutableIntStateOf(0) }
    n
    @Composable fun Choice(key: String, first: Boolean, title: String, about: String, then: (Boolean) -> Unit = {}) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title); Text(about, color = quiet, style = MaterialTheme.typography.bodySmall) }
        Switch(p.getBoolean(key, first), { p.edit().putBoolean(key, it).commit(); n++; then(it) })
    }
    var erase by remember { mutableStateOf(false) }
    Page("Settings", { a.place = Place.Home }) {
        Choice("stay", false, "Stay reachable", "Messages arrive while the app is closed. Uses more battery. Off: they only move while the app is open.") { if (it) a.askNotices(); EchoService.update(a) }
        if (p.getBoolean("stay", false) && a.sleeps()) OutlinedButton({ a.askAwake() }) { Text("Let it work while the phone sleeps") }
        Choice("words", false, "Show names and words in notifications", "Off: notifications only say that there is a new message.")
        Choice("tell", true, "Tell others when I have read", "Off: your contacts only see \"delivered\".")
        Choice("secure", true, "Block screenshots", "Also hides the app in the list of recent apps.") { a.secure() }
        Text("Messages are locked on this phone with a key in its security chip. Whoever holds your unlocked phone can still read them.", color = quiet)
        TextButton({ erase = true }) { Text("Erase everything", color = MaterialTheme.colorScheme.error) }
    }
    if (erase) AlertDialog({ erase = false }, title = { Text("Erase everything?") }, text = { Text("Your address, all contacts and all chats are gone for good. Your contacts have to add you again.") },
        confirmButton = { TextButton({ erase = false; a.io({ a.echo.eraseAll() }) { erased(); a.finishAndRemoveTask(); android.os.Process.killProcess(android.os.Process.myPid()) } }) { Text("Erase") } },
        dismissButton = { TextButton({ erase = false }) { Text("Cancel") } })
}
