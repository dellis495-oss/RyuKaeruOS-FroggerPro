// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

@Composable internal fun ConversationShelf(
    threads: List<List<ChatMessage>>, current: Boolean, saved: Boolean,
    close: () -> Unit, delete: (Int) -> Unit, selectThread: (Int) -> Unit,
    exportMarkdown: () -> Unit = {},
) {
    Popup(alignment = Alignment.TopStart, onDismissRequest = close,
        properties = PopupProperties(focusable = true)) {
        Surface(Modifier.widthIn(max = 340.dp).fillMaxHeight(), tonalElevation = 6.dp, shadowElevation = 12.dp) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Conversations", style = MaterialTheme.typography.headlineSmall)
                Text(if (saved) "Encrypted on this device" else "In memory only · Enable history in Setup")
                TextButton(onClick = close) { Text("Back to current chat") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = current && threads.size < 5, onClick = { selectThread(-1) }) { Text("New chat") }
                    if (current) OutlinedButton(onClick = exportMarkdown) { Text("Copy MD") }
                }
                if (threads.size == 5) Text("Six chats open. Delete a previous chat to make room.")
                if (threads.isEmpty()) Text("Start a new chat to keep this conversation here.")
                var pending by remember { mutableStateOf<Int?>(null) }
                var query by remember { mutableStateOf("") }
                if (threads.isNotEmpty()) OutlinedTextField(query, { query = it; pending = null },
                    label = { Text("Search previous chats") }, singleLine = true)
                val matches = remember(query, threads) {
                    threads.withIndex().filter { (_, chat) ->
                        query.isBlank() || chat.any { it.text.contains(query.trim(), ignoreCase = true) }
                    }
                }
                if (threads.isNotEmpty() && matches.isEmpty()) Text("No matching chats")
                matches.forEach { (i, chat) ->
                    HorizontalDivider()
                    TextButton(onClick = { selectThread(i) }) {
                        Text(chat.firstOrNull()?.text?.take(64) ?: "Conversation", maxLines = 2)
                    }
                    Text("${chat.size} messages")
                    if (pending == i) {
                        Row {
                            TextButton(onClick = { pending = null; delete(i) }) { Text("Confirm delete") }
                            TextButton(onClick = { pending = null }) { Text("Cancel") }
                        }
                    } else TextButton(onClick = { pending = i }) { Text("Delete") }
                }
                Text("Reopening starts in Local. Cloud sessions are never resumed from history.")
            }
        }
    }
}
