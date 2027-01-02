// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.froggerpro.assistant.core.ChatTemplate
import org.froggerpro.assistant.core.CloudConfig
import org.froggerpro.assistant.core.CloudPreset
import org.froggerpro.assistant.core.OpenAiProtocol
import org.froggerpro.common.ActionTileRow
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

internal class SetupState(private val scope: CoroutineScope) {
    var result by mutableStateOf("")
    var job by mutableStateOf<Job?>(null)
    var discoveredModels by mutableStateOf<List<String>>(emptyList())
    fun runSetup(block: suspend () -> String) {
        if (job != null) return
        result = "Working…"
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                result = block()
            } catch (e: CancellationException) {
                result = "Stopped"
                throw e
            } catch (_: Exception) {
                result = "Setup check failed. Verify network and configuration."
            } finally {
                job = null
            }
        }
        job?.start()
    }
}

@Composable
private fun SwitchSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color = KaeruTokens.Emerald,
    onToggle: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun ModelSlotRow(
    title: String,
    subtitle: String,
    active: Boolean,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Memory,
            contentDescription = null,
            tint = if (active) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (active) StatusPill("ACTIVE", KaeruTokens.Emerald)
    }
}

@Composable
internal fun Setup(
    state: SetupState, page: String, selectPage: (String) -> Unit, backup: () -> Unit, restore: () -> Unit,
    activity: MainActivity, available: Boolean, activeSlot: ModelSlot,
    chooseSlot: (ModelSlot) -> Unit, importModel: () -> Unit, remove: () -> Unit,
    smallReady: Boolean, download: (PinnedModel) -> Unit,
    customInfo: CustomModelInfo?, importCustom: () -> Unit, removeCustom: () -> Unit,
    customTemplate: ChatTemplate, selectCustomTemplate: (ChatTemplate) -> Unit,
    cloudConfig: CloudConfig, updateCloudConfig: (CloudConfig) -> Unit,
    hasApiKey: Boolean, saveApiKey: (String) -> Boolean, clearApiKey: () -> Unit,
    locked: Boolean, changeLock: () -> Unit, save: Boolean, changeHistory: () -> Unit,
    cue: Boolean, changeCue: () -> Unit,
) {
    val job = state.job
    val result = state.result
    var removeModel by remember { mutableStateOf(false) }
    var removeCustomConfirm by remember { mutableStateOf(false) }
    var eraseHistory by remember { mutableStateOf(false) }
    var apiKeyDraft by remember { mutableStateOf("") }
    if (removeModel) ConfirmRemoval("Remove the 1.5B model?", "You can download or import it again.",
        { removeModel = false; remove() }, { removeModel = false })
    if (removeCustomConfirm) ConfirmRemoval("Remove the custom GGUF?", "Deletes the imported copy from Crybaby storage. The original file is not touched.",
        { removeCustomConfirm = false; removeCustom() }, { removeCustomConfirm = false })
    if (eraseHistory) ConfirmRemoval("Erase saved history?", "Removes all saved chats from this device. Open chats remain in memory until closed.",
        { eraseHistory = false; changeHistory() }, { eraseHistory = false })

    SectionPicker(listOf("Models", "Cloud", "Privacy", "Backup"), page) { selectPage(it) }
    if (job != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(onClick = { job.cancel() }) { Text("Stop") }
    }
    if (result.isNotEmpty()) {
        KaeruCard(accent = KaeruTokens.Cyan) {
            Text(result, style = MaterialTheme.typography.bodySmall)
        }
    }
    key(page) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (page) {
                "Privacy" -> {
                    KaeruCard {
                        SectionHeader("Protection & history", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        SwitchSettingRow(
                            icon = Icons.Filled.Lock,
                            title = "Conversation lock",
                            subtitle = "Require strong biometrics or screen lock when returning to Crybaby",
                            checked = locked,
                            accent = KaeruTokens.Emerald,
                            onToggle = changeLock,
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        SwitchSettingRow(
                            icon = Icons.Filled.History,
                            title = "Encrypted chat history",
                            subtitle = "Keep the last 40 messages across 6 local chats (off erases saved history). Provider records are separate.",
                            checked = save,
                            accent = KaeruTokens.Cyan,
                            onToggle = { if (save) eraseHistory = true else changeHistory() },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        SwitchSettingRow(
                            icon = Icons.Filled.Notifications,
                            title = "Reply notification cues",
                            subtitle = "Silent notification with no message text; pairs with Glyph lights",
                            checked = cue,
                            accent = KaeruTokens.Violet,
                            onToggle = changeCue,
                        )
                    }
                    KaeruCard {
                        SectionHeader("Offline voice", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.Mic,
                            title = "Set up offline dictation",
                            subtitle = "Configure Whisper+ local speech model. Read aloud requires an offline system voice.",
                            accent = KaeruTokens.Cyan,
                            onClick = {
                                val target = activity.packageManager.getLaunchIntentForPackage("org.woheller69.whisperplus")
                                if (target != null) activity.startActivity(target) else activity.notice("Whisper+ is unavailable")
                            },
                        )
                    }
                }
                "Models" -> {
                    KaeruCard {
                        SectionHeader("On-device models", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(8.dp))
                        if (smallReady) {
                            ModelSlotRow(
                                title = "Qwen2.5 0.5B",
                                subtitle = if (activity.standalone) "Fast · Verified Q4_K_M" else "Fast · Built into ROM · Zero network",
                                active = activeSlot == ModelSlot.BUNDLED_05B,
                                onSelect = { chooseSlot(ModelSlot.BUNDLED_05B) },
                            )
                        } else {
                            Text(
                                "A model is downloaded once from Qwen's page on huggingface.co and checked. After that, chat needs no network. The 0.5B answers fast; the 1.5B answers better.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            FilledTonalButton(onClick = { download(PinnedModel.SMALL) }) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download 0.5B · 491 MB")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (available) {
                            ModelSlotRow(
                                title = "Qwen2.5 1.5B",
                                subtitle = "Verified Q4_K_M · Higher quality",
                                active = activeSlot == ModelSlot.PINNED_15B,
                                onSelect = { chooseSlot(ModelSlot.PINNED_15B) },
                            )
                            TextButton(onClick = { removeModel = true }) { Text("Remove 1.5B · Free 1.12 GB") }
                        } else {
                            Text(
                                "Optional Qwen2.5 1.5B Instruct Q4_K_M (1.12 GB). Only the verified release hash is accepted.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            FilledTonalButton(onClick = { download(PinnedModel.LARGE) }) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download 1.5B · 1.12 GB")
                            }
                            TextButton(onClick = importModel) { Text("Import a 1.5B file instead") }
                        }
                    }
                    KaeruCard {
                        SectionHeader("Custom GGUF slot", accent = KaeruTokens.Violet)
                        Spacer(Modifier.height(8.dp))
                        if (customInfo != null) {
                            val mb = customInfo.sizeBytes / (1024L * 1024L)
                            ModelSlotRow(
                                title = customInfo.name.take(28),
                                subtitle = "$mb MB · ${customInfo.template.label}",
                                active = activeSlot == ModelSlot.CUSTOM_GGUF,
                                onSelect = { chooseSlot(ModelSlot.CUSTOM_GGUF) },
                            )
                            if (customInfo.sha256Short.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "SHA-256: ${customInfo.sha256Short}…",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Prompt chat template", style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChatTemplate.entries.forEach { tpl ->
                                    FilterChip(
                                        selected = customTemplate == tpl,
                                        onClick = { selectCustomTemplate(tpl) },
                                        label = { Text("${tpl.label} (${tpl.families})") },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = importCustom) { Text("Replace GGUF") }
                                TextButton(onClick = { removeCustomConfirm = true }) { Text("Remove") }
                            }
                        } else {
                            Text(
                                "Import any local Qwen, Llama 3, or Gemma GGUF (16 MB–4 GB). Header and SHA-256 are verified offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(onClick = importCustom) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import Custom GGUF")
                            }
                        }
                    }
                    KaeruCard {
                        SectionHeader("Runtime verification", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "All local models run on-device via llama.cpp. Chatting with them needs no network, root, or sign-in.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            enabled = job == null,
                            onClick = { state.runSetup { OfflineModel.check(activity) } },
                        ) {
                            Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Check the model")
                        }
                    }
                    GgufInspectorCard(availableLarge = available, availableCustom = customInfo != null)
                    SuiteReportBridgeCard()
                }
                "Cloud" -> {
                    KaeruCard {
                        SectionHeader("OpenAI-Compatible API", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Connect directly over HTTPS to OpenAI, OpenRouter, Gemini, Mistral, Groq, or any OpenAI-compatible server (or local Ollama). No root or chroot is needed. API keys are encrypted with Android Keystore and never backed up.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Provider preset", style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CloudPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = cloudConfig.preset == preset,
                                    onClick = {
                                        state.discoveredModels = emptyList()
                                        updateCloudConfig(
                                            CloudConfig(
                                                preset = preset,
                                                baseUrl = if (preset == CloudPreset.CUSTOM) cloudConfig.baseUrl else preset.defaultBaseUrl,
                                                model = if (preset == CloudPreset.CUSTOM) cloudConfig.model else preset.defaultModel,
                                            )
                                        )
                                    },
                                    label = { Text(preset.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val urlError = remember(cloudConfig.baseUrl, cloudConfig.preset) {
                            OpenAiProtocol.validateEndpointUrl(cloudConfig.effectiveBaseUrl)
                        }
                        OutlinedTextField(
                            value = cloudConfig.baseUrl,
                            onValueChange = { updateCloudConfig(cloudConfig.copy(baseUrl = it.take(300))) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("API Base URL") },
                            placeholder = { Text(cloudConfig.preset.defaultBaseUrl.ifEmpty { "https://example.com/v1" }) },
                            isError = cloudConfig.baseUrl.isNotBlank() && urlError != null,
                        )
                        if (cloudConfig.baseUrl.isNotBlank() && urlError != null) {
                            Text(urlError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = cloudConfig.model,
                            onValueChange = { updateCloudConfig(cloudConfig.copy(model = it.take(120))) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Model ID") },
                            placeholder = { Text(cloudConfig.preset.defaultModel.ifEmpty { "e.g. gpt-4o-mini" }) },
                        )
                        if (state.discoveredModels.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("Available models", style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                state.discoveredModels.take(30).forEach { m ->
                                    FilterChip(
                                        selected = cloudConfig.effectiveModel == m,
                                        onClick = { updateCloudConfig(cloudConfig.copy(model = m)) },
                                        label = { Text(m) },
                                    )
                                }
                            }
                        }
                    }
                    KaeruCard {
                        SectionHeader(
                            title = "API credentials",
                            accent = KaeruTokens.Violet,
                            trailing = {
                                StatusPill(
                                    if (hasApiKey) "SAVED" else if (cloudConfig.preset.requiresApiKey) "REQUIRED" else "OPTIONAL",
                                    if (hasApiKey) KaeruTokens.Emerald else if (cloudConfig.preset.requiresApiKey) KaeruTokens.Amber else KaeruTokens.Cyan,
                                )
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it.take(512) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            label = { Text(if (hasApiKey) "Replace API key" else "API key") },
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = apiKeyDraft.isNotBlank() && job == null,
                                onClick = {
                                    if (saveApiKey(apiKeyDraft.trim())) {
                                        apiKeyDraft = ""
                                        state.result = "API key encrypted and saved."
                                    } else {
                                        state.result = "Could not encrypt API key with Android Keystore."
                                    }
                                },
                            ) { Text("Save key") }
                            if (hasApiKey) {
                                TextButton(enabled = job == null, onClick = {
                                    clearApiKey()
                                    state.result = "Saved API key cleared."
                                }) { Text("Clear key") }
                            }
                            OutlinedButton(enabled = job == null, onClick = {
                                state.runSetup {
                                    val res = ChatEngine.testConnection(activity, cloudConfig)
                                    if (res.models.isNotEmpty()) state.discoveredModels = res.models
                                    res.message
                                }
                            }) {
                                Icon(Icons.Filled.Cloud, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Test connection")
                            }
                        }
                    }
                }
                "Backup" -> {
                    KaeruCard {
                        SectionHeader("Encrypted backups", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Export or restore password-encrypted Crybaby chats, model preferences, and allowlisted ROM settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        ActionTileRow(
                            icon = Icons.Filled.Backup,
                            title = "Create encrypted backup",
                            subtitle = "Save chats and settings to a .kau archive",
                            accent = KaeruTokens.Emerald,
                            onClick = backup,
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Restore,
                            title = "Restore from backup",
                            subtitle = "Decrypt and import a saved .kau archive",
                            accent = KaeruTokens.Cyan,
                            onClick = restore,
                        )
                    }
                }
            }
            if (activity !is FloatingAssistant) {
                KaeruCard {
                    ActionTileRow(
                        icon = Icons.Filled.OpenInNew,
                        title = "Open compact floating window",
                        subtitle = "Launch Crybaby in a quick overlay card",
                        accent = KaeruTokens.Violet,
                        onClick = { activity.startActivity(Intent(activity, FloatingAssistant::class.java)) },
                    )
                }
            }
        }
    }
}
