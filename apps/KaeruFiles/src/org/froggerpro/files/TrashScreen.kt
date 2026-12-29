// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens

@Composable
internal fun MoveToTrashDialog(
    targets: List<File>,
    inTrash: Boolean,
    busy: Boolean,
    onTrash: () -> Unit,
    onDeleteNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val what = targets.singleOrNull()?.name ?: "${targets.size} items"
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (inTrash) "Delete $what now?" else "Move $what to the trash?") },
        text = {
            Text(
                if (inTrash) "This is already in the trash. It cannot be restored after this."
                else "You can restore it for 30 days. Other apps with file access can still read it there. Use Shred for anything that has to be gone.",
            )
        },
        confirmButton = {
            if (!inTrash) Button(enabled = !busy, onClick = onTrash) { Text("Move to trash") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDeleteNow) { Text("Delete now", color = KaeruTokens.Crimson) }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Everything in the trash, newest first, to restore or delete. */
@Composable
internal fun TrashScreen(trash: TrashBin, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<TrashBin.Item>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var askEmpty by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf<TrashBin.Item?>(null) }
    suspend fun reload() { items = withContext(Dispatchers.IO) { trash.list() } }
    fun act(block: suspend () -> String) {
        busy = true
        scope.launch {
            try { note = block() } finally { reload(); busy = false }
        }
    }
    LaunchedEffect(Unit) { reload() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text("TRASH", Modifier.weight(1f), color = KaeruTokens.Emerald, style = MaterialTheme.typography.headlineSmall)
                    if (!items.isNullOrEmpty()) TextButton(enabled = !busy, onClick = { askEmpty = true }) { Text("Empty", color = KaeruTokens.Crimson) }
                }
                note?.let { Text(it) }
                val list = items
                if (list != null && list.isEmpty()) {
                    EmptyStateCard(Icons.Filled.Delete, "The trash is empty", "Files you delete stay here for 30 days.")
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(list.orEmpty(), key = { it.id }) { item ->
                        KaeruCard(flat = true) {
                            Text(item.name, fontWeight = FontWeight.Bold)
                            Text(item.origin.parent.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "Deleted " + DateUtils.getRelativeTimeSpanString(item.deletedAtMs),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(enabled = !busy, onClick = {
                                    act { trash.restore(item).fold({ "Restored to ${it.path}" }, { "Could not restore ${item.name}: ${it.message}" }) }
                                }) { Text("Restore") }
                                TextButton(enabled = !busy, onClick = { askDelete = item }) { Text("Delete now", color = KaeruTokens.Crimson) }
                            }
                        }
                    }
                }
            }
        }
        if (askEmpty) {
            ConfirmDelete("Empty the trash?", "${items.orEmpty().size} items are deleted and cannot be restored.", { askEmpty = false }) {
                askEmpty = false
                act { trash.empty().fold({ "The trash is empty" }, { "Not everything could be deleted: ${it.message}" }) }
            }
        }
        askDelete?.let { item ->
            ConfirmDelete("Delete ${item.name} now?", "It cannot be restored after this.", { askDelete = null }) {
                askDelete = null
                act { trash.remove(item).fold({ "Deleted ${item.name}" }, { "Could not delete ${item.name}: ${it.message}" }) }
            }
        }
    }
}

@Composable
private fun ConfirmDelete(title: String, text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete", color = KaeruTokens.Crimson) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
