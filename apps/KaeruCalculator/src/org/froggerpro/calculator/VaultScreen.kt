// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaDataSource
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.MediaController
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.calculator.core.Item
import org.froggerpro.calculator.core.SealedFile
import org.froggerpro.calculator.core.Vault
import org.froggerpro.calculator.core.VaultBackup

private const val MAX_IN_MEMORY = 128L * 1024 * 1024
private const val MAX_NOTE = 1024L * 1024
private const val NOTE = "text/plain"

private enum class Ask { BACKUP, RESTORE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultScreen(activity: CalculatorActivity, vault: Vault) {
    val scope = rememberCoroutineScope()
    val resolver = activity.contentResolver
    var list by remember(vault) { mutableStateOf(vault.items()) }
    var working by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf<Item?>(null) }
    var writing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Item?>(null) }
    var originals by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var exporting by remember { mutableStateOf<Item?>(null) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var passphrase by remember { mutableStateOf("") }

    /** One job at a time. The result text is shown at the bottom. */
    fun job(what: String, work: () -> String) {
        if (working != null) return
        working = what
        message = ""
        scope.launch {
            message = withContext(activity.vaultThread) {
                runCatching(work).getOrElse { e -> "Not done: " + (e.message ?: "unknown problem") }
            }
            list = vault.items()
            working = null
        }
    }

    fun nameOf(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: "file"

    fun bringIn(uris: List<Uri>) {
        if (uris.isEmpty()) return
        job("Moving in ${uris.size} file(s)") {
            val done = ArrayList<Uri>()
            try {
                for (u in uris) {
                    val stream = resolver.openInputStream(u) ?: throw IOException("Cannot open the file")
                    stream.use { vault.add(nameOf(u), resolver.getType(u) ?: "application/octet-stream", it) }
                    done += u
                }
            } finally {
                originals = done
            }
            "${done.size} file(s) are in the vault"
        }
    }

    val pickIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        activity.picking = false
        bringIn(it)
    }
    val pickOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        activity.picking = false
        val item = exporting
        exporting = null
        if (uri != null && item != null) job("Copying out ${item.name}") {
            writeOrDelete(activity, uri) { vault.read(item, it) }
            "Copied out. The copy is not encrypted."
        }
    }
    val backupOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        activity.picking = false
        val pass = passphrase
        passphrase = ""
        if (uri != null) job("Making the backup") {
            writeOrDelete(activity, uri) { VaultBackup.write(vault, pass, it) }
            "Backup saved. It only opens with its passphrase."
        }
    }
    val backupIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        activity.picking = false
        val pass = passphrase
        passphrase = ""
        if (uri != null) job("Reading the backup") {
            val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
            stream.use { "${VaultBackup.restore(vault, pass, it, activity.cacheDir)} file(s) restored" }
        }
    }

    // Shared photos come with read access only, so Android asks the owner before they are deleted.
    val deleteMedia = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        activity.picking = false
        message = if (it.resultCode == Activity.RESULT_OK) "Originals deleted" else "The originals were not deleted"
    }

    fun deleteOriginals(uris: List<Uri>) {
        val (media, other) = uris.partition { it.authority == MediaStore.AUTHORITY }
        if (other.isNotEmpty()) job("Deleting originals") {
            val gone = other.count { u ->
                runCatching { DocumentsContract.deleteDocument(resolver, u) }.getOrDefault(false) ||
                    runCatching { resolver.delete(u, null, null) > 0 }.getOrDefault(false)
            }
            if (gone == other.size) "Originals deleted" else "${other.size - gone} original(s) could not be deleted. Delete them yourself."
        }
        if (media.isNotEmpty()) {
            activity.picking = true
            runCatching {
                deleteMedia.launch(IntentSenderRequest.Builder(MediaStore.createDeleteRequest(resolver, media).intentSender).build())
            }.onFailure {
                activity.picking = false
                message = "${media.size} original(s) could not be deleted. Delete them yourself."
            }
        }
    }

    fun launchPicker(open: () -> Unit) {
        activity.picking = true
        runCatching(open).onFailure { activity.picking = false; message = "No file picker found" }
    }

    LaunchedEffect(vault) {
        if (activity.incoming.isNotEmpty()) {
            val waiting = activity.incoming.toList()
            activity.incoming.clear()
            bringIn(waiting)
        }
    }

    BackHandler { if (shown != null) shown = null else activity.lockVault() }

    Surface(Modifier.fillMaxSize()) {
        val open = shown
        if (open != null) {
            ItemScreen(activity, vault, open, { shown = null }) { text ->
                job("Saving") {
                    vault.add(open.name, NOTE, ByteArrayInputStream(text.toByteArray()))
                    vault.remove(open)
                    "Note saved"
                }
                shown = null
            }
            return@Surface
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Vault", style = MaterialTheme.typography.headlineSmall)
                Button({ activity.lockVault() }) { Text("Lock") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val free = working == null
                OutlinedButton({ launchPicker { pickIn.launch(arrayOf("*/*")) } }, enabled = free) { Text("Bring in files") }
                OutlinedButton({ writing = true }, enabled = free) { Text("New note") }
                OutlinedButton({ ask = Ask.BACKUP }, enabled = free) { Text("Backup") }
                OutlinedButton({ ask = Ask.RESTORE }, enabled = free) { Text("Restore") }
            }
            working?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("$it. Keep the app open until it is done.")
                }
            }
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.primary)
            if (list.isEmpty() && working == null) Text("Nothing in here yet.")
            LazyColumn(Modifier.weight(1f)) {
                items(list.asReversed(), key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().clickable { shown = item }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${sizeText(item.size)} · ${DateFormat.getDateInstance().format(Date(item.addedAt))}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton({ exporting = item; launchPicker { pickOut.launch(item.name) } }) { Text("Copy out") }
                        TextButton({ deleting = item }) { Text("Delete") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (writing) NoteDialog({ writing = false }) { name, text ->
        writing = false
        job("Saving") { vault.add(name, NOTE, ByteArrayInputStream(text.toByteArray())); "Note saved" }
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${item.name}?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton({ deleting = null; job("Deleting") { vault.remove(item); "Deleted" } }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
    if (originals.isNotEmpty() && working == null) AlertDialog(
        onDismissRequest = { originals = emptyList() },
        title = { Text("Delete the originals?") },
        text = { Text("The copies in the vault were checked. Deleted originals can sometimes still be found with expert tools.") },
        confirmButton = {
            TextButton({
                val uris = originals
                originals = emptyList()
                deleteOriginals(uris)
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ originals = emptyList() }) { Text("Keep") } },
    )
    ask?.let { what ->
        AlertDialog(
            onDismissRequest = { ask = null; passphrase = "" },
            title = { Text(if (what == Ask.BACKUP) "Backup" else "Restore a backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (what == Ask.BACKUP) "Choose a passphrase of at least 12 characters. Without it the backup can't be opened."
                        else "Type the passphrase of the backup.")
                    OutlinedTextField(passphrase, { passphrase = it }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton({
                    ask = null
                    launchPicker {
                        if (what == Ask.BACKUP) backupOut.launch("backup.kcb") else backupIn.launch(arrayOf("*/*"))
                    }
                }, enabled = passphrase.length >= VaultBackup.MIN_PASSPHRASE) { Text("Choose file") }
            },
            dismissButton = { TextButton({ ask = null; passphrase = "" }) { Text("Cancel") } },
        )
    }
}

/** An incomplete file is removed, so it is never mistaken for a good copy. */
private fun writeOrDelete(activity: CalculatorActivity, uri: Uri, write: (java.io.OutputStream) -> Unit) {
    try {
        val out = activity.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write there")
        out.use(write)
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(activity.contentResolver, uri) }
        throw e
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / 1048576.0)
}

@Composable
private fun NoteDialog(onCancel: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("New note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(text, { text = it }, label = { Text("Text") }, minLines = 5, maxLines = 12)
            }
        },
        confirmButton = { TextButton({ onSave(name.ifBlank { "Note" }, text) }, enabled = text.isNotEmpty()) { Text("Save") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun ItemScreen(activity: CalculatorActivity, vault: Vault, item: Item, onClose: () -> Unit, onSave: (String) -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("Back") }
            Text(item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            item.mime.startsWith("image/") && item.size <= MAX_IN_MEMORY -> Picture(activity, vault, item)
            item.mime.startsWith("video/") || item.mime.startsWith("audio/") -> Player(vault, item)
            item.mime.startsWith("text/") && item.size <= MAX_NOTE -> Note(activity, vault, item, onSave)
            else -> Text("This kind of file can't be shown here. Use Copy out to open it in another app.", Modifier.padding(16.dp))
        }
    }
}

private fun bytesOf(vault: Vault, item: Item): ByteArray =
    ByteArrayOutputStream(item.size.toInt()).also { vault.read(item, it) }.toByteArray()

@Composable
private fun Picture(activity: CalculatorActivity, vault: Vault, item: Item) {
    val picture by produceState<Result<Bitmap>?>(null, item.id) {
        value = withContext(activity.vaultThread) {
            runCatching {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(bytesOf(vault, item)))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 4096) decoder.setTargetSampleSize((longest + 4095) / 4096)
                }
            }
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTransformGestures { _, pan, by, _ ->
            zoom = (zoom * by).coerceIn(1f, 8f)
            move = if (zoom == 1f) Offset.Zero else move + pan
        }
    }, Alignment.Center) {
        val result = picture
        when {
            result == null -> CircularProgressIndicator()
            result.isFailure -> Text("This picture can't be shown.")
            else -> Image(
                result.getOrThrow().asImageBitmap(), item.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = move.x, translationY = move.y),
            )
        }
    }
}

@Composable
private fun Note(activity: CalculatorActivity, vault: Vault, item: Item, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        withContext(activity.vaultThread) { runCatching { String(bytesOf(vault, item)) } }
            .onSuccess { text = it }.onFailure { problem = true }
    }
    if (problem) Text("This note can't be read.", Modifier.padding(16.dp))
    text?.let { now ->
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(now, { text = it }, Modifier.weight(1f).fillMaxWidth())
            Button({ onSave(now) }) { Text("Save") }
        }
    }
}

/** Gives the player the decrypted bytes it asks for. Nothing is written to storage. */
private class VaultMedia(private val reader: SealedFile.Reader) : MediaDataSource() {
    private var closed = false

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed) return -1
        return runCatching { reader.readAt(position, buffer, offset, size) }.getOrDefault(-1)
    }

    override fun getSize(): Long = reader.size

    @Synchronized
    override fun close() {
        if (!closed) reader.close()
        closed = true
    }
}

@Composable
private fun Player(vault: Vault, item: Item) {
    var problem by remember { mutableStateOf(false) }
    if (problem) {
        Text("This file can't be played.", Modifier.padding(16.dp))
        return
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                PlayerView(context, { VaultMedia(vault.reader(item)) }) { problem = true }
            },
            onRelease = { it.stop() },
        )
    }
}

private class PlayerView(
    context: android.content.Context,
    private val source: () -> VaultMedia,
    private val onProblem: () -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback, MediaController.MediaPlayerControl {
    private var player: android.media.MediaPlayer? = null
    private var media: VaultMedia? = null
    private var ready = false
    private val controls = MediaController(context)
    private var ratio = 16f / 9

    init {
        holder.addCallback(this)
        controls.setMediaPlayer(this)
        controls.setAnchorView(this)
        setOnClickListener { if (ready) controls.show() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 } ?: Int.MAX_VALUE
        val h = (maxW / ratio).toInt()
        if (h <= maxH) setMeasuredDimension(maxW, h) else setMeasuredDimension((maxH * ratio).toInt(), maxH)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        try {
            val m = source()
            media = m
            player = android.media.MediaPlayer().apply {
                setDataSource(m)
                setDisplay(holder)
                setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) { ratio = w.toFloat() / h; requestLayout() } }
                setOnPreparedListener { ready = true; it.start(); if (isAttachedToWindow) controls.show() }
                setOnErrorListener { _, _, _ -> onProblem(); true }
                prepareAsync()
            }
        } catch (_: Exception) {
            onProblem()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = stop()

    fun stop() {
        ready = false
        controls.hide()
        player?.release()
        player = null
        media?.close()
        media = null
    }

    override fun start() { if (ready) player?.start() }
    override fun pause() { if (ready) player?.pause() }
    override fun getDuration() = if (ready) player?.duration ?: 0 else 0
    override fun getCurrentPosition() = if (ready) player?.currentPosition ?: 0 else 0
    override fun seekTo(pos: Int) { if (ready) player?.seekTo(pos) }
    override fun isPlaying() = ready && player?.isPlaying == true
    override fun getBufferPercentage() = 0
    override fun canPause() = true
    override fun canSeekBackward() = true
    override fun canSeekForward() = true
    override fun getAudioSessionId() = player?.audioSessionId ?: 0
}
