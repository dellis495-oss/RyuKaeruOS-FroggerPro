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
    activity: MainActivity, available: Boolean, large: Boolean,
    choose: (Boolean) -> Unit, importModel: () -> Unit, remove: () -> Unit, model: String, select: (String) -> Unit,
    locked: Boolean, changeLock: () -> Unit, save: Boolean, changeHistory: () -> Unit,
    cue: Boolean, changeCue: () -> Unit,
) {
    val job = state.job
    val result = state.result
    var removeModel by remember { mutableStateOf(false) }
    var eraseHistory by remember { mutableStateOf(false) }
    if (removeModel) ConfirmRemoval("Remove the 1.5B model?", "The original document and the built-in 0.5B model will stay available.",
        { removeModel = false; remove() }, { removeModel = false })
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
                    FilterChip(selected = !large, onClick = { choose(false) }, label = { Text("0.5B · Fast · Built in") })
                    if (available) {
                        FilterChip(selected = large, onClick = { choose(true) }, label = { Text("1.5B · Higher capacity") })
                        TextButton(onClick = { removeModel = true }) { Text("Remove 1.5B · Free 1.12 GB") }
                    } else {
                        Text("Optional Qwen2.5 1.5B Instruct Q4_K_M · 1.12 GB. Only the verified release is accepted.")
                        OutlinedButton(onClick = importModel) { Text("Import 1.5B GGUF") }
                    }
                    Text("Qwen2.5 0.5B runs on the phone CPU. No network, root access or sign-in is needed. Short, specific questions work best.")
                    OutlinedButton(enabled = job == null, onClick = {
                        state.runSetup { OfflineModel.check() }
                    }) { Text("Check bundled model") }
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
