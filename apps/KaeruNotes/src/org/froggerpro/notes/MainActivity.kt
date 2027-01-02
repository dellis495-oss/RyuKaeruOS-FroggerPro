// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruNotes: Offline encrypted KNV1 Markdown field ops notebook & Burn Notes.
package org.froggerpro.notes

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.AutoLock
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.StatusPill
import org.froggerpro.common.VaultFiles
import org.froggerpro.notes.core.NoteEntry
import org.froggerpro.notes.core.NotesVault
import org.froggerpro.notes.core.NotesVaultCodec
import org.froggerpro.notes.core.NotesYubiKey
import org.froggerpro.notes.core.YubiKeyMeta

class MainActivity : ComponentActivity() {
    /** Shared text that waits until the notebook is open. */
    private var incoming by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (!text.isNullOrBlank()) incoming = text.take(MAX_INCOMING)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState == null) take(intent)
        setContent {
            KaeruTheme {
                KaeruNotesApp(
                    incoming = incoming,
                    onIncomingTaken = { incoming = null },
                    onFlagSecureChanged = { enabled ->
                        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    },
                )
            }
        }
    }
}

private const val MAX_INCOMING = 200_000

private fun resolveNotesFile(context: Context): File {
    val shared = File("/data/local/ryu-shared/notes/kaerunotes.knv")
    if (shared.canWrite() || shared.parentFile?.canWrite() == true) return shared
    val local = File(context.filesDir, "notes/kaerunotes.knv")
    local.parentFile?.mkdirs()
    return local
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaeruNotesApp(
    incoming: String?,
    onIncomingTaken: () -> Unit,
    onFlagSecureChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val vaultFile = remember { resolveNotesFile(context) }

    var flagSecure by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }
    val session = remember { NotesVaultSession(vaultFile, context) }
    val vault = session.value

    var searchQuery by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf("All") }
    var editingNote by remember { mutableStateOf<NoteEntry?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    /** What the open editor holds, so locking the notebook does not lose it. */
    var draft by remember { mutableStateOf<NoteEntry?>(null) }
    var ykUsbStatus by remember { mutableStateOf<String?>(null) }
    var ykHeader by remember { mutableStateOf<YubiKeyMeta?>(null) }
    var syncStatusMsg by remember { mutableStateOf("") }
    var showDuressDialog by remember { mutableStateOf(false) }

    LaunchedEffect(tab, vault) {
        if (tab == 3) {
            ykUsbStatus = withContext(Dispatchers.IO) { detectUsbYubiKey(context) }
            ykHeader = withContext(Dispatchers.IO) {
                if (!vaultFile.isFile) null
                else runCatching {
                    vaultFile.inputStream().use { ins ->
                        val head = ByteArray(4096)
                        val n = ins.read(head)
                        if (n > 0) NotesYubiKey.peekYubiKeyMeta(head.copyOf(n)) else null
                    }
                }.getOrNull()
            }
        }
    }

    fun change(message: String, edit: (NotesVault) -> NotesVault) =
        session.update(edit) { failure -> scope.launch { snackbar.showSnackbar(failure ?: message) } }

    fun edit(note: NoteEntry) {
        editingNote = note
        draft = null
        showEditor = true
    }

    fun lock() {
        draft?.takeIf { showEditor }?.let { note -> change("Your open note was saved before locking") { it.upsert(note) } }
        session.lock()
        showEditor = false
        editingNote = null
        draft = null
        searchQuery = ""
        selectedTag = "All"
    }
    AutoLock(active = vault != null) { lock() }

    LaunchedEffect(incoming, vault != null) {
        if (incoming != null && vault != null) {
            edit(NotesVaultCodec.buildTranscriptNote("Shared Import", incoming, source = "KaeruSuite"))
            onIncomingTaken()
        }
    }

    // Also refreshes the remaining time on screen.
    var nowEpoch by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(vault != null) {
        while (vault != null) {
            nowEpoch = System.currentTimeMillis() / 1000L
            val burned = session.value?.pruneExpired(nowEpoch)?.second.orEmpty()
            if (burned.isNotEmpty()) change("Burned ${burned.size} expired note(s)") { it.pruneExpired(nowEpoch).first }
            delay(10_000L)
        }
    }

    val navItems = remember(vault) {
        val burnCount = vault?.notes?.count { it.burnAtEpoch > 0L } ?: 0
        listOf(
            KaeruNavItem("Notes", Icons.Filled.Description),
            KaeruNavItem("Templates", Icons.Filled.ListAlt),
            KaeruNavItem("Burn", Icons.Filled.LocalFireDepartment, badgeCount = burnCount),
            KaeruNavItem("Tools", Icons.Filled.Build),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            KaeruTopBar(
                title = "KaeruNotes",
                subtitle = if (vault == null) "Notebook Locked" else "${vault.notes.size} encrypted notes",
                icon = Icons.Filled.Description,
                liveDot = vault != null,
                flagSecure = flagSecure,
                onToggleFlagSecure = {
                    flagSecure = it
                    onFlagSecureChanged(it)
                },
                actions = {
                    if (vault != null) {
                        IconButton(onClick = {
                            edit(NotesVaultCodec.newFromTemplate("quick"))
                        }) {
                            Icon(Icons.Filled.NoteAdd, contentDescription = "New note", tint = KaeruTokens.EmeraldGlow)
                        }
                        IconButton(onClick = { lock() }) {
                            Icon(Icons.Filled.Lock, contentDescription = "Lock notebook", tint = KaeruTokens.TextSecondary)
                        }
                    }
                },
            )
        },
        bottomBar = {
            KaeruNavBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> {
                    val active = vault
                    if (active == null) {
                        HeroPanel(
                            eyebrow = "ZERO-NETWORK NOTEBOOK",
                            title = if (session.exists) "Unlock Field Notebook" else "Create Notebook",
                            body = "Encrypted Markdown notes with Burn timers. Cross-compatible with Linux kaeru-notes.",
                        )
                        NotesUnlockCard(session, "Notebook Passphrase", "Create Notebook")
                    } else {
                        val burnCount = active.notes.count { it.burnAtEpoch > 0L }
                        HeroPanel(
                            eyebrow = "FIELD OPS",
                            title = "${active.notes.size} Encrypted Notes",
                            body = "$burnCount burn-timed · 4 Markdown templates · transcript import ready",
                        )
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text("Search notes, tags or attachments") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val tags = listOf("All") + active.tags()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            tags.forEach { t ->
                                FilterChip(selected = selectedTag == t, onClick = { selectedTag = t }, label = { Text(t) })
                            }
                        }
                        val shown = active.search(searchQuery, selectedTag)
                        if (shown.isEmpty()) {
                            EmptyStateCard(
                                icon = Icons.Filled.Description,
                                title = "No matching notes",
                                subtitle = "Start from a template or tap + to create a Markdown field note.",
                            )
                        } else {
                            shown.forEach { note ->
                                val isBurn = note.burnAtEpoch > 0L
                                KaeruCard(
                                    accent = if (isBurn) KaeruTokens.Crimson else null,
                                    onClick = {
                                        edit(note)
                                    },
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(note.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                        if (isBurn) {
                                            StatusPill(NotesVaultCodec.formatRemaining(note.remainingSeconds(nowEpoch)), KaeruTokens.Crimson)
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "${note.template} · ${note.tags.joinToString(", ").ifEmpty { "untagged" }}",
                                        color = KaeruTokens.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                    if (note.attachments.isNotEmpty()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            "${note.attachments.size} attachment(s)",
                                            color = KaeruTokens.Cyan,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    HeroPanel(
                        eyebrow = "STRUCTURED MARKDOWN",
                        title = "Ops Templates",
                        body = "Create standardized field records in one tap.",
                    )
                    NotesVaultCodec.TEMPLATES.forEach { tpl ->
                        KaeruCard(
                            onClick = {
                                if (vault == null) {
                                    scope.launch { snackbar.showSnackbar("Unlock notebook first") }
                                } else {
                                    edit(NotesVaultCodec.newFromTemplate(tpl.key))
                                }
                            },
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tpl.label, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("Tags: ${tpl.tags.joinToString(", ")}", color = KaeruTokens.TextSecondary, fontSize = 12.sp)
                                }
                                StatusPill("Use", KaeruTokens.Emerald)
                            }
                        }
                    }
                }
                2 -> {
                    HeroPanel(
                        eyebrow = "EPHEMERAL SHRED",
                        title = "Burn Notes",
                        body = "Timed self-destructing notes wipe cleanly on expiry or manual purge.",
                        accent = KaeruTokens.Crimson,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = vault != null,
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson),
                            onClick = {
                                edit(NotesVaultCodec.newFromTemplate("quick", title = "Burn Note", burnSeconds = 3600L))
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("1h Burn")
                        }
                        OutlinedButton(
                            enabled = vault != null,
                            onClick = {
                                val sweep = vault?.sweepExpiredBurnNotes(nowEpoch)
                                if (sweep != null && sweep.sweptCount > 0) {
                                    change("Swept ${sweep.sweptCount} expired burn note(s)") { it.sweepExpiredBurnNotes(nowEpoch).vault }
                                } else {
                                    scope.launch { snackbar.showSnackbar("No expired notes") }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Purge Expired") }
                    }
                    val burnNotes = vault?.notes?.filter { it.burnAtEpoch > 0L }.orEmpty()
                    if (burnNotes.isEmpty()) {
                        EmptyStateCard(
                            icon = Icons.Filled.LocalFireDepartment,
                            title = "No active burn timers",
                            subtitle = "Set a burn duration on any note to auto-shred it after expiry.",
                        )
                    } else {
                        burnNotes.forEach { n ->
                            KaeruCard(accent = KaeruTokens.Crimson, onClick = {
                                edit(n)
                            }) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(n.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                    StatusPill(NotesVaultCodec.formatRemaining(n.remainingSeconds(nowEpoch)), KaeruTokens.Crimson)
                                }
                            }
                        }
                    }
                }
                3 -> {
                    HeroPanel(
                        eyebrow = "HARDWARE & SYNC",
                        title = "Notebook Tools",
                        body = "YubiKey KNV2 status and conflict-safe cross-slot ryu-shared sync.",
                    )
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("YubiKey & Cross-Slot Sync", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                            StatusPill(
                                if (ykUsbStatus != null) "USB READY" else "NFC / STANDBY",
                                if (ykUsbStatus != null) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            ykUsbStatus?.let { "Detected: $it" }
                                ?: "No USB-C YubiKey (VID 0x1050) attached. KNV2 challenge-response vaults supported.",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        val hdr = ykHeader
                        if (hdr != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Notebook bound to YubiKey ${hdr.serial ?: "any"} (slot ${hdr.slot}, ${hdr.mode})",
                                fontSize = 11.sp,
                                color = KaeruTokens.Cyan,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    ykUsbStatus = detectUsbYubiKey(context)
                                    scope.launch {
                                        snackbar.showSnackbar(ykUsbStatus?.let { "YubiKey attached: $it" } ?: "No USB-C YubiKey detected.")
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Check Key") }
                            OutlinedButton(
                                enabled = vault != null,
                                onClick = {
                                    val syncDir = File("/data/local/ryu-shared/sync/notes")
                                    session.syncWithShared(syncDir) { msg ->
                                        syncStatusMsg = msg
                                        scope.launch { snackbar.showSnackbar(msg) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Backup & Sync") }
                        }
                        if (syncStatusMsg.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(syncStatusMsg, fontSize = 11.sp, color = KaeruTokens.TextSecondary)
                        }
                    }

                    // The same card in a decoy session: a missing one gives the real notebook away.
                    if (vault != null) {
                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Secondary / Duress Notebook", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                StatusPill(
                                    if (session.hasDualSlots) "DUAL-SLOT" else "SINGLE",
                                    if (session.hasDualSlots) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Store an indistinguishable decoy notebook behind a separate passphrase. Unlocking the decoy triggers covert cleanup silently.",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showDuressDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (session.hasDualSlots) "Update Decoy Notebook" else "Enable Decoy Notebook")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor && editingNote != null && vault != null) {
        NoteEditorDialog(
            initial = editingNote!!,
            onDismiss = { showEditor = false },
            onSave = { updated ->
                change("Note saved") { it.upsert(updated) }
                showEditor = false
            },
            onDraft = { draft = it },
            onBurn = { id ->
                change("Note burned") { it.delete(id) }
                showEditor = false
            },
        )
    }

    if (showDuressDialog && vault != null) {
        NotesDuressSetupDialog(
            onDismiss = { showDuressDialog = false },
            onSave = { dp, dr, name, title, body, reportError ->
                session.configureDuress(dp, dr, name, title, body) { err ->
                    if (err != null) {
                        reportError(err)
                    } else {
                        showDuressDialog = false
                        scope.launch { snackbar.showSnackbar("Dual-slot notebook updated.") }
                    }
                }
            },
        )
    }
}

@Composable
private fun NotesUnlockCard(session: NotesVaultSession, title: String, createLabel: String) {
    var pass by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    KaeruCard {
        Text(title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it; session.error = "" },
            label = { Text("Passphrase") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!session.exists) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = repeat,
                onValueChange = { repeat = it; session.error = "" },
                label = { Text("Repeat passphrase") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "At least ${VaultFiles.MIN_PASSPHRASE} characters. If you forget it, nobody can open this file.",
                color = KaeruTokens.TextSecondary,
                fontSize = 12.sp,
            )
        }
        if (session.error.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(session.error, color = KaeruTokens.Crimson, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Button(
            enabled = !session.busy && pass.isNotEmpty(),
            onClick = {
                val p = pass
                val r = repeat
                pass = ""
                repeat = ""
                session.unlock(p, r)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (session.busy) "Working…" else if (session.exists) "Unlock" else createLabel) }
    }
}

@Composable
private fun NotesDuressSetupDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, (String) -> Unit) -> Unit,
) {
    var dp by remember { mutableStateOf("") }
    var dr by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("Personal Notes") }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = {
            dp = ""
            dr = ""
            onDismiss()
        },
        containerColor = KaeruTokens.Surface,
        title = { Text("Configure Decoy Notebook", color = KaeruTokens.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Both slots share identical KDF settings and padded sizes with zero plaintext markers.",
                    fontSize = 12.sp,
                    color = KaeruTokens.TextSecondary,
                )
                OutlinedTextField(
                    dp, { dp = it; err = "" },
                    label = { Text("Decoy passphrase (min ${VaultFiles.MIN_PASSPHRASE} chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    dr, { dr = it; err = "" },
                    label = { Text("Repeat decoy passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(name, { name = it }, label = { Text("Decoy notebook name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(noteTitle, { noteTitle = it }, label = { Text("Starter note title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(noteBody, { noteBody = it }, label = { Text("Starter note body (optional)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                if (err.isNotEmpty()) {
                    Text(err, color = KaeruTokens.Crimson, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = dp.isNotEmpty() && dr.isNotEmpty(),
                onClick = {
                    val p = dp
                    val r = dr
                    dp = ""
                    dr = ""
                    onSave(p, r, name, noteTitle, noteBody) { msg -> err = msg }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = {
                dp = ""
                dr = ""
                onDismiss()
            }) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteEditorDialog(
    initial: NoteEntry,
    onDismiss: () -> Unit,
    onSave: (NoteEntry) -> Unit,
    /** The edited note, or null while nothing was changed. */
    onDraft: (NoteEntry?) -> Unit,
    onBurn: (String) -> Unit,
) {
    var title by remember { mutableStateOf(initial.title) }
    var body by remember { mutableStateOf(initial.body) }
    var tags by remember { mutableStateOf(initial.tags.joinToString(", ")) }
    var burnAt by remember { mutableLongStateOf(initial.burnAtEpoch) }
    var burnChoice by remember { mutableLongStateOf(if (initial.burnAtEpoch == 0L) 0L else -1L) }
    var confirmBurn by remember { mutableStateOf(false) }
    val edited = initial.copy(
        title = title.trim().ifEmpty { "Untitled Note" },
        body = body,
        tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        burnAtEpoch = burnAt,
    )
    SideEffect { onDraft(edited.takeIf { it != initial }) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KaeruTokens.Surface,
        title = { Text("Field Note", color = KaeruTokens.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tags, { tags = it }, label = { Text("Tags (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Burn Timer", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NotesVaultCodec.BURN_PRESETS.forEach { (label, secs) ->
                        FilterChip(
                            selected = burnChoice == secs,
                            onClick = {
                                burnChoice = secs
                                burnAt = if (secs == 0L) 0L else (System.currentTimeMillis() / 1000L) + secs
                            },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    body,
                    { body = it },
                    label = { Text("Markdown") },
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(edited) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { if (confirmBurn) onBurn(initial.id) else confirmBurn = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(16.dp))
                    Text(if (confirmBurn) "Tap again to burn" else "Burn", color = KaeruTokens.Crimson)
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
