// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruMark

@Composable internal fun SectionPicker(names: List<String>, selected: String, enabled: Boolean = true, pick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        names.forEach { name ->
            FilterChip(selected == name, { pick(name) }, { Text(name) }, enabled = enabled)
        }
    }
}

@Composable internal fun Welcome(cloud: Boolean, model: String, providerLabel: String, cloudHost: String, setup: () -> Unit, health: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (cloud) colors.secondary else colors.primary
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(
        accent.copy(alpha = .16f), colors.surfaceContainerLow)), RoundedCornerShape(24.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KaeruMark(accent)
            Spacer(Modifier.width(10.dp))
            Text(if (cloud) "CLOUD  /  ${providerLabel.uppercase()}" else "KAERU  /  OFFLINE", color = accent,
                style = MaterialTheme.typography.labelLarge)
        }
        Text(if (cloud) "Ask $providerLabel" else "What can I help with?", style = MaterialTheme.typography.headlineSmall)
        Text(if (cloud) "Messages and approved attachments go to $cloudHost. Configure your API URL, model, and key in Setup first."
            else "$model runs on this phone. Try a short question, dictate a message or attach a text excerpt.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = setup) { Text(if (cloud) "Cloud setup" else "Local models") }
            OutlinedButton(onClick = health) { Text("Device health") }
        }
    }
}

@Composable internal fun ConfirmRemoval(title: String, body: String, accept: () -> Unit, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton(onClick = accept) { Text("Remove") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable internal fun ExcerptEditor(source: String, dismiss: () -> Unit, use: (String) -> Unit) {
    val pages = remember(source) {
        buildList<String> {
            var start = 0
            while (start < source.length) {
                var end = minOf(source.length, start + 800)
                if (end < source.length && source[end - 1].isHighSurrogate()) end--
                add(source.substring(start, end))
                start = end
            }
        }
    }
    var page by remember(source) { mutableStateOf(0) }
    var excerpt by remember(source, page) { mutableStateOf(pages[page]) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Choose an excerpt") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Only this excerpt will stay attached. Changing pages resets edits.")
                if (pages.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = page > 0, onClick = { page-- }) { Text("Previous") }
                    Text("${page + 1} / ${pages.size}")
                    TextButton(enabled = page < pages.lastIndex, onClick = { page++ }) { Text("Next") }
                }
                OutlinedTextField(excerpt, { if (it.length <= 12000) excerpt = it },
                    minLines = 3, maxLines = 7, label = { Text("Attached text") })
            }
        },
        confirmButton = { TextButton(enabled = excerpt.isNotBlank(), onClick = { use(excerpt) }) { Text("Use excerpt") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
