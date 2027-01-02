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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

private const val MAX_IN_MEMORY = 128L * 1024 * 1024
private const val MAX_NOTE = 1024L * 1024
private const val NOTE = "text/plain"

private enum class Ask { BACKUP, RESTORE }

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

    Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) {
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

        val totalSize = remember(list) { list.sumOf { it.size } }
        val subtitle = remember(list.size, totalSize) {
            if (list.isEmpty()) "Encrypted storage · ready"
            else "${list.size} ${if (list.size == 1) "item" else "items"} · ${sizeText(totalSize)}"
        }
        val free = working == null

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian)
                .navigationBarsPadding(),
        ) {
            KaeruTopBar(
                title = "Vault",
                subtitle = subtitle,
                icon = Icons.Filled.EnhancedEncryption,
                accent = KaeruTokens.Emerald,
                actions = {
                    CrimsonLockPill(onClick = { activity.lockVault() })
                },
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "actions_grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            VaultActionTile(
                                icon = Icons.Filled.UploadFile,
                                title = "Import",
                                subtitle = "Encrypt files",
                                accent = KaeruTokens.Emerald,
                                enabled = free,
                                modifier = Modifier.weight(1f),
                                onClick = { launchPicker { pickIn.launch(arrayOf("*/*")) } },
                            )
                            VaultActionTile(
                                icon = Icons.Filled.NoteAdd,
                                title = "New Note",
                                subtitle = "Private text",
                                accent = KaeruTokens.Cyan,
                                enabled = free,
                                modifier = Modifier.weight(1f),
                                onClick = { writing = true },
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            VaultActionTile(
                                icon = Icons.Filled.Backup,
                                title = "Backup",
                                subtitle = "Encrypted .kcb",
                                accent = KaeruTokens.Amber,
                                enabled = free,
                                modifier = Modifier.weight(1f),
                                onClick = { ask = Ask.BACKUP },
                            )
                            VaultActionTile(
                                icon = Icons.Filled.Restore,
                                title = "Restore",
                                subtitle = "Open backup",
                                accent = KaeruTokens.EmeraldGlow,
                                enabled = free,
                                modifier = Modifier.weight(1f),
                                onClick = { ask = Ask.RESTORE },
                            )
                        }
                    }
                }

                working?.let { status ->
                    item(key = "working_banner") {
                        KaeruCard(accent = KaeruTokens.Emerald) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KaeruTokens.EmeraldGlow)
                                Text(
                                    "$status. Keep the app open until it is done.",
                                    color = KaeruTokens.TextPrimary,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }

                if (message.isNotEmpty()) {
                    item(key = "status_message") {
                        val isError = message.startsWith("Not done") || "could not" in message || message.startsWith("No file picker")
                        val accent = if (isError) KaeruTokens.Crimson else KaeruTokens.Emerald
                        KaeruCard(accent = accent) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    message,
                                    color = if (isError) KaeruTokens.Crimson else KaeruTokens.EmeraldGlow,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { message = "" }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = KaeruTokens.TextSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                if (list.isEmpty() && working == null) {
                    item(key = "empty_vault") {
                        Spacer(Modifier.height(6.dp))
                        EmptyStateCard(
                            icon = Icons.Filled.Shield,
                            title = "Vault Is Empty",
                            subtitle = "Import photos, videos, or documents, or write an encrypted note. Everything stays sealed on this device.",
                            actionLabel = "Import Files",
                            onAction = { launchPicker { pickIn.launch(arrayOf("*/*")) } },
                        )
                    }
                } else if (list.isNotEmpty()) {
                    item(key = "items_header") {
                        SectionHeader(title = "Sealed Files", count = list.size, accent = KaeruTokens.Emerald)
                    }
                    items(list.asReversed(), key = { it.id }) { item ->
                        VaultItemCard(
                            item = item,
                            enabled = free,
                            onView = { shown = item },
                            onExport = { exporting = item; launchPicker { pickOut.launch(item.name) } },
                            onDelete = { deleting = item },
                        )
                    }
                }
            }
        }
    }

    if (writing) NoteDialog({ writing = false }) { name, text ->
        writing = false
        job("Saving") { vault.add(name, NOTE, ByteArrayInputStream(text.toByteArray())); "Note saved" }
    }
    deleting?.let { item ->
        KaeruAlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Filled.DeleteForever, contentDescription = null, tint = KaeruTokens.Crimson) },
            title = { Text("Delete ${item.name}?") },
            text = { Text("This permanently erases the encrypted file from the vault and can't be undone.") },
            confirmButton = {
                TextButton({ deleting = null; job("Deleting") { vault.remove(item); "Deleted" } }) {
                    Text("Delete", color = KaeruTokens.Crimson)
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
    if (originals.isNotEmpty() && working == null) KaeruAlertDialog(
        onDismissRequest = { originals = emptyList() },
        icon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = KaeruTokens.Amber) },
        title = { Text("Delete the originals?") },
        text = { Text("The copies in the vault were verified. Deleted originals can sometimes still be found with expert tools.") },
        confirmButton = {
            TextButton({
                val uris = originals
                originals = emptyList()
                deleteOriginals(uris)
            }) { Text("Delete", color = KaeruTokens.Crimson) }
        },
        dismissButton = { TextButton({ originals = emptyList() }) { Text("Keep") } },
    )
    ask?.let { what ->
        KaeruAlertDialog(
            onDismissRequest = { ask = null; passphrase = "" },
            icon = {
                Icon(
                    if (what == Ask.BACKUP) Icons.Filled.Backup else Icons.Filled.Restore,
                    contentDescription = null,
                    tint = if (what == Ask.BACKUP) KaeruTokens.Amber else KaeruTokens.Emerald,
                )
            },
            title = { Text(if (what == Ask.BACKUP) "Encrypted Backup" else "Restore Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (what == Ask.BACKUP) "Choose a passphrase of at least ${VaultBackup.MIN_PASSPHRASE} characters. Without it the backup can't be opened."
                        else "Enter the passphrase of the backup file.",
                        color = KaeruTokens.TextSecondary,
                        fontSize = 13.5.sp,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = vaultTextFieldColors(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        ask = null
                        launchPicker {
                            if (what == Ask.BACKUP) backupOut.launch("backup.kcb") else backupIn.launch(arrayOf("*/*"))
                        }
                    },
                    enabled = passphrase.length >= VaultBackup.MIN_PASSPHRASE,
                ) { Text("Choose file", color = if (passphrase.length >= VaultBackup.MIN_PASSPHRASE) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted) }
            },
            dismissButton = { TextButton({ ask = null; passphrase = "" }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CrimsonLockPill(onClick: () -> Unit) {
    val shape = remember { RoundedCornerShape(999.dp) }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(KaeruTokens.Crimson.copy(alpha = 0.18f))
            .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.52f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(15.dp))
        Text("Lock", color = KaeruTokens.Crimson, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun VaultActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    val iconShape = remember { RoundedCornerShape(10.dp) }
    val iconWellBg = remember(accent, enabled) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (enabled) 0.22f else 0.08f),
                accent.copy(alpha = if (enabled) 0.09f else 0.04f),
            ),
        )
    }
    val topHairline = remember(accent, enabled) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.4f to accent.copy(alpha = if (enabled) 0.36f else 0.10f),
            1f to Color.Transparent,
        )
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (enabled) KaeruTokens.CardSheenBrush else Brush.verticalGradient(listOf(KaeruTokens.NavBarSurface, KaeruTokens.NavBarSurface)))
            .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(topHairline))
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(iconShape)
                    .background(iconWellBg)
                    .border(1.dp, accent.copy(alpha = if (enabled) 0.34f else 0.12f), iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) accent else KaeruTokens.TextMuted,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = if (enabled) KaeruTokens.TextPrimary else KaeruTokens.TextMuted,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    color = KaeruTokens.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private data class MimeStyle(val icon: ImageVector, val label: String, val accent: Color)

private fun mimeStyle(mime: String): MimeStyle = when {
    mime.startsWith("image/") -> MimeStyle(Icons.Filled.Image, "IMAGE", KaeruTokens.Emerald)
    mime.startsWith("video/") -> MimeStyle(Icons.Filled.Movie, "VIDEO", KaeruTokens.Cyan)
    mime.startsWith("audio/") -> MimeStyle(Icons.Filled.MusicNote, "AUDIO", KaeruTokens.Amber)
    mime.startsWith("text/") -> MimeStyle(Icons.Filled.Description, "NOTE", KaeruTokens.EmeraldGlow)
    else -> MimeStyle(Icons.Filled.AttachFile, "FILE", KaeruTokens.SlateMuted)
}

@Composable
private fun VaultItemCard(
    item: Item,
    enabled: Boolean,
    onView: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val style = remember(item.mime) { mimeStyle(item.mime) }
    val iconShape = remember { RoundedCornerShape(11.dp) }
    val iconWellBg = remember(style.accent) {
        Brush.verticalGradient(listOf(style.accent.copy(alpha = 0.22f), style.accent.copy(alpha = 0.08f)))
    }
    KaeruCard(onClick = onView) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(iconShape)
                    .background(iconWellBg)
                    .border(1.dp, style.accent.copy(alpha = 0.34f), iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(style.icon, contentDescription = null, tint = style.accent, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    item.name,
                    color = KaeruTokens.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(style.label, style.accent)
                    Text(
                        "${sizeText(item.size)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.addedAt))}",
                        color = KaeruTokens.TextSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                VaultIconAction(
                    icon = Icons.Filled.Visibility,
                    description = "View ${item.name}",
                    tint = KaeruTokens.Emerald,
                    enabled = true,
                    onClick = onView,
                )
                VaultIconAction(
                    icon = Icons.Filled.Download,
                    description = "Export ${item.name}",
                    tint = KaeruTokens.Cyan,
                    enabled = enabled,
                    onClick = onExport,
                )
                VaultIconAction(
                    icon = Icons.Filled.DeleteOutline,
                    description = "Delete ${item.name}",
                    tint = KaeruTokens.Crimson,
                    enabled = enabled,
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun VaultIconAction(
    icon: ImageVector,
    description: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(9.dp) }
    val resolvedTint = if (enabled) tint else KaeruTokens.TextMuted
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(resolvedTint.copy(alpha = if (enabled) 0.12f else 0.05f))
            .border(0.75.dp, resolvedTint.copy(alpha = if (enabled) 0.28f else 0.12f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = resolvedTint, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun vaultTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = KaeruTokens.NavBarSurface,
    unfocusedContainerColor = KaeruTokens.CodeSurface,
    focusedBorderColor = KaeruTokens.Emerald.copy(alpha = 0.75f),
    unfocusedBorderColor = KaeruTokens.BorderSubtle,
    focusedTextColor = KaeruTokens.TextPrimary,
    unfocusedTextColor = KaeruTokens.TextPrimary,
    focusedLabelColor = KaeruTokens.EmeraldGlow,
    unfocusedLabelColor = KaeruTokens.TextSecondary,
    cursorColor = KaeruTokens.EmeraldGlow,
)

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
    KaeruAlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Filled.NoteAdd, contentDescription = null, tint = KaeruTokens.Emerald) },
        title = { Text("New Encrypted Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = vaultTextFieldColors(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Text") },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = vaultTextFieldColors(),
                )
            }
        },
        confirmButton = {
            TextButton({ onSave(name.ifBlank { "Note" }, text) }, enabled = text.isNotEmpty()) {
                Text("Save", color = if (text.isNotEmpty()) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted)
            }
        },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun ItemScreen(activity: CalculatorActivity, vault: Vault, item: Item, onClose: () -> Unit, onSave: (String) -> Unit) {
    val style = remember(item.mime) { mimeStyle(item.mime) }
    val bottomHairline = remember(style.accent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.3f to style.accent.copy(alpha = 0.40f),
            0.7f to style.accent.copy(alpha = 0.40f),
            1f to Color.Transparent,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxWidth().background(KaeruTokens.TopBarBgBrush)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KaeruTokens.TextPrimary)
                }
                val iconShape = RoundedCornerShape(9.dp)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(iconShape)
                        .background(style.accent.copy(alpha = 0.16f))
                        .border(1.dp, style.accent.copy(alpha = 0.34f), iconShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(style.icon, contentDescription = null, tint = style.accent, modifier = Modifier.size(17.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name,
                        color = KaeruTokens.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${sizeText(item.size)} · ${item.mime}",
                        color = KaeruTokens.TextSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
            Box(Modifier.fillMaxWidth().height(1.dp).background(bottomHairline))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                item.mime.startsWith("image/") && item.size <= MAX_IN_MEMORY -> Picture(activity, vault, item)
                item.mime.startsWith("video/") || item.mime.startsWith("audio/") -> Player(vault, item)
                item.mime.startsWith("text/") && item.size <= MAX_NOTE -> Note(activity, vault, item, onSave)
                else -> Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                    EmptyStateCard(
                        icon = Icons.Filled.AttachFile,
                        title = "Preview Unavailable",
                        subtitle = "This kind of file can't be previewed here. Export a copy from the vault list to open it in another app.",
                    )
                }
            }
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
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, by, _ ->
                    zoom = (zoom * by).coerceIn(1f, 8f)
                    move = if (zoom == 1f) Offset.Zero else move + pan
                }
            },
        Alignment.Center,
    ) {
        val result = picture
        when {
            result == null -> CircularProgressIndicator(color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
            result.isFailure -> Text("This picture can't be shown.", color = KaeruTokens.TextSecondary)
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
    if (problem) {
        Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
            EmptyStateCard(
                icon = Icons.Filled.Description,
                title = "Unreadable Note",
                subtitle = "This note could not be decrypted or decoded as text.",
            )
        }
        return
    }
    if (text == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator(color = KaeruTokens.Emerald, strokeWidth = 2.5.dp)
        }
        return
    }
    text?.let { now ->
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = now,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = vaultTextFieldColors(),
            )
            Button(
                onClick = { onSave(now) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = KaeruTokens.Emerald,
                    contentColor = Color(0xFF040E09),
                ),
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Save Note", fontWeight = FontWeight.Bold)
            }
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
        Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
            EmptyStateCard(
                icon = Icons.Filled.Movie,
                title = "Playback Failed",
                subtitle = "This media file can't be played directly inside the vault.",
            )
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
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
