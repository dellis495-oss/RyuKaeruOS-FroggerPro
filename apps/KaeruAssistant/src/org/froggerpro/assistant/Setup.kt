// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.froggerpro.assistant.core.ChatTemplate

internal class SetupState(private val scope: CoroutineScope) {
    var result by mutableStateOf("")
    var job by mutableStateOf<Job?>(null)
    var link by mutableStateOf<String?>(null)
    fun runSetup(block: suspend () -> String) {
        if (job != null) return
        link = null
        result = "Working…"
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                result = block()
            } catch (e: CancellationException) {
                result = "Stopped"
                throw e
            } catch (_: Exception) {
                result = "Setup failed. Verify engine access."
            } finally {
                link = null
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
    model: String, select: (String) -> Unit,
    locked: Boolean, changeLock: () -> Unit, save: Boolean, changeHistory: () -> Unit,
    cue: Boolean, changeCue: () -> Unit,
) {
    val job = state.job
    val result = state.result
    var removeModel by remember { mutableStateOf(false) }
    var removeCustomConfirm by remember { mutableStateOf(false) }
    var eraseHistory by remember { mutableStateOf(false) }
    if (removeModel) ConfirmRemoval("Remove the 1.5B model?", "The original document and the built-in 0.5B model will stay available.",
        { removeModel = false; remove() }, { removeModel = false })
    if (removeCustomConfirm) ConfirmRemoval("Remove the custom GGUF?", "Deletes the imported copy from Assistant storage. Built-in 0.5B stays available.",
        { removeCustomConfirm = false; removeCustom() }, { removeCustomConfirm = false })
    if (eraseHistory) ConfirmRemoval("Erase saved history?", "Removes all saved chats from this device. Open chats remain in memory until closed.",
        { eraseHistory = false; changeHistory() }, { eraseHistory = false })
    SectionPicker(listOf("Models", "Cloud", "Privacy", "Backup"), page) { selectPage(it) }
    if (job != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(onClick = { job.cancel() }) { Text("Stop setup") }
    }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
    key(page) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (page) {
                "Privacy" -> {
                    Text("Privacy", style = MaterialTheme.typography.titleLarge)
                    Text("Lock uses strong biometrics or the phone credential. Returning from another app requires unlocking again.")
                    OutlinedButton(onClick = changeLock) { Text(if (locked) "Disable conversation lock" else "Enable conversation lock") }
                    Text("Encrypted history keeps the last 40 messages in each of six chats on this device. Turning it off clears the local copy. Provider and CLI records are separate.")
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
                    Text("Claude Code", style = MaterialTheme.typography.titleLarge)
                    Text("Setup requires KernelSU access and the BlackArch environment. Chat runs as the observer with tools disabled. Installation downloads software. Sign-in opens your browser.")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("default", "sonnet", "opus", "haiku").forEach { name ->
                            FilterChip(model == name, { select(name) }, { Text(name) })
                        }
                    }
                    Button(enabled = job == null, onClick = {
                        state.runSetup {
                            val script = withContext(Dispatchers.IO) {
                                activity.assets.open("kaeru-ai-setup.sh").bufferedReader().use { it.readText() }
                            }
                            ChatEngine.install(script)
                        }
                    }) { Text("Download and install Claude Code") }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(enabled = job == null, onClick = {
                            state.runSetup { ChatEngine.login { url -> activity.runOnUiThread { if (state.job != null) state.link = url } } }
                        }) { Text("Sign in") }
                        TextButton(enabled = job == null, onClick = { state.runSetup { ChatEngine.authStatus() } }) { Text("Check account") }
                    }
                    state.link?.let { url ->
                        Button(onClick = {
                            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                .onFailure { activity.notice("Open the manual login command in a terminal") }
                        }) { Text("Continue in browser") }
                    }
                    Text("Manual sign-in from a device terminal")
                    SelectionContainer { Text(ChatEngine.signInCommand, fontFamily = FontFamily.Monospace) }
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
