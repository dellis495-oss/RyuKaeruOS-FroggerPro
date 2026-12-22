// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Top-level Compose panels for local inference tuning, prompt workflow library, and GGUF inspection.
package org.froggerpro.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.froggerpro.assistant.core.AssistantPersona
import org.froggerpro.assistant.core.ContextTurnsPreset
import org.froggerpro.assistant.core.GgufMetadata
import org.froggerpro.assistant.core.InferenceConfig
import org.froggerpro.assistant.core.PromptCategory
import org.froggerpro.assistant.core.PromptLibrary
import org.froggerpro.assistant.core.ReplyLengthPreset
import org.froggerpro.assistant.core.SamplingPreset
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens

@Composable
internal fun LocalInferenceDialog(
    config: InferenceConfig,
    onChange: (InferenceConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Local Inference Tuning") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Persona & system prompt", style = MaterialTheme.typography.labelLarge, color = KaeruTokens.Cyan)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in AssistantPersona.entries) {
                        FilterChip(
                            selected = config.persona == p,
                            onClick = { onChange(config.copy(persona = p)) },
                            label = { Text(p.label) },
                        )
                    }
                }
                if (config.persona == AssistantPersona.CUSTOM) {
                    OutlinedTextField(
                        value = config.customSystemPrompt,
                        onValueChange = { onChange(config.copy(customSystemPrompt = it.take(420))) },
                        label = { Text("Custom system prompt (session only)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        config.persona.systemPrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()
                Text("Sampling temperature", style = MaterialTheme.typography.labelLarge, color = KaeruTokens.Cyan)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in SamplingPreset.entries) {
                        FilterChip(
                            selected = config.sampling == s,
                            onClick = { onChange(config.copy(sampling = s)) },
                            label = { Text(s.label) },
                        )
                    }
                }

                HorizontalDivider()
                Text("Max reply length", style = MaterialTheme.typography.labelLarge, color = KaeruTokens.Cyan)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (l in ReplyLengthPreset.entries) {
                        FilterChip(
                            selected = config.replyLength == l,
                            onClick = { onChange(config.copy(replyLength = l)) },
                            label = { Text(l.label) },
                        )
                    }
                }
                Text(
                    "Auto follows your Power profile. Severe battery/thermal caps always take priority.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()
                Text("Context memory window", style = MaterialTheme.typography.labelLarge, color = KaeruTokens.Cyan)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in ContextTurnsPreset.entries) {
                        FilterChip(
                            selected = config.contextTurns == t,
                            onClick = { onChange(config.copy(contextTurns = t)) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = { onChange(InferenceConfig()) }) { Text("Reset defaults") }
        },
    )
}

@Composable
internal fun PromptWorkflowDialog(
    hasAttachment: Boolean,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var category by remember { mutableStateOf<PromptCategory?>(null) }
    var query by remember { mutableStateOf("") }
    val items = remember(category, query, hasAttachment) {
        PromptLibrary.filter(category, query, hasAttachment)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prompt Workflows") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(64) },
                    label = { Text("Filter workflows") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = category == null,
                        onClick = { category = null },
                        label = { Text("All") },
                    )
                    for (c in PromptCategory.entries) {
                        FilterChip(
                            selected = category == c,
                            onClick = { category = if (category == c) null else c },
                            label = { Text(c.label) },
                        )
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (items.isEmpty()) {
                        Text("No matching workflows.", style = MaterialTheme.typography.bodySmall)
                    }
                    for (item in items) {
                        Column(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                onPick(item.prompt)
                                onDismiss()
                            }.padding(vertical = 8.dp),
                        ) {
                            Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                "${item.category.label} · ${item.prompt.trim()}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
internal fun GgufInspectorCard(availableLarge: Boolean, availableCustom: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var inspecting by remember { mutableStateOf(false) }
    var smallMeta by remember { mutableStateOf<GgufMetadata?>(null) }
    var largeMeta by remember { mutableStateOf<GgufMetadata?>(null) }
    var customMeta by remember { mutableStateOf<GgufMetadata?>(null) }
    var status by remember { mutableStateOf("") }

    KaeruCard(accent = KaeruTokens.Cyan) {
        Text("GGUF Header Inspector", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Reads GGUF v2/v3 metadata headers locally (architecture, quantization, context length, tensor count) without loading weights.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        OutlinedButton(enabled = !inspecting, onClick = {
            inspecting = true
            status = ""
            scope.launch {
                try {
                    smallMeta = OfflineModel.inspectModel(ctx, useLarge = false)
                    largeMeta = if (availableLarge) OfflineModel.inspectModel(ctx, useLarge = true) else null
                    customMeta = if (availableCustom) OfflineModel.inspectCustomModel(ctx) else null
                    if (smallMeta == null && largeMeta == null && customMeta == null) status = "No readable GGUF model header found."
                } finally {
                    inspecting = false
                }
            }
        }) { Text(if (inspecting) "Inspecting…" else "Inspect GGUF headers") }
        smallMeta?.let { m ->
            Spacer(Modifier.height(4.dp))
            Text("Built-in 0.5B", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Emerald)
            m.modelName?.let { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            Text(m.summaryLine(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        largeMeta?.let { m ->
            Spacer(Modifier.height(4.dp))
            Text("Imported 1.5B", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
            m.modelName?.let { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            Text(m.summaryLine(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        customMeta?.let { m ->
            Spacer(Modifier.height(4.dp))
            Text("Custom GGUF", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Amber)
            m.modelName?.let { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            Text(m.summaryLine(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
