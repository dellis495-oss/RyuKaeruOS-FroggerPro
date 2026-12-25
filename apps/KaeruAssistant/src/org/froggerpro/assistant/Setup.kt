// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.froggerpro.assistant.core.ChatTemplate
import org.froggerpro.assistant.core.CloudConfig
import org.froggerpro.assistant.core.CloudPreset
import org.froggerpro.assistant.core.OpenAiProtocol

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

@Composable internal fun Setup(
    state: SetupState, page: String, selectPage: (String) -> Unit, backup: () -> Unit, restore: () -> Unit,
    activity: MainActivity, available: Boolean, activeSlot: ModelSlot,
    chooseSlot: (ModelSlot) -> Unit, importModel: () -> Unit, remove: () -> Unit,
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
    if (removeModel) ConfirmRemoval("Remove the 1.5B model?", "The original document and the built-in 0.5B model will stay available.",
        { removeModel = false; remove() }, { removeModel = false })
    if (removeCustomConfirm) ConfirmRemoval("Remove the custom GGUF?", "Deletes the imported copy from Assistant storage. Built-in 0.5B stays available.",
        { removeCustomConfirm = false; removeCustom() }, { removeCustomConfirm = false })
    if (eraseHistory) ConfirmRemoval("Erase saved history?", "Removes all saved chats from this device. Open chats remain in memory until closed.",
        { eraseHistory = false; changeHistory() }, { eraseHistory = false })
    SectionPicker(listOf("Models", "Cloud", "Privacy", "Backup"), page) { selectPage(it) }
    if (job != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(onClick = { job.cancel() }) { Text("Stop") }
    }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
    key(page) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (page) {
                "Privacy" -> {
                    Text("Privacy", style = MaterialTheme.typography.titleLarge)
                    Text("Lock uses strong biometrics or the phone credential. Returning from another app requires unlocking again.")
                    OutlinedButton(onClick = changeLock) { Text(if (locked) "Disable conversation lock" else "Enable conversation lock") }
                    Text("Encrypted history keeps the last 40 messages in each of six chats on this device. Turning it off clears the local copy. Provider records are separate.")
                    OutlinedButton(onClick = { if (save) eraseHistory = true else changeHistory() }) { Text(if (save) "Disable and erase history" else "Save encrypted history") }
                    Text("Reply notifications contain no message text. Enable the Glyph notification listener for light cues.")
                    OutlinedButton(onClick = changeCue) { Text(if (cue) "Disable reply cues" else "Enable reply cues") }
                    Text("Dictation uses Whisper+. Complete its model setup before first use. Read aloud requires an offline system voice.")
                    TextButton(onClick = {
                        val target = activity.packageManager.getLaunchIntentForPackage("org.woheller69.whisperplus")
                        if (target != null) activity.startActivity(target) else activity.notice("Whisper+ is unavailable")
                    }) { Text("Set up dictation") }
                }
                "Models" -> {
                    Text("Local models", style = MaterialTheme.typography.titleLarge)
                    FilterChip(
                        selected = activeSlot == ModelSlot.BUNDLED_05B,
                        onClick = { chooseSlot(ModelSlot.BUNDLED_05B) },
                        label = { Text("0.5B · Fast · Built in") },
                    )
                    if (available) {
                        FilterChip(
                            selected = activeSlot == ModelSlot.PINNED_15B,
                            onClick = { chooseSlot(ModelSlot.PINNED_15B) },
                            label = { Text("1.5B · Verified Qwen2.5") },
                        )
                        TextButton(onClick = { removeModel = true }) { Text("Remove 1.5B · Free 1.12 GB") }
                    } else {
                        Text("Optional Qwen2.5 1.5B Instruct Q4_K_M · 1.12 GB. Only the verified release is accepted.")
                        OutlinedButton(onClick = importModel) { Text("Import 1.5B GGUF") }
                    }
                    HorizontalDivider()
                    Text("Custom GGUF slot", style = MaterialTheme.typography.titleMedium)
                    if (customInfo != null) {
                        val mb = customInfo.sizeBytes / (1024L * 1024L)
                        FilterChip(
                            selected = activeSlot == ModelSlot.CUSTOM_GGUF,
                            onClick = { chooseSlot(ModelSlot.CUSTOM_GGUF) },
                            label = { Text("Custom · ${customInfo.name.take(28)} (${mb} MB)") },
                        )
                        if (customInfo.sha256Short.isNotEmpty()) {
                            Text("SHA-256: ${customInfo.sha256Short}…", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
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
                            OutlinedButton(onClick = importCustom) { Text("Replace custom GGUF") }
                            TextButton(onClick = { removeCustomConfirm = true }) { Text("Remove custom") }
                        }
                    } else {
                        Text("Import any local Qwen, Llama 3, or Gemma GGUF (16 MB–4 GB). Header & SHA-256 are verified offline on import.")
                        OutlinedButton(onClick = importCustom) { Text("Import Custom GGUF") }
                    }
                    HorizontalDivider()
                    Text("All local models run on the phone CPU via llama.cpp. No network, root access, or sign-in is needed.")
                    OutlinedButton(enabled = job == null, onClick = {
                        state.runSetup { OfflineModel.check() }
                    }) { Text("Check bundled model") }
                    GgufInspectorCard(availableLarge = available, availableCustom = customInfo != null)
                }
                "Cloud" -> {
                    Text("OpenAI-Compatible API", style = MaterialTheme.typography.titleLarge)
                    Text("Connect directly over HTTPS to OpenAI, OpenRouter, Gemini, Mistral, Groq, or any OpenAI-compatible server (or local Ollama). No root or chroot is needed. API keys are encrypted with Android Keystore and never backed up.")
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
                    OutlinedTextField(
                        value = cloudConfig.model,
                        onValueChange = { updateCloudConfig(cloudConfig.copy(model = it.take(120))) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Model ID") },
                        placeholder = { Text(cloudConfig.preset.defaultModel.ifEmpty { "e.g. gpt-4o-mini" }) },
                    )
                    if (state.discoveredModels.isNotEmpty()) {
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
                    HorizontalDivider()
                    Text(
                        if (hasApiKey) "API key: Saved (encrypted)" else if (cloudConfig.preset.requiresApiKey) "API key: Required" else "API key: Optional",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it.take(512) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(if (hasApiKey) "Replace API key" else "API key") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        }) { Text("Test connection") }
                    }
                }
                "Backup" -> {
                    Text("Encrypted backups", style = MaterialTheme.typography.titleLarge)
                    Text("Choose a file first. After returning, unlock Assistant if prompted and enter the backup password.")
                    Button(onClick = backup) { Text("Create backup") }
                    OutlinedButton(onClick = restore) { Text("Open backup") }
                }
            }
            if (activity !is FloatingAssistant) {
                TextButton(onClick = { activity.startActivity(Intent(activity, FloatingAssistant::class.java)) }) {
                    Text("Open compact window")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
