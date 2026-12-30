// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fills a target field from the engagement saved in RyuHeart. Reads only when shown or opened, and
 * draws nothing when RyuHeart is absent, holds no target, or has another signing key. The app must
 * declare `org.froggerpro.permission.KAERU_BRIDGE` (standalone: `org.froggerpro.ryuheart.standalone.KAERU_BRIDGE`).
 */
@Composable
fun SavedTargetChip(hostOnly: Boolean, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var open by remember { mutableStateOf(false) }
    val targets by produceState(emptyList<SavedTarget>(), hostOnly, open) {
        value = withContext(Dispatchers.IO) { SavedTargets.pick(readRows(ctx), hostOnly) }
    }
    if (targets.isEmpty()) return
    Box(modifier) {
        AssistChip(onClick = { open = true }, label = { Text("Saved target", fontSize = 11.sp) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            targets.forEach { t ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(t.value, fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                t.key.lowercase().replaceFirstChar { it.uppercase() },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        open = false
                        onPick(t.value)
                    },
                )
            }
        }
    }
}

private fun readRows(ctx: Context): List<Pair<String, String>> {
    for (pkg in KaeruSuite.candidates(ctx, KaeruSuite.PKG_RYUHEART)) {
        val rows = runCatching {
            ctx.contentResolver.query(Uri.parse("content://$pkg.favorites/vars"), arrayOf("key", "value"), null, null, null)
                ?.use { c ->
                    val key = c.getColumnIndexOrThrow("key")
                    val value = c.getColumnIndexOrThrow("value")
                    buildList { while (c.moveToNext()) add(c.getString(key).orEmpty() to c.getString(value).orEmpty()) }
                }
        }.getOrNull()
        if (rows != null) return rows
    }
    return emptyList()
}
