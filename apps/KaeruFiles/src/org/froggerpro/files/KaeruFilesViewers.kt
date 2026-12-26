// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Built-in rich UI components for KaeruFiles: async image/APK thumbnails, clickable breadcrumbs,
// folder category breakdown bar, zoomable image viewer, and line-numbered text + hex dump inspector.
package org.froggerpro.files

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import org.froggerpro.common.SuiteSendChip

private object ThumbCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }

    suspend fun loadThumb(ctx: Context, file: File, targetPx: Int = 128): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${file.absolutePath}:${file.lastModified()}:$targetPx"
        get(key)?.let { return@withContext it }
        val ext = file.extension.lowercase()
        val bmp = when {
            ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif") -> decodeSampled(file, targetPx)
            ext == "apk" -> decodeApkIcon(ctx, file, targetPx)
            else -> null
        }
        if (bmp != null) put(key, bmp)
        bmp
    }

    private fun decodeSampled(file: File, targetPx: Int): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / (sample * 2) >= targetPx && opts.outHeight / (sample * 2) >= targetPx) {
            sample *= 2
        }
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        )
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun decodeApkIcon(ctx: Context, file: File, targetPx: Int): Bitmap? = runCatching {
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val appInfo = info.applicationInfo ?: return null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        appInfo.loadIcon(pm).toBitmap(width = targetPx, height = targetPx)
    }.getOrNull()
}

internal fun isImageFile(f: File): Boolean = f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
internal fun isVideoFile(f: File): Boolean = f.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov", "avi")
internal fun isAudioFile(f: File): Boolean = f.extension.lowercase() in setOf("mp3", "flac", "ogg", "wav", "m4a", "opus")
internal fun isCodeFile(f: File): Boolean = f.extension.lowercase() in setOf("kt", "java", "py", "sh", "json", "xml", "yaml", "yml", "md", "c", "h", "cpp", "rs", "js", "ts", "html", "css", "sql", "conf", "prop")

/** Async image/APK thumbnail or tinted category badge. */
@Composable
internal fun FileThumb(
    file: File,
    isDir: Boolean,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val isEnc = !isDir && file.name.endsWith(".kaeru")
    val isApk = !isDir && file.extension.equals("apk", ignoreCase = true)
    val isImg = !isDir && isImageFile(file)
    val wantThumb = isImg || isApk

    var bmp by remember(file.absolutePath, file.lastModified()) {
        mutableStateOf(if (wantThumb) ThumbCache.get("${file.absolutePath}:${file.lastModified()}:128") else null)
    }
    LaunchedEffect(file.absolutePath, file.lastModified(), wantThumb) {
        if (wantThumb && bmp == null) {
            bmp = ThumbCache.loadThumb(ctx, file, 128)
        }
    }

    val (icon, tint) = when {
        isDir -> Icons.Default.Folder to KaeruTokens.Emerald
        isEnc -> Icons.Default.EnhancedEncryption to KaeruTokens.Emerald
        isApk -> Icons.Default.Android to KaeruTokens.Cyan
        FileOps.isArchive(file) -> Icons.Default.Archive to KaeruTokens.Amber
        isImg -> Icons.Default.Image to KaeruTokens.Violet
        isVideoFile(file) -> Icons.Default.Movie to KaeruTokens.Violet
        isAudioFile(file) -> Icons.Default.MusicNote to KaeruTokens.Cyan
        isCodeFile(file) -> Icons.Default.Code to KaeruTokens.Emerald
        else -> Icons.Default.Description to KaeruTokens.SlateMuted
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.30f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bmp
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = file.name,
                contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize().let { if (isApk) it.padding(4.dp) else it },
            )
        } else {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.54f))
        }
    }
}

/** Horizontally scrollable clickable breadcrumb bar. */
@Composable
internal fun BreadcrumbBar(
    root: File,
    current: File,
    onNavigate: (File) -> Unit,
) {
    val crumbs = remember(root.absolutePath, current.absolutePath) {
        val chain = mutableListOf<File>()
        var cursor: File? = current
        while (cursor != null) {
            chain.add(cursor)
            if (cursor.absolutePath == root.absolutePath) break
            val p = cursor.parentFile ?: break
            if (!p.canRead()) break
            cursor = p
        }
        chain.reversed()
    }
    val scroll = rememberScrollState()
    LaunchedEffect(current.absolutePath) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { idx, dir ->
            val isLast = idx == crumbs.lastIndex
            val label = if (dir.absolutePath == root.absolutePath) "Storage" else dir.name.ifBlank { "/" }
            Surface(
                color = if (isLast) KaeruTokens.Emerald.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, if (isLast) KaeruTokens.Emerald.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.clickable(onClickLabel = "Open folder", role = Role.Button) { onNavigate(dir) },
            ) {
                Text(
                    label,
                    fontSize = 11.sp,
                    fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                    color = if (isLast) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (!isLast) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** Visual breakdown bar of file types in the current folder. */
@Composable
internal fun FolderBreakdownBar(files: List<File>) {
    val segments = remember(files) {
        var media = 0L
        var enc = 0L
        var arc = 0L
        var apk = 0L
        var other = 0L
        for (f in files) {
            if (!f.isFile) continue
            val len = f.length().coerceAtLeast(1L)
            when {
                f.name.endsWith(".kaeru") -> enc += len
                isImageFile(f) || isVideoFile(f) || isAudioFile(f) -> media += len
                FileOps.isArchive(f) -> arc += len
                f.extension.equals("apk", true) -> apk += len
                else -> other += len
            }
        }
        listOf(
            BarSegment("Media", media.toFloat(), KaeruTokens.Violet, FileOps.formatBytes(media)),
            BarSegment("Encrypted", enc.toFloat(), KaeruTokens.Emerald, FileOps.formatBytes(enc)),
            BarSegment("Archives", arc.toFloat(), KaeruTokens.Amber, FileOps.formatBytes(arc)),
            BarSegment("APKs", apk.toFloat(), KaeruTokens.Cyan, FileOps.formatBytes(apk)),
            BarSegment("Other", other.toFloat(), KaeruTokens.SlateMuted, FileOps.formatBytes(other)),
        ).filter { it.value > 0f }
    }
    if (segments.isNotEmpty()) {
        SegmentedBar(segments = segments, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
    }
}

/** Zoomable + pannable image viewer dialog with EXIF jump action. */
@Composable
internal fun ImagePreviewDialog(
    file: File,
    onDismiss: () -> Unit,
    onInspectExif: () -> Unit,
) {
    var bmp by remember(file.absolutePath) { mutableStateOf<Bitmap?>(null) }
    var dims by remember(file.absolutePath) { mutableStateOf("") }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            dims = "${opts.outWidth}×${opts.outHeight}"
            var sample = 1
            while (opts.outWidth / (sample * 2) >= 1440 || opts.outHeight / (sample * 2) >= 1440) {
                sample *= 2
            }
            bmp = runCatching {
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color(0xFF0A0F14), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0E141C))
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "$dims · ${FileOps.formatBytes(file.length())} · pinch to zoom (${String.format("%.1fx", scale)})",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { onDismiss(); onInspectExif() }) {
                        Icon(Icons.Default.CleaningServices, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("EXIF", fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                scale = nextScale
                                offset = if (nextScale <= 1.01f) Offset.Zero else offset + pan
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val loaded = bmp
                    if (loaded != null) {
                        Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = file.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y,
                                ),
                        )
                    } else {
                        Text("Loading image…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

internal enum class ViewerTab(val label: String) {
    TEXT("Text / Code"),
    HEX("Hex Dump"),
    STRINGS("Strings"),
    FORENSICS("Forensics"),
}

private data class HexLineEntry(val offset: Long, val formatted: String)

private const val HEX_PAGE_SIZE = 64 * 1024L
private const val MAX_EDITABLE_BYTES = 256 * 1024L

/**
 * Rich offline inspector:
 * - Text / Code viewer with line filter + opt-in in-place plain-text editor (<= 256 KiB)
 * - Hex Dump viewer with 64 KiB offset paging + hex/ASCII byte-pattern search
 * - Printable Strings extractor (min length 4/6/8)
 * - Forensics inspector (magic-byte spoofing detector, Shannon entropy, .kaeru header, PNG/PDF metadata)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HexAndTextViewerDialog(
    file: File,
    startInHex: Boolean = false,
    startTab: ViewerTab? = null,
    onFileSaved: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember(file.absolutePath) {
        mutableStateOf(startTab ?: if (startInHex) ViewerTab.HEX else ViewerTab.TEXT)
    }

    // Text / Edit state
    var search by remember { mutableStateOf("") }
    var textLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var textTruncated by remember { mutableStateOf(false) }
    var editMode by remember { mutableStateOf(false) }
    var editBuffer by remember { mutableStateOf("") }
    var editStatus by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var fileSize by remember(file.absolutePath) { mutableStateOf(file.length()) }

    // Hex paging + pattern search state
    var hexPage by remember(file.absolutePath) { mutableIntStateOf(0) }
    var hexLines by remember { mutableStateOf<List<HexLineEntry>>(emptyList()) }
    var hexPatternInput by remember { mutableStateOf("") }
    var hexMatches by remember { mutableStateOf<List<Long>>(emptyList()) }
    var hexMatchIdx by remember { mutableIntStateOf(0) }
    var hexSearchMsg by remember { mutableStateOf<String?>(null) }

    // Strings state
    var minStringLen by remember { mutableIntStateOf(6) }
    var stringFilter by remember { mutableStateOf("") }
    var extractedStrings by remember { mutableStateOf<List<FileForensics.ExtractedString>>(emptyList()) }

    // Forensics state
    var forensicsReport by remember { mutableStateOf<FileForensics.ForensicsReport?>(null) }
    var forensicsError by remember { mutableStateOf<String?>(null) }
    var loadingTab by remember { mutableStateOf(false) }

    val totalHexPages = ((fileSize + HEX_PAGE_SIZE - 1L) / HEX_PAGE_SIZE).coerceAtLeast(1L).toInt()
    val canEdit = fileSize <= MAX_EDITABLE_BYTES

    LaunchedEffect(file.absolutePath, activeTab, hexPage, minStringLen, reloadNonce) {
        loadingTab = true
        try {
            withContext(Dispatchers.IO) {
                fileSize = file.length()
                when (activeTab) {
                    ViewerTab.TEXT -> {
                        val maxRead = 256 * 1024
                        val raw = FileOps.readTextPreview(file, maxBytes = maxRead).getOrElse { "Read error: ${it.message}" }
                        textTruncated = fileSize > maxRead
                        textLines = raw.lines()
                    }
                    ViewerTab.HEX -> {
                        val startOff = hexPage.toLong() * HEX_PAGE_SIZE
                        val buf = ByteArray(HEX_PAGE_SIZE.toInt())
                        val read = runCatching {
                            RandomAccessFile(file, "r").use { raf ->
                                if (startOff >= raf.length()) 0
                                else {
                                    raf.seek(startOff)
                                    raf.read(buf).coerceAtLeast(0)
                                }
                            }
                        }.getOrDefault(0)
                        val out = ArrayList<HexLineEntry>((read + 15) / 16)
                        var off = 0
                        while (off < read) {
                            val end = (off + 16).coerceAtMost(read)
                            val hexPart = StringBuilder(49)
                            val asciiPart = StringBuilder(16)
                            for (i in off until off + 16) {
                                if (i < end) {
                                    val b = buf[i].toInt() and 0xFF
                                    hexPart.append(String.format(Locale.US, "%02x ", b))
                                    asciiPart.append(if (b in 32..126) b.toChar() else '.')
                                } else {
                                    hexPart.append("   ")
                                }
                                if (i == off + 7) hexPart.append(' ')
                            }
                            val absOff = startOff + off
                            out.add(
                                HexLineEntry(
                                    offset = absOff,
                                    formatted = String.format(Locale.US, "%08x  %s |%s|", absOff, hexPart.toString(), asciiPart.toString()),
                                ),
                            )
                            off += 16
                        }
                        hexLines = out
                    }
                    ViewerTab.STRINGS -> {
                        extractedStrings = FileForensics.extractStrings(file, minLen = minStringLen, maxStrings = 600)
                    }
                    ViewerTab.FORENSICS -> {
                        val res = FileForensics.inspectFile(file, minStringLen = 6)
                        forensicsReport = res.getOrNull()
                        forensicsError = res.exceptionOrNull()?.message
                    }
                }
            }
        } finally {
            loadingTab = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color(0xFF0A0F14), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0E141C))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(3.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(FileOps.formatBytes(fileSize), KaeruTokens.Cyan)
                            if (activeTab == ViewerTab.TEXT && textTruncated) StatusPill("FIRST 256 KB", KaeruTokens.Amber)
                            if (activeTab == ViewerTab.HEX) StatusPill("PAGE ${hexPage + 1}/$totalHexPages", KaeruTokens.Emerald)
                            if (editMode) StatusPill("EDIT MODE", KaeruTokens.Amber)
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Column(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
                if (loadingTab) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                Spacer(Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    for (t in ViewerTab.values()) {
                        FilterChip(
                            selected = activeTab == t,
                            onClick = {
                                if (t != ViewerTab.TEXT) editMode = false
                                activeTab = t
                            },
                            label = { Text(t.label, fontSize = 11.sp) },
                        )
                    }
                    val exportSnippet = remember(activeTab, textLines, hexLines, extractedStrings, forensicsReport, file.name, fileSize) {
                        when (activeTab) {
                            ViewerTab.TEXT -> textLines.take(80).joinToString("\n")
                            ViewerTab.STRINGS -> extractedStrings.take(80).joinToString("\n") { it.value }
                            ViewerTab.FORENSICS -> forensicsReport?.let { rep ->
                                buildString {
                                    appendLine("File: ${file.name} (${FileOps.formatBytes(fileSize)})")
                                    appendLine("Magic: ${rep.magic.label} (mismatch=${rep.magic.extensionMismatch})")
                                    appendLine("Entropy: ${String.format(Locale.US, "%.2f", rep.entropy.bitsPerByte)} bits/byte (${rep.entropy.classification.name})")
                                    if (rep.sampleStrings.isNotEmpty()) {
                                        appendLine("Sample strings:")
                                        rep.sampleStrings.take(30).forEach { appendLine(it.value) }
                                    }
                                }
                            }.orEmpty()
                            ViewerTab.HEX -> hexLines.take(32).joinToString("\n") { it.formatted }
                        }.trim().take(3000)
                    }
                    if (exportSnippet.isNotEmpty()) {
                        SuiteSendChip(text = { exportSnippet }, subject = file.name)
                        AssistChip(
                            onClick = {
                                val prompt = "Inspect this local file excerpt (${file.name}, ${activeTab.label}):\n\n$exportSnippet"
                                if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_ASSISTANT, prompt, subject = file.name, maxChars = 3000)) {
                                    Toast.makeText(ctx, "Kaeru Assistant not installed", Toast.LENGTH_SHORT).show()
                                }
                            },
                            label = { Text("Ask Assistant", fontSize = 11.sp) },
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                when (activeTab) {
                    ViewerTab.TEXT -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!editMode) {
                                OutlinedTextField(
                                    value = search,
                                    onValueChange = { search = it },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    label = { Text("Filter lines") },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Text(
                                    "Editing UTF-8 text (atomic save)",
                                    fontSize = 12.sp,
                                    color = KaeruTokens.Amber,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (canEdit && !editMode) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        val loaded = withContext(Dispatchers.IO) {
                                            runCatching { file.readText(Charsets.UTF_8) }.getOrElse { "" }
                                        }
                                        editBuffer = loaded
                                        editStatus = null
                                        editMode = true
                                    }
                                }) {
                                    Icon(Icons.Default.Edit, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Edit", fontSize = 11.sp)
                                }
                            } else if (editMode) {
                                Button(onClick = {
                                    val toSave = editBuffer
                                    scope.launch {
                                        val res = FileOps.writeTextFileAtomic(file, toSave)
                                        if (res.isSuccess) {
                                            editMode = false
                                            editStatus = "Saved (${FileOps.formatBytes(file.length())})"
                                            reloadNonce++
                                            onFileSaved()
                                        } else {
                                            editStatus = "Save failed: ${res.exceptionOrNull()?.message}"
                                        }
                                    }
                                }) {
                                    Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Save", fontSize = 11.sp)
                                }
                                TextButton(onClick = { editMode = false; editStatus = null }) {
                                    Text("Cancel", fontSize = 11.sp)
                                }
                            }
                        }
                        editStatus?.let { st ->
                            Text(
                                st,
                                fontSize = 11.sp,
                                color = if (st.startsWith("Save failed")) KaeruTokens.Crimson else KaeruTokens.Emerald,
                                modifier = Modifier.padding(vertical = 3.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        if (editMode) {
                            OutlinedTextField(
                                value = editBuffer,
                                onValueChange = { editBuffer = it },
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                ),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        } else {
                            val displayed = remember(textLines, search) {
                                if (search.isBlank()) textLines.mapIndexed { i, l -> (i + 1) to l }
                                else textLines.mapIndexedNotNull { i, l -> if (l.contains(search, ignoreCase = true)) (i + 1) to l else null }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) {
                                SelectionContainer {
                                    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                                        itemsIndexed(displayed) { _, (lineNo, line) ->
                                            Row(Modifier.fillMaxWidth()) {
                                                Text(
                                                    String.format(Locale.US, "%4d ", lineNo),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Text(
                                                    line,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = when {
                                                        line.trimStart().startsWith("#") || line.trimStart().startsWith("//") -> KaeruTokens.SlateMuted
                                                        line.contains("ERROR", true) || line.contains("FAIL", true) -> KaeruTokens.Crimson
                                                        line.contains("WARN", true) -> KaeruTokens.Amber
                                                        else -> MaterialTheme.colorScheme.onSurface
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ViewerTab.HEX -> {
                        // Offset page navigation
                        val pageStart = hexPage.toLong() * HEX_PAGE_SIZE
                        val pageEnd = minOf(fileSize, pageStart + HEX_PAGE_SIZE)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                enabled = hexPage > 0,
                                onClick = { hexPage = (hexPage - 1).coerceAtLeast(0) },
                            ) {
                                Icon(Icons.Default.ChevronLeft, null, modifier = Modifier.size(16.dp))
                                Text("Prev 64K", fontSize = 11.sp)
                            }
                            Text(
                                String.format(Locale.US, "0x%06X–0x%06X", pageStart, pageEnd),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                enabled = hexPage + 1 < totalHexPages,
                                onClick = { hexPage = (hexPage + 1).coerceAtMost(totalHexPages - 1) },
                            ) {
                                Text("Next 64K", fontSize = 11.sp)
                                Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        // Hex byte-pattern search bar
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = hexPatternInput,
                                onValueChange = { hexPatternInput = it },
                                singleLine = true,
                                label = { Text("Hex bytes (e.g. 50 4B 03 04) or \"ASCII\"", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                            Button(onClick = {
                                val pat = FileForensics.parseHexPattern(hexPatternInput)
                                if (pat == null) {
                                    hexMatches = emptyList()
                                    hexSearchMsg = "Enter even hex bytes (e.g. 7F 45 4C 46) or \"text\""
                                } else {
                                    scope.launch {
                                        val found = withContext(Dispatchers.IO) {
                                            FileForensics.findPatternOffsets(file, pat, maxMatches = 100)
                                        }
                                        hexMatches = found
                                        hexMatchIdx = 0
                                        if (found.isEmpty()) {
                                            hexSearchMsg = "Pattern not found (scanned up to 16 MB)"
                                        } else {
                                            val firstOff = found[0]
                                            hexPage = (firstOff / HEX_PAGE_SIZE).toInt()
                                            hexSearchMsg = String.format(Locale.US, "Match 1/%d @ 0x%08X", found.size, firstOff)
                                        }
                                    }
                                }
                            }) { Text("Find", fontSize = 11.sp) }
                            if (hexMatches.size > 1) {
                                OutlinedButton(onClick = {
                                    val nextIdx = (hexMatchIdx + 1) % hexMatches.size
                                    hexMatchIdx = nextIdx
                                    val off = hexMatches[nextIdx]
                                    hexPage = (off / HEX_PAGE_SIZE).toInt()
                                    hexSearchMsg = String.format(Locale.US, "Match %d/%d @ 0x%08X", nextIdx + 1, hexMatches.size, off)
                                }) { Text("Next", fontSize = 11.sp) }
                            }
                        }
                        hexSearchMsg?.let { msgText ->
                            Text(
                                msgText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (hexMatches.isEmpty()) KaeruTokens.Amber else KaeruTokens.Cyan,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        val activeMatchOff = hexMatches.getOrNull(hexMatchIdx)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            SelectionContainer {
                                // A 16-byte row is wider than a phone. One shared state keeps every row aligned.
                                val hexScroll = rememberScrollState()
                                LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                                    itemsIndexed(hexLines) { _, entry ->
                                        val isHitRow = activeMatchOff != null &&
                                            activeMatchOff >= entry.offset &&
                                            activeMatchOff < entry.offset + 16L
                                        Text(
                                            entry.formatted,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = if (isHitRow) KaeruTokens.Amber else KaeruTokens.Emerald,
                                            fontWeight = if (isHitRow) FontWeight.Bold else FontWeight.Normal,
                                            softWrap = false,
                                            modifier = Modifier.fillMaxWidth()
                                                .then(if (isHitRow) Modifier.background(KaeruTokens.Amber.copy(alpha = 0.14f)) else Modifier)
                                                .horizontalScroll(hexScroll),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    ViewerTab.STRINGS -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (lenOpt in listOf(4, 6, 8)) {
                                FilterChip(
                                    selected = minStringLen == lenOpt,
                                    onClick = { minStringLen = lenOpt },
                                    label = { Text("Min $lenOpt", fontSize = 11.sp) },
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            StatusPill("${extractedStrings.size} FOUND", KaeruTokens.Cyan)
                        }
                        OutlinedTextField(
                            value = stringFilter,
                            onValueChange = { stringFilter = it },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            label = { Text("Filter extracted strings") },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                        val filteredStrings = remember(extractedStrings, stringFilter) {
                            if (stringFilter.isBlank()) extractedStrings
                            else extractedStrings.filter { it.value.contains(stringFilter, ignoreCase = true) }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            if (filteredStrings.isEmpty() && !loadingTab) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("No printable ASCII strings matched.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                }
                            } else {
                                SelectionContainer {
                                    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        itemsIndexed(filteredStrings) { _, item ->
                                            Row(Modifier.fillMaxWidth()) {
                                                Text(
                                                    String.format(Locale.US, "0x%06x ", item.offset),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = KaeruTokens.Cyan,
                                                )
                                                Text(
                                                    item.value,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ViewerTab.FORENSICS -> {
                        ForensicsReportPane(
                            report = forensicsReport,
                            error = forensicsError,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForensicsReportPane(
    report: FileForensics.ForensicsReport?,
    error: String?,
    modifier: Modifier = Modifier,
) {
    if (error != null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Forensics error: $error", color = KaeruTokens.Crimson, fontSize = 12.sp)
        }
        return
    }
    if (report == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Analyzing magic bytes, entropy, and headers…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        return
    }

    val entropyColor = when (report.entropy.classification) {
        FileForensics.EntropyClass.ENCRYPTED -> KaeruTokens.Amber
        FileForensics.EntropyClass.COMPRESSED -> KaeruTokens.Violet
        FileForensics.EntropyClass.STRUCTURED -> KaeruTokens.Cyan
        FileForensics.EntropyClass.PLAINTEXT -> KaeruTokens.Emerald
        FileForensics.EntropyClass.EMPTY -> KaeruTokens.SlateMuted
    }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Magic", report.magic.id, if (report.magic.extensionMismatch) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            MetricTile("Entropy", String.format(Locale.US, "%.2f", report.entropy.bitsPerByte), entropyColor, modifier = Modifier.weight(1f))
            MetricTile("Size", FileOps.formatBytes(report.file.length()), KaeruTokens.Cyan, modifier = Modifier.weight(1f))
        }
        if (report.magic.extensionMismatch) {
            KaeruCard(accent = KaeruTokens.Crimson) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = KaeruTokens.Crimson)
                    Column(Modifier.weight(1f)) {
                        Text(
                            "EXTENSION MISMATCH / SPOOFING DETECTED",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = KaeruTokens.Crimson,
                        )
                        Text(
                            "File '${report.file.name}' claims extension '.${report.file.extension.lowercase(Locale.US)}', " +
                                "but magic bytes identify it as ${report.magic.label}.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Magic-Byte Card
        KaeruCard(accent = if (report.magic.extensionMismatch) KaeruTokens.Crimson else KaeruTokens.Emerald) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Magic-Byte Signature", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    StatusPill(report.magic.id, if (report.magic.extensionMismatch) KaeruTokens.Crimson else KaeruTokens.Emerald)
                }
                KvRow("Detected Type", report.magic.label)
                KvRow("Category", report.magic.category)
                KvRow("Header Hex", report.magic.headerHex)
                if (report.magic.expectedExts.isNotEmpty()) {
                    KvRow("Expected Exts", report.magic.expectedExts.sorted().joinToString(", ") { ".$it" })
                }
            }
        }

        // Shannon Entropy Card
        KaeruCard(accent = entropyColor) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Shannon Entropy", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    StatusPill(report.entropy.classification.label.uppercase(Locale.US), entropyColor)
                }
                Text(
                    String.format(Locale.US, "%.3f / 8.000 bits/byte (sampled %s)", report.entropy.bitsPerByte, FileOps.formatBytes(report.entropy.bytesSampled)),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = entropyColor,
                )
                LinearProgressIndicator(
                    progress = { (report.entropy.bitsPerByte / 8.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = entropyColor,
                )
            }
        }

        // .kaeru Encrypted Header Card
        report.kaeruHeader?.let { kh ->
            KaeruCard(accent = if (kh.valid) KaeruTokens.Emerald else KaeruTokens.Crimson) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(".kaeru Container Header (Unencrypted Metadata)", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        StatusPill(if (kh.valid) "v${kh.version} VALID" else "INVALID", if (kh.valid) KaeruTokens.Emerald else KaeruTokens.Crimson)
                    }
                    KvRow("Magic", kh.magic)
                    KvRow("PBKDF2 Iterations", "${kh.iterations}")
                    kh.chunkSize?.let { KvRow("AEAD Chunk Size", "${it / 1024} KiB") }
                    KvRow("Salt / Nonce", "${kh.saltLen}B salt · ${kh.nonceOrIvLen}B ${if (kh.version == 3) "nonce prefix" else "IV"}")
                    KvRow("Header Size", "${kh.headerBytes} bytes")
                    if (kh.saltHex.isNotEmpty()) KvRow("Salt Hex", kh.saltHex)
                }
            }
        }

        // PNG Metadata Summary
        report.pngMetadata?.let { png ->
            KaeruCard(accent = if (png.metadataEntries.isNotEmpty()) KaeruTokens.Amber else KaeruTokens.Emerald) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("PNG Chunks (${png.chunks.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        StatusPill(
                            if (png.metadataEntries.isEmpty()) "CLEAN" else "${png.metadataEntries.size} METADATA",
                            if (png.metadataEntries.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
                        )
                    }
                    if (png.metadataEntries.isEmpty()) {
                        Text("No ancillary tEXt/iTXt/zTXt/eXIf/tIME metadata chunks.", fontSize = 11.sp, color = KaeruTokens.Emerald)
                    } else {
                        SelectionContainer {
                            Column {
                                for ((k, v) in png.metadataEntries) KvRow(k, v)
                            }
                        }
                    }
                }
            }
        }

        // PDF /Info Metadata Summary
        report.pdfMetadata?.let { pdf ->
            KaeruCard(accent = if (pdf.entries.isNotEmpty() || pdf.hasXmp) KaeruTokens.Amber else KaeruTokens.Emerald) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("PDF /Info Metadata", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        StatusPill("PDF ${pdf.version ?: "?"}", KaeruTokens.Cyan)
                    }
                    KvRow("XMP Stream", if (pdf.hasXmp) "Present" else "None detected")
                    if (pdf.entries.isEmpty()) {
                        Text("No plain /Info tags found.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        SelectionContainer {
                            Column {
                                for ((k, v) in pdf.entries) KvRow(k, v)
                            }
                        }
                    }
                }
            }
        }
    }
}
