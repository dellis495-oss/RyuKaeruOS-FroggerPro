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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Voicemail
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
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
private fun Face(
    a: MainActivity,
    name: String,
    uri: String?,
    size: Dp,
    fresh: ByteArray? = null,
    halo: Boolean = false,
) {
    val picture by produceState<Bitmap?>(null, uri, fresh, a.version) {
        value = withContext(Dispatchers.IO) { if (fresh != null) BitmapFactory.decodeByteArray(fresh, 0, fresh.size) else Faces.load(a, uri) }
    }
    val ringBrush = remember(halo) {
        if (halo) {
            Brush.sweepGradient(
                listOf(
                    KaeruTokens.Emerald,
                    KaeruTokens.EmeraldGlow,
                    KaeruTokens.Cyan,
                    KaeruTokens.Emerald,
                ),
            )
        } else {
            Brush.verticalGradient(
                listOf(KaeruTokens.Emerald.copy(alpha = 0.72f), KaeruTokens.Emerald.copy(alpha = 0.28f)),
            )
        }
    }
    val fillBrush = remember(halo) {
        Brush.verticalGradient(
            if (halo) listOf(Color(0xFF173A2A), Color(0xFF0E1D17))
            else listOf(KaeruTokens.SurfaceElevated, KaeruTokens.CardSheenBottom),
        )
    }
    val avatarContent: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(fillBrush)
                .border(if (halo) 2.5.dp else 1.35.dp, ringBrush, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val p = picture
            if (p != null) {
                Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
                    fontSize = when {
                        size >= 100.dp -> 38.sp
                        size >= 70.dp -> 28.sp
                        else -> 16.sp
                    },
                    fontWeight = FontWeight.Bold,
                    color = if (halo) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                )
            }
        }
    }
    if (halo) {
        Box(
            modifier = Modifier
                .size(size + 14.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(KaeruTokens.Emerald.copy(alpha = 0.30f), Color.Transparent),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            avatarContent()
        }
    } else {
        avatarContent()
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
    val border = if (selected) KaeruTokens.Emerald.copy(alpha = 0.62f) else KaeruTokens.BorderSubtle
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
internal fun App(a: MainActivity) {
    if (!a.allowed) {
        Column(
            Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .navigationBarsPadding(),
        ) {
            KaeruTopBar(
                title = "Contacts",
                subtitle = "On-device address book",
                icon = Icons.Filled.Contacts,
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                EmptyStateCard(
                    icon = Icons.Filled.Contacts,
                    title = "Contacts Permission Needed",
                    subtitle = "This app shows the contacts kept on your phone. It has no internet access.",
                    actionLabel = "Allow contacts",
                    onAction = { a.requestAccess() },
                )
                Spacer(Modifier.height(10.dp))
                TextButton({ a.go(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null))) }) {
                    Text("App settings", color = KaeruTokens.TextSecondary)
                }
            }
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
        a.oneJob -> Box(Modifier.fillMaxSize().background(KaeruTokens.Obsidian), Alignment.Center) {
            CircularProgressIndicator(color = KaeruTokens.Emerald)
        }
        else -> ListScreen(a)
    }
    a.busy?.let {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            containerColor = KaeruTokens.SurfaceElevated,
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
                    Text(it, Modifier.padding(start = 16.dp), color = KaeruTokens.TextPrimary)
                }
            },
        )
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

@Composable
private fun Heading(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.uppercase(),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = KaeruTokens.EmeraldGlow,
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(KaeruTokens.Emerald.copy(alpha = 0.35f), KaeruTokens.BorderSubtle, Color.Transparent),
                    ),
                ),
        )
    }
}

// ---- the list ----

@Composable
private fun ListScreen(a: MainActivity) {
    var words by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val choosing = a.choose != Choose.NONE
    BackHandler(words.isNotEmpty() || a.onlyStarred || (a.choose == Choose.JOIN)) {
        when {
            words.isNotEmpty() -> words = ""
            a.choose == Choose.JOIN -> a.choose = Choose.NONE
            else -> a.onlyStarred = false
        }
    }
    val all = a.people
    val totalCount = all?.size ?: 0
    val favCount = all?.count { it.starred } ?: 0
    val found = remember(all, words, a.onlyStarred, a.choose, a.chooseMime) {
        all.orEmpty().filter { p ->
            (!a.onlyStarred || p.starred) &&
                (a.chooseMime != Phone.CONTENT_ITEM_TYPE || p.numbers.isNotEmpty()) &&
                (a.chooseMime != Email.CONTENT_ITEM_TYPE || p.emails.isNotEmpty()) &&
                Book.matches(p.name, p.more + p.emails, p.numbers, words)
        }
    }
    val title = when (a.choose) {
        Choose.ADD_TO -> "Add to contact"
        Choose.PHOTO_FOR -> "Photo for contact"
        Choose.JOIN -> "Join contact"
        Choose.NONE -> if (a.onlyStarred) "Favourites" else "Contacts"
        else -> "Choose a contact"
    }
    val subtitle = when {
        a.choose == Choose.ADD_TO -> "Select a contact to update"
        a.choose == Choose.PHOTO_FOR -> "Select a contact for this photo"
        a.choose == Choose.JOIN -> "Select a contact to merge"
        choosing -> "Select from your address book"
        all == null -> "Loading contacts…"
        a.onlyStarred -> if (favCount == 1) "1 favourite" else "$favCount favourites"
        favCount > 0 -> "$totalCount contacts · $favCount favourites"
        else -> if (totalCount == 1) "1 contact" else "$totalCount contacts"
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            KaeruTopBar(
                title = title,
                subtitle = subtitle,
                icon = if (a.onlyStarred) Icons.Filled.Star else Icons.Filled.Contacts,
                actions = {
                    if (!choosing) Box {
                        Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                        DropdownMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                            containerColor = KaeruTokens.SurfaceElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (a.onlyStarred) "All contacts" else "Favourites") },
                                leadingIcon = { Icon(if (a.onlyStarred) Icons.Filled.Contacts else Icons.Filled.Star, null, tint = KaeruTokens.Emerald) },
                                onClick = { menu = false; a.onlyStarred = !a.onlyStarred },
                            )
                            DropdownMenuItem(
                                text = { Text("Import from a file") },
                                leadingIcon = { Icon(Icons.Filled.Download, null, tint = KaeruTokens.TextSecondary) },
                                onClick = { menu = false; a.pickFile() },
                            )
                            DropdownMenuItem(
                                text = { Text("Import from the SIM card") },
                                leadingIcon = { Icon(Icons.Filled.PhoneAndroid, null, tint = KaeruTokens.TextSecondary) },
                                onClick = { menu = false; a.fromSim() },
                            )
                            if (!all.isNullOrEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Save all to a file") },
                                    leadingIcon = { Icon(Icons.Filled.Save, null, tint = KaeruTokens.TextSecondary) },
                                    onClick = { menu = false; a.exportAll() },
                                )
                            }
                        }
                    }
                },
            )
            OutlinedTextField(
                value = words,
                onValueChange = { words = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
                placeholder = { Text("Search name, number or e-mail", color = KaeruTokens.TextMuted) },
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterPill(
                    label = "All",
                    selected = !a.onlyStarred,
                    count = if (all != null) totalCount else null,
                    onClick = { a.onlyStarred = false },
                )
                FilterPill(
                    label = "Favourites",
                    selected = a.onlyStarred,
                    count = if (all != null) favCount else null,
                    onClick = { a.onlyStarred = true },
                )
            }
            if (all == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = KaeruTokens.Emerald)
                }
                return@Column
            }
            if (a.choose == Choose.ADD_TO || a.choose == Choose.PHOTO_FOR) {
                KaeruCard(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    accent = KaeruTokens.Emerald,
                    onClick = { a.createInstead() },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(KaeruTokens.ActivePill)
                                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.55f), CircleShape),
                            Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.PersonAdd, null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("New contact", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = KaeruTokens.TextPrimary)
                            Text("Create a fresh entry instead", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                        }
                    }
                }
            }
            if (found.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                    when {
                        words.isNotBlank() -> EmptyStateCard(
                            icon = Icons.Outlined.Search,
                            title = "Nothing found",
                            subtitle = "No contacts match \"${words.trim()}\".",
                            actionLabel = "Clear search",
                            onAction = { words = "" },
                        )
                        a.onlyStarred -> EmptyStateCard(
                            icon = Icons.Outlined.StarBorder,
                            title = "No favourites yet",
                            subtitle = "Star contacts from their profile to pin them here for quick access.",
                            actionLabel = "View all contacts",
                            onAction = { a.onlyStarred = false },
                        )
                        else -> EmptyStateCard(
                            icon = Icons.Filled.Contacts,
                            title = "No contacts yet",
                            subtitle = "Add your first contact or import from a vCard file or SIM card.",
                            actionLabel = if (!choosing) "New contact" else null,
                            onAction = if (!choosing) ({ a.edit(Draft(null, "", emptyList())) }) else null,
                        )
                    }
                }
                return@Column
            }
            if (a.choose == Choose.ANSWER_ROW) Rows(a, found) else People(a, found, !choosing && !a.onlyStarred && words.isBlank())
        }
        if (!choosing) {
            FloatingActionButton(
                onClick = { a.edit(Draft(null, "", emptyList())) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
                shape = RoundedCornerShape(16.dp),
                containerColor = KaeruTokens.Emerald,
                contentColor = KaeruTokens.Obsidian,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
            ) {
                Icon(Icons.Outlined.Add, "New contact")
            }
        }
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
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            state = list,
            contentPadding = PaddingValues(start = 12.dp, end = if (people.size > 30 && jumps.size > 3) 4.dp else 12.dp, top = 4.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(rows, { it.key }, { it.heading == null }) { r ->
                val p = r.person
                if (p == null) {
                    Heading(r.heading.orEmpty())
                } else {
                    val shape = RoundedCornerShape(15.dp)
                    val subtitleText = p.more.firstOrNull { it.isNotBlank() } ?: p.numbers.firstOrNull()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(KaeruTokens.CardSheenBrush)
                            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
                            .clickable { a.chosen(p) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Face(a, p.name, p.photo, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.name,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = KaeruTokens.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitleText.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    subtitleText,
                                    fontSize = 12.5.sp,
                                    color = KaeruTokens.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (p.starred) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(KaeruTokens.ActivePill)
                                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.42f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = "Favourite",
                                    tint = KaeruTokens.EmeraldGlow,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (people.size > 30 && jumps.size > 3) {
            fun jump(y: Float, height: Int) { val i = (y / height * jumps.size).toInt().coerceIn(0, jumps.size - 1); scope.launch { list.scrollToItem(jumps[i].second) } }
            Column(
                modifier = Modifier
                    .width(26.dp)
                    .fillMaxHeight()
                    .padding(vertical = 10.dp, horizontal = 2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(KaeruTokens.Surface.copy(alpha = 0.7f))
                    .pointerInput(jumps) { detectTapGestures(onPress = { jump(it.y, size.height) }) }
                    .pointerInput(jumps) { detectVerticalDragGestures { change, _ -> jump(change.position.y, size.height) } }
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val every = (jumps.size + 29) / 30
                jumps.forEachIndexed { i, (letter, _) ->
                    if (i % every == 0) Text(letter, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextMuted)
                }
            }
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
    if (list != null && list.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            EmptyStateCard(
                icon = Icons.Outlined.Search,
                title = "Nothing found",
                subtitle = "No matching contact entries are available.",
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(list.orEmpty(), { it.second.id }) { (p, f) ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(KaeruTokens.CardSheenBrush)
                    .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
                    .clickable { a.chosen(f) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Face(a, p.name, p.photo, 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KaeruTokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${f.value}  ·  ${typeName(a, f)}", fontSize = 12.5.sp, color = KaeruTokens.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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

@Composable
private fun QuickActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val bgBrush = remember(enabled) {
        if (enabled) Brush.verticalGradient(listOf(KaeruTokens.ActivePill, Color(0xFF0A2418)))
        else Brush.verticalGradient(listOf(KaeruTokens.SurfaceElevated, KaeruTokens.Surface))
    }
    val borderColor = if (enabled) KaeruTokens.Emerald.copy(alpha = 0.58f) else KaeruTokens.BorderSubtle
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(68.dp),
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(bgBrush)
                .border(1.25.dp, borderColor, CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (enabled) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) KaeruTokens.TextPrimary else KaeruTokens.TextMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = KaeruTokens.TextPrimary,
    iconTint: Color = KaeruTokens.Emerald,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(iconTint.copy(alpha = 0.14f))
                .border(1.dp, iconTint.copy(alpha = 0.28f), RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailScreen(a: MainActivity, d: Detail) {
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Field?>(null) }
    fun close() { if (a.oneJob) a.finish() else { a.shown = null } }
    BackHandler(!a.oneJob) { close() }

    val phones = remember(d) { d.all(Phone.CONTENT_ITEM_TYPE).distinctBy { Book.digits(it.value).takeLast(9).ifEmpty { it.value } } }
    val emails = remember(d) { d.all(Email.CONTENT_ITEM_TYPE).distinctBy { it.value.lowercase() } }
    val customApps = remember(d) { d.fields.filter { it.mime.startsWith("vnd.android.cursor.item/vnd.") && it.label.isNotBlank() } }
    val addresses = remember(d) { d.all(StructuredPostal.CONTENT_ITEM_TYPE) }
    val websites = remember(d) { d.all(Website.CONTENT_ITEM_TYPE).distinctBy { it.value } }
    val events = remember(d) { d.all(Event.CONTENT_ITEM_TYPE) }
    val notesAndMore = remember(d) {
        (d.all(Nickname.CONTENT_ITEM_TYPE) + d.all(Relation.CONTENT_ITEM_TYPE) + d.all(Note.CONTENT_ITEM_TYPE)).filter { it.value.isNotBlank() }
    }
    val orgs = remember(d) { d.all(Organization.CONTENT_ITEM_TYPE).distinctBy { it.value to it.extra } }
    val primaryPhone = phones.firstOrNull { it.preferred } ?: phones.firstOrNull()
    val primaryEmail = emails.firstOrNull { it.preferred } ?: emails.firstOrNull()

    Column(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        ObsidianHeaderChrome {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { close() }
                Spacer(Modifier.weight(1f))
                Tool(
                    icon = if (d.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    what = if (d.starred) "Remove from favourites" else "Add to favourites",
                    tint = if (d.starred) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                ) { a.change { Store.set(a, d, Contacts.STARRED, if (d.starred) 0 else 1) } }
                Tool(Icons.Outlined.Edit, "Edit") { a.editShown() }
                Tool(Icons.Outlined.Share, "Share") { a.shareCard(d) }
                Box {
                    Tool(Icons.Outlined.MoreVert, "More") { menu = true }
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        containerColor = KaeruTokens.SurfaceElevated,
                    ) {
                        DropdownMenuItem({ Text("Ringtone") }, { menu = false; a.chooseTone(d) })
                        DropdownMenuItem({ Text(if (d.voicemail) "Let calls ring" else "Send calls to voicemail") }, { menu = false; a.change { Store.set(a, d, Contacts.SEND_TO_VOICEMAIL, if (d.voicemail) 0 else 1) } })
                        DropdownMenuItem({ Text("Add to home screen") }, { menu = false; a.addToHome(d) })
                        DropdownMenuItem({ Text("Join with another contact") }, { menu = false; a.choose = Choose.JOIN })
                        if (d.raws.size > 1) DropdownMenuItem({ Text("Separate joined contacts") }, { menu = false; a.change { Store.separate(a, d) } })
                        DropdownMenuItem({ Text("Delete", color = KaeruTokens.Crimson) }, { menu = false; deleting = true })
                    }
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
            KaeruCard(accent = KaeruTokens.Emerald) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Face(a, d.name, d.photo, 108.dp, halo = true)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        d.name.ifBlank { "No name" },
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    for (o in orgs) {
                        val orgLine = listOf(o.extra, o.value).filter { it.isNotBlank() }.joinToString(", ")
                        if (orgLine.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(orgLine, fontSize = 13.5.sp, color = KaeruTokens.TextSecondary, textAlign = TextAlign.Center)
                        }
                    }
                    if (d.voicemail) {
                        Spacer(Modifier.height(8.dp))
                        StatusPill("Calls go to voicemail", KaeruTokens.Amber)
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        QuickActionButton(
                            icon = Icons.Outlined.Call,
                            label = "Call",
                            enabled = primaryPhone != null,
                            onClick = { primaryPhone?.let { a.call(it.value) } },
                        )
                        QuickActionButton(
                            icon = Icons.AutoMirrored.Outlined.Message,
                            label = "Message",
                            enabled = primaryPhone != null,
                            onClick = { primaryPhone?.let { a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", it.value, null))) } },
                        )
                        QuickActionButton(
                            icon = Icons.Outlined.Email,
                            label = "Email",
                            enabled = primaryEmail != null,
                            onClick = { primaryEmail?.let { a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", it.value, null))) } },
                        )
                        QuickActionButton(
                            icon = Icons.Outlined.Share,
                            label = "Share",
                            enabled = true,
                            onClick = { a.shareCard(d) },
                        )
                    }
                }
            }

            if (phones.isNotEmpty()) {
                SectionCard(title = "Phone numbers", icon = Icons.Outlined.Call) {
                    phones.forEachIndexed { idx, f ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        Line(
                            text = f.value,
                            below = typeName(a, f),
                            preferred = f.preferred,
                            onHold = { held = f },
                            onClick = { a.call(f.value) },
                        ) {
                            Tool(Icons.Outlined.Call, "Call", tint = KaeruTokens.EmeraldGlow) { a.call(f.value) }
                            Tool(Icons.AutoMirrored.Outlined.Message, "Message", tint = KaeruTokens.TextSecondary) {
                                a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", f.value, null)))
                            }
                        }
                    }
                }
            }

            if (emails.isNotEmpty()) {
                SectionCard(title = "Emails", icon = Icons.Outlined.Email) {
                    emails.forEachIndexed { idx, f ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        Line(
                            text = f.value,
                            below = typeName(a, f),
                            preferred = f.preferred,
                            onHold = { held = f },
                            onClick = { a.go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", f.value, null))) },
                        )
                    }
                }
            }

            if (customApps.isNotEmpty()) {
                SectionCard(title = "Connected apps", icon = Icons.Filled.Link) {
                    customApps.forEachIndexed { idx, f ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        Line(
                            text = f.label,
                            below = "",
                            preferred = false,
                            onHold = null,
                            onClick = { a.go(Intent(Intent.ACTION_VIEW).setDataAndType(ContentUris.withAppendedId(Data.CONTENT_URI, f.id), f.mime)) },
                        )
                    }
                }
            }

            if (addresses.isNotEmpty()) {
                SectionCard(title = "Addresses", icon = Icons.Filled.LocationOn) {
                    addresses.forEachIndexed { idx, f ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        Line(
                            text = f.value,
                            below = typeName(a, f),
                            preferred = false,
                            onHold = { held = f },
                            onClick = { a.go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(f.value.replace('\n', ' '))))) },
                        )
                    }
                }
            }

            if (websites.isNotEmpty() || events.isNotEmpty()) {
                SectionCard(
                    title = if (websites.isNotEmpty() && events.isNotEmpty()) "Websites & Dates" else if (websites.isNotEmpty()) "Websites" else "Important dates",
                    icon = if (websites.isNotEmpty()) Icons.Filled.Public else Icons.Filled.CalendarMonth,
                ) {
                    var any = false
                    websites.forEach { f ->
                        if (any) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        any = true
                        Line(
                            text = f.value,
                            below = "Website",
                            preferred = false,
                            onHold = { held = f },
                            onClick = {
                                val uri = Uri.parse(if ("://" in f.value) f.value else "https://${f.value}")
                                if (uri.scheme?.lowercase() in setOf("http", "https")) a.go(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                                else a.say("This address can't be opened")
                            },
                        )
                    }
                    events.forEach { f ->
                        if (any) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        any = true
                        Line(
                            text = dateText(f.value),
                            below = typeName(a, f),
                            preferred = false,
                            onHold = { held = f },
                            onClick = null,
                        )
                    }
                }
            }

            if (notesAndMore.isNotEmpty()) {
                SectionCard(title = "Notes & Details", icon = Icons.Filled.Description) {
                    notesAndMore.forEachIndexed { idx, f ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                        Line(
                            text = f.value,
                            below = typeName(a, f),
                            preferred = false,
                            onHold = { held = f },
                            onClick = null,
                        )
                    }
                }
            }

            SectionCard(title = "Actions", icon = Icons.Filled.Tune) {
                ActionRow(Icons.Filled.Share, "Share contact card") { a.shareCard(d) }
                ActionRow(Icons.Filled.Home, "Add to home screen") { a.addToHome(d) }
                ActionRow(Icons.Filled.MusicNote, "Set ringtone") { a.chooseTone(d) }
                ActionRow(
                    icon = Icons.Outlined.Voicemail,
                    label = if (d.voicemail) "Let calls ring" else "Send calls to voicemail",
                    iconTint = if (d.voicemail) KaeruTokens.Amber else KaeruTokens.Emerald,
                ) { a.change { Store.set(a, d, Contacts.SEND_TO_VOICEMAIL, if (d.voicemail) 0 else 1) } }
                ActionRow(Icons.Filled.Link, "Join with another contact") { a.choose = Choose.JOIN }
                if (d.raws.size > 1) {
                    ActionRow(Icons.Filled.Link, "Separate joined contacts", iconTint = KaeruTokens.Cyan) {
                        a.change { Store.separate(a, d) }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(KaeruTokens.BorderSubtle))
                ActionRow(
                    icon = Icons.Filled.Delete,
                    label = "Delete contact",
                    tint = KaeruTokens.Crimson,
                    iconTint = KaeruTokens.Crimson,
                ) { deleting = true }
            }

            if (d.raws.none { it.writable }) {
                KaeruCard {
                    Text(
                        "This contact belongs to another app. What you add yourself is kept on the phone.",
                        fontSize = 12.5.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    held?.let { f ->
        AlertDialog(
            onDismissRequest = { held = null },
            confirmButton = { TextButton({ held = null }) { Text("Close") } },
            containerColor = KaeruTokens.SurfaceElevated,
            title = { Text(f.value, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    MenuLine("Copy", Icons.Filled.ContentCopy) { a.copy(f.value); held = null }
                    MenuLine("Share", Icons.Filled.Share) { a.shareText(f.value); held = null }
                    if ((f.mime == Phone.CONTENT_ITEM_TYPE || f.mime == Email.CONTENT_ITEM_TYPE) && f.writable) {
                        MenuLine(if (f.preferred) "Don't use first" else "Use this one first", Icons.Filled.Star) {
                            a.change { Store.prefer(a, f, !f.preferred) }; held = null
                        }
                    }
                }
            },
        )
    }
    if (deleting) {
        KaeruAlertDialog(
            onDismissRequest = { deleting = false },
            confirmButton = {
                TextButton({ deleting = false; a.delete(d) }) { Text("Delete", color = KaeruTokens.Crimson) }
            },
            dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
            title = { Text("Delete ${d.name.ifBlank { "this contact" }}?") },
            text = { Text("This can't be undone.") },
        )
    }
}

@Composable
private fun MenuLine(text: String, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, fontSize = 15.sp, color = KaeruTokens.TextPrimary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Line(
    text: String,
    below: String,
    preferred: Boolean,
    onHold: (() -> Unit)?,
    onClick: (() -> Unit)?,
    more: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onLongClick = onHold, onClick = onClick ?: onHold ?: {})
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = KaeruTokens.TextPrimary)
            if (below.isNotBlank() || preferred) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (below.isNotBlank()) Text(below, fontSize = 12.5.sp, color = KaeruTokens.TextSecondary)
                    if (preferred) StatusPill("Used first", KaeruTokens.Emerald)
                }
            }
        }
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
                Tool(Icons.Outlined.Close, "Cancel") { if (changed) leaving = true else close() }
                Text(
                    if (d.from == null) "New contact" else "Edit contact",
                    Modifier.weight(1f).padding(start = 4.dp),
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = KaeruTokens.TextPrimary,
                )
                Button(
                    onClick = {
                        val out = fields.map { if (it.mime == Event.CONTENT_ITEM_TYPE) it.copy(value = day(it.value) ?: it.value) else it }
                        if (d.from == null && accounts.isNotEmpty()) a.prefs.edit().putString("account", account?.let { "${it.type}/${it.name}" }.orEmpty()).apply()
                        a.save(Draft(d.from, name, out, photo, gone, account))
                    },
                    enabled = !empty && !wrongDay,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KaeruTokens.Emerald,
                        contentColor = KaeruTokens.Obsidian,
                        disabledContainerColor = KaeruTokens.SurfaceElevated,
                        disabledContentColor = KaeruTokens.TextMuted,
                    ),
                ) { Text("Save", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(4.dp))
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "Identity", icon = Icons.Filled.Person) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val old = d.from?.photo.takeIf { !gone }
                    Face(a, name, old, 76.dp, photo)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = { a.choosePhoto { photo = it; gone = false } },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = KaeruTokens.ActivePill,
                                contentColor = KaeruTokens.EmeraldGlow,
                            ),
                        ) { Text(if (old != null || photo != null) "Change photo" else "Add photo") }
                        if (photo != null || (old != null && d.from?.raws?.any { it.writable } == true)) {
                            TextButton({ photo = null; gone = d.from?.photo != null }) {
                                Text("Remove photo", color = KaeruTokens.Crimson)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace('\n', ' ') },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KaeruTokens.CardSheenTop,
                        unfocusedContainerColor = KaeruTokens.Surface,
                        focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
                        unfocusedBorderColor = KaeruTokens.BorderSubtle,
                        cursorColor = KaeruTokens.EmeraldGlow,
                    ),
                )
            }

            SectionCard(title = "Contact details", icon = Icons.Filled.Badge) {
                for (mime in ORDER) fields.forEachIndexed { i, f ->
                    if (f.mime == mime) {
                        EditField(
                            a = a,
                            f = f,
                            onChange = { fields[i] = it },
                            onOwnName = { naming = i },
                            wrong = mime == Event.CONTENT_ITEM_TYPE && f.value.isNotBlank() && day(f.value) == null,
                        ) { fields.removeAt(i) }
                    }
                }
                var adding by remember { mutableStateOf(false) }
                Box(Modifier.padding(top = 12.dp)) {
                    FilledTonalButton(
                        onClick = { adding = true },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = KaeruTokens.ActivePill,
                            contentColor = KaeruTokens.EmeraldGlow,
                        ),
                    ) {
                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add field")
                    }
                    DropdownMenu(
                        expanded = adding,
                        onDismissRequest = { adding = false },
                        containerColor = KaeruTokens.SurfaceElevated,
                    ) {
                        for ((mime, what) in ADD) if (mime in MANY || fields.none { it.mime == mime }) {
                            DropdownMenuItem({ Text(what) }, {
                                adding = false
                                fields += Field(
                                    mime,
                                    type = when (mime) {
                                        Phone.CONTENT_ITEM_TYPE -> Phone.TYPE_MOBILE
                                        Event.CONTENT_ITEM_TYPE -> Event.TYPE_BIRTHDAY
                                        Website.CONTENT_ITEM_TYPE -> Website.TYPE_OTHER
                                        Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE -> 1
                                        else -> 0
                                    },
                                )
                            })
                        }
                    }
                }
            }

            if (accounts.isNotEmpty()) {
                SectionCard(title = "Storage", icon = Icons.Filled.Storage) {
                    AccountChoice(accounts, account) { account = it }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    naming?.let { i ->
        var own by remember(i) { mutableStateOf(fields.getOrNull(i)?.takeIf { it.type == 0 }?.label.orEmpty()) }
        AlertDialog(
            onDismissRequest = { naming = null },
            confirmButton = {
                TextButton({ fields.getOrNull(i)?.let { fields[i] = it.copy(type = 0, label = own.trim()) }; naming = null }, enabled = own.isNotBlank()) {
                    Text("OK", color = KaeruTokens.EmeraldGlow)
                }
            },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
            containerColor = KaeruTokens.SurfaceElevated,
            title = { Text("Name of your own") },
            text = {
                OutlinedTextField(
                    value = own,
                    onValueChange = { own = it.take(100) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KaeruTokens.CardSheenTop,
                        unfocusedContainerColor = KaeruTokens.Surface,
                        focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
                        unfocusedBorderColor = KaeruTokens.BorderSubtle,
                        cursorColor = KaeruTokens.EmeraldGlow,
                    ),
                )
            },
        )
    }
    if (leaving) {
        KaeruAlertDialog(
            onDismissRequest = { leaving = false },
            confirmButton = {
                TextButton({ leaving = false; close() }) { Text("Discard", color = KaeruTokens.Crimson) }
            },
            dismissButton = { TextButton({ leaving = false }) { Text("Keep editing") } },
            title = { Text("Discard your changes?") },
        )
    }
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
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = KaeruTokens.CardSheenTop,
        unfocusedContainerColor = KaeruTokens.Surface,
        focusedBorderColor = KaeruTokens.EmeraldGlow.copy(alpha = 0.72f),
        unfocusedBorderColor = KaeruTokens.BorderSubtle,
        cursorColor = KaeruTokens.EmeraldGlow,
    )
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            OutlinedTextField(
                value = f.value,
                onValueChange = { onChange(f.copy(value = if (long) it else it.replace('\n', ' '))) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(what) },
                singleLine = !long,
                isError = wrong,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = keys,
                colors = fieldColors,
                supportingText = if (f.mime == Event.CONTENT_ITEM_TYPE) ({ Text("Like 1990-01-31, or 01-31 without the year") }) else null,
            )
            if (f.mime == Organization.CONTENT_ITEM_TYPE) {
                OutlinedTextField(
                    value = f.extra,
                    onValueChange = { onChange(f.copy(extra = it.replace('\n', ' '))) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Job title") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = keys,
                    colors = fieldColors,
                )
            }
        }
        TYPES[f.mime]?.let { types ->
            var open by remember { mutableStateOf(false) }
            Box(Modifier.padding(start = 6.dp)) {
                TextButton(
                    onClick = { open = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        typeName(a, f),
                        Modifier.width(56.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = KaeruTokens.EmeraldGlow,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = KaeruTokens.SurfaceElevated,
                ) {
                    for (t in types) DropdownMenuItem({ Text(typeName(a, f.copy(type = t))) }, { open = false; onChange(f.copy(type = t, label = "")) })
                    DropdownMenuItem({ Text("Name of your own") }, { open = false; onOwnName() })
                }
            }
        }
        Tool(Icons.Outlined.Close, "Remove $what", tint = KaeruTokens.TextMuted, onClick = onRemove)
    }
}

@Composable
private fun AccountChoice(accounts: List<Account>, now: Account?, onChange: (Account?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(KaeruTokens.Surface)
                .border(1.dp, KaeruTokens.BorderSubtle, shape)
                .clickable { open = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Save in", fontSize = 13.sp, color = KaeruTokens.TextSecondary)
            Spacer(Modifier.weight(1f))
            Text(
                now?.name ?: "This phone only",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = KaeruTokens.EmeraldGlow,
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = KaeruTokens.SurfaceElevated,
        ) {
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
    Column(
        Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        ObsidianHeaderChrome {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool(Icons.Outlined.Close, "Cancel") { close() }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("Import contacts", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = KaeruTokens.TextPrimary)
                    Text("From ${r.from}", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                }
                Button(
                    onClick = { a.saveImport(r.fresh.filterIndexed { i, _ -> i !in left }, account) },
                    enabled = n > 0,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KaeruTokens.Emerald,
                        contentColor = KaeruTokens.Obsidian,
                        disabledContainerColor = KaeruTokens.SurfaceElevated,
                        disabledContentColor = KaeruTokens.TextMuted,
                    ),
                ) { Text("Save $n", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(4.dp))
            }
        }
        if (r.fresh.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                EmptyStateCard(
                    icon = Icons.Filled.Contacts,
                    title = "Already imported",
                    subtitle = if (r.known > 0) "All contacts in ${r.from} are already on the phone." else "No new contacts found in ${r.from}.",
                    actionLabel = "Done",
                    onAction = { close() },
                )
            }
            return@Column
        }
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (r.known > 0) {
                KaeruCard {
                    Text(
                        (if (r.known == 1) "One more is" else "${r.known} more are") + " already on the phone or duplicated in ${r.from}.",
                        fontSize = 12.5.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                }
            }
            if (accounts.isNotEmpty()) {
                SectionCard(title = "Destination", icon = Icons.Filled.Storage) {
                    AccountChoice(accounts, account) { account = it }
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(r.fresh.size) { i ->
                val c = r.fresh[i]
                val checked = i !in left
                fun turn() { if (i in left) left -= i else left += i }
                val shape = RoundedCornerShape(14.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(KaeruTokens.CardSheenBrush)
                        .border(1.dp, KaeruTokens.specularBorderBrush(if (checked) KaeruTokens.Emerald.copy(alpha = 0.45f) else null), shape)
                        .clickable { turn() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { turn() },
                        colors = CheckboxDefaults.colors(
                            checkedColor = KaeruTokens.Emerald,
                            checkmarkColor = KaeruTokens.Obsidian,
                            uncheckedColor = KaeruTokens.TextMuted,
                        ),
                    )
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            c.shownName,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = KaeruTokens.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detail = (c.phones + c.emails).joinToString { it.value }.ifEmpty { c.company }
                        if (detail.isNotBlank()) {
                            Text(detail, fontSize = 12.5.sp, color = KaeruTokens.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
