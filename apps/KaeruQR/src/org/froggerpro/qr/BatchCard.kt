// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.qr.core.QrBatch

private const val SHOWN = 30

/** The running list of codes in "Many in a row" mode, newest first, with one CSV file at the end. */
@Composable
internal fun BatchCard(batch: QrBatch, onChange: (QrBatch) -> Unit, onEnd: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val csv = batch.toCsv()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(csv.toByteArray()) } }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "List saved" else "Could not save the list", Toast.LENGTH_SHORT).show()
        }
    }
    KaeruCard {
        SectionHeader("Scanned codes", count = batch.items.size)
        Text(
            when {
                batch.isFull -> "The list is full. Save it, then start a new one."
                batch.items.isEmpty() -> "Point the camera at one code after another. Each code is added once."
                else -> "The list stays in memory until you save it."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (batch.isFull) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = batch.items.isNotEmpty(), onClick = { save.launch("scanned-codes.csv") }) { Text("Save as CSV") }
            OutlinedButton(onClick = onEnd) { Text("End list") }
        }
        val first = (batch.items.size - SHOWN).coerceAtLeast(0)
        for (i in batch.items.indices.reversed()) {
            if (i < first) break
            val item = batch.items[i]
            KaeruCard(flat = true) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.raw, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("${i + 1} · ${item.kind} · ${item.format}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onChange(batch.remove(i)) }) { Icon(Icons.Filled.Close, "Remove code ${i + 1}") }
                }
            }
        }
        if (first > 0) Text("$first earlier codes are in the list too.", style = MaterialTheme.typography.bodySmall)
    }
}
