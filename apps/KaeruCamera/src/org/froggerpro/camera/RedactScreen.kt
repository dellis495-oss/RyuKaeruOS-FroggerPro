// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.camera.core.Redact
import org.froggerpro.camera.core.RedactArea
import org.froggerpro.camera.core.RedactStyle
import org.froggerpro.common.KaeruTokens

private const val LONGEST_EDGE = 4096

/** The photo turned upright, in memory we can change. Larger ones are scaled down to [LONGEST_EDGE]. */
private fun load(ctx: Context, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > LONGEST_EDGE) {
            decoder.setTargetSize(
                (info.size.width.toLong() * LONGEST_EDGE / longest).toInt().coerceAtLeast(1),
                (info.size.height.toLong() * LONGEST_EDGE / longest).toInt().coerceAtLeast(1),
            )
        }
    }

private fun hide(bmp: Bitmap, a: RedactArea, style: RedactStyle) {
    val w = a.right - a.left
    val h = a.bottom - a.top
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, a.left, a.top, w, h)
    Redact.apply(px, w, h, RedactArea(0, 0, w, h), style)
    bmp.setPixels(px, 0, w, a.left, a.top, w, h)
}

/** Saves a new picture without any metadata. The original stays as it was. */
private fun saveCopy(ctx: Context, bmp: Bitmap): Uri {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "KAERU_${stamp}_hidden.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/KaeruCamera")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("no place to save")
    try {
        ctx.contentResolver.openOutputStream(uri)!!.use { check(bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri
    } catch (e: Exception) {
        ctx.contentResolver.delete(uri, null, null)
        throw e
    }
}

/** Drag over faces, plates or screens to hide them, then save or share a changed copy. */
@Composable
internal fun RedactScreen(source: Uri, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember(source) { mutableStateOf<Bitmap?>(null) }
    var done by remember(source) { mutableStateOf<List<Pair<RedactArea, RedactStyle>>>(emptyList()) }
    var drawn by remember(source) { mutableIntStateOf(0) } // redraws after the pixels changed
    var style by remember { mutableStateOf(RedactStyle.BLUR) }
    var busy by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("Drag over a face, number plate or screen.") }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }

    suspend fun reload(areas: List<Pair<RedactArea, RedactStyle>>) {
        busy = true
        val fresh = withContext(Dispatchers.Default) {
            runCatching { load(ctx, source).also { b -> areas.forEach { (a, s) -> hide(b, a, s) } } }
        }
        fresh.onSuccess { bitmap = it; done = areas; drawn++ }.onFailure { note = "This photo could not be opened." }
        busy = false
    }
    LaunchedEffect(source) { reload(emptyList()) }

    fun save(then: (Uri) -> Unit) {
        val bmp = bitmap ?: return
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { saveCopy(ctx, bmp) } }
                .onSuccess { note = "Saved a copy without metadata. The original still shows everything."; then(it) }
                .onFailure { note = "Could not save: ${it.message}" }
            busy = false
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                    Text("HIDE PARTS", Modifier.weight(1f), color = KaeruTokens.Emerald, style = MaterialTheme.typography.headlineSmall)
                    IconButton(enabled = done.isNotEmpty() && !busy, onClick = { scope.launch { reload(done.dropLast(1)) } }) {
                        Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
                    }
                }
                Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val bmp = bitmap
                    if (bmp != null) {
                        val image = remember(bmp, drawn) { bmp.asImageBitmap() }
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(bmp, busy, style) {
                                if (busy) return@pointerInput
                                detectDragGestures(
                                    onDragStart = { drag = it to it },
                                    onDrag = { change, _ -> change.consume(); drag = drag?.copy(second = change.position) },
                                    onDragCancel = { drag = null },
                                    onDragEnd = {
                                        val d = drag
                                        drag = null
                                        val scale = minOf(size.width.toFloat() / bmp.width, size.height.toFloat() / bmp.height)
                                        val left = (size.width - bmp.width * scale) / 2
                                        val top = (size.height - bmp.height * scale) / 2
                                        val area = d?.let { (a, b) ->
                                            Redact.area((a.x - left) / scale, (a.y - top) / scale, (b.x - left) / scale, (b.y - top) / scale, bmp.width, bmp.height)
                                        }
                                        if (area != null) {
                                            busy = true
                                            scope.launch {
                                                withContext(Dispatchers.Default) { hide(bmp, area, style) }
                                                done = done + (area to style)
                                                drawn++
                                                busy = false
                                            }
                                        }
                                    },
                                )
                            },
                        ) {
                            drawn // read here so a change redraws
                            val scale = minOf(size.width / bmp.width, size.height / bmp.height)
                            val shown = IntSize((bmp.width * scale).toInt(), (bmp.height * scale).toInt())
                            drawImage(image, dstOffset = IntOffset(((size.width - shown.width) / 2).toInt(), ((size.height - shown.height) / 2).toInt()), dstSize = shown)
                            drag?.let { (a, b) ->
                                drawRect(
                                    KaeruTokens.Emerald, Offset(minOf(a.x, b.x), minOf(a.y, b.y)),
                                    Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)), style = Stroke(2.dp.toPx()),
                                )
                            }
                        }
                    }
                    if (busy) CircularProgressIndicator()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in RedactStyle.entries) FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.label) })
                }
                Text("Use Black out for text and numbers.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ready = done.isNotEmpty() && !busy
                    OutlinedButton(enabled = ready, onClick = { save { } }, modifier = Modifier.weight(1f)) { Text("Save copy") }
                    Button(enabled = ready, modifier = Modifier.weight(1f), onClick = {
                        save { uri ->
                            val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
                        }
                    }) { Text("Save and share") }
                }
            }
        }
    }
}
