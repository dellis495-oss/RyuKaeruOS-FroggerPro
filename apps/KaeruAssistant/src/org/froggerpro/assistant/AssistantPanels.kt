// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Top-level Compose panels for local inference tuning, prompt workflow library, and GGUF inspection.
package org.froggerpro.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch
import org.froggerpro.assistant.core.AssistantPersona
import org.froggerpro.assistant.core.ContextTurnsPreset
import org.froggerpro.assistant.core.GgufMetadata
import org.froggerpro.assistant.core.InferenceConfig
import org.froggerpro.assistant.core.OfflineToolCall
import org.froggerpro.assistant.core.OfflineToolResult
import org.froggerpro.assistant.core.OfflineTools
import org.froggerpro.assistant.core.PromptCategory
import org.froggerpro.assistant.core.PromptLibrary
import org.froggerpro.assistant.core.ReplyLengthPreset
import org.froggerpro.assistant.core.SamplingPreset
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import java.util.Locale

@Composable
private fun DialogIconHeader(icon: ImageVector, title: String, subtitle: String, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun obsidianChipColors(accent: Color) = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedContainerColor = accent.copy(alpha = 0.18f),
    selectedLabelColor = accent,
)

@Composable
internal fun LocalInferenceDialog(
    config: InferenceConfig,
    onChange: (InferenceConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        title = {
            DialogIconHeader(
                icon = Icons.Filled.Tune,
                title = "Local Inference Tuning",
                subtitle = "On-device llama.cpp session parameters",
                accent = KaeruTokens.Emerald,
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SectionHeader("Persona & system prompt", accent = KaeruTokens.Emerald)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in AssistantPersona.entries) {
                        FilterChip(
                            selected = config.persona == p,
                            onClick = { onChange(config.copy(persona = p)) },
                            colors = obsidianChipColors(KaeruTokens.Emerald),
                            label = { Text(p.label, fontSize = 14.sp) },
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
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    ) {
                        Text(
                            config.persona.systemPrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                SectionHeader("Sampling temperature", accent = KaeruTokens.Cyan)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in SamplingPreset.entries) {
                        FilterChip(
                            selected = config.sampling == s,
                            onClick = { onChange(config.copy(sampling = s)) },
                            colors = obsidianChipColors(KaeruTokens.Cyan),
                            label = { Text(s.label, fontSize = 14.sp) },
                        )
                    }
                }

                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                SectionHeader("Max reply length", accent = KaeruTokens.Amber)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (l in ReplyLengthPreset.entries) {
                        FilterChip(
                            selected = config.replyLength == l,
                            onClick = { onChange(config.copy(replyLength = l)) },
                            colors = obsidianChipColors(KaeruTokens.Amber),
                            label = { Text(l.label, fontSize = 14.sp) },
                        )
                    }
                }
                Text(
                    "Auto follows your Power profile. Severe battery/thermal caps always take priority.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                SectionHeader("Context memory window", accent = KaeruTokens.Violet)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in ContextTurnsPreset.entries) {
                        FilterChip(
                            selected = config.contextTurns == t,
                            onClick = { onChange(config.copy(contextTurns = t)) },
                            colors = obsidianChipColors(KaeruTokens.Violet),
                            label = { Text(t.label, fontSize = 14.sp) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss) { Text("Done") }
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
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        title = {
            DialogIconHeader(
                icon = Icons.Filled.AutoAwesome,
                title = "Prompt Workflows",
                subtitle = "${items.size} offline preset${if (items.size == 1) "" else "s"}",
                accent = KaeruTokens.Cyan,
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(64) },
                    label = { Text("Filter workflows") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = category == null,
                        onClick = { category = null },
                        colors = obsidianChipColors(KaeruTokens.Emerald),
                        label = { Text("All", fontSize = 14.sp) },
                    )
                    for (c in PromptCategory.entries) {
                        FilterChip(
                            selected = category == c,
                            onClick = { category = if (category == c) null else c },
                            colors = obsidianChipColors(KaeruTokens.Cyan),
                            label = { Text(c.label, fontSize = 14.sp) },
                        )
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (items.isEmpty()) {
                        Text(
                            "No matching workflows.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    for (item in items) {
                        val shape = RoundedCornerShape(12.dp)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(BorderStroke(1.dp, KaeruTokens.BorderSubtle), shape)
                                .clickable(role = Role.Button) {
                                    onPick(item.prompt)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    item.title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill(item.category.label.uppercase(Locale.US), KaeruTokens.Cyan)
                            }
                            Text(
                                item.prompt.trim(),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GgufModelMetaCard(label: String, meta: GgufMetadata, accent: Color) {
    val sizeText = if (meta.fileSizeBytes > 0L) {
        val mb = meta.fileSizeBytes / (1024.0 * 1024.0)
        if (mb >= 1024.0) String.format(Locale.US, "%.2f GiB", mb / 1024.0)
        else String.format(Locale.US, "%.0f MiB", mb)
    } else null
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = accent)
                meta.modelName?.let {
                    Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            StatusPill("GGUF v${meta.version}", accent)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            meta.architecture?.let { StatusPill(it.uppercase(Locale.US), KaeruTokens.Cyan) }
            meta.quantization?.let { StatusPill(it, KaeruTokens.Violet) }
            sizeText?.let { StatusPill(it, KaeruTokens.Emerald) }
            meta.contextLength?.let { StatusPill("CTX $it", KaeruTokens.Amber) }
        }
        HorizontalDivider(color = KaeruTokens.BorderSubtle)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) {
                KvRow("Tensors", "${meta.tensorCount}")
            }
            meta.blockCount?.let {
                Box(Modifier.weight(1f)) { KvRow("Layers", "$it") }
            }
            meta.embeddingLength?.let {
                Box(Modifier.weight(1f)) { KvRow("Embedding", "$it") }
            }
        }
    }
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
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("GGUF header inspector", accent = KaeruTokens.Cyan)
            Text(
                "Reads GGUF v2/v3 metadata headers locally (architecture, quantization, context length, tensor count) without loading weights.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(enabled = !inspecting, onClick = {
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
            }) {
                Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (inspecting) "Inspecting…" else "Inspect GGUF headers")
            }
            smallMeta?.let { GgufModelMetaCard("Qwen 0.5B", it, KaeruTokens.Emerald) }
            largeMeta?.let { GgufModelMetaCard("Qwen 1.5B", it, KaeruTokens.Cyan) }
            customMeta?.let { GgufModelMetaCard("Custom GGUF", it, KaeruTokens.Amber) }
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * Offline Suite-Wide Report Bridge card: paste any KaeruRecon, KaeruPrivacyAudit, KaeruOSINT,
 * or RyuHeart JSON/text report to redact PII/secrets and copy a structured local-GGUF prompt.
 */
@Composable
internal fun SuiteReportBridgeCard() {
    val ctx = LocalContext.current
    var rawReport by remember { mutableStateOf("") }
    var parsed by remember { mutableStateOf<org.froggerpro.assistant.core.ParsedSuiteReport?>(null) }

    KaeruCard(accent = KaeruTokens.Emerald) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Suite report bridge", accent = KaeruTokens.Emerald)
            Text(
                "Paste a JSON or text report from KaeruRecon, KaeruPrivacyAudit, KaeruOSINT, or RyuHeart to redact secrets/MACs/IPs and build a 1-tap prompt for offline GGUF models.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = rawReport,
                onValueChange = { rawReport = it.take(12_000) },
                label = { Text("Paste report JSON or text") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    enabled = rawReport.isNotBlank(),
                    onClick = {
                        val p = org.froggerpro.assistant.core.SuiteReportBridge.parse(rawReport)
                        parsed = p
                        val prompt = org.froggerpro.assistant.core.SuiteReportBridge.buildPrompt(p)
                        org.froggerpro.common.copyText(ctx, "Redacted Suite Prompt", prompt)
                        android.widget.Toast.makeText(ctx, "Redacted ${p.source.label} prompt copied", android.widget.Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("Redact & copy prompt")
                }
                if (rawReport.isNotBlank()) {
                    TextButton(onClick = { rawReport = ""; parsed = null }) { Text("Clear") }
                }
            }
            parsed?.let { rep ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(rep.source.label.uppercase(Locale.US), KaeruTokens.Cyan)
                    StatusPill("${rep.findingCount} ITEMS", KaeruTokens.Emerald)
                    if (rep.highSeverityCount > 0) {
                        StatusPill("${rep.highSeverityCount} FLAGGED", KaeruTokens.Amber)
                    }
                }
            }
        }
    }
}

private enum class OfflineToolSpec(val id: String, val label: String, val summary: String) {
    RYU_HEALTH("ryu_health", "Health", "Summarize local battery, thermal, RAM, storage, and display status."),
    RECON_DIFF("recon_diff", "Recon Diff", "Compare two recon snapshots for added and removed entries."),
    NET_EXPLAIN("net_explain", "Net Explain", "Offline reference for ports, protocols, and IPv4 CIDRs."),
    VOICE_TO_NOTES("voice_to_notes", "Voice Notes", "Turn a transcript into Markdown notes and action items."),
    IR_RUNBOOK("ir_runbook", "IR Runbook", "Offline containment, preservation, and recovery playbooks."),
}

/**
 * Sandboxed offline quick-tools dialog backed by [OfflineToolsBridge].
 * Requires zero API key and zero network access; outputs are redacted via ReportRedactor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OfflineToolsDialog(
    onInsert: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(OfflineToolSpec.RYU_HEALTH) }
    var baseline by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var incident by remember { mutableStateOf(OfflineTools.IR_RUNBOOK_KEYS.first()) }
    var transcript by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<OfflineToolResult?>(null) }

    fun runSelected() {
        val args = when (selected) {
            OfflineToolSpec.RYU_HEALTH -> emptyMap()
            OfflineToolSpec.RECON_DIFF -> mapOf("baseline" to baseline, "current" to current)
            OfflineToolSpec.NET_EXPLAIN -> mapOf("topic" to topic)
            OfflineToolSpec.VOICE_TO_NOTES -> mapOf("transcript" to transcript)
            OfflineToolSpec.IR_RUNBOOK -> mapOf("incident" to incident)
        }
        val call = OfflineToolCall(selected.id, args)
        running = true
        scope.launch {
            try {
                result = OfflineToolsBridge.execute(ctx, call)
            } finally {
                running = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        title = {
            DialogIconHeader(
                icon = Icons.Filled.Build,
                title = "Offline Tools",
                subtitle = "Zero API key · Zero network · Redacted output",
                accent = KaeruTokens.Emerald,
            )
        },
        text = {
            val view = LocalView.current
            SideEffect {
                var p = view.parent
                while (p != null) {
                    if (p is DialogWindowProvider) {
                        KaeruWindow.hardenWindow(p.window)
                        break
                    }
                    p = p.parent
                }
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tool in OfflineToolSpec.entries) {
                        FilterChip(
                            selected = selected == tool,
                            onClick = {
                                selected = tool
                                result = null
                            },
                            colors = obsidianChipColors(KaeruTokens.Emerald),
                            label = { Text(tool.label, fontSize = 14.sp) },
                        )
                    }
                }
                Text(
                    selected.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (selected) {
                    OfflineToolSpec.RYU_HEALTH -> {
                        Text(
                            "Reads your device's live health snapshot locally with no network call.",
                            fontSize = 12.sp,
                            color = KaeruTokens.Cyan,
                        )
                    }
                    OfflineToolSpec.RECON_DIFF -> {
                        OutlinedTextField(
                            value = baseline,
                            onValueChange = { baseline = it.take(OfflineTools.MAX_INPUT_CHARS) },
                            label = { Text("Baseline snapshot") },
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = current,
                            onValueChange = { current = it.take(OfflineTools.MAX_INPUT_CHARS) },
                            label = { Text("Current snapshot") },
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OfflineToolSpec.NET_EXPLAIN -> {
                        OutlinedTextField(
                            value = topic,
                            onValueChange = { topic = it.take(128) },
                            label = { Text("Port, protocol, or IPv4 CIDR") },
                            placeholder = { Text("443, wireguard, 192.168.1.0/24") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf("443", "22", "9050", "wireguard", "192.168.1.0/24").forEach { sample ->
                                FilterChip(
                                    selected = topic.trim().equals(sample, ignoreCase = true),
                                    onClick = { topic = sample },
                                    colors = obsidianChipColors(KaeruTokens.Cyan),
                                    label = { Text(sample, fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
                                )
                            }
                        }
                    }
                    OfflineToolSpec.VOICE_TO_NOTES -> {
                        OutlinedTextField(
                            value = transcript,
                            onValueChange = { transcript = it.take(OfflineTools.MAX_INPUT_CHARS) },
                            label = { Text("Transcript or field notes") },
                            minLines = 4,
                            maxLines = 7,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OfflineToolSpec.IR_RUNBOOK -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OfflineTools.IR_RUNBOOK_KEYS.forEach { key ->
                                FilterChip(
                                    selected = incident == key,
                                    onClick = { incident = key },
                                    colors = obsidianChipColors(KaeruTokens.Amber),
                                    label = { Text(key, fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(enabled = !running, onClick = ::runSelected) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (running) "Running…" else "Run tool")
                    }
                    TextButton(
                        enabled = !running,
                        onClick = {
                            result = null
                            when (selected) {
                                OfflineToolSpec.RECON_DIFF -> { baseline = ""; current = "" }
                                OfflineToolSpec.NET_EXPLAIN -> topic = ""
                                OfflineToolSpec.VOICE_TO_NOTES -> transcript = ""
                                OfflineToolSpec.RYU_HEALTH, OfflineToolSpec.IR_RUNBOOK -> Unit
                            }
                        },
                    ) { Text("Clear") }
                }
                result?.let { res ->
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp, if (res.ok) KaeruTokens.Emerald.copy(alpha = 0.4f) else MaterialTheme.colorScheme.error, shape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusPill(res.tool.uppercase(Locale.US), KaeruTokens.Cyan)
                            StatusPill(if (res.ok) "OK" else "ERROR", if (res.ok) KaeruTokens.Emerald else KaeruTokens.Crimson)
                        }
                        RichReply(res.output)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalButton(
                                enabled = res.ok && res.output.isNotBlank(),
                                onClick = {
                                    onInsert(res.output)
                                    onDismiss()
                                },
                            ) { Text("Insert into chat") }
                            TextButton(
                                enabled = res.output.isNotBlank(),
                                onClick = {
                                    org.froggerpro.common.copyText(ctx, "Offline tool output", res.output)
                                    android.widget.Toast.makeText(ctx, "Copied redacted output", android.widget.Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
