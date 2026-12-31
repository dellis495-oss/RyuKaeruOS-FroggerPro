// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Notes & OSINT Dork Studio tab: Android Keystore-encrypted Casebook with structured templates,
// in-note search, and offline IOC extraction/pivoting + multi-engine OSINT dorks (DuckDuckGo,
// Startpage, Brave, Google, Bing, Yandex, GitHub Code), category filters, and Custom Dork Composer.
package org.froggerpro.osint

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DorksCasebookTab(
    target: String,
    onTargetChange: (String) -> Unit,
    onPivot: (String, OsintTab) -> Unit,
    review: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val appCtx = remember(ctx) { ctx.applicationContext }
    var notes by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var editSeq by remember { mutableStateOf(0L) }
    var confirmWipe by remember { mutableStateOf(false) }
    var wiping by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    var noteIocs by remember { mutableStateOf<OsintAnalyzers.ExtractedIocs?>(null) }
    var noteFind by remember { mutableStateOf("") }
    var showNoteFind by remember { mutableStateOf(false) }
    var kcaseBusy by remember { mutableStateOf(false) }
    var kcaseExportUri by remember { mutableStateOf<Uri?>(null) }
    var kcaseExportCaseId by remember { mutableStateOf("") }
    var kcaseImportBlob by remember { mutableStateOf<ByteArray?>(null) }
    var kcaseImportError by remember { mutableStateOf<String?>(null) }
    var kcaseInspected by remember { mutableStateOf<UnpackedCaseBundle?>(null) }
    var showCorrelateDialog by remember { mutableStateOf(false) }
    var correlateInput by remember { mutableStateOf("") }
    var correlateReport by remember { mutableStateOf<IocCorrelator.CorrelationReport?>(null) }

    // Selectable Dork Engine, Categories & Custom Dork Composer
    var engineId by tabStringPreference("dorks_engine", SearchEngine.DUCKDUCKGO.id)
    val searchEngine = remember(engineId) { SearchEngine.fromId(engineId) }
    var categoryIds by tabSetPreference("dorks_categories_v2", DorkCategory.DEFAULT_IDS)
    val selectedCategories = remember(categoryIds) {
        DorkCategory.values().filterTo(linkedSetOf()) { it.id in categoryIds }.ifEmpty { DorkCategory.values().toSet() }
    }
    var showComposer by tabPreference("dorks_composer", false)
    var useSiteOp by remember { mutableStateOf(true) }
    var opFiletype by remember { mutableStateOf("") }
    var opInurl by remember { mutableStateOf("") }
    var opIntitle by remember { mutableStateOf("") }
    var opIntext by remember { mutableStateOf("") }
    var opExclude by remember { mutableStateOf("") }
    var opExtra by remember { mutableStateOf("") }

    // Existing Notes display & privacy options
    var focusNotes by tabPreference("focusNotes", false)
    var noteSize by remember { mutableStateOf("Regular") }
    var monoNotes by tabPreference("monoNotes", false)
    var readOnly by tabPreference("readOnly", false)
    var hideNotes by tabPreference("hideNotes", false)

    LaunchedEffect(retry) {
        loadFailed = false
        withContext(Dispatchers.IO) { runCatching { Casebook.load(appCtx) } }
            .onSuccess { notes = it; loaded = true; dirty = false }
            .onFailure { loadFailed = true }
    }
    val scope = rememberCoroutineScope()
    fun clearImportBlob() {
        kcaseImportBlob?.fill(0)
        kcaseImportBlob = null
        kcaseImportError = null
    }
    fun clearInspectedBundle() {
        kcaseInspected?.let { FieldCaseHelper.wipeBundle(it) }
        kcaseInspected = null
    }
    val kcaseExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            kcaseExportCaseId = FieldCaseHelper.defaultCaseId()
            kcaseExportUri = uri
        }
    }
    val kcaseImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        clearImportBlob()
        clearInspectedBundle()
        kcaseBusy = true
        scope.launch {
            try {
                val blob = withContext(Dispatchers.IO) {
                    appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                        FieldCaseHelper.readBounded(stream)
                    } ?: error("Could not open selected .kcase file")
                }
                kcaseImportBlob = blob
                kcaseImportError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Could not read .kcase bundle", Toast.LENGTH_LONG).show()
            } finally {
                kcaseBusy = false
            }
        }
    }
    kcaseExportUri?.let { uri ->
        val createdAt = remember(uri) { FieldCaseHelper.isoTimestamp() }
        val exportInputs = remember(uri, notes, target) {
            FieldCaseHelper.buildExportInputs(notes, target, createdAt)
        }
        FieldCaseExportDialog(
            initialCaseId = kcaseExportCaseId.ifEmpty { FieldCaseHelper.defaultCaseId() },
            itemCount = exportInputs.size,
            onDismiss = { kcaseExportUri = null },
            onConfirm = { caseId, passChars ->
                kcaseExportUri = null
                kcaseBusy = true
                scope.launch {
                    var packed: ByteArray? = null
                    try {
                        withContext(Dispatchers.IO) {
                            require(exportInputs.isNotEmpty()) { "Nothing to export" }
                            val blob = FieldCaseBundle.pack(
                                caseId = caseId,
                                createdAt = createdAt,
                                origin = "android",
                                inputs = exportInputs,
                                passphrase = passChars,
                            )
                            packed = blob
                            appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(blob)
                                out.flush()
                            } ?: error("Could not open destination file")
                        }
                        Toast.makeText(ctx, "Exported encrypted $caseId.kcase", Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(ctx, e.message ?: "Export failed", Toast.LENGTH_LONG).show()
                    } finally {
                        passChars.fill('\u0000')
                        packed?.fill(0)
                        kcaseBusy = false
                    }
                }
            },
        )
    }
    kcaseImportBlob?.let { blob ->
        FieldCaseImportPassphraseDialog(
            busy = kcaseBusy,
            error = kcaseImportError,
            onDismiss = { clearImportBlob() },
            onUnlock = { passChars ->
                kcaseBusy = true
                kcaseImportError = null
                scope.launch {
                    try {
                        val unpacked = withContext(Dispatchers.IO) {
                            FieldCaseBundle.unpackAndVerify(blob, passChars)
                        }
                        clearImportBlob()
                        kcaseInspected = unpacked
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        kcaseImportError = e.message ?: "Wrong passphrase or tampered .kcase bundle"
                    } finally {
                        passChars.fill('\u0000')
                        kcaseBusy = false
                    }
                }
            },
        )
    }
    kcaseInspected?.let { bundle ->
        val osintItems = remember(bundle) { FieldCaseHelper.extractOsintItems(bundle) }
        FieldCaseInspectDialog(
            bundle = bundle,
            osintImportCount = osintItems.size,
            onCopySummary = {
                copyText(ctx, "verified .kcase manifest", FieldCaseHelper.formatManifestSummary(bundle.manifest), sensitive = true)
            },
            onImportOsint = {
                val block = FieldCaseHelper.formatOsintImport(bundle)
                if (block.isNotEmpty() && !readOnly) {
                    notes = if (notes.isBlank()) block else "${notes.trimEnd()}\n\n$block"
                    dirty = true
                    editSeq = Casebook.nextSeq()
                    Toast.makeText(ctx, "Imported ${osintItems.size} verified OSINT item(s)", Toast.LENGTH_SHORT).show()
                } else if (readOnly) {
                    Toast.makeText(ctx, "Disable read-only mode to import into Casebook", Toast.LENGTH_LONG).show()
                }
                clearInspectedBundle()
            },
            onDismiss = { clearInspectedBundle() },
        )
    }
    if (showCorrelateDialog) {
        AlertDialog(
            onDismissRequest = { showCorrelateDialog = false },
            title = { Text("Cross-Case IOC Correlator") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Separate cases with '=== case-name ===' lines. Defangs URLs/domains/IPv4 offline.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = correlateInput,
                        onValueChange = { correlateInput = it.take(100_000) },
                        label = { Text("Cases & notes") },
                        minLines = 5,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val rep = correlateReport
                    if (rep != null) {
                        Text(
                            rep.toMarkdown(),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = KaeruTokens.Cyan,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { org.froggerpro.common.copyText(ctx, "IOC overlap report", rep.toMarkdown()) }) {
                                Text("Copy MD")
                            }
                            TextButton(onClick = { org.froggerpro.common.copyText(ctx, "IOC overlap JSON", rep.toCanonicalJson()) }) {
                                Text("Copy JSON")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cases = LinkedHashMap<String, String>()
                    var curId = "case-1"
                    val buf = ArrayList<String>()
                    for (line in correlateInput.lineSequence()) {
                        val trimmed = line.trim()
                        if (trimmed.startsWith("===") && trimmed.endsWith("===") && trimmed.length > 6) {
                            if (buf.isNotEmpty()) cases[curId] = buf.joinToString("\n")
                            curId = trimmed.trim('=').trim().ifEmpty { "case-${cases.size + 1}" }
                            buf.clear()
                        } else {
                            buf.add(line)
                        }
                    }
                    if (buf.isNotEmpty()) cases[curId] = buf.joinToString("\n")
                    correlateReport = if (cases.size >= 2) IocCorrelator.correlate(cases) else null
                    if (cases.size < 2) {
                        Toast.makeText(ctx, "Add at least 2 '=== case-name ===' sections", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Correlate") }
            },
            dismissButton = {
                TextButton(onClick = { showCorrelateDialog = false }) { Text("Close") }
            },
        )
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = Color(0xFF16161C),
            shape = RoundedCornerShape(14.dp),
            title = { Text("Erase private notes?", fontWeight = FontWeight.Bold) },
            text = { Text("This permanently removes the local Casebook and its encryption key.") },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel") }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWipe = false
                    wiping = true
                    val seq = Casebook.nextSeq()
                    scope.launch {
                        val erased = withContext(Dispatchers.IO) {
                            runCatching { Casebook.wipeRevision(appCtx, seq) }.getOrDefault(false)
                        }
                        wiping = false
                        if (erased) {
                            notes = ""
                            dirty = false
                            saveFailed = false
                            editSeq = seq
                            noteIocs = null
                        }
                        Toast.makeText(ctx, if (erased) "Casebook erased" else "Could not confirm deletion", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Erase notes") }
            },
        )
    }
    val latestNotes by rememberUpdatedState(notes)
    val latestLoaded by rememberUpdatedState(loaded)
    val latestDirty by rememberUpdatedState(dirty)
    val latestSeq by rememberUpdatedState(editSeq)
    // Debounced, off the UI thread: save 600 ms after the last user edit using monotonic revision.
    LaunchedEffect(editSeq) {
        if (!loaded || !dirty || editSeq == 0L) return@LaunchedEffect
        val seq = editSeq
        val text = notes
        delay(600)
        saveFailed = false
        val saved = withContext(Dispatchers.IO) {
            runCatching { Casebook.saveRevision(appCtx, text, seq) }.getOrDefault(false)
        }
        if (editSeq == seq) {
            dirty = !saved
            saveFailed = !saved
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            kcaseImportBlob?.fill(0)
            kcaseInspected?.let { FieldCaseHelper.wipeBundle(it) }
            if (latestLoaded && latestDirty && latestSeq != 0L) {
                val text = latestNotes
                val seq = latestSeq
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { Casebook.saveRevision(appCtx, text, seq) }
                }
            }
        }
    }

    val dorks = remember(target, searchEngine, selectedCategories) {
        OsintEngine.buildDorks(target, searchEngine, selectedCategories)
    }
    val customQuery = remember(target, useSiteOp, opFiletype, opInurl, opIntitle, opIntext, opExclude, opExtra) {
        composeCustomDork(target, useSiteOp, opFiletype, opInurl, opIntitle, opIntext, opExclude, opExtra)
    }
    val lineCount = remember(notes) { if (notes.isBlank()) 0 else notes.lines().size }

    fun appendNoteBlock(block: String) {
        notes = if (notes.isBlank()) block else "${notes.trimEnd()}\n\n$block"
        dirty = true
        editSeq = Casebook.nextSeq()
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text(stringResource(R.string.target_domain_or_keyword_for_osint_dorks)) },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(4.dp))
    TabOptions("Notes & Dorks", "${searchEngine.label} · ${selectedCategories.size} groups") {
        OptionSection("Dork Search Engine", "Applies to all search dorks and Custom Dork Composer")
        OptionList(SearchEngine.values().map { it.label }, searchEngine.label) { picked ->
            SearchEngine.values().firstOrNull { it.label == picked }?.let { engineId = it.id }
        }
        OptionSection("OSINT Dork & Pivot Categories")
        OptionMultiChips(DorkCategory.values().map { it.id to it.label }, categoryIds) { id ->
            categoryIds = if (id in categoryIds && categoryIds.size > 1) categoryIds - id else categoryIds + id
        }
        OptionSwitch("Show Custom Dork Composer", showComposer) { showComposer = it }

        OptionSection("Notes Display & Privacy")
        OptionList(listOf("Small", "Regular", "Large"), noteSize) { noteSize = it }
        OptionSwitch("Monospace", monoNotes) { monoNotes = it }
        OptionSwitch("Read only", readOnly) { readOnly = it }
        OptionSwitch("Hide note contents", hideNotes) { hideNotes = it }
        OptionSwitch("Focus on notes", focusNotes) { focusNotes = it }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "casebook") {
            KaeruCard(accent = KaeruTokens.Emerald) {
                SectionHeader("Private Casebook", count = lineCount, accent = KaeruTokens.Emerald) {
                    StatusPill(
                        when {
                            loadFailed || saveFailed -> "ERROR"
                            !loaded -> "OPENING"
                            wiping -> "ERASING"
                            dirty -> "SAVING"
                            else -> "ENCRYPTED"
                        },
                        if (loadFailed || saveFailed) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${notes.length} characters", style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { showNoteFind = !showNoteFind }) { Text(if (showNoteFind) "Hide find" else "Find") }
                        TextButton(onClick = { focusNotes = !focusNotes }) { Text(if (focusNotes) "Show dorks" else "Focus notes") }
                    }
                }
                if (showNoteFind && !hideNotes) {
                    val matches = remember(notes, noteFind) {
                        if (noteFind.isBlank()) emptyList()
                        else notes.lines().mapIndexedNotNull { idx, line -> if (line.contains(noteFind, true)) "${idx + 1}: $line" else null }
                    }
                    OutlinedTextField(
                        value = noteFind,
                        onValueChange = { noteFind = it.take(128) },
                        label = { Text("Search notes (${matches.size} matching lines)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (matches.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(matches.take(8).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Cyan)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (loadFailed || saveFailed) {
                    Text(
                        if (loadFailed) "Could not open notes. Editing is disabled to protect the saved copy."
                        else "Changes are unsaved. Keep this screen open and retry."
                    )
                    OutlinedButton(enabled = !wiping, onClick = {
                        if (loadFailed) retry++ else editSeq = Casebook.nextSeq()
                    }) { Text("Retry") }
                }
                if (hideNotes) {
                    OutlinedButton(onClick = { hideNotes = false }) { Text("Reveal notes") }
                    return@KaeruCard
                }
                OutlinedTextField(
                    readOnly = readOnly,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = if (monoNotes) FontFamily.Monospace else FontFamily.Default,
                        fontSize = when (noteSize) { "Large" -> 20.sp; "Small" -> 13.sp; else -> 16.sp },
                        lineHeight = if (noteSize == "Large") 28.sp else 22.sp,
                    ),
                    value = notes,
                    onValueChange = {
                        notes = it
                        dirty = true
                        editSeq = Casebook.nextSeq()
                    },
                    enabled = loaded && !wiping,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text(stringResource(R.string.investigation_notes_auto_saved_keystore)) },
                    minLines = if (focusNotes) 9 else 3,
                    maxLines = if (focusNotes) 20 else 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AssistChip(
                        enabled = loaded && !dirty && !wiping && notes.isNotBlank(),
                        onClick = {
                            if (notes.length > 24000 || notes.count { it == '\n' || it == '\r' } > 999)
                                Toast.makeText(ctx, "Select a smaller excerpt and paste it in Review.", Toast.LENGTH_LONG).show()
                            else review(notes)
                        },
                        label = { Text("Review a copy", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && notes.isNotBlank(),
                        onClick = { noteIocs = OsintAnalyzers.extractIocs(notes) },
                        label = { Text("Extract IOCs", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !readOnly,
                        onClick = {
                            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
                            val hdr = if (target.isNotBlank()) "[$stamp] $target — " else "[$stamp] "
                            notes = if (notes.isBlank()) hdr else "${notes.trimEnd()}\n$hdr"
                            dirty = true
                            editSeq = Casebook.nextSeq()
                        },
                        label = { Text("+ Timestamp", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !readOnly,
                        onClick = { appendNoteBlock(OsintAnalyzers.casebookTemplate(target, "case")) },
                        label = { Text("+ Case Template", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !readOnly,
                        onClick = { appendNoteBlock(OsintAnalyzers.casebookTemplate(target, "pivot")) },
                        label = { Text("+ Pivot Log", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping,
                        onClick = { copyText(ctx, "casebook notes", notes, sensitive = true) },
                        label = { Text(stringResource(R.string.copy_notes), fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !kcaseBusy && (notes.isNotBlank() || target.isNotBlank()),
                        onClick = {
                            val name = FieldCaseHelper.defaultFileName(FieldCaseHelper.defaultCaseId())
                            runCatching { kcaseExportLauncher.launch(name) }
                                .onFailure { Toast.makeText(ctx, "Document picker unavailable", Toast.LENGTH_SHORT).show() }
                        },
                        label = { Text(stringResource(R.string.kcase_export_chip), fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.Lock, null) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !kcaseBusy,
                        onClick = {
                            runCatching { kcaseImportLauncher.launch(arrayOf("*/*")) }
                                .onFailure { Toast.makeText(ctx, "Document picker unavailable", Toast.LENGTH_SHORT).show() }
                        },
                        label = { Text(stringResource(R.string.kcase_import_chip), fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.FolderOpen, null) },
                    )
                    AssistChip(
                        enabled = !wiping && !kcaseBusy,
                        onClick = {
                            correlateInput = notes
                            correlateReport = null
                            showCorrelateDialog = true
                        },
                        label = { Text("Correlate IOCs", fontSize = 13.sp) },
                    )
                    AssistChip(
                        enabled = loaded && !wiping && !readOnly && notes.isNotEmpty(),
                        onClick = { confirmWipe = true },
                        label = { Text(stringResource(R.string.wipe), fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    )
                }
            }
        }
        noteIocs?.let { bi ->
            item(key = "note_iocs") {
                SectionCard("Casebook IOCs (${bi.totalCount} unique · tap to pivot)") {
                    if (bi.isEmpty()) {
                        Text("No IOCs detected in your Casebook notes.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AssistChip(onClick = { copyText(ctx, "Casebook IOCs", bi.toPlainList(false)) }, label = { Text("Copy Plain", fontSize = 13.sp) })
                            AssistChip(onClick = { copyText(ctx, "Defanged Casebook IOCs", bi.toPlainList(true)) }, label = { Text("Copy Defanged", fontSize = 13.sp) })
                            TextButton(onClick = { noteIocs = null }) { Text("Dismiss") }
                        }
                        NotePivotRow("IPs", bi.ipv4s + bi.ipv6s, OsintTab.DOMAIN, onPivot)
                        NotePivotRow("Domains", bi.domains, OsintTab.DOMAIN, onPivot)
                        NotePivotRow("ASNs", bi.asns, OsintTab.DOMAIN, onPivot)
                        NotePivotRow("URLs", bi.urls, OsintTab.URL_CODEC, onPivot)
                        NotePivotRow("Emails", bi.emails, OsintTab.IDENTITY, onPivot)
                        NotePivotRow("CVEs", bi.cves, OsintTab.IDENTITY, onPivot)
                        NotePivotRow("Hashes", bi.hashes.map { it.second }, OsintTab.IDENTITY, onPivot)
                    }
                }
            }
        }
        if (focusNotes) return@LazyColumn
        item(key = "dork_controls") {
            KaeruCard(accent = KaeruTokens.Cyan) {
                SectionHeader("OSINT Dork Studio", count = dorks.size, accent = KaeruTokens.Cyan) {
                    FilterChip(selected = showComposer, onClick = { showComposer = !showComposer }, label = { Text("Composer", fontSize = 13.sp) })
                }
                Spacer(Modifier.height(4.dp))
                OptionList(SearchEngine.values().map { it.label }, searchEngine.label) { picked ->
                    SearchEngine.values().firstOrNull { it.label == picked }?.let { engineId = it.id }
                }
                Spacer(Modifier.height(4.dp))
                OptionMultiChips(DorkCategory.values().map { it.id to it.label }, categoryIds) { id ->
                    categoryIds = if (id in categoryIds && categoryIds.size > 1) categoryIds - id else categoryIds + id
                }
            }
        }
        if (showComposer) {
            item(key = "composer") {
                SectionCard("Custom Dork Composer (${searchEngine.label})") {
                    OptionSwitch("Scope target with site:<host>", useSiteOp) { useSiteOp = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = opFiletype, onValueChange = { opFiletype = it.take(24) }, label = { Text("filetype:") }, placeholder = { Text("pdf") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = opInurl, onValueChange = { opInurl = it.take(40) }, label = { Text("inurl:") }, placeholder = { Text("admin") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = opIntitle, onValueChange = { opIntitle = it.take(40) }, label = { Text("intitle:") }, placeholder = { Text("index of") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = opIntext, onValueChange = { opIntext = it.take(40) }, label = { Text("intext:") }, placeholder = { Text("password") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = opExclude, onValueChange = { opExclude = it.take(40) }, label = { Text("-exclude") }, placeholder = { Text("www blog") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = opExtra, onValueChange = { opExtra = it.take(64) }, label = { Text("Extra terms") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(customQuery.ifBlank { "(enter a target or operator above)" }, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Emerald)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = customQuery.isNotBlank(), onClick = { openHttpUrl(ctx, searchEngine.searchUrl(customQuery)) }) { Text("Open in ${searchEngine.label}") }
                        OutlinedButton(enabled = customQuery.isNotBlank(), onClick = { copyText(ctx, "dork query", customQuery) }) { Text("Copy Query") }
                    }
                }
            }
        }
        items(dorks, key = { it.label + "|" + it.url }) { d ->
            KaeruCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(d.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            StatusPill(d.category.label, KaeruTokens.SlateMuted)
                        }
                        Text(d.description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        d.queryPreview?.let { q ->
                            Text(q, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Cyan, maxLines = 2)
                        }
                    }
                    IconButton(onClick = { copyText(ctx, d.label, d.queryPreview ?: d.url) }) {
                        Icon(Icons.Filled.ContentCopy, "Copy query or URL")
                    }
                    IconButton(onClick = { openHttpUrl(ctx, d.url) }) {
                        Icon(Icons.Filled.OpenInBrowser, "Open in browser", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotePivotRow(
    label: String,
    items: List<String>,
    dest: OsintTab,
    onPivot: (String, OsintTab) -> Unit,
) {
    if (items.isEmpty()) return
    Spacer(Modifier.height(4.dp))
    Text("$label (${items.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = KaeruTokens.Cyan)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.take(20).forEach { v ->
            AssistChip(
                onClick = { onPivot(v, dest) },
                label = { Text(v.take(40), fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
            )
        }
    }
}
