// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

@Composable internal fun ConversationShelf(
    threads: List<List<ChatMessage>>, current: Boolean, saved: Boolean,
    close: () -> Unit, delete: (Int) -> Unit, selectThread: (Int) -> Unit,
    exportMarkdown: () -> Unit = {},
) {
    Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = close,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 340.dp).fillMaxHeight(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 0.dp,
            shadowElevation = 16.dp,
        ) {
            Row(Modifier.fillMaxHeight()) {
                Column(
                    Modifier
                        .weight(1f)
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(KaeruTokens.Emerald.copy(alpha = 0.14f))
                                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Forum, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(19.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Conversations", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            StatusPill(
                                if (saved) "ENCRYPTED LOCAL" else "IN MEMORY ONLY",
                                if (saved) KaeruTokens.Emerald else KaeruTokens.Amber,
                            )
                        }
                        IconButton(onClick = close) {
                            Icon(Icons.Filled.Close, contentDescription = "Back to current chat")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = current && threads.size < 5,
                            onClick = { selectThread(-1) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New chat", fontSize = 12.sp)
                        }
                        if (current) {
                            OutlinedButton(onClick = exportMarkdown) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy MD", fontSize = 12.sp)
                            }
                        }
                    }

                    if (threads.size == 5) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KaeruTokens.Amber.copy(alpha = 0.12f))
                                .border(1.dp, KaeruTokens.Amber.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(10.dp),
                        ) {
                            Text(
                                "Six chats open. Delete a previous chat to make room.",
                                fontSize = 11.5.sp,
                                color = KaeruTokens.Amber,
                            )
                        }
                    }

                    if (threads.isEmpty()) {
                        EmptyStateCard(
                            icon = Icons.Filled.Forum,
                            title = "No saved threads yet",
                            subtitle = "Start a new chat to keep this conversation here.",
                        )
                    }

                    var pending by remember { mutableStateOf<Int?>(null) }
                    var query by remember { mutableStateOf("") }
                    if (threads.isNotEmpty()) {
                        OutlinedTextField(
                            query,
                            { query = it; pending = null },
                            label = { Text("Search previous chats") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val matches = remember(query, threads) {
                        threads.withIndex().filter { (_, chat) ->
                            query.isBlank() || chat.any { it.text.contains(query.trim(), ignoreCase = true) }
                        }
                    }
                    if (threads.isNotEmpty() && matches.isEmpty()) {
                        Text(
                            "No matching chats",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    matches.forEach { (i, chat) ->
                        val shape = RoundedCornerShape(14.dp)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(BorderStroke(1.dp, KaeruTokens.BorderSubtle), shape)
                                .clickable(role = Role.Button) { selectThread(i) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    chat.firstOrNull()?.text?.take(64) ?: "Conversation",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill("${chat.size} MSG", KaeruTokens.Cyan)
                            }
                            if (pending == i) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { pending = null; delete(i) }) {
                                        Text("Confirm delete", fontSize = 12.sp, color = KaeruTokens.Crimson)
                                    }
                                    TextButton(onClick = { pending = null }) {
                                        Text("Cancel", fontSize = 12.sp)
                                    }
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { pending = i }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp), tint = KaeruTokens.SlateMuted)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Delete", fontSize = 11.5.sp, color = KaeruTokens.SlateMuted)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = KaeruTokens.SlateMuted, modifier = Modifier.size(14.dp))
                        Text(
                            "Reopening starts in Local. Cloud sessions are never resumed from history.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(KaeruTokens.BorderSubtle))
            }
        }
    }
}
