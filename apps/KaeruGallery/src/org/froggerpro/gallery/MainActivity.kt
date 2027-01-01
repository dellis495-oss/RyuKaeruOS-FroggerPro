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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import org.froggerpro.common.KaeruTheme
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
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { GalleryApp(this) } } }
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

private enum class Tab(val label: String) { PHOTOS("Photos"), ALBUMS("Albums"), FAVORITES("Favorites"), TRASH("Trash") }

@OptIn(ExperimentalLayoutApi::class)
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
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Gallery needs permission to show your photos and videos. It has no internet access, so they stay on the phone.")
            Button({ activity.requestAccess() }, Modifier.padding(top = 16.dp)) { Text("Allow") }
        }
        return
    }
    val all = activity.items
    if (all == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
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
    val list = remember(visible, activity.trash, tab, album, query) {
        when (tab) {
            Tab.TRASH -> activity.trash
            Tab.FAVORITES -> visible.filter { it.favorite }
            else -> album?.let { a -> visible.filter { it.albumId == a } } ?: Library.search(visible, query)
        }
    }
    val chosen = list.filter { it.id in selected }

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

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (chosen.isNotEmpty()) {
            Text("${chosen.size} selected", Modifier.padding(start = 16.dp, top = 12.dp), style = MaterialTheme.typography.titleMedium)
            FlowRow(Modifier.padding(horizontal = 8.dp)) { Actions(activity, chosen) { selected = emptySet() } }
        } else {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                if (activity.pickType != null) Text("Choose one", Modifier.padding(8.dp))
                for (t in Tab.entries) if (activity.pickType == null || t != Tab.TRASH) {
                    FilterChip(tab == t, { tab = t; album = null; query = ""; searching = false }, { Text(t.label) })
                }
                if (tab == Tab.PHOTOS) FilterChip(searching, { searching = !searching; query = "" }, { Text("Search") })
            }
            if (searching && tab == Tab.PHOTOS) OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                label = { Text("File or album name") }, singleLine = true,
            )
            if (activity.partly) TextButton({ activity.requestAccess() }) { Text("You allowed only some photos. Tap to change.") }
        }
        activity.working?.let { Text("$it…", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary) }
        if (tab == Tab.TRASH && activity.trash.isNotEmpty()) {
            Text("Android deletes these by itself after 30 days.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (tab == Tab.ALBUMS && album == null) {
            Albums(activity, visible, showHidden, { showHidden = !showHidden }) { album = it }
        } else if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Nothing here") }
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
}

/** Buttons for one or more files. */
@Composable
private fun Actions(activity: MainActivity, list: List<Media>, done: () -> Unit) {
    if (list.all { it.trashed }) {
        TextButton({ activity.trash(list, false); done() }) { Text("Put back") }
        TextButton({ activity.deleteForever(list); done() }) { Text("Delete forever") }
        return
    }
    val favorite = list.all { it.favorite }
    TextButton({ activity.shareClean(list); done() }) { Text("Share") }
    TextButton({ activity.favorite(list, !favorite); done() }) { Text(if (favorite) "Not a favorite" else "Favorite") }
    TextButton({ activity.trash(list, true); done() }) { Text("Trash") }
    if (activity.hideTargetEnabled) TextButton({ activity.sendToCalculator(list); done() }) { Text("Calculator") }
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
private fun Thumb(item: Media, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant)) {
        rememberThumb(item.uri)?.let {
            Image(it.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (item.video) Label(Library.duration(item.durationMs), Modifier.align(Alignment.BottomEnd))
        if (item.favorite) Label("★", Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun Label(text: String, modifier: Modifier) = Text(
    text, modifier.padding(4.dp).background(Color(0xAA000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
    color = Color.White, style = MaterialTheme.typography.labelSmall,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Grid(list: List<Media>, selected: Set<Long>, onOpen: (Media) -> Unit, onHold: (Media) -> Unit) {
    val days = remember(list) { Library.byDay(list, ZoneId.systemDefault()) }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((day, media) in days) {
            item(key = "d$day", span = { GridItemSpan(maxLineSpan) }) {
                Text(dayText(day), Modifier.padding(start = 10.dp, top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall)
            }
            items(media, key = { it.id }) { m ->
                Box(Modifier.combinedClickable(onLongClick = { onHold(m) }) { onOpen(m) }) {
                    Thumb(m)
                    if (m.id in selected) Box(
                        Modifier.matchParentSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), Alignment.Center,
                    ) { Text("✓", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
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
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(albums, key = { it.id }) { a ->
            Column(Modifier.combinedClickable(onLongClick = { asking = a.cover.album }) { onOpen(a.id) }) {
                Thumb(a.cover, Modifier.clip(RoundedCornerShape(12.dp)))
                Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${a.count}" + if (a.cover.album in activity.hiddenAlbums) " · hidden" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (activity.hiddenAlbums.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            TextButton(onShowHidden) { Text(if (showHidden) "Don't show hidden albums" else "Show hidden albums") }
        }
    }
    asking?.let { name ->
        val hidden = name in activity.hiddenAlbums
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(if (hidden) "Show this album again?" else "Hide this album?") },
            text = { Text("Hiding only keeps it out of Gallery. Other apps still see the files, and they are not encrypted.") },
            confirmButton = { TextButton({ activity.setAlbumHidden(name, !hidden); asking = null }) { Text(if (hidden) "Show" else "Hide") } },
            dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Viewer(activity: MainActivity, list: List<Media>, start: Int, onMove: (Long) -> Unit, onClose: () -> Unit) {
    val pager = rememberPagerState(start) { list.size }
    var bars by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val now = list.getOrNull(pager.currentPage) ?: return
    LaunchedEffect(now.id) { zoomed = false; onMove(now.id) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { list.getOrNull(it)?.id ?: it }) { page ->
            val m = list.getOrNull(page) ?: return@HorizontalPager
            when {
                !m.video -> Picture(m.uri, { bars = !bars }) { if (page == pager.currentPage) zoomed = it }
                page == pager.settledPage -> Video(m.uri)
                else -> Unit
            }
        }
        if (bars) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x99000000)).safeDrawingPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClose) { Text("Back") }
                Text(now.name, Modifier.weight(1f), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ details = true }) { Text("Details") }
            }
            FlowRow(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).safeDrawingPadding()) {
                activity.working?.let { Text("$it…", Modifier.padding(12.dp), Color.White) } ?: Actions(activity, listOf(now)) {}
            }
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false },
        title = { Text("Details") },
        text = {
            Text(
                listOf(
                    now.name, "Album: ${now.album.ifBlank { "Phone storage" }}",
                    DateFormat.getDateTimeInstance().format(Date(now.takenMs)),
                    "%.1f MB".format(now.size / 1048576.0), now.mime,
                    "Share sends a copy without location, camera details or the file name.",
                ).joinToString("\n"),
            )
        },
        confirmButton = { TextButton({ details = false }) { Text("Close") } },
    )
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
            shown == null -> CircularProgressIndicator()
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
