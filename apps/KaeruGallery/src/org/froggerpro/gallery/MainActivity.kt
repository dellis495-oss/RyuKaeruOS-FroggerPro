// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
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
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill
import org.froggerpro.gallery.core.Library
import org.froggerpro.gallery.core.Media

private val VIEW_ACTIONS = setOf(Intent.ACTION_VIEW, "com.android.camera.action.REVIEW")
private const val CALCULATOR = "org.froggerpro.calculator"
private val thumbThreads = Dispatchers.IO.limitedParallelism(4)

class MainActivity : ComponentActivity() {
    internal var items by mutableStateOf<List<Media>?>(null)
    internal var trash by mutableStateOf<List<Media>>(emptyList())
    internal var access by mutableStateOf(false)
    internal var partly by mutableStateOf(false)
    internal var working by mutableStateOf<String?>(null)
    internal var hiddenAlbums by mutableStateOf<Set<String>>(emptySet())
    internal var hideTargetEnabled by mutableStateOf(false)

    /** A picture another app asked us to show. */
    internal var single by mutableStateOf<Pair<Uri, Boolean>?>(null)

    /** Another app asked for a picture: null when it did not, otherwise the kind it wants. */
    internal var pickType by mutableStateOf<String?>(null)
    private var loading: Job? = null

    private val prefs by lazy { getSharedPreferences("gallery", MODE_PRIVATE) }

    private val askAccess = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val askSystem = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { refresh() }

    private val changes = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hiddenAlbums = prefs.getStringSet("hidden", emptySet()).orEmpty().toSet()
        take(intent)
        contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, changes)
        lifecycleScope.launch(Dispatchers.IO) { CleanShare.sweep(this@MainActivity) }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) { GalleryApp(this) } } }
        if (savedInstanceState == null && single == null && !granted(Manifest.permission.READ_MEDIA_IMAGES)) requestAccess()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onStart() {
        super.onStart()
        hideTargetEnabled = canHide()
        refresh()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(changes)
        super.onDestroy()
    }

    private fun take(intent: Intent) {
        val uri = intent.data?.takeIf { intent.action in VIEW_ACTIONS && it.scheme == "content" }
        single = uri?.let { it to ((intent.type ?: contentResolver.getType(it)).orEmpty().startsWith("video/")) }
        pickType = if (intent.action == Intent.ACTION_PICK) {
            if (listOf(intent.type, intent.data?.toString()).any { it?.contains("video") == true }) "video/*"
            else if (intent.type == "*/*") "*/*" else "image/*"
        } else null
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    internal fun requestAccess() = askAccess.launch(
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
    )

    private fun refresh() {
        val full = granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO)
        partly = !full && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        access = full || partly
        if (!access) return
        // Many changes can arrive at once, for example while a video is being recorded.
        loading?.cancel()
        loading = lifecycleScope.launch {
            delay(150)
            val (now, bin) = withContext(Dispatchers.IO) {
                runCatching { MediaLibrary.load(this@MainActivity, false) to MediaLibrary.load(this@MainActivity, true) }
                    .getOrDefault(emptyList<Media>() to emptyList())
            }
            items = now
            trash = bin
        }
    }

    internal fun setAlbumHidden(album: String, hide: Boolean) {
        hiddenAlbums = if (hide) hiddenAlbums + album else hiddenAlbums - album
        prefs.edit().putStringSet("hidden", hiddenAlbums).apply()
    }

    /** Android shows its own question before anything is changed. */
    private fun ask(request: () -> android.app.PendingIntent) {
        runCatching { askSystem.launch(IntentSenderRequest.Builder(request().intentSender).build()) }
            .onFailure { say("This did not work") }
    }

    internal fun trash(list: List<Media>, into: Boolean) = ask { MediaStore.createTrashRequest(contentResolver, list.map { it.uri }, into) }
    internal fun deleteForever(list: List<Media>) = ask { MediaStore.createDeleteRequest(contentResolver, list.map { it.uri }) }
    internal fun favorite(list: List<Media>, on: Boolean) = ask { MediaStore.createFavoriteRequest(contentResolver, list.map { it.uri }, on) }

    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun sendIntent(uris: List<Uri>, type: String) = Intent().apply {
        action = if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
        this.type = type
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        clipData = ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    internal fun shareClean(list: List<Media>) {
        if (working != null || list.isEmpty()) return
        working = "Removing location and camera details"
        lifecycleScope.launch {
            val copies = withContext(Dispatchers.IO) {
                CleanShare.sweep(this@MainActivity)
                runCatching { list.map { CleanShare.make(this@MainActivity, it) } }
            }
            working = null
            copies.onSuccess { uris ->
                val type = if (list.all { it.video }) "video/*" else if (list.none { it.video }) "image/*" else "*/*"
                startActivity(Intent.createChooser(sendIntent(uris, type), null))
            }.onFailure { say("Not shared, because the details could not be removed from every file.") }
        }
    }

    private fun calculatorPackage(): String =
        if (packageName.endsWith(".standalone")) "$CALCULATOR.standalone" else CALCULATOR

    /** Offered only when the owner switched the share target on in the calculator's hidden setup. */
    internal fun canHide(): Boolean = runCatching {
        packageManager.getComponentEnabledSetting(ComponentName(calculatorPackage(), "$CALCULATOR.ShareTarget")) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }.getOrDefault(false)

    internal fun sendToCalculator(list: List<Media>) {
        runCatching {
            startActivity(sendIntent(list.map { it.uri }, "*/*").setComponent(ComponentName(calculatorPackage(), "$CALCULATOR.ShareTarget")))
        }.onFailure { say("This did not work") }
    }

    internal fun picked(item: Media) {
        setResult(Activity.RESULT_OK, Intent().setDataAndType(item.uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        finish()
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    PHOTOS("Photos", Icons.Filled.PhotoLibrary),
    ALBUMS("Albums", Icons.Filled.Folder),
    FAVORITES("Favorites", Icons.Filled.Star),
    TRASH("Trash", Icons.Filled.DeleteOutline),
}

@Composable
private fun GalleryApp(activity: MainActivity) {
    activity.single?.let { (uri, video) ->
        // A picture from our own library, for example just taken with the camera, gets all the buttons.
        val id = remember(uri) { if (uri.authority == MediaStore.AUTHORITY) uri.lastPathSegment?.toLongOrNull() else null }
        val own = activity.items?.firstOrNull { it.id == id }
        var seen by remember(uri) { mutableStateOf(false) }
        LaunchedEffect(own != null, activity.items) {
            if (own != null) seen = true else if (seen) activity.finish()
        }
        if (own != null) Viewer(activity, listOf(own), 0, onMove = {}) { activity.finish() }
        else if (!seen) Box(Modifier.fillMaxSize().background(Color.Black)) { if (video) Video(uri) else Picture(uri, {}, {}) }
        return
    }
    if (!activity.access) {
        Column(
            modifier = Modifier.fillMaxSize().background(KaeruTokens.Obsidian).navigationBarsPadding(),
        ) {
            KaeruTopBar(
                title = "Gallery",
                subtitle = "On-device media · offline",
                icon = Icons.Filled.PhotoLibrary,
            )
            Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                EmptyStateCard(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "Media Permission Needed",
                    subtitle = "Gallery needs permission to show your photos and videos. It has no internet access, so everything stays on the phone.",
                    actionLabel = "Allow Access",
                    onAction = { activity.requestAccess() },
                )
            }
        }
        return
    }
    val all = activity.items
    if (all == null) {
        Box(Modifier.fillMaxSize().background(KaeruTokens.Obsidian), Alignment.Center) {
            CircularProgressIndicator(color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
        }
        return
    }
    var tab by remember { mutableStateOf(Tab.PHOTOS) }
    var album by remember { mutableStateOf<Long?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var viewing by remember { mutableStateOf<Long?>(null) }

    val visible = remember(all, activity.hiddenAlbums, showHidden, activity.pickType) {
        all.filter { m ->
            (showHidden || m.album !in activity.hiddenAlbums) &&
                (activity.pickType?.let { t -> t.startsWith("*") || t.startsWith("video") == m.video } ?: true)
        }
    }
    val albumsList = remember(visible) { Library.albums(visible) }
    val activeAlbum = remember(albumsList, album) { album?.let { id -> albumsList.firstOrNull { it.id == id } } }
    val list = remember(visible, activity.trash, tab, album, query) {
        when (tab) {
            Tab.TRASH -> activity.trash
            Tab.FAVORITES -> visible.filter { it.favorite }
            else -> album?.let { a -> visible.filter { it.albumId == a } } ?: Library.search(visible, query)
        }
    }
    val chosen = remember(list, selected) { list.filter { it.id in selected } }

    fun back() {
        when {
            viewing != null -> viewing = null
            selected.isNotEmpty() -> selected = emptySet()
            album != null -> album = null
            searching -> { searching = false; query = "" }
            else -> tab = Tab.PHOTOS
        }
    }
    BackHandler(viewing != null || selected.isNotEmpty() || album != null || searching || tab != Tab.PHOTOS) { back() }

    val at = viewing?.let { id -> list.indexOfFirst { it.id == id } } ?: -1
    var lastAt by remember { mutableStateOf(0) }
    LaunchedEffect(at, list) {
        // The shown file was deleted or put back: go on with the one that took its place.
        if (at >= 0) lastAt = at else if (viewing != null) viewing = list.getOrNull(minOf(lastAt, list.lastIndex))?.id
    }
    LaunchedEffect(list) {
        if (selected.isNotEmpty()) selected = selected intersect list.mapTo(HashSet()) { it.id }
    }
    if (at >= 0) {
        Viewer(activity, list, at, onMove = { viewing = it }) { back() }
        return
    }

    val topSubtitle = remember(tab, visible.size, albumsList.size, list.size, activity.trash.size, searching, query, activity.pickType) {
        when {
            activity.pickType != null -> "Select an item · ${list.size} available"
            searching && query.isNotBlank() -> "${list.size} matching ${if (list.size == 1) "item" else "items"}"
            tab == Tab.ALBUMS -> "${albumsList.size} ${if (albumsList.size == 1) "album" else "albums"}"
            tab == Tab.FAVORITES -> "${list.size} ${if (list.size == 1) "favorite" else "favorites"}"
            tab == Tab.TRASH -> "${activity.trash.size} in trash"
            else -> "${visible.size} ${if (visible.size == 1) "item" else "items"}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        when {
            chosen.isNotEmpty() -> {
                SelectionTopBar(
                    count = chosen.size,
                    allSelected = list.isNotEmpty() && chosen.size == list.size,
                    onClear = { selected = emptySet() },
                    onToggleSelectAll = {
                        selected = if (chosen.size == list.size) emptySet() else list.mapTo(HashSet()) { it.id }
                    },
                )
            }
            activeAlbum != null -> {
                AlbumTopBar(
                    name = activeAlbum.name,
                    count = list.size,
                    onBack = { album = null },
                )
            }
            else -> {
                KaeruTopBar(
                    title = if (activity.pickType != null) "Choose Media" else "Gallery",
                    subtitle = topSubtitle,
                    icon = Icons.Filled.PhotoLibrary,
                    actions = {
                        if (tab == Tab.PHOTOS) {
                            val active = searching
                            val shape = RoundedCornerShape(10.dp)
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(shape)
                                    .background(if (active) KaeruTokens.ActivePill else KaeruTokens.SurfaceElevated)
                                    .border(
                                        1.dp,
                                        if (active) KaeruTokens.Emerald.copy(alpha = 0.55f) else KaeruTokens.BorderSubtle,
                                        shape,
                                    )
                                    .clickable(role = Role.Button) {
                                        searching = !searching
                                        if (!searching) query = ""
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (active) Icons.Filled.Close else Icons.Filled.Search,
                                    contentDescription = if (active) "Close search" else "Search",
                                    tint = if (active) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    },
                )
            }
        }

        if (chosen.isEmpty() && activeAlbum == null) {
            GalleryTabBar(
                current = tab,
                showTrash = activity.pickType == null,
                trashCount = activity.trash.size,
                onSelect = { next ->
                    tab = next
                    album = null
                    query = ""
                    searching = false
                },
            )
            AnimatedVisibility(visible = searching && tab == Tab.PHOTOS, enter = fadeIn(), exit = fadeOut()) {
                ObsidianSearchCapsule(
                    query = query,
                    onQueryChange = { query = it },
                    onClear = { query = "" },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (activity.partly) {
                PartialAccessBanner(
                    onManage = { activity.requestAccess() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }

        activity.working?.let { status ->
            WorkingBanner(
                text = status,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        if (tab == Tab.TRASH && activity.trash.isNotEmpty() && chosen.isEmpty()) {
            TrashNoticeBanner(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == Tab.ALBUMS && album == null) {
                if (albumsList.isEmpty() && activity.hiddenAlbums.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                        EmptyStateCard(
                            icon = Icons.Filled.FolderOpen,
                            title = "No Albums Found",
                            subtitle = "Photos and videos organized in folders on your phone will appear here.",
                        )
                    }
                } else {
                    Albums(activity, visible, showHidden, { showHidden = !showHidden }) { album = it }
                }
            } else if (list.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                    when {
                        tab == Tab.TRASH -> EmptyStateCard(
                            icon = Icons.Filled.DeleteOutline,
                            title = "Trash Is Empty",
                            subtitle = "Deleted photos and videos stay in trash for 30 days before Android removes them.",
                        )
                        tab == Tab.FAVORITES -> EmptyStateCard(
                            icon = Icons.Filled.StarBorder,
                            title = "No Favorites Yet",
                            subtitle = "Mark photos or videos as favorites to find them quickly here.",
                        )
                        searching && query.isNotBlank() -> EmptyStateCard(
                            icon = Icons.Filled.Search,
                            title = "No Matches",
                            subtitle = "No files or albums matched \"$query\".",
                            actionLabel = "Clear Search",
                            onAction = { query = "" },
                        )
                        else -> EmptyStateCard(
                            icon = Icons.Filled.PhotoLibrary,
                            title = "Nothing Here",
                            subtitle = "Photos and videos stored on this device will appear here.",
                        )
                    }
                }
            } else {
                Grid(list, selected, onOpen = { m ->
                    when {
                        activity.pickType != null -> activity.picked(m)
                        selected.isEmpty() -> viewing = m.id
                        m.id in selected -> selected = selected - m.id
                        else -> selected = selected + m.id
                    }
                }) { if (activity.pickType == null) selected = selected + it.id }
            }
        }

        if (chosen.isNotEmpty()) {
            SelectionBottomBar(activity, chosen) { selected = emptySet() }
        }
    }
}

@Composable
private fun GalleryTabBar(
    current: Tab,
    showTrash: Boolean,
    trashCount: Int,
    onSelect: (Tab) -> Unit,
) {
    val pillShape = remember { RoundedCornerShape(999.dp) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (t in Tab.entries) {
            if (!showTrash && t == Tab.TRASH) continue
            val active = current == t
            val accent = if (t == Tab.TRASH && active) KaeruTokens.Crimson else KaeruTokens.Emerald
            val bg = when {
                active && t == Tab.TRASH -> KaeruTokens.Crimson.copy(alpha = 0.18f)
                active -> KaeruTokens.ActivePill
                else -> KaeruTokens.Surface
            }
            val borderColor = when {
                active -> accent.copy(alpha = 0.58f)
                else -> KaeruTokens.BorderSubtle
            }
            val contentColor = when {
                active && t == Tab.TRASH -> KaeruTokens.Crimson
                active -> KaeruTokens.EmeraldGlow
                else -> KaeruTokens.TextSecondary
            }
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(bg)
                    .border(1.dp, borderColor, pillShape)
                    .clickable(role = Role.Tab) { onSelect(t) }
                    .padding(horizontal = 13.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(t.icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(16.dp))
                Text(
                    text = if (t == Tab.TRASH && trashCount > 0) "${t.label} ($trashCount)" else t.label,
                    color = contentColor,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ObsidianSearchCapsule(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text("Search file or album name…", color = KaeruTokens.TextMuted, fontSize = 14.sp) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(19.dp)) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = onClear) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear search", tint = KaeruTokens.TextSecondary, modifier = Modifier.size(18.dp))
                }
            }
        } else null,
        singleLine = true,
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = KaeruTokens.SurfaceElevated,
            unfocusedContainerColor = KaeruTokens.Surface,
            focusedBorderColor = KaeruTokens.Emerald.copy(alpha = 0.65f),
            unfocusedBorderColor = KaeruTokens.BorderSubtle,
            focusedTextColor = KaeruTokens.TextPrimary,
            unfocusedTextColor = KaeruTokens.TextPrimary,
            cursorColor = KaeruTokens.EmeraldGlow,
        ),
    )
}

@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onClear: () -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    val bottomHairline = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.3f to KaeruTokens.Emerald.copy(alpha = 0.45f),
            0.7f to KaeruTokens.Emerald.copy(alpha = 0.45f),
            1f to Color.Transparent,
        )
    }
    Column(Modifier.fillMaxWidth().background(KaeruTokens.TopBarBgBrush)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClear) {
                Icon(Icons.Filled.Close, contentDescription = "Clear selection", tint = KaeruTokens.TextPrimary)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "$count selected",
                    color = KaeruTokens.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Choose an action below",
                    color = KaeruTokens.TextSecondary,
                    fontSize = 12.sp,
                )
            }
            val pillShape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .clip(pillShape)
                    .background(if (allSelected) KaeruTokens.ActivePill else KaeruTokens.SurfaceElevated)
                    .border(
                        1.dp,
                        if (allSelected) KaeruTokens.Emerald.copy(alpha = 0.55f) else KaeruTokens.BorderSubtle,
                        pillShape,
                    )
                    .clickable(role = Role.Button, onClick = onToggleSelectAll)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    if (allSelected) "Deselect all" else "Select all",
                    color = if (allSelected) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Box(Modifier.fillMaxWidth().height(1.dp).background(bottomHairline))
    }
}

@Composable
private fun AlbumTopBar(name: String, count: Int, onBack: () -> Unit) {
    val bottomHairline = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.3f to KaeruTokens.Emerald.copy(alpha = 0.35f),
            0.7f to KaeruTokens.Emerald.copy(alpha = 0.35f),
            1f to Color.Transparent,
        )
    }
    Column(Modifier.fillMaxWidth().background(KaeruTokens.TopBarBgBrush)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KaeruTokens.TextPrimary)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    color = KaeruTokens.TextPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "$count ${if (count == 1) "item" else "items"}",
                    color = KaeruTokens.TextSecondary,
                    fontSize = 12.sp,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Box(Modifier.fillMaxWidth().height(1.dp).background(bottomHairline))
    }
}

@Composable
private fun SelectionBottomBar(activity: MainActivity, list: List<Media>, done: () -> Unit) {
    val topHairline = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.28f to KaeruTokens.Emerald.copy(alpha = 0.38f),
            0.5f to KaeruTokens.Emerald.copy(alpha = 0.62f),
            0.72f to KaeruTokens.Emerald.copy(alpha = 0.38f),
            1f to Color.Transparent,
        )
    }
    Column(Modifier.fillMaxWidth().background(KaeruTokens.NavBarSurface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Box(Modifier.fillMaxWidth().height(1.dp).background(topHairline))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionChipBar(activity, list, done)
        }
    }
}

/** Crisp vector icon + label action chips for multi-select bar. */
@Composable
private fun ActionChipBar(activity: MainActivity, list: List<Media>, done: () -> Unit) {
    if (list.all { it.trashed }) {
        ActionChip(
            icon = Icons.Filled.Restore,
            label = "Put back",
            accent = KaeruTokens.Emerald,
            onClick = { activity.trash(list, false); done() },
        )
        ActionChip(
            icon = Icons.Filled.DeleteForever,
            label = "Delete forever",
            accent = KaeruTokens.Crimson,
            onClick = { activity.deleteForever(list); done() },
        )
        return
    }
    val favorite = list.all { it.favorite }
    ActionChip(
        icon = Icons.Filled.Share,
        label = "Share",
        accent = KaeruTokens.Emerald,
        onClick = { activity.shareClean(list); done() },
    )
    ActionChip(
        icon = if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
        label = if (favorite) "Unfavorite" else "Favorite",
        accent = if (favorite) KaeruTokens.Amber else KaeruTokens.Cyan,
        onClick = { activity.favorite(list, !favorite); done() },
    )
    ActionChip(
        icon = Icons.Filled.DeleteOutline,
        label = "Trash",
        accent = KaeruTokens.Crimson,
        onClick = { activity.trash(list, true); done() },
    )
    if (activity.hideTargetEnabled) {
        ActionChip(
            icon = Icons.Filled.Calculate,
            label = "Calculator",
            accent = KaeruTokens.TextSecondary,
            onClick = { activity.sendToCalculator(list); done() },
        )
    }
}

@Composable
private fun ActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(12.dp) }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.36f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
        Text(label, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun PartialAccessBanner(onManage: () -> Unit, modifier: Modifier = Modifier) {
    KaeruCard(modifier = modifier, accent = KaeruTokens.Amber, onClick = onManage) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Info, contentDescription = null, tint = KaeruTokens.Amber, modifier = Modifier.size(18.dp))
            Text(
                "Only selected photos are visible.",
                color = KaeruTokens.TextPrimary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            StatusPill("Change", KaeruTokens.Amber)
        }
    }
}

@Composable
private fun WorkingBanner(text: String, modifier: Modifier = Modifier) {
    KaeruCard(modifier = modifier, accent = KaeruTokens.Emerald) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KaeruTokens.EmeraldGlow)
            Text("$text…", color = KaeruTokens.EmeraldGlow, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun TrashNoticeBanner(modifier: Modifier = Modifier) {
    val shape = remember { RoundedCornerShape(12.dp) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.Surface)
            .border(1.dp, KaeruTokens.BorderSubtle, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Info, contentDescription = null, tint = KaeruTokens.TextSecondary, modifier = Modifier.size(16.dp))
        Text(
            "Android deletes trashed items automatically after 30 days.",
            color = KaeruTokens.TextSecondary,
            fontSize = 12.5.sp,
        )
    }
}

@Composable
private fun rememberThumb(uri: Uri): Bitmap? {
    val context = LocalContext.current
    val bitmap by produceState(MediaLibrary.cachedThumb(uri), uri) {
        if (value == null) value = withContext(thumbThreads) { MediaLibrary.thumb(context, uri) }
    }
    return bitmap
}

@Composable
private fun Thumb(
    item: Media,
    modifier: Modifier = Modifier,
    cornerRadius: Int = 10,
    showBadges: Boolean = true,
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius.dp) }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(KaeruTokens.SurfaceElevated)
            .border(0.75.dp, KaeruTokens.BorderSubtle.copy(alpha = 0.7f), shape),
    ) {
        rememberThumb(item.uri)?.let {
            Image(it.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (showBadges && item.video) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xCC08080B))
                    .border(0.75.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = KaeruTokens.EmeraldGlow, modifier = Modifier.size(12.dp))
                Text(
                    Library.duration(item.durationMs),
                    color = KaeruTokens.TextPrimary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (showBadges && item.favorite) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC08080B))
                    .border(0.75.dp, KaeruTokens.Amber.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Star, contentDescription = "Favorite", tint = KaeruTokens.Amber, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Grid(list: List<Media>, selected: Set<Long>, onOpen: (Media) -> Unit, onHold: (Media) -> Unit) {
    val days = remember(list) { Library.byDay(list, ZoneId.systemDefault()) }
    val selecting = selected.isNotEmpty()
    val tileShape = remember { RoundedCornerShape(10.dp) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((day, media) in days) {
            item(key = "d$day", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        dayText(day),
                        color = KaeruTokens.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    StatusPill("${media.size}", KaeruTokens.TextSecondary)
                }
            }
            items(media, key = { it.id }) { m ->
                val isSelected = m.id in selected
                Box(
                    Modifier
                        .clip(tileShape)
                        .combinedClickable(onLongClick = { onHold(m) }) { onOpen(m) },
                ) {
                    Thumb(m)
                    if (isSelected) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .clip(tileShape)
                                .background(KaeruTokens.Emerald.copy(alpha = 0.24f))
                                .border(2.dp, KaeruTokens.EmeraldGlow, tileShape),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(KaeruTokens.Emerald)
                                .border(1.dp, KaeruTokens.EmeraldGlow, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Color(0xFF040E09), modifier = Modifier.size(14.dp))
                        }
                    } else if (selecting) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color(0x8808080B))
                                .border(1.5.dp, Color(0xAAFFFFFF), CircleShape),
                        )
                    }
                }
            }
        }
    }
}

private fun dayText(day: LocalDate): String = when (day) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Albums(activity: MainActivity, items: List<Media>, showHidden: Boolean, onShowHidden: () -> Unit, onOpen: (Long) -> Unit) {
    val albums = remember(items) { Library.albums(items) }
    var asking by remember { mutableStateOf<String?>(null) }
    val cardShape = remember { RoundedCornerShape(16.dp) }
    val bottomScrim = remember {
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.48f to Color(0x3308080B),
            0.80f to Color(0xC808080B),
            1f to Color(0xEE08080B),
        )
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(156.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(albums, key = { it.id }) { a ->
            val hidden = a.cover.album in activity.hiddenAlbums
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(cardShape)
                    .background(KaeruTokens.SurfaceElevated)
                    .border(
                        1.dp,
                        if (hidden) KaeruTokens.specularBorderBrush(KaeruTokens.Amber.copy(alpha = 0.55f))
                        else KaeruTokens.DefaultSpecularBorderBrush,
                        cardShape,
                    )
                    .combinedClickable(onLongClick = { asking = a.cover.album }) { onOpen(a.id) },
            ) {
                Thumb(a.cover, Modifier.fillMaxSize(), cornerRadius = 16, showBadges = false)
                Box(Modifier.fillMaxSize().background(bottomScrim))
                if (hidden) {
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        StatusPill("Hidden", KaeruTokens.Amber)
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        a.name,
                        color = KaeruTokens.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(KaeruTokens.ActivePill.copy(alpha = 0.90f))
                                .border(0.75.dp, KaeruTokens.Emerald.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                "${a.count} ${if (a.count == 1) "item" else "items"}",
                                color = KaeruTokens.EmeraldGlow,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        if (activity.hiddenAlbums.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            val pillShape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(pillShape)
                    .background(KaeruTokens.Surface)
                    .border(1.dp, KaeruTokens.BorderSubtle, pillShape)
                    .clickable(role = Role.Button, onClick = onShowHidden)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    if (showHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = null,
                    tint = KaeruTokens.Emerald,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (showHidden) "Hide hidden albums" else "Show hidden albums (${activity.hiddenAlbums.size})",
                    color = KaeruTokens.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    asking?.let { name ->
        val hidden = name in activity.hiddenAlbums
        KaeruAlertDialog(
            onDismissRequest = { asking = null },
            icon = {
                Icon(
                    if (hidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    contentDescription = null,
                    tint = KaeruTokens.Emerald,
                )
            },
            title = { Text(if (hidden) "Show this album again?" else "Hide this album?") },
            text = { Text("Hiding only keeps it out of Gallery. Other apps still see the files, and they are not encrypted.") },
            confirmButton = {
                TextButton({ activity.setAlbumHidden(name, !hidden); asking = null }) {
                    Text(if (hidden) "Show" else "Hide", color = KaeruTokens.EmeraldGlow)
                }
            },
            dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Viewer(activity: MainActivity, list: List<Media>, start: Int, onMove: (Long) -> Unit, onClose: () -> Unit) {
    val pager = rememberPagerState(start) { list.size }
    var bars by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val now = list.getOrNull(pager.currentPage) ?: return
    LaunchedEffect(now.id) { zoomed = false; onMove(now.id) }

    val topScrim = remember {
        Brush.verticalGradient(
            0f to Color(0xE608080B),
            0.70f to Color(0x9908080B),
            1f to Color.Transparent,
        )
    }
    val bottomScrim = remember {
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.35f to Color(0xA608080B),
            1f to Color(0xEE08080B),
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { list.getOrNull(it)?.id ?: it }) { page ->
            val m = list.getOrNull(page) ?: return@HorizontalPager
            when {
                !m.video -> Picture(m.uri, { bars = !bars }) { if (page == pager.currentPage) zoomed = it }
                page == pager.settledPage -> Video(m.uri)
                else -> Unit
            }
        }
        AnimatedVisibility(
            visible = bars,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(topScrim)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        now.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            if (list.size > 1) append("${pager.currentPage + 1} / ${list.size} · ")
                            append(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(now.takenMs)))
                        },
                        color = Color(0xFFB3BCB9),
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { details = true }) {
                    Icon(Icons.Filled.Info, contentDescription = "Details", tint = Color.White)
                }
            }
        }
        AnimatedVisibility(
            visible = bars,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomStart),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bottomScrim)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 14.dp),
            ) {
                val busy = activity.working
                if (busy != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KaeruTokens.EmeraldGlow)
                        Spacer(Modifier.width(10.dp))
                        Text("$busy…", color = Color.White, fontSize = 13.5.sp)
                    }
                } else {
                    ViewerActionsRow(activity, now)
                }
            }
        }
    }
    if (details) {
        KaeruAlertDialog(
            onDismissRequest = { details = false },
            icon = { Icon(Icons.Filled.Info, contentDescription = null, tint = KaeruTokens.Emerald) },
            title = { Text("Media Details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    KvRow("File", now.name)
                    KvRow("Album", now.album.ifBlank { "Phone storage" })
                    KvRow("Captured", DateFormat.getDateTimeInstance().format(Date(now.takenMs)))
                    KvRow("Size", "%.1f MB".format(now.size / 1048576.0))
                    KvRow("Type", now.mime)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Share sends a clean copy without location, camera details, or original file name.",
                        color = KaeruTokens.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            },
            confirmButton = { TextButton({ details = false }) { Text("Close", color = KaeruTokens.EmeraldGlow) } },
        )
    }
}

@Composable
private fun ViewerActionsRow(activity: MainActivity, item: Media) {
    val list = remember(item) { listOf(item) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.trashed) {
            ViewerActionButton(
                icon = Icons.Filled.Restore,
                label = "Put back",
                tint = KaeruTokens.EmeraldGlow,
                onClick = { activity.trash(list, false) },
            )
            ViewerActionButton(
                icon = Icons.Filled.DeleteForever,
                label = "Delete",
                tint = KaeruTokens.Crimson,
                onClick = { activity.deleteForever(list) },
            )
        } else {
            ViewerActionButton(
                icon = Icons.Filled.Share,
                label = "Share",
                tint = Color.White,
                onClick = { activity.shareClean(list) },
            )
            ViewerActionButton(
                icon = if (item.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                label = if (item.favorite) "Favorited" else "Favorite",
                tint = if (item.favorite) KaeruTokens.Amber else Color.White,
                onClick = { activity.favorite(list, !item.favorite) },
            )
            ViewerActionButton(
                icon = Icons.Filled.DeleteOutline,
                label = "Trash",
                tint = KaeruTokens.Crimson,
                onClick = { activity.trash(list, true) },
            )
            if (activity.hideTargetEnabled) {
                ViewerActionButton(
                    icon = Icons.Filled.Calculate,
                    label = "Calculator",
                    tint = KaeruTokens.TextSecondary,
                    onClick = { activity.sendToCalculator(list) },
                )
            }
        }
    }
}

@Composable
private fun ViewerActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    Column(
        modifier = Modifier
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0x6614141A))
                .border(0.75.dp, Color(0x33FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        }
        Text(label, color = tint, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Picture(uri: Uri, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val preview = rememberThumb(uri)
    val picture by produceState<Result<Bitmap>?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { MediaLibrary.picture(context, uri) } }
    }
    var zoom by remember(uri) { mutableFloatStateOf(1f) }
    var move by remember(uri) { mutableStateOf(Offset.Zero) }

    fun set(z: Float, m: Offset, width: Int, height: Int) {
        zoom = z.coerceIn(1f, 10f)
        val maxX = width * (zoom - 1) / 2
        val maxY = height * (zoom - 1) / 2
        move = Offset(m.x.coerceIn(-maxX, maxX), m.y.coerceIn(-maxY, maxY))
        onZoomed(zoom > 1f)
    }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(uri) {
                detectTapGestures(
                    onDoubleTap = { if (zoom > 1f) set(1f, Offset.Zero, size.width, size.height) else set(3f, Offset.Zero, size.width, size.height) },
                    onTap = { onTap() },
                )
            }
            .pointerInput(uri) {
                // One finger is left to the pager until the picture is zoomed in.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || zoom > 1f) {
                            set(zoom * event.calculateZoom(), move + event.calculatePan(), size.width, size.height)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        Alignment.Center,
    ) {
        val shown = picture?.getOrNull() ?: preview
        when {
            picture?.isFailure == true -> Text("This picture can't be shown.", color = Color.White)
            shown == null -> CircularProgressIndicator(color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
            else -> Image(
                shown.asImageBitmap(), null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = move.x, translationY = move.y),
            )
        }
    }
}

@Composable
private fun Video(uri: Uri) {
    var problem by remember(uri) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        if (problem) Text("This video can't be played.", color = Color.White)
        else AndroidView({ VideoPlayer(it, uri) { problem = true } }, Modifier.fillMaxWidth(), onRelease = { it.stop() })
    }
}
