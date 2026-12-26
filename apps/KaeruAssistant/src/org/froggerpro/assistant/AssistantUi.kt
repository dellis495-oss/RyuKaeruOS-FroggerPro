// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens

@Composable
internal fun SectionPicker(
    names: List<String>,
    selected: String,
    enabled: Boolean = true,
    pick: (String) -> Unit,
) {
    val trackShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, trackShape)
            .horizontalScroll(rememberScrollState())
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        names.forEach { name ->
            val isSelected = selected == name
            val bg by animateColorAsState(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                label = "segBg",
            )
            val fg by animateColorAsState(
                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "segFg",
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .clickable(enabled = enabled) { pick(name) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                )
            }
        }
    }
}

@Composable
internal fun Welcome(
    cloud: Boolean,
    model: String,
    providerLabel: String,
    cloudHost: String,
    setup: () -> Unit,
    health: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (cloud) KaeruTokens.Cyan else KaeruTokens.Emerald
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = 0.16f),
                        colors.surfaceContainer,
                        colors.surfaceContainer,
                    ),
                ),
            )
            .border(1.dp, colors.outlineVariant, shape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (cloud) Icons.Filled.Cloud else Icons.Filled.SmartToy,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column {
                Text(
                    if (cloud) "CLOUD  /  ${providerLabel.uppercase()}" else "OFFLINE ON-DEVICE AI",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.9.sp,
                )
                Text(
                    if (cloud) "Ask $providerLabel" else "What can I help with?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            if (cloud) "Messages and approved attachments go to $cloudHost. Configure your API URL, model, and key in Setup first."
            else "$model runs locally on your phone with zero network access. Ask a question, dictate, or attach an excerpt.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(onClick = setup) {
                Icon(
                    if (cloud) Icons.Filled.Tune else Icons.Filled.Memory,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (cloud) "Cloud setup" else "Local models")
            }
            OutlinedButton(onClick = health) {
                Icon(
                    Icons.Filled.MonitorHeart,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Device health")
            }
        }
    }
}

@Composable
internal fun ConfirmRemoval(title: String, body: String, accept: () -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = accept) { Text("Remove") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
internal fun ExcerptEditor(source: String, dismiss: () -> Unit, use: (String) -> Unit) {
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
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Choose an excerpt") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Only this excerpt will stay attached. Changing pages resets edits.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pages.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = page > 0, onClick = { page-- }) { Text("Previous") }
                        Text("${page + 1} / ${pages.size}", style = MaterialTheme.typography.labelMedium)
                        TextButton(enabled = page < pages.lastIndex, onClick = { page++ }) { Text("Next") }
                    }
                }
                OutlinedTextField(
                    excerpt,
                    { if (it.length <= 12000) excerpt = it },
                    minLines = 3,
                    maxLines = 7,
                    label = { Text("Attached text") },
                )
            }
        },
        confirmButton = { TextButton(enabled = excerpt.isNotBlank(), onClick = { use(excerpt) }) { Text("Use excerpt") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}
