// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.app.*
import android.content.*
import android.net.Uri
import android.os.CancellationSignal
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.froggerpro.assistant.core.AssistantPersona
import org.froggerpro.assistant.core.AssistantStats
import org.froggerpro.assistant.core.ChatTemplate
import org.froggerpro.assistant.core.CloudConfig
import org.froggerpro.assistant.core.CloudPreset
import org.froggerpro.assistant.core.ContextTurnsPreset
import org.froggerpro.assistant.core.InferenceConfig
import org.froggerpro.assistant.core.ReplyLengthPreset
import org.froggerpro.assistant.core.SamplingPreset
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow

open class MainActivity : ComponentActivity() {
    private var gated by mutableStateOf(true)
    private var opened by mutableStateOf(false)
    private var active by mutableStateOf(false)
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var pendingSpeech: String? = null
    private val prefs by lazy { getSharedPreferences("assistant", MODE_PRIVATE) }
    private var unlock: CancellationSignal? = null
    private var epoch = 0
    internal var incomingDraft by mutableStateOf<Pair<Long, String>?>(null)
    private var incomingSeq = 0L

    private fun consumeSharedIntent(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        if (i.type?.startsWith("text/") != true) return
        val text = runCatching { i.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()?.trim() ?: return
        if (text.isNotEmpty()) {
            // Bounded to stay comfortably inside Local model INPUT_LIMIT (3,450 UTF-8 bytes) and never auto-sent.
            incomingDraft = ++incomingSeq to text.take(3200)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeSharedIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        consumeSharedIntent(intent)
        gated = prefs.getBoolean("lock", false)
        opened = !gated
        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (opened) ChatScreen(this, prefs, active, gated)
                    if (gated) {
                        Column(Modifier.safeDrawingPadding().padding(24.dp)) {
                            org.froggerpro.common.HeroPanel("", "Crybaby",
                                "Unlock to continue with chat, models and device health.", art = org.froggerpro.common.HeroArt.DRAGON)
                            Button(onClick = {
                                val id = ++epoch
                                unlock?.cancel()
                                unlock = authenticate(false) { ok, message ->
                                    if (ok && active && id == epoch) {
                                        opened = true
                                        gated = false
                                    }
                                    else if (!ok && active) notice(message)
                                }
                            }) { Text("Unlock conversation") }
                        }
                    }
                }
            }
        }
        if (this is FloatingAssistant) {
            val bounds = windowManager.currentWindowMetrics.bounds
            window.setLayout((bounds.width() * 0.94).toInt(), (bounds.height() * 0.8).toInt())
        }
    }

    fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    fun runAuth(strongOnly: Boolean, cipher: javax.crypto.Cipher? = null, result: (Boolean, String) -> Unit) {
        val id = ++epoch
        unlock?.cancel()
        unlock = authenticate(strongOnly, cipher) { ok, message ->
            if (active && id == epoch) result(ok, message)
        }
    }

    fun stopSpeech() {
        pendingSpeech = null
        speech?.stop()
    }

    fun readAloud(text: String) {
        fun speakNow(utterance: String) {
            val engine = speech ?: return
            if (engine.voice?.isNetworkConnectionRequired != false) {
                notice("Choose an offline voice in system settings")
                return
            }
            val limit = TextToSpeech.getMaxSpeechInputLength()
            var start = 0
            while (start < utterance.length) {
                var end = minOf(start + limit, utterance.length)
                if (end < utterance.length) {
                    val space = utterance.lastIndexOf(' ', end - 1)
                    if (space > start + limit / 2) end = space + 1
                    if (utterance[end - 1].isHighSurrogate()) end--
                }
                val queue = if (start == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (engine.speak(utterance.substring(start, end), queue, null, "reply-$start") == TextToSpeech.ERROR) {
                    stopSpeech()
                    notice("Could not play this reply")
                    return
                }
                start = end
            }
        }
        if (speech == null) {
            pendingSpeech = text
            speech = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    speechReady = true
                    val queued = pendingSpeech
                    pendingSpeech = null
                    if (queued != null && active && !gated) speakNow(queued)
                } else {
                    speechReady = false
                    speech?.shutdown()
                    speech = null
                    pendingSpeech = null
                    notice("Offline speech unavailable")
                }
            }
        } else if (speechReady) {
            speakNow(text)
        } else {
            pendingSpeech = text
        }
    }

    override fun onStart() {
        super.onStart()
        if (prefs.getBoolean("lock", false)) gated = true
        active = true
    }
    override fun onStop() {
        active = false
        epoch++
        unlock?.cancel()
        stopSpeech()
        if (prefs.getBoolean("lock", false)) gated = true
        super.onStop()
    }
    override fun onDestroy() { speechReady = false; speech?.shutdown(); super.onDestroy() }
}

private enum class Mode { Local, Cloud, System }

@Composable private fun ChatScreen(activity: MainActivity, prefs: SharedPreferences, active: Boolean, gated: Boolean) {
    val scope = rememberCoroutineScope()
    val setupState = remember { SetupState(scope) }
    var setupPage by remember { mutableStateOf("Models") }
    var operation by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var mode by remember { mutableStateOf(Mode.Local) }
    val legacyModels = remember { setOf("default", "sonnet", "opus", "haiku") }
    var cloudConfig by remember {
        val preset = CloudPreset.fromId(prefs.getString("cloud_preset", null))
        val savedModel = prefs.getString("model", null)?.takeIf { it.isNotBlank() && it !in legacyModels }
        val savedUrl = prefs.getString("cloud_base_url", null)?.takeIf { it.isNotBlank() }
        mutableStateOf(
            CloudConfig(
                preset = preset,
                baseUrl = savedUrl ?: preset.defaultBaseUrl,
                model = savedModel ?: preset.defaultModel,
            )
        )
    }
    var hasApiKey by remember { mutableStateOf(CloudSecrets.hasKey(activity)) }
    fun updateCloudConfig(next: CloudConfig) {
        cloudConfig = next
        prefs.edit()
            .putString("cloud_preset", next.preset.id)
            .putString("cloud_base_url", next.baseUrl)
            .putString("model", next.effectiveModel)
            .apply()
    }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val threads = remember { mutableStateListOf<List<ChatMessage>>() }
    var drawer by remember { mutableStateOf(false) }
    var activeSlot by remember { mutableStateOf(ModelLibrary.selectedSlot(activity)) }
    var available by remember { mutableStateOf(ModelLibrary.installed(activity)) }
    var smallReady by remember { mutableStateOf(ModelLibrary.smallReady(activity)) }
    var customInfo by remember { mutableStateOf(ModelLibrary.customInfo(activity)) }
    var customTemplate by remember { mutableStateOf(customInfo?.template ?: ChatTemplate.CHATML) }
    val list = rememberLazyListState()
    var cloudConfirmed by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val localContext = remember { mutableStateListOf<Pair<String, String>>() }
    val cloudContext = remember { mutableStateListOf<Pair<String, String>>() }
    var partial by remember { mutableStateOf("") }
    var task by remember { mutableStateOf<Job?>(null) }
    var file by remember { mutableStateOf<Attachment?>(null) }
    var setup by remember { mutableStateOf(false) }
    var showTuning by remember { mutableStateOf(false) }
    var showWorkflows by remember { mutableStateOf(false) }
    var showOfflineTools by remember { mutableStateOf(false) }
    var inferenceConfig by remember {
        mutableStateOf(
            InferenceConfig(
                persona = AssistantPersona.fromId(prefs.getString("local_persona", null)),
                sampling = SamplingPreset.fromId(prefs.getString("local_sampling", null)),
                replyLength = ReplyLengthPreset.fromId(prefs.getString("local_length", null)),
                contextTurns = ContextTurnsPreset.fromId(prefs.getString("local_turns", null)),
            )
        )
    }
    var lastLocalTelemetry by remember { mutableStateOf("") }
    fun updateInferenceConfig(next: InferenceConfig) {
        inferenceConfig = next
        prefs.edit()
            .putString("local_persona", next.persona.id)
            .putString("local_sampling", next.sampling.id)
            .putString("local_length", next.replyLength.id)
            .putString("local_turns", next.contextTurns.id)
            .apply()
    }
    var previousMode by remember { mutableStateOf(Mode.Local) }
    val drafts = remember { mutableMapOf<Mode, Pair<String, Attachment?>>() }
    fun switchMode(next: Mode) {
        if (mode == next) return
        if (mode != Mode.System) {
            previousMode = mode
            drafts[mode] = draft to file
        }
        mode = next
        val saved = drafts.remove(next)
        draft = saved?.first.orEmpty()
        file = saved?.second
    }
    fun openSetup() {
        setupPage = if (mode == Mode.Cloud) "Cloud" else "Models"
        setup = true
    }
    LaunchedEffect(activity.incomingDraft, gated) {
        if (gated) return@LaunchedEffect
        val shared = activity.incomingDraft ?: return@LaunchedEffect
        activity.incomingDraft = null
        setup = false
        switchMode(Mode.Local)
        draft = shared.second
    }
    var save by remember { mutableStateOf(prefs.getBoolean("history", false)) }
    var loaded by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(prefs.getBoolean("lock", false)) }
    LaunchedEffect(active) {
        if (active) {
            locked = prefs.getBoolean("lock", false)
            save = prefs.getBoolean("history", false)
        }
    }
    var cue by remember { mutableStateOf(prefs.getBoolean("cue", false)) }
    var confirm by remember { mutableStateOf(false) }
    var generation by remember { mutableStateOf(0) }
    var historyVersion by remember { mutableStateOf(0) }
    val busy = task != null
    fun setFlag(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    fun rebuildContext() {
        localContext.clear()
        cloudContext.clear()
        for ((q, a) in messages.zipWithNext()) {
            if (q.author == "You · Local" && a.author == "Local model" && !a.isError &&
                !q.text.endsWith("[Attachment]")) localContext.add(q.text to a.text)
            if (q.author == "You · Cloud" && !a.author.startsWith("You") && a.author != "Local model" && !a.isError &&
                !q.text.endsWith("[Attachment]")) cloudContext.add(q.text to a.text)
        }
        val cap = inferenceConfig.contextTurns.turns
        while (localContext.size > cap) localContext.removeAt(0)
        while (cloudContext.size > cap) cloudContext.removeAt(0)
    }
    fun append(item: ChatMessage) {
        messages.add(item)
        while (messages.size > 40) messages.removeAt(0)
        historyVersion++
    }
    val history = remember { History.Window() }
    var persisted by remember { mutableStateOf(0) }
    var unsaved by remember { mutableStateOf(false) }
    LaunchedEffect(active, save, busy) {
        if (loaded && (!active || busy || !history.stale() || historyVersion != persisted)) return@LaunchedEffect
        if (save) {
            val restored = withContext(Dispatchers.IO) { runCatching { history.load(activity) } }
            restored.onSuccess {
                messages.clear()
                threads.clear()
                cloudConfirmed = false
                drawer = false
                messages.addAll(it.firstOrNull().orEmpty())
                threads.addAll(it.drop(1))
                rebuildContext()
                historyVersion++
                persisted = historyVersion
                unsaved = false
            }.onFailure {
                save = false
                setFlag("history", false)
                activity.notice("History could not be opened. Saving disabled.")
            }
        }
        loaded = true
    }
    LaunchedEffect(historyVersion, partial.isNotEmpty(), setup, mode, gated) {
        if (!gated && messages.isNotEmpty() && !setup && mode != Mode.System) {
            list.scrollToItem(messages.lastIndex + if (partial.isEmpty()) 0 else 1)
        }
    }
    LaunchedEffect(save, loaded, historyVersion, busy) {
        if (save && loaded && !busy && historyVersion != persisted) {
            val version = historyVersion
            val snapshot = listOf(messages.toList()) + threads.toList()
            withContext(Dispatchers.IO) { runCatching { history.persist(activity, snapshot) } }
                .onSuccess { persisted = version; unsaved = false }
                .onFailure { unsaved = true }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        cue = it
        setFlag("cue", it)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val result = it.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (it.resultCode == Activity.RESULT_OK && result != null) draft = (draft + " " + result).trim().take(8000)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            task = scope.launch {
                try {
                    withContext(Dispatchers.IO) { runCatching { loadAttachment(activity, uri) } }
                        .onSuccess { if (mode == Mode.Local && it.image != null) activity.notice("Local chat accepts text only") else file = it }
                        .onFailure { activity.notice("Choose a supported image or up to 12,000 characters of text") }
                } finally { task = null }
            }
        }
    }
    var editing by remember(file) { mutableStateOf(false) }
    val prompt = remember(draft, file) {
        draft.trim() + (file?.text?.takeIf { it.isNotEmpty() }?.let { "\n\nAttached document\n$it" } ?: "")
    }
    val bytes = remember(prompt, mode) { if (mode == Mode.Local) OfflineModel.requestBytes(prompt) else 0 }
    val fits = bytes <= OfflineModel.INPUT_LIMIT
    fun send() {
        val attachment = file
        val question = draft.trim()
        if (!fits || !active || gated || busy || question.isBlank() || mode == Mode.System) return
        val cloud = mode == Mode.Cloud
        val activeCloud = cloudConfig
        val chosen = activeCloud.effectiveModel
        val id = ++generation
        draft = ""
        file = null
        append(ChatMessage(if (cloud) "You · Cloud" else "You · Local", question + if (attachment == null) "" else "\n[Attachment]"))
        task = scope.launch(start = CoroutineStart.LAZY) {
            val streamBuf = StringBuilder()
            val streamLock = Any()
            var streamDirty = false
            val flusher = launch {
                while (true) {
                    delay(65)
                    val snap = synchronized(streamLock) {
                        if (!streamDirty) null else {
                            streamDirty = false
                            streamBuf.toString()
                        }
                    }
                    if (snap != null && generation == id) partial = snap
                }
            }
            try {
                val update: (String) -> Unit = { delta ->
                    synchronized(streamLock) {
                        val remaining = 32000 - streamBuf.length
                        if (remaining > 0) {
                            streamBuf.append(delta.take(remaining))
                            streamDirty = true
                        }
                    }
                }
                val reply = if (cloud) ChatEngine.send(
                    ctx = activity,
                    config = activeCloud,
                    systemPrompt = inferenceConfig.resolveSystemPrompt(),
                    history = cloudContext.toList(),
                    prompt = prompt,
                    image = attachment?.image,
                    update = update,
                ) else OfflineModel.reply(activity, prompt, localContext.toList(), update, inferenceConfig)
                if (!cloud && !reply.isError && attachment == null) {
                    localContext.add(question to reply.text)
                    val cap = inferenceConfig.contextTurns.turns
                    while (localContext.size > cap) localContext.removeAt(0)
                }
                if (cloud && !reply.isError && attachment == null) {
                    cloudContext.add(question to reply.text)
                    val cap = inferenceConfig.contextTurns.turns
                    while (cloudContext.size > cap) cloudContext.removeAt(0)
                }
                if (!cloud && !reply.isError) lastLocalTelemetry = reply.telemetry.orEmpty()
                if (reply.isError) { draft = question; file = attachment }
                if (cloud && !reply.isError) cloudConfirmed = true
                append(ChatMessage(if (cloud) "${activeCloud.preset.label} · $chosen" else "Local model", reply.text.take(32000), reply.isError))
                if (cue && !reply.isError) runCatching { notifyReply(activity) }
            } catch (e: CancellationException) {
                if (draft.isBlank()) { draft = question; file = attachment }
                append(ChatMessage("Assistant", "Reply stopped.", true))
                throw e
            } catch (_: Exception) {
                draft = question
                file = attachment
                append(ChatMessage("Assistant", "The engine stopped. Check Setup and try again.", true))
            } finally {
                flusher.cancel()
                generation++
                partial = ""
                task = null
            }
        }
        task?.start()
    }
    var backupFile by remember { mutableStateOf<Uri?>(null) }
    var writing by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf<PortableBackup.Data?>(null) }
    var applyRom by remember { mutableStateOf(false) }
    var clearRequested by remember { mutableStateOf(false) }
    LaunchedEffect(gated) {
        if (gated) {
            drawer = false
            clearRequested = false
            confirm = false
            showTuning = false
            showWorkflows = false
            showOfflineTools = false
        }
    }
    fun transfer(uri: Uri, secret: String, all: Boolean, rom: Boolean) {
        if (gated || busy || !active) return
        backupFile = null
        val snapshotMsgs = messages.toList()
        val others = if (all) threads.toList() else null
        val chosenModel = cloudConfig.effectiveModel
        val chosenProfile = prefs.getString("profile", null) ?: "Auto"
        val chosenOverrides = prefs.getString("fps_overrides", null).orEmpty()
        operation = if (writing) "Encrypting backup…" else "Checking backup…"
        task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (writing) {
                    val count = withContext(Dispatchers.IO) {
                        val configs = if (rom) Recovery.collectSuiteRomConfigs() else emptyMap()
                        val data = PortableBackup.Data(chosenModel, chosenProfile, snapshotMsgs, chosenOverrides, configs, others)
                        PortableBackup.write(activity, uri, secret, data)
                        configs.size
                    }
                    activity.notice(if (rom && count == 0) "Backup saved without ROM settings" else "Encrypted backup saved")
                } else {
                    applyRom = false
                    restore = withContext(Dispatchers.IO) { PortableBackup.read(activity, uri, secret) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity.notice(if (writing) "Could not save backup" else "Invalid backup or password")
            } finally { task = null; operation = "" }
        }
        task?.start()
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        writing = true
        backupFile = it
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        writing = false
        backupFile = it
    }
    // Keep activity-result registrations while the system picker is open.
    // No conversation content or dialog is composed while locked.
    fun chooseSlot(slot: ModelSlot) {
        ModelLibrary.selectSlot(activity, slot)
        activeSlot = ModelLibrary.selectedSlot(activity)
        localContext.clear()
    }
    val importModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && task == null) {
            task = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    operation = "Checking and importing Qwen 1.5B"
                    progress = 0f
                    ModelLibrary.install(activity, uri) { progress = it }
                    available = true
                    chooseSlot(ModelSlot.PINNED_15B)
                    activity.notice("Verified Qwen 1.5B ready")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    activity.notice("Import failed. Check the model version and free space.")
                } finally { progress = null; operation = ""; task = null }
            }
            task?.start()
        }
    }
    fun downloadModel(model: PinnedModel) {
        if (task != null) return
        task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                operation = if (model == PinnedModel.SMALL) "Downloading Qwen 0.5B" else "Downloading Qwen 1.5B"
                progress = 0f
                ModelLibrary.download(activity, model) { progress = it }
                if (model == PinnedModel.SMALL) smallReady = true else available = true
                chooseSlot(if (model == PinnedModel.SMALL) ModelSlot.BUNDLED_05B else ModelSlot.PINNED_15B)
                activity.notice("Verified model ready")
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                activity.notice("Download failed. ${err.message ?: "Check the connection."}")
            } finally { progress = null; operation = ""; task = null }
        }
        task?.start()
    }
    val importCustomModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && task == null) {
            task = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    operation = "Verifying & importing Custom GGUF"
                    progress = 0f
                    val info = ModelLibrary.installCustom(activity, uri) { progress = it }
                    customInfo = info
                    customTemplate = info.template
                    chooseSlot(ModelSlot.CUSTOM_GGUF)
                    activity.notice("Custom GGUF ready (${info.template.label})")
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Exception) {
                    activity.notice(err.message ?: "Custom GGUF import failed. Check format and free space.")
                } finally { progress = null; operation = ""; task = null }
            }
            task?.start()
        }
    }
    androidx.activity.compose.BackHandler(enabled = !gated && !busy && (setup || mode == Mode.System || drawer)) {
        when {
            drawer -> drawer = false
            setup -> setup = false
            else -> switchMode(previousMode)
        }
    }
    if (gated && (setup || mode != Mode.System)) return
    if (!gated) {
        if (drawer && !busy) {
            ConversationShelf(threads.toList(), messages.isNotEmpty(), save,
                close = { drawer = false },
                delete = { threads.removeAt(it); historyVersion++ },
                selectThread = { index ->
                    val next = if (index < 0) emptyList() else threads.removeAt(index)
                    if (messages.isNotEmpty()) threads.add(0, messages.toList())
                    messages.clear()
                    messages.addAll(next)
                    rebuildContext()
                    cloudConfirmed = false
                    file = null
                    draft = ""
                    lastLocalTelemetry = ""
                    drafts.clear()
                    mode = Mode.Local
                    setup = false
                    drawer = false
                    historyVersion++
                },
                exportMarkdown = {
                    val title = messages.firstOrNull()?.text?.take(48) ?: "Crybaby Chat"
                    val md = AssistantStats.formatChatMarkdown(title, messages.map { it.author to it.text })
                    org.froggerpro.common.copyText(activity, "Chat Markdown", md)
                    activity.notice("Conversation copied as Markdown")
                    drawer = false
                })
        }
        if (showTuning && !busy) {
            LocalInferenceDialog(
                config = inferenceConfig,
                onChange = ::updateInferenceConfig,
                onDismiss = { showTuning = false },
            )
        }
        if (showWorkflows && !busy) {
            PromptWorkflowDialog(
                hasAttachment = file != null,
                onPick = { picked -> draft = picked },
                onDismiss = { showWorkflows = false },
            )
        }
        if (showOfflineTools && !busy) {
            OfflineToolsDialog(
                onInsert = { output ->
                    draft = if (draft.isBlank()) output.take(8000)
                    else (draft.trimEnd() + "\n\n" + output).take(8000)
                },
                onDismiss = { showOfflineTools = false },
            )
        }
        backupFile?.let { uri ->
            BackupDialog(writing, threads.size + 1, { backupFile = null }) { secret, all, rom ->
                transfer(uri, secret, all, rom)
            }
        }
        restore?.let { data ->
            val count = data.otherChats?.size?.plus(1)
            AlertDialog(onDismissRequest = { restore = null },
                title = { Text(if (count == null) "Replace current chat?" else "Replace all chats?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(if (count == null) "Only the current conversation will be replaced." else "All current conversations will be replaced by $count saved chats.")
                        Text("Model · ${data.model}    Power · ${data.profile}")
                        Text("The recovery baseline covers settings only. Replaced conversations cannot be recovered from it.")
                        if (data.suiteRomConfigs.isNotEmpty()) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(applyRom, { applyRom = it })
                                Text("Apply supported ROM settings (root)")
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val rom = applyRom
                        restore = null
                        operation = "Restoring backup…"
                        task = scope.launch(start = CoroutineStart.LAZY) {
                            try {
                                Recovery.saveLastKnownGood(activity, includeRomSettings = rom)
                                val applied = if (rom) withContext(Dispatchers.IO) {
                                    Recovery.applySuiteRomConfigs(data.suiteRomConfigs)
                                } else 0
                                data.otherChats?.let { threads.clear(); threads.addAll(it) }
                                messages.clear()
                                messages.addAll(data.messages)
                                rebuildContext()
                                historyVersion++
                                cloudConfirmed = false
                                val restoredModel = data.model.takeIf { it.isNotBlank() && it !in legacyModels }
                                    ?: cloudConfig.effectiveModel
                                updateCloudConfig(cloudConfig.copy(model = restoredModel))
                                prefs.edit().putString("profile", data.profile)
                                    .putString("fps_overrides", org.froggerpro.assistant.core.PerformancePolicy.encodeOverrides(
                                        org.froggerpro.assistant.core.PerformancePolicy.decodeOverrides(data.fpsOverrides))).apply()
                                draft = ""
                                file = null
                                drafts.clear()
                                mode = Mode.Local
                                setup = false
                                activity.notice(if (rom) "Chats restored · $applied ROM settings applied" else "Backup restored")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                activity.notice("Restore failed. Check the recovery baseline.")
                            } finally { task = null; operation = "" }
                        }
                        task?.start()
                    }) { Text("Replace") }
                }, dismissButton = { TextButton(onClick = { restore = null }) { Text("Cancel") } })
        }
        if (clearRequested) AlertDialog(onDismissRequest = { clearRequested = false },
            title = { Text("Clear this conversation?") },
            text = { Text("Removes the current chat from Crybaby. Other chats and provider records are unchanged.") },
            confirmButton = { TextButton(onClick = {
                clearRequested = false
                drafts.clear(); messages.clear(); localContext.clear(); cloudContext.clear(); cloudConfirmed = false; file = null; draft = ""; historyVersion++
            }) { Text("Clear chat") } },
            dismissButton = { TextButton(onClick = { clearRequested = false }) { Text("Cancel") } })
        if (confirm) {
            AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Send to ${cloudConfig.preset.label}?") },
                text = { Text(if (file != null) "Your message and attachment will be sent to ${cloudConfig.hostLabel}." else "This starts a cloud chat with ${cloudConfig.hostLabel}. Earlier local messages stay on this phone.") },
                confirmButton = { TextButton(onClick = { confirm = false; send() }) { Text("Send") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
        }
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!gated) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(enabled = loaded && !busy, onClick = { drawer = true }) {
                    Icon(Icons.Filled.Menu, contentDescription = "Chats")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "Crybaby",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (setup) "Settings & models"
                        else when (mode) {
                            Mode.Local -> "Offline · On-device AI"
                            Mode.Cloud -> "${cloudConfig.preset.label} · ${cloudConfig.effectiveModel}"
                            Mode.System -> "Device health & recovery"
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                org.froggerpro.common.SuiteMenu(if (mode == Mode.Cloud) KaeruTokens.Cyan else KaeruTokens.Emerald)
                IconButton(enabled = !busy, onClick = { if (setup) setup = false else openSetup() }) {
                    Icon(
                        if (setup) Icons.Filled.Check else Icons.Filled.Settings,
                        contentDescription = if (setup) "Done" else "Setup",
                        tint = if (setup) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (!loaded) { LinearProgressIndicator(); return@Column }
        if (unsaved && save) Text("Changes unsaved. Back up these chats before closing. Another window may have updated history.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        if (setup) {
            if (busy) {
                val fraction = progress
                if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(operation + if (fraction != null) " · ${(100 * fraction).toInt()}%" else "")
                if (progress != null) TextButton(onClick = { task?.cancel() }) { Text("Cancel") }
                return@Column
            }
            Setup(setupState, setupPage, { setupPage = it },
                { runCatching { export.launch("kaeru-assistant.kau") }.onFailure { activity.notice("Document picker unavailable") } },
                { runCatching { importFile.launch(arrayOf("*/*")) }.onFailure { activity.notice("Document picker unavailable") } },
                activity, available, activeSlot, ::chooseSlot,
                { runCatching { importModel.launch(arrayOf("*/*")) }.onFailure { activity.notice("Document picker unavailable") } },
                {
                    if (ModelLibrary.file(activity, PinnedModel.LARGE).delete() || !ModelLibrary.installed(activity)) {
                        if (activeSlot == ModelSlot.PINNED_15B) chooseSlot(ModelSlot.BUNDLED_05B)
                        available = false
                    } else activity.notice("Could not remove model")
                },
                smallReady, ::downloadModel,
                customInfo,
                { runCatching { importCustomModel.launch(arrayOf("*/*")) }.onFailure { activity.notice("Document picker unavailable") } },
                {
                    if (ModelLibrary.removeCustom(activity)) {
                        customInfo = null
                        activeSlot = ModelLibrary.selectedSlot(activity)
                        localContext.clear()
                    } else activity.notice("Could not remove custom model")
                },
                customTemplate,
                { tpl ->
                    customTemplate = tpl
                    ModelLibrary.setCustomTemplate(activity, tpl)
                    customInfo = ModelLibrary.customInfo(activity)
                    localContext.clear()
                },
                cloudConfig,
                { next -> updateCloudConfig(next); cloudConfirmed = false },
                hasApiKey,
                { raw -> val ok = CloudSecrets.save(activity, raw); hasApiKey = CloudSecrets.hasKey(activity); ok },
                { CloudSecrets.clear(activity); hasApiKey = false },
                locked, {
                if (locked) { locked = false; setFlag("lock", false) }
                else activity.runAuth(false) { ok, msg ->
                    if (ok) { locked = true; setFlag("lock", true) } else activity.notice(msg)
                }
            }, save, {
                save = !save
                setFlag("history", save)
                if (save) historyVersion++ else {
                    unsaved = false
                    task = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            withContext(Dispatchers.IO) { runCatching { history.persist(activity, emptyList(), erase = true) } }
                                .onFailure { activity.notice("Could not erase saved chats") }
                        } finally { task = null }
                    }
                    task?.start()
                }
            }, cue, {
                if (cue) { cue = false; setFlag("cue", false) }
                else permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            })
            return@Column
        }
        if (!gated) SectionPicker(Mode.entries.map { it.name }, mode.name, !busy) { switchMode(Mode.valueOf(it)) }
        if (mode == Mode.System) {
            Dashboard(
                activity = activity,
                hidden = gated,
                onAskLocal = { prefill ->
                    switchMode(Mode.Local)
                    draft = prefill.take(8000)
                },
            ) {
                val preset = CloudPreset.fromId(prefs.getString("cloud_preset", null))
                val savedModel = prefs.getString("model", null)?.takeIf { it.isNotBlank() && it !in legacyModels }
                val savedUrl = prefs.getString("cloud_base_url", null)?.takeIf { it.isNotBlank() }
                cloudConfig = CloudConfig(preset, savedUrl ?: preset.defaultBaseUrl, savedModel ?: preset.defaultModel)
                hasApiKey = CloudSecrets.hasKey(activity)
                cue = prefs.getBoolean("cue", false)
                cloudConfirmed = false
            }
            return@Column
        }
        val localModelLabel = when (activeSlot) {
            ModelSlot.PINNED_15B -> "Qwen2.5 1.5B"
            ModelSlot.CUSTOM_GGUF -> customInfo?.name?.take(22) ?: "Custom GGUF"
            ModelSlot.BUNDLED_05B -> "Qwen2.5 0.5B"
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (mode == Mode.Cloud) Icons.Filled.Cloud else Icons.Filled.SmartToy,
                    contentDescription = null,
                    tint = if (mode == Mode.Cloud) KaeruTokens.Cyan else KaeruTokens.Emerald,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    if (mode == Mode.Cloud) "${cloudConfig.preset.label} · ${cloudConfig.effectiveModel} · ${cloudConfig.hostLabel}"
                    else "$localModelLabel · ${inferenceConfig.persona.label} · ${inferenceConfig.sampling.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (mode == Mode.Local) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(
                        enabled = !busy,
                        onClick = { showOfflineTools = true },
                        label = { Text("Tools", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    )
                    AssistChip(
                        enabled = !busy,
                        onClick = { showTuning = true },
                        label = { Text("Tune", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    )
                }
            }
        }
        if (mode == Mode.Local && lastLocalTelemetry.isNotEmpty()) {
            Text(
                lastLocalTelemetry,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (messages.isEmpty()) item {
                Welcome(mode == Mode.Cloud, localModelLabel, cloudConfig.preset.label, cloudConfig.hostLabel,
                    { openSetup() }, { switchMode(Mode.System) })
            }
            items(messages) { msg ->
                val isUser = msg.author.startsWith("You")
                val bubbleShape = if (isUser) {
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                } else {
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth(if (isUser) 0.88f else 0.96f)
                            .clip(bubbleShape)
                            .background(
                                if (isUser) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer,
                            )
                            .border(
                                1.dp,
                                if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                else MaterialTheme.colorScheme.outlineVariant,
                                bubbleShape,
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!isUser) {
                                val isCloudReply = msg.author != "Local model" && msg.author != "Assistant"
                                Icon(
                                    if (isCloudReply) Icons.Filled.Cloud else Icons.Filled.SmartToy,
                                    contentDescription = null,
                                    tint = if (isCloudReply) KaeruTokens.Cyan else KaeruTokens.Emerald,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                // Saved chats keep the old author name.
                                if (msg.author == "Assistant") "Crybaby" else msg.author,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                            )
                        }
                        SelectionContainer {
                            if (msg.isError) Text(msg.text, color = MaterialTheme.colorScheme.error)
                            else if (isUser) Text(msg.text, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            else RichReply(msg.text)
                        }
                        if (msg.isError) {
                            TextButton(onClick = { openSetup() }, enabled = !busy) { Text("Check setup") }
                        }
                        if (isUser && !msg.text.endsWith("[Attachment]")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                IconButton(
                                    enabled = !busy && draft.isBlank() &&
                                        msg.author == (if (mode == Mode.Cloud) "You · Cloud" else "You · Local"),
                                    onClick = { draft = msg.text.take(8000) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "Edit and reuse",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        }
                        if (!msg.isError && !isUser) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                IconButton(onClick = { org.froggerpro.common.copyText(activity, "Reply", msg.text) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy reply", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { activity.readAloud(msg.text) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { activity.stopSpeech() }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.VolumeOff, contentDescription = "Stop reading", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.width(4.dp))
                                org.froggerpro.common.SuiteSendChip(
                                    text = { msg.text },
                                    subject = "Crybaby reply",
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                        }
                    }
                }
            }
            if (partial.isNotEmpty()) {
                item {
                    val replyShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
                    Column(
                        Modifier
                            .fillMaxWidth(0.96f)
                            .clip(replyShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), replyShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Generating…", style = MaterialTheme.typography.labelSmall, color = KaeruTokens.Emerald)
                        Text(partial)
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (!busy && draft.isBlank() && !typing) {
            val prompts = when {
                file != null -> listOf("Summarize this attachment", "Extract the key points")
                messages.lastOrNull()?.isError == true -> emptyList()
                mode == Mode.Local && localContext.isNotEmpty() || mode == Mode.Cloud && cloudContext.isNotEmpty() ->
                    listOf("Give an example", "Explain more simply", "Turn that into a checklist")
                else -> listOf("Explain a concept", "Draft a message", "Help me plan my day")
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                prompts.forEach { prompt ->
                    SuggestionChip(onClick = { draft = prompt }, label = { Text(prompt) })
                }
            }
        }
        file?.let { f ->
            if (editing && f.text.isNotEmpty()) ExcerptEditor(f.text, { editing = false }) {
                editing = false
                file = Attachment(text = it)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (f.text.isNotEmpty()) AssistChip(enabled = !busy, onClick = { editing = true }, label = {
                    Text("Edit excerpt · ${f.text.length} chars")
                })
                AssistChip(enabled = !busy, onClick = { file = null }, label = {
                    Text(if (f.image != null) "Remove image" else "Remove attachment")
                })
            }
        }
        if (!fits) Text("$bytes / ${OfflineModel.INPUT_LIMIT} bytes · Shorten the message or excerpt",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                draft,
                { if (it.length <= 8000) draft = it },
                modifier = Modifier.weight(1f),
                enabled = !busy,
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text(if (mode == Mode.Cloud) "Ask ${cloudConfig.preset.label}…" else "Message local AI…") },
                maxLines = 4,
            )
            if (busy) {
                FilledIconButton(
                    onClick = { task?.cancel() },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.padding(bottom = 4.dp).size(46.dp),
                ) { Icon(Icons.Filled.Stop, contentDescription = "Stop") }
            } else {
                FilledIconButton(
                    enabled = active && fits && draft.isNotBlank(),
                    onClick = {
                        if (mode == Mode.Cloud && (file != null || !cloudConfirmed)) confirm = true else send()
                    },
                    modifier = Modifier.padding(bottom = 4.dp).size(46.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = if (mode == Mode.Cloud) "Send to cloud" else "Ask locally",
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(enabled = !busy, onClick = {
                    val types = mutableListOf("text/*", "application/json")
                    if (mode == Mode.Cloud) types.addAll(listOf("image/png", "image/jpeg", "image/webp"))
                    runCatching { picker.launch(types.toTypedArray()) }
                        .onFailure { activity.notice("Document picker unavailable") }
                }) { Icon(Icons.Filled.AttachFile, contentDescription = "Attach", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(enabled = !busy, onClick = {
                    runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .setPackage("org.woheller69.whisperplus")
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)) }
                        .onFailure { activity.notice("Install Whisper+ and set up its model") }
                }) { Icon(Icons.Filled.Mic, contentDescription = "Dictate", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(enabled = !busy, onClick = { showWorkflows = true }) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = "Workflows", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(enabled = !busy, onClick = { showOfflineTools = true }) {
                    Icon(Icons.Filled.Build, contentDescription = "Offline tools", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(enabled = !busy && messages.isNotEmpty(), onClick = { clearRequested = true }) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Clear chat", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun notifyReply(ctx: Context) {
    val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
    if (!nm.areNotificationsEnabled()) return
    nm.createNotificationChannel(NotificationChannel("reply", "Crybaby replies", NotificationManager.IMPORTANCE_DEFAULT))
    nm.notify(1, Notification.Builder(ctx, "reply").setSmallIcon(R.drawable.ic_assistant_tile)
        .setContentTitle("Crybaby").setContentText("Reply ready")
        .setVisibility(Notification.VISIBILITY_SECRET).setTimeoutAfter(8000).build())
}
