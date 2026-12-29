// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader

/** Name the room you stand in, measure, walk on, and compare one network across the rooms. */
@Composable
internal fun SignalSurveyCard(
    spots: List<SignalSurvey.Spot>,
    measuring: String?,
    note: String?,
    onMeasure: (String) -> Unit,
    onRemove: (SignalSurvey.Spot) -> Unit,
    onClear: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<String?>(null) }
    var askClear by remember { mutableStateOf(false) }
    val networks = remember(spots) { SignalSurvey.networks(spots) }
    val network = chosen?.takeIf { it in networks } ?: networks.firstOrNull()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val csv = SignalSurvey.csv(spots)
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(csv.toByteArray()) } }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "Survey saved" else "Could not save the survey", Toast.LENGTH_SHORT).show()
        }
    }

    KaeruCard {
        SectionHeader("Compare rooms", count = spots.size)
        Text(
            "Stand in a room, name it and measure. Only the name you type is saved, never your position.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Room or spot") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = name.isNotBlank() && measuring == null, onClick = { onMeasure(name.trim()); name = "" }) { Text("Measure") }
        }
        if (measuring != null) {
            Text("Measuring $measuring. Stay where you are.", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        if (network != null) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (n in networks.take(20)) FilterChip(selected = n == network, onClick = { chosen = n }, label = { Text(n) })
            }
            SignalSurvey.compare(spots, network).zip(spots).sortedByDescending { it.first.rssi ?: Int.MIN_VALUE }.forEach { (row, spot) ->
                val colour = when (row.word) {
                    "Strong", "Good" -> KaeruTokens.Emerald
                    "Fair" -> MaterialTheme.colorScheme.onSurface
                    else -> KaeruTokens.Amber
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.spot, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text(row.rssi?.let { "${row.word}, $it dBm" } ?: row.word, color = colour)
                    IconButton(onClick = { onRemove(spot) }) { Icon(Icons.Filled.Close, "Remove ${row.spot}") }
                }
            }
        }
        if (spots.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { save.launch("wifi-survey.csv") }) { Text("Save as CSV") }
                TextButton(onClick = { askClear = true }) { Text("Remove all") }
            }
        }
    }
    if (askClear) {
        KaeruAlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text("Remove all ${spots.size} spots?") },
            text = { Text("The saved measurements are deleted from this phone.") },
            confirmButton = { TextButton(onClick = { askClear = false; onClear() }) { Text("Remove all", color = KaeruTokens.Crimson) } },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("Keep") } },
        )
    }
}
