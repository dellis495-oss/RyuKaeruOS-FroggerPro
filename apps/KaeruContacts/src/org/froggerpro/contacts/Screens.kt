// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts

import android.accounts.Account
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Relation
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.contacts.core.Book
import org.froggerpro.contacts.core.VCard

/** Contact photos, as the contact store hands them out. */
object Faces {
    private val kept = LruCache<String, Bitmap>(150)
    fun forget() = kept.evictAll()
    fun load(c: Context, uri: String?): Bitmap? {
        if (uri == null) return null
        kept.get(uri)?.let { return it }
        return runCatching { c.contentResolver.openInputStream(Uri.parse(uri))?.use(BitmapFactory::decodeStream) }.getOrNull()?.also { kept.put(uri, it) }
    }
}

@Composable
private fun Face(a: MainActivity, name: String, uri: String?, size: Dp, fresh: ByteArray? = null) {
    val picture by produceState<Bitmap?>(null, uri, fresh, a.version) {
        value = withContext(Dispatchers.IO) { if (fresh != null) BitmapFactory.decodeByteArray(fresh, 0, fresh.size) else Faces.load(a, uri) }
    }
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        val p = picture
        if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#", style = if (size > 60.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun App(a: MainActivity) {
    if (!a.allowed) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("This app shows the contacts kept on your phone. It has no internet access.")
            Button({ a.requestAccess() }, Modifier.padding(top = 16.dp)) { Text("Allow contacts") }
            TextButton({ a.go(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null))) }) { Text("App settings") }
        }
        return
    }
    val draft = a.draft
    val import = a.import
    val shown = a.shown
    when {
        draft != null -> EditScreen(a, draft)
        import != null -> ImportScreen(a, import)
        a.choose != Choose.NONE -> ListScreen(a)
        shown != null -> DetailScreen(a, shown)
        a.oneJob -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        else -> ListScreen(a)
    }
    a.busy?.let { AlertDialog({}, {}, text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(28.dp)); Text(it, Modifier.padding(start = 16.dp)) } }) }
}

@Composable
private fun Tool(icon: ImageVector, what: String, enabled: Boolean = true, onClick: () -> Unit) = IconButton(onClick, enabled = enabled) { Icon(icon, what) }

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

// ---- the list ----

@Composable
private fun ListScreen(a: MainActivity) {
    var words by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val choosing = a.choose != Choose.NONE
    BackHandler(searching || a.onlyStarred || (a.choose == Choose.JOIN)) {
        if (searching) { searching = false; words = "" } else if (a.choose == Choose.JOIN) a.choose = Choose.NONE else a.onlyStarred = false
    }
    val all = a.people
    val found = remember(all, words, a.onlyStarred, a.choose, a.chooseMime) {
        all.orEmpty().filter { p ->
            (!a.onlyStarred || p.starred) && (a.chooseMime != Phone.CONTENT_ITEM_TYPE || p.numbers.isNotEmpty()) && (a.chooseMime != Email.CONTENT_ITEM_TYPE || p.emails.isNotEmpty()) &&
                Book.matches(p.name, p.more + p.emails, p.numbers, words)
        }
    }
    val title = when (a.choose) { Choose.ADD_TO -> "Add to which contact?"; Choose.PHOTO_FOR -> "Photo for which contact?"; Choose.JOIN -> "Join with which contact?"; Choose.NONE -> if (a.onlyStarred) "Favourites" else "Contacts"; else -> "Choose a contact" }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) OutlinedTextField(words, { words = it }, Modifier.weight(1f), label = { Text("Name or number") }, singleLine = true)
                else Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Tool(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "Close search" else "Search") { searching = !searching; words = "" }
                if (!choosing) Box {
                    Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(if (a.onlyStarred) "All contacts" else "Favourites") }, { menu = false; a.onlyStarred = !a.onlyStarred })
                        DropdownMenuItem({ Text("Import from a file") }, { menu = false; a.pickFile() })
                        DropdownMenuItem({ Text("Import from the SIM card") }, { menu = false; a.fromSim() })
                        if (!all.isNullOrEmpty()) DropdownMenuItem({ Text("Save all to a file") }, { menu = false; a.exportAll() })
                    }
                }
            }
            if (all == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
            if (a.choose == Choose.ADD_TO || a.choose == Choose.PHOTO_FOR) Row(Modifier.fillMaxWidth().clickable { a.createInstead() }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Add, null); Text("New contact", Modifier.padding(start = 16.dp))
            }
            if (found.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text(if (words.isNotBlank()) "Nothing found" else if (a.onlyStarred) "No favourites" else "No contacts") }; return@Column }
            if (a.choose == Choose.ANSWER_ROW) Rows(a, found) else People(a, found, !choosing && !a.onlyStarred && words.isBlank())
        }
        if (!choosing) FloatingActionButton({ a.edit(Draft(null, "", emptyList())) }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.Add, "New contact") }
    }
}

private class Entry(val key: String, val heading: String? = null, val person: Person? = null)

@Composable
private fun People(a: MainActivity, people: List<Person>, withStars: Boolean) {
    val rows = remember(people, withStars) {
        buildList {
            val stars = if (withStars) people.filter { it.starred } else emptyList()
            if (stars.isNotEmpty()) { add(Entry("hstar", "Favourites")); stars.forEach { add(Entry("s${it.id}", person = it)) } }
            var last = ""
            people.forEachIndexed { i, p -> if (p.letter != last) { last = p.letter; add(Entry("h$i$last", last)) }; add(Entry("p${p.id}", person = p)) }
        }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val jumps = remember(rows) { rows.mapIndexedNotNull { i, r -> r.heading?.takeIf { it.length <= 2 }?.let { it to i } }.distinctBy { it.first } }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), list) {
            items(rows, { it.key }, { it.heading == null }) { r ->
                val p = r.person
                if (p == null) Heading(r.heading.orEmpty()) else Row(Modifier.fillMaxWidth().clickable { a.chosen(p) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Face(a, p.name, p.photo, 42.dp)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        p.more.firstOrNull { it.isNotBlank() }?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            item { Spacer(Modifier.size(88.dp)) }
        }
        if (people.size > 30 && jumps.size > 3) {
            fun jump(y: Float, height: Int) { val i = (y / height * jumps.size).toInt().coerceIn(0, jumps.size - 1); scope.launch { list.scrollToItem(jumps[i].second) } }
            Column(
                Modifier.width(28.dp).fillMaxHeight().padding(vertical = 8.dp).pointerInput(jumps) { detectTapGestures(onPress = { jump(it.y, size.height) }) }
                    .pointerInput(jumps) { detectVerticalDragGestures { change, _ -> jump(change.position.y, size.height) } },
                Arrangement.SpaceBetween, Alignment.CenterHorizontally,
            ) { val every = (jumps.size + 29) / 30; jumps.forEachIndexed { i, (letter, _) -> if (i % every == 0) Text(letter, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}

/** For apps that ask for one number or address rather than for a person. */
@Composable
private fun Rows(a: MainActivity, people: List<Person>) {
    val rows by produceState<List<Pair<Person, Field>>?>(null, people, a.chooseMime) {
        value = withContext(Dispatchers.IO) {
            val byId = people.associateBy { it.id }
            buildList {
                a.contentResolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.CONTACT_ID, Data.DATA1, Data.DATA2, Data.DATA3), "${Data.MIMETYPE}=?", arrayOf(a.chooseMime), Data.SORT_KEY_PRIMARY)?.use { q ->
                    while (q.moveToNext()) byId[q.getLong(1)]?.let { add(it to Field(a.chooseMime, q.getString(2).orEmpty(), q.getInt(3), q.getString(4).orEmpty(), id = q.getLong(0))) }
                }
            }
        }
    }
    val list = rows
    if (list != null && list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Nothing found") }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list.orEmpty(), { it.second.id }) { (p, f) ->
            Row(Modifier.fillMaxWidth().clickable { a.chosen(f) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Face(a, p.name, p.photo, 42.dp)
                Column(Modifier.padding(start = 14.dp)) { Text(p.name); Text("${f.value}  ${typeName(a, f)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

// ---- one contact ----

private fun typeName(c: Context, f: Field): String = when (f.mime) {
    Phone.CONTENT_ITEM_TYPE -> Phone.getTypeLabel(c.resources, f.type, f.label).toString()
    Email.CONTENT_ITEM_TYPE -> Email.getTypeLabel(c.resources, f.type, f.label).toString()
    StructuredPostal.CONTENT_ITEM_TYPE -> StructuredPostal.getTypeLabel(c.resources, f.type, f.label).toString()
    Relation.CONTENT_ITEM_TYPE -> Relation.getTypeLabel(c.resources, f.type, f.label).toString()
    Event.CONTENT_ITEM_TYPE -> Event.getTypeLabel(c.resources, f.type, f.label).toString()
    Website.CONTENT_ITEM_TYPE -> "Website"
    Note.CONTENT_ITEM_TYPE -> "Note"
    Nickname.CONTENT_ITEM_TYPE -> "Nickname"
    Organization.CONTENT_ITEM_TYPE -> "Work"
    else -> ""
}

private fun dateText(s: String): String = runCatching {
    if (s.startsWith("--")) MonthDay.parse(s).format(DateTimeFormatter.ofPattern("d MMMM")) else LocalDate.parse(s).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
}.getOrDefault(s)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailScreen(a: MainActivity, d: Detail) {
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Field?>(null) }
    fun close() { if (a.oneJob) a.finish() else { a.shown = null } }
    BackHandler(!a.oneJob) { close() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { close() }
            Spacer(Modifier.weight(1f))
            Tool(if (d.starred) Icons.Filled.Star else Icons.Outlined.StarBorder, if (d.starred) "Remove from favourites" else "Add to favourites") { a.change { Store.set(a, d, Contacts.STARRED, if (d.starred) 0 else 1) } }
            Tool(Icons.Outlined.Edit, "Edit") { a.editShown() }
            Tool(Icons.Outlined.Share, "Share") { a.shareCard(d) }
            Box {
                Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Ringtone") }, { menu = false; a.chooseTone(d) })
                    DropdownMenuItem({ Text(if (d.voicemail) "Let calls ring" else "Send calls to voicemail") }, { menu = false; a.change { Store.set(a, d, Contacts.SEND_TO_VOICEMAIL, if (d.voicemail) 0 else 1) } })
                    DropdownMenuItem({ Text("Add to home screen") }, { menu = false; a.addToHome(d) })
                    DropdownMenuItem({ Text("Join with another contact") }, { menu = false; a.choose = Choose.JOIN })
                    if (d.raws.size > 1) DropdownMenuItem({ Text("Separate joined contacts") }, { menu = false; a.change { Store.separate(a, d) } })
                    DropdownMenuItem({ Text("Delete") }, { menu = false; deleting = true })
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Face(a, d.name, d.photo, 112.dp)
                Text(d.name.ifBlank { "No name" }, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                for (o in d.all(Organization.CONTENT_ITEM_TYPE).distinctBy { it.value to it.extra }) Text(listOf(o.extra, o.value).filter { it.isNotBlank() }.joinToString(", "), color = muted, textAlign = TextAlign.Center)
                if (d.voicemail) Text("Calls go to voicemail", color = muted, style = MaterialTheme.typography.bodySmall)
            }
            // The same number kept by two apps is shown once.
            for (f in d.all(Phone.CONTENT_ITEM_TYPE).distinctBy { Book.digits(it.value).takeLast(9).ifEmpty { it.value } }) {
                Line(f.value, typeName(a, f) + if (f.preferred) " · used first" else "", { held = f }, { a.call(f.value) }, Icons.Outlined.Call) {
                    Tool(Icons.AutoMirrored.Outlined.Message, "Message") { a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", f.value, null))) }
                }
            }
            for (f in d.all(Email.CONTENT_ITEM_TYPE).distinctBy { it.value.lowercase() }) Line(f.value, typeName(a, f) + if (f.preferred) " · used first" else "", { held = f }, { a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", f.value, null))) }, Icons.Outlined.Email)
            for (f in d.fields.filter { it.mime.startsWith("vnd.android.cursor.item/vnd.") && it.label.isNotBlank() })
                Line(f.label, "", null, { a.go(Intent(Intent.ACTION_VIEW).setDataAndType(ContentUris.withAppendedId(Data.CONTENT_URI, f.id), f.mime)) })
            for (f in d.all(StructuredPostal.CONTENT_ITEM_TYPE)) Line(f.value, typeName(a, f), { held = f }, { a.go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(f.value.replace('\n', ' '))))) })
            for (f in d.all(Website.CONTENT_ITEM_TYPE).distinctBy { it.value }) Line(f.value, "Website", { held = f }, {
                val uri = Uri.parse(if ("://" in f.value) f.value else "https://${f.value}")
                if (uri.scheme?.lowercase() in setOf("http", "https")) a.go(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) else a.say("This address can't be opened")
            })
            for (f in d.all(Event.CONTENT_ITEM_TYPE)) Line(dateText(f.value), typeName(a, f), { held = f }, null)
            for (f in d.all(Nickname.CONTENT_ITEM_TYPE) + d.all(Relation.CONTENT_ITEM_TYPE) + d.all(Note.CONTENT_ITEM_TYPE)) if (f.value.isNotBlank()) Line(f.value, typeName(a, f), { held = f }, null)
            if (d.raws.none { it.writable }) Text("This contact belongs to another app. What you add yourself is kept on the phone.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = muted)
            Spacer(Modifier.size(24.dp))
        }
    }
    held?.let { f ->
        AlertDialog({ held = null }, { TextButton({ held = null }) { Text("Close") } }, title = { Text(f.value, maxLines = 4, overflow = TextOverflow.Ellipsis) }, text = {
            Column {
                MenuLine("Copy") { a.copy(f.value); held = null }
                MenuLine("Share") { a.shareText(f.value); held = null }
                if ((f.mime == Phone.CONTENT_ITEM_TYPE || f.mime == Email.CONTENT_ITEM_TYPE) && f.writable) MenuLine(if (f.preferred) "Don't use first" else "Use this one first") { a.change { Store.prefer(a, f, !f.preferred) }; held = null }
            }
        })
    }
    if (deleting) AlertDialog({ deleting = false }, { TextButton({ deleting = false; a.delete(d) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
        title = { Text("Delete ${d.name.ifBlank { "this contact" }}?") }, text = { Text("This can't be undone.") })
}

@Composable
private fun MenuLine(text: String, onClick: () -> Unit) = Text(text, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp))

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Line(text: String, below: String, onHold: (() -> Unit)?, onClick: (() -> Unit)?, icon: ImageVector? = null, more: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = onHold, onClick = onClick ?: onHold ?: {}).padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(36.dp)) { if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Column(Modifier.weight(1f)) { Text(text); if (below.isNotBlank()) Text(below, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        more()
    }
}

// ---- editing ----

@Composable
private fun EditScreen(a: MainActivity, d: Draft) {
    // Empty boxes for what most contacts have.
    val start = remember(d) { d.fields + listOf(Phone.CONTENT_ITEM_TYPE to Phone.TYPE_MOBILE, Email.CONTENT_ITEM_TYPE to Email.TYPE_HOME).filter { (m, _) -> d.fields.none { it.mime == m } }.map { (m, t) -> Field(m, type = t) } }
    val fields = remember(d) { mutableStateListOf<Field>().apply { addAll(start) } }
    var name by remember(d) { mutableStateOf(d.name) }
    var photo by remember(d) { mutableStateOf(d.photo) }
    var gone by remember(d) { mutableStateOf(d.photoGone) }
    var leaving by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Int?>(null) }
    val accounts by produceState(emptyList<Account>(), d) { if (d.from == null) value = withContext(Dispatchers.IO) { runCatching { Store.accounts(a) }.getOrDefault(emptyList()) } }
    var account by remember(d) { mutableStateOf<Account?>(null) }
    LaunchedEffect(accounts) { account = accounts.firstOrNull { "${it.type}/${it.name}" == a.prefs.getString("account", "") } }
    fun close() { a.draft = null; if (a.oneJob && a.shown == null) a.finish() }
    val changed = name != d.name || photo !== d.photo || gone != d.photoGone || fields.toList() != start
    BackHandler { if (changed) leaving = true else close() }
    val wrongDay = fields.any { it.mime == Event.CONTENT_ITEM_TYPE && it.value.isNotBlank() && day(it.value) == null && d.fields.none { o -> o.id == it.id && o.value == it.value } }
    val empty = name.isBlank() && fields.all { it.value.isBlank() && it.extra.isBlank() } && photo == null
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.Outlined.Close, "Cancel") { if (changed) leaving = true else close() }
            Text(if (d.from == null) "New contact" else "Edit contact", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({
                val out = fields.map { if (it.mime == Event.CONTENT_ITEM_TYPE) it.copy(value = day(it.value) ?: it.value) else it }
                if (d.from == null && accounts.isNotEmpty()) a.prefs.edit().putString("account", account?.let { "${it.type}/${it.name}" }.orEmpty()).apply()
                a.save(Draft(d.from, name, out, photo, gone, account))
            }, enabled = !empty && !wrongDay) { Text("Save") }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val old = d.from?.photo.takeIf { !gone }
                Face(a, name, old, 84.dp, photo)
                FilledTonalButton({ a.choosePhoto { photo = it; gone = false } }) { Text(if (old != null || photo != null) "Change photo" else "Add photo") }
                if (photo != null || (old != null && d.from?.raws?.any { it.writable } == true)) TextButton({ photo = null; gone = d.from?.photo != null }) { Text("Remove") }
            }
            OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words))
            for (mime in ORDER) fields.forEachIndexed { i, f ->
                if (f.mime == mime) EditField(a, f, { fields[i] = it }, { naming = i }, wrong = mime == Event.CONTENT_ITEM_TYPE && f.value.isNotBlank() && day(f.value) == null) { fields.removeAt(i) }
            }
            var adding by remember { mutableStateOf(false) }
            Box(Modifier.padding(vertical = 8.dp)) {
                TextButton({ adding = true }) { Icon(Icons.Outlined.Add, null); Text("Add more", Modifier.padding(start = 8.dp)) }
                DropdownMenu(adding, { adding = false }) {
                    for ((mime, what) in ADD) if (mime in MANY || fields.none { it.mime == mime }) DropdownMenuItem({ Text(what) }, {
                        adding = false
                        fields += Field(mime, type = when (mime) { Phone.CONTENT_ITEM_TYPE -> Phone.TYPE_MOBILE; Event.CONTENT_ITEM_TYPE -> Event.TYPE_BIRTHDAY; Website.CONTENT_ITEM_TYPE -> Website.TYPE_OTHER; Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE -> 1; else -> 0 })
                    })
                }
            }
            if (accounts.isNotEmpty()) AccountChoice(accounts, account) { account = it }
            Spacer(Modifier.size(40.dp))
        }
    }
    naming?.let { i ->
        var own by remember(i) { mutableStateOf(fields.getOrNull(i)?.takeIf { it.type == 0 }?.label.orEmpty()) }
        AlertDialog({ naming = null }, { TextButton({ fields.getOrNull(i)?.let { fields[i] = it.copy(type = 0, label = own.trim()) }; naming = null }, enabled = own.isNotBlank()) { Text("OK") } },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } }, title = { Text("Name of your own") }, text = { OutlinedTextField(own, { own = it.take(100) }, singleLine = true) })
    }
    if (leaving) AlertDialog({ leaving = false }, { TextButton({ leaving = false; close() }) { Text("Discard") } }, dismissButton = { TextButton({ leaving = false }) { Text("Keep editing") } }, title = { Text("Discard your changes?") })
}

private val ORDER = listOf(Organization.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE)
private val ADD = listOf(
    Phone.CONTENT_ITEM_TYPE to "Number", Email.CONTENT_ITEM_TYPE to "E-mail", StructuredPostal.CONTENT_ITEM_TYPE to "Address", Organization.CONTENT_ITEM_TYPE to "Company",
    Event.CONTENT_ITEM_TYPE to "Birthday", Website.CONTENT_ITEM_TYPE to "Website", Nickname.CONTENT_ITEM_TYPE to "Nickname", Note.CONTENT_ITEM_TYPE to "Note",
)
private val MANY = setOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE)
private val TYPES = mapOf(
    Phone.CONTENT_ITEM_TYPE to listOf(Phone.TYPE_MOBILE, Phone.TYPE_HOME, Phone.TYPE_WORK, Phone.TYPE_MAIN, Phone.TYPE_FAX_WORK, Phone.TYPE_FAX_HOME, Phone.TYPE_OTHER),
    Email.CONTENT_ITEM_TYPE to listOf(Email.TYPE_HOME, Email.TYPE_WORK, Email.TYPE_OTHER),
    StructuredPostal.CONTENT_ITEM_TYPE to listOf(StructuredPostal.TYPE_HOME, StructuredPostal.TYPE_WORK, StructuredPostal.TYPE_OTHER),
)

/** 1990-01-31, or 01-31 when the year is unknown. */
private fun day(s: String): String? = VCard.birthday(s).ifEmpty { VCard.birthday("--${s.trim()}") }.ifEmpty { null }

@Composable
private fun EditField(a: MainActivity, f: Field, onChange: (Field) -> Unit, onOwnName: () -> Unit, wrong: Boolean, onRemove: () -> Unit) {
    val what = ADD.firstOrNull { it.first == f.mime }?.second.orEmpty()
    val keys = when (f.mime) {
        Phone.CONTENT_ITEM_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Phone)
        Email.CONTENT_ITEM_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Email)
        Website.CONTENT_ITEM_TYPE -> KeyboardOptions(keyboardType = KeyboardType.Uri)
        else -> KeyboardOptions(KeyboardCapitalization.Sentences)
    }
    val long = f.mime == Note.CONTENT_ITEM_TYPE || f.mime == StructuredPostal.CONTENT_ITEM_TYPE
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            OutlinedTextField(f.value, { onChange(f.copy(value = if (long) it else it.replace('\n', ' '))) }, Modifier.fillMaxWidth(), label = { Text(what) }, singleLine = !long, isError = wrong, keyboardOptions = keys,
                supportingText = if (f.mime == Event.CONTENT_ITEM_TYPE) ({ Text("Like 1990-01-31, or 01-31 without the year") }) else null)
            if (f.mime == Organization.CONTENT_ITEM_TYPE) OutlinedTextField(f.extra, { onChange(f.copy(extra = it.replace('\n', ' '))) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Job title") }, singleLine = true, keyboardOptions = keys)
        }
        TYPES[f.mime]?.let { types ->
            var open by remember { mutableStateOf(false) }
            Box {
                TextButton({ open = true }) { Text(typeName(a, f), Modifier.width(64.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
                DropdownMenu(open, { open = false }) {
                    for (t in types) DropdownMenuItem({ Text(typeName(a, f.copy(type = t))) }, { open = false; onChange(f.copy(type = t, label = "")) })
                    DropdownMenuItem({ Text("Name of your own") }, { open = false; onOwnName() })
                }
            }
        }
        Tool(Icons.Outlined.Close, "Remove $what", onClick = onRemove)
    }
}

@Composable
private fun AccountChoice(accounts: List<Account>, now: Account?, onChange: (Account?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("Save in: ${now?.name ?: "this phone only"}") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("This phone only") }, { open = false; onChange(null) })
            for (x in accounts) DropdownMenuItem({ Text(x.name) }, { open = false; onChange(x) })
        }
    }
}

// ---- cards from a file, the SIM card or NFC ----

@Composable
private fun ImportScreen(a: MainActivity, r: Import) {
    val left = remember(r) { mutableStateListOf<Int>() }
    val accounts by produceState(emptyList<Account>()) { value = withContext(Dispatchers.IO) { runCatching { Store.accounts(a) }.getOrDefault(emptyList()) } }
    var account by remember { mutableStateOf<Account?>(null) }
    fun close() { a.import = null; if (a.oneJob) a.finish() }
    BackHandler { close() }
    val n = r.fresh.size - left.size
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.Outlined.Close, "Cancel") { close() }
            Text("Import contacts", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ a.saveImport(r.fresh.filterIndexed { i, _ -> i !in left }, account) }, enabled = n > 0) { Text("Save $n") }
        }
        if (r.known > 0) Text(if (r.fresh.isEmpty()) "All contacts in ${r.from} are already on the phone." else (if (r.known == 1) "One more is" else "${r.known} more are") + " already on the phone or twice in ${r.from}.", Modifier.padding(16.dp, 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (accounts.isNotEmpty() && r.fresh.isNotEmpty()) AccountChoice(accounts, account) { account = it }
        LazyColumn(Modifier.fillMaxSize()) {
            items(r.fresh.size) { i ->
                val c = r.fresh[i]
                fun turn() { if (i in left) left -= i else left += i }
                Row(Modifier.fillMaxWidth().clickable { turn() }.padding(4.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(i !in left, { turn() })
                    Column {
                        Text(c.shownName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((c.phones + c.emails).joinToString { it.value }.ifEmpty { c.company }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
