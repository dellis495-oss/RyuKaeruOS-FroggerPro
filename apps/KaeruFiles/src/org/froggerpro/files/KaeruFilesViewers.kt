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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import java.io.File
import java.io.RandomAccessFile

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
                modifier = Modifier.clickable { onNavigate(dir) },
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
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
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

/** Line-numbered Text/Code viewer + live Hex Dump inspector for any file. */
@Composable
internal fun HexAndTextViewerDialog(
    file: File,
    startInHex: Boolean = false,
    onDismiss: () -> Unit,
) {
    var hexMode by remember { mutableStateOf(startInHex) }
    var search by remember { mutableStateOf("") }
    var textLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var hexLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var truncated by remember { mutableStateOf(false) }

    LaunchedEffect(file.absolutePath, hexMode) {
        withContext(Dispatchers.IO) {
            if (hexMode) {
                val maxBytes = 64 * 1024
                val buf = ByteArray(maxBytes)
                val read = runCatching {
                    RandomAccessFile(file, "r").use { raf ->
                        truncated = raf.length() > maxBytes
                        raf.read(buf).coerceAtLeast(0)
                    }
                }.getOrDefault(0)
                val out = ArrayList<String>((read + 15) / 16)
                var off = 0
                while (off < read) {
                    val end = (off + 16).coerceAtMost(read)
                    val hexPart = StringBuilder(48)
                    val asciiPart = StringBuilder(16)
                    for (i in off until off + 16) {
                        if (i < end) {
                            val b = buf[i].toInt() and 0xFF
                            hexPart.append("%02x ".format(b))
                            asciiPart.append(if (b in 32..126) b.toChar() else '.')
                        } else {
                            hexPart.append("   ")
                        }
                        if (i == off + 7) hexPart.append(' ')
                    }
                    out.add("%06x  %s |%s|".format(off, hexPart.toString(), asciiPart.toString()))
                    off += 16
                }
                hexLines = out
            } else {
                val res = FileOps.readTextPreview(file, maxBytes = 128 * 1024).getOrElse { "Read error: ${it.message}" }
                truncated = file.length() > 128 * 1024
                textLines = res.lines()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(FileOps.formatBytes(file.length()), KaeruTokens.Cyan)
                            if (truncated) StatusPill(if (hexMode) "FIRST 64 KB" else "FIRST 128 KB", KaeruTokens.Amber)
                        }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = !hexMode, onClick = { hexMode = false }, label = { Text("Text / Code", fontSize = 11.sp) })
                    FilterChip(selected = hexMode, onClick = { hexMode = true }, label = { Text("Hex Dump", fontSize = 11.sp) })
                }
                if (!hexMode) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        label = { Text("Filter lines") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                val displayed = remember(hexMode, hexLines, textLines, search) {
                    if (hexMode) hexLines
                    else if (search.isBlank()) textLines
                    else textLines.filter { it.contains(search, ignoreCase = true) }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    SelectionContainer {
                        LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                            itemsIndexed(displayed) { idx, line ->
                                if (hexMode) {
                                    Text(
                                        line,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = KaeruTokens.Emerald,
                                        softWrap = false,
                                    )
                                } else {
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(
                                            "%4d ".format(idx + 1),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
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
        }
    }
}
