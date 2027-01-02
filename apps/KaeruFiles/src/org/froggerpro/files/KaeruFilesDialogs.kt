// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline tool dialogs & panels for KaeruFiles: Storage Analyzer, Exact Duplicate Finder,
// Checksum Studio & Verifier, Selectable Shred Policy, and Batch Metadata Scrubber.
package org.froggerpro.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import java.io.File
import java.util.Locale

private enum class StorageViewMode(val label: String) {
    FOLDERS("Top Folders"),
    FILES("Top Files"),
}

/** Recursive directory size breakdown: Top Largest Subfolders + Top Largest Files. */
@Composable
internal fun StorageAnalyzerDialog(
    rootDir: File,
    includeHidden: Boolean,
    onJumpFolder: (File) -> Unit,
    onInspectFile: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var analysis by remember { mutableStateOf<FileForensics.StorageAnalysis?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(StorageViewMode.FOLDERS) }
    var nonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(rootDir.absolutePath, includeHidden, nonce) {
        loading = true
        error = null
        val res = FileForensics.analyzeStorage(rootDir, includeHidden = includeHidden, topN = 25)
        res.onSuccess { analysis = it }.onFailure { error = it.message ?: "Scan failed" }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color(0xFF08080B), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0D0D11))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Storage Analyzer", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            rootDir.absolutePath,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(enabled = !loading, onClick = { nonce++ }) { Icon(Icons.Default.Refresh, "Rescan", tint = KaeruTokens.Emerald) }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Column(Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))

                error?.let {
                    Text("Error: $it", color = KaeruTokens.Crimson, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                }

                analysis?.let { data ->
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Total Size", FileOps.formatBytes(data.totalBytes), KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                        MetricTile("Files", "${data.totalFiles}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                        MetricTile("Folders", "${data.totalDirs}", KaeruTokens.Violet, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (m in StorageViewMode.values()) {
                            val count = if (m == StorageViewMode.FOLDERS) data.topFolders.size else data.topFiles.size
                            FilterChip(
                                selected = mode == m,
                                onClick = { mode = m },
                                label = { Text("${m.label} ($count)", fontSize = 13.sp) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    val list = if (mode == StorageViewMode.FOLDERS) data.topFolders else data.topFiles
                    val denom = data.totalBytes.coerceAtLeast(1L)
                    if (list.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("No items found in ${rootDir.name}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(list, key = { it.file.absolutePath }) { entry ->
                                val frac = (entry.totalBytes.toDouble() / denom.toDouble()).toFloat().coerceIn(0f, 1f)
                                val pct = String.format(Locale.US, "%.1f%%", frac * 100f)
                                Card(
                                    Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                        onDismiss()
                                        if (mode == StorageViewMode.FOLDERS) onJumpFolder(entry.file)
                                        else onInspectFile(entry.file)
                                    },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                if (mode == StorageViewMode.FOLDERS) Icons.Default.Folder else Icons.Default.Description,
                                                null,
                                                tint = if (mode == StorageViewMode.FOLDERS) KaeruTokens.Emerald else KaeruTokens.Cyan,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                entry.relPath,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                FileOps.formatBytes(entry.totalBytes),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = KaeruTokens.Emerald,
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { frac },
                                            modifier = Modifier.fillMaxWidth().height(4.dp),
                                            color = if (mode == StorageViewMode.FOLDERS) KaeruTokens.Emerald else KaeruTokens.Cyan,
                                        )
                                        Text(
                                            if (mode == StorageViewMode.FOLDERS) "$pct of folder · ${entry.fileCount} files · tap to open"
                                            else "$pct of folder · tap to inspect",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/** 3-stage exact duplicate finder (size -> 4 KiB partial -> full SHA-256) with safe selective delete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DuplicateFinderDialog(
    rootDir: File,
    includeHidden: Boolean,
    onFilesChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var scan by remember { mutableStateOf<FileForensics.DuplicateScanResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var checkedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var nonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(rootDir.absolutePath, includeHidden, nonce) {
        loading = true
        error = null
        checkedPaths = emptySet()
        val res = FileForensics.findDuplicates(rootDir, includeHidden = includeHidden)
        res.onSuccess { scan = it }.onFailure { error = it.message ?: "Duplicate scan failed" }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color(0xFF08080B), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0D0D11))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Exact Duplicate Finder", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Size → 4 KiB hash → full SHA-256 · ${rootDir.name}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(enabled = !loading, onClick = { nonce++ }) { Icon(Icons.Default.Refresh, "Rescan", tint = KaeruTokens.Emerald) }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Column(Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))

                error?.let {
                    Text("Error: $it", color = KaeruTokens.Crimson, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                }
                statusMsg?.let {
                    Text(it, color = KaeruTokens.Emerald, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                }

                scan?.let { result ->
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Scanned", "${result.scannedFiles}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                        MetricTile("Groups", "${result.groups.size}", if (result.groups.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber, modifier = Modifier.weight(1f))
                        MetricTile("Wasted", FileOps.formatBytes(result.totalWastedBytes), if (result.totalWastedBytes > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    if (result.groups.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                enabled = !loading,
                                onClick = {
                                    // Select all extra copies, always keeping the first file in each group
                                    val extras = HashSet<String>()
                                    for (g in result.groups) {
                                        for (f in g.files.drop(1)) extras.add(f.absolutePath)
                                    }
                                    checkedPaths = extras
                                },
                            ) { Text("Select Extra Copies", fontSize = 13.sp) }
                            if (checkedPaths.isNotEmpty()) {
                                OutlinedButton(onClick = { checkedPaths = emptySet() }) {
                                    Text("Clear (${checkedPaths.size})", fontSize = 13.sp)
                                }
                                Button(
                                    enabled = !loading,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirmDelete = true },
                                ) {
                                    Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Delete ${checkedPaths.size}", fontSize = 13.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    if (result.groups.isEmpty() && !loading) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("No exact duplicate files found under ${rootDir.name}.", color = KaeruTokens.Emerald, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        val rootPrefix = rootDir.absolutePath.trimEnd('/')
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(result.groups, key = { it.sha256 }) { grp ->
                                KaeruCard(accent = KaeruTokens.Amber) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "${grp.files.size} copies · ${FileOps.formatBytes(grp.sizeBytes)} each",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                            StatusPill("WASTES ${FileOps.formatBytes(grp.wastedBytes)}", KaeruTokens.Crimson)
                                        }
                                        Text(
                                            "SHA-256: ${grp.sha256.take(24)}…",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                        grp.files.forEachIndexed { idx, f ->
                                            val sel = f.absolutePath in checkedPaths
                                            val rel = f.absolutePath.removePrefix(rootPrefix).trimStart('/')
                                            Row(
                                                Modifier.fillMaxWidth().toggleable(sel, role = Role.Checkbox) {
                                                    checkedPaths = if (sel) checkedPaths - f.absolutePath else checkedPaths + f.absolutePath
                                                },
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Checkbox(
                                                    checked = sel,
                                                    onCheckedChange = null, // the whole row toggles
                                                    modifier = Modifier.padding(12.dp),
                                                )
                                                Column(Modifier.weight(1f)) {
                                                    Text(rel, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    if (idx == 0) {
                                                        Text("Keep (primary)", fontSize = 13.sp, color = KaeruTokens.Emerald)
                                                    }
                                                }
                                                TextButton(
                                                    enabled = !loading,
                                                    onClick = {
                                                        scope.launch {
                                                            val res = FileOps.deletePath(f)
                                                            statusMsg = res.fold(
                                                                { "Deleted ${f.name}" },
                                                                { "Delete failed: ${it.message}" },
                                                            )
                                                            onFilesChanged()
                                                            nonce++
                                                        }
                                                    },
                                                ) { Text("Delete", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (confirmDelete) {
        val allGroupCleared = scan?.groups?.any { g -> g.files.all { it.absolutePath in checkedPaths } } == true
        KaeruAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${checkedPaths.size} duplicate file(s)?") },
            text = {
                Text(
                    if (allGroupCleared) {
                        "Warning: at least one duplicate group has ALL copies selected, so no copy will remain for that file. Continue?"
                    } else {
                        "Deletes the ${checkedPaths.size} selected duplicate copy(ies). At least one copy of every group remains intact."
                    },
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        val targets = checkedPaths.map(::File).filter { it.exists() }
                        confirmDelete = false
                        scope.launch {
                            loading = true
                            var ok = 0
                            for (t in targets) {
                                if (FileOps.deletePath(t).isSuccess) ok++
                            }
                            statusMsg = "Deleted $ok / ${targets.size} duplicate file(s)."
                            onFilesChanged()
                            nonce++
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Checksum Studio & Verifier: MD5/SHA-1/SHA-256/SHA-512/CRC32, instant hash verify, and .sha256sums manifest generator. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChecksumStudioDialog(
    targetFile: File?,
    currentDir: File,
    manifestFiles: List<File>,
    onManifestCreated: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selectedAlgos by remember {
        mutableStateOf(setOf(FileForensics.HashAlgo.SHA256, FileForensics.HashAlgo.SHA512))
    }
    var hashes by remember(targetFile?.absolutePath) { mutableStateOf<Map<FileForensics.HashAlgo, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var expectedInput by remember { mutableStateOf("") }
    var manifestPreview by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(targetFile?.absolutePath, selectedAlgos) {
        if (targetFile != null && targetFile.isFile) {
            loading = true
            val res = FileForensics.computeHashes(targetFile, selectedAlgos)
            res.onSuccess { hashes = it }.onFailure { statusMsg = "Hash error: ${it.message}" }
            loading = false
        }
    }

    // Auto-verify against computed hashes (auto-select matching algorithm by hex length when possible)
    val verification = remember(expectedInput, hashes) {
        if (expectedInput.isBlank() || hashes.isEmpty()) null
        else {
            val (clean, inferred) = FileForensics.parseExpectedHash(expectedInput)
            if (clean.isEmpty()) null
            else {
                val chosenAlgo = inferred?.takeIf { it in hashes } ?: hashes.keys.first()
                val actual = hashes[chosenAlgo].orEmpty()
                FileForensics.verifyHashString(actual, expectedInput, chosenAlgo)
            }
        }
    }

    val ctx = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color(0xFF08080B), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0D0D11))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Checksum Studio & Verifier", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            targetFile?.name ?: "Folder: ${currentDir.name} (${manifestFiles.size} files)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Column(Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))

                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (targetFile != null && targetFile.isFile) {
                        KaeruCard(accent = KaeruTokens.Cyan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Algorithms", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (algo in FileForensics.HashAlgo.values()) {
                                        val isOn = algo in selectedAlgos
                                        FilterChip(
                                            selected = isOn,
                                            onClick = {
                                                val next = if (isOn) selectedAlgos - algo else selectedAlgos + algo
                                                if (next.isNotEmpty()) selectedAlgos = next
                                            },
                                            label = { Text(algo.label, fontSize = 13.sp) },
                                        )
                                    }
                                }
                                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                                SelectionContainer {
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        val entries = hashes.entries.toList()
                                        entries.forEachIndexed { idx, (algo, digest) ->
                                            KvRow(
                                                key = algo.label,
                                                value = digest,
                                                valueColor = KaeruTokens.Cyan,
                                                onCopy = { copyText(ctx, algo.label, digest) },
                                            )
                                            if (idx < entries.lastIndex) HorizontalDivider(color = KaeruTokens.BorderSubtle)
                                        }
                                    }
                                }
                            }
                        }

                        // Verify Expected Hash card
                        KaeruCard(
                            accent = when {
                                verification == null -> MaterialTheme.colorScheme.outlineVariant
                                verification.matches -> KaeruTokens.Emerald
                                else -> KaeruTokens.Crimson
                            },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Verify Expected Hash", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                    verification?.let { v ->
                                        StatusPill(
                                            if (v.matches) "MATCH (${v.algorithm.label})" else "MISMATCH (${v.algorithm.label})",
                                            if (v.matches) KaeruTokens.Emerald else KaeruTokens.Crimson,
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = expectedInput,
                                    onValueChange = { expectedInput = it },
                                    singleLine = true,
                                    label = { Text("Paste hex hash or sha256sum line") },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val (_, inferredAlgo) = FileForensics.parseExpectedHash(expectedInput)
                                if (inferredAlgo != null && inferredAlgo !in selectedAlgos) {
                                    OutlinedButton(onClick = { selectedAlgos = selectedAlgos + inferredAlgo }) {
                                        Text("Enable ${inferredAlgo.label} to verify", fontSize = 13.sp)
                                    }
                                }
                                verification?.let { v ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(
                                            if (v.matches) Icons.Default.CheckCircle else Icons.Default.Error,
                                            null,
                                            tint = if (v.matches) KaeruTokens.Emerald else KaeruTokens.Crimson,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            if (v.matches) "Digest matches expected ${v.algorithm.label} checksum byte-for-byte."
                                            else "Digest does NOT match expected ${v.algorithm.label} checksum!",
                                            fontSize = 13.sp,
                                            color = if (v.matches) KaeruTokens.Emerald else KaeruTokens.Crimson,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Generate .sha256sums Manifest card
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Generate .sha256sums Manifest", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "Computes GNU sha256sum entries for ${manifestFiles.size} file(s) and writes a portable .sha256sums manifest file inside ${currentDir.name}/.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                enabled = !loading && manifestFiles.isNotEmpty(),
                                onClick = {
                                    scope.launch {
                                        loading = true
                                        val outFile = FileOps.uniqueTarget(currentDir, "${currentDir.name}.sha256sums")
                                        val res = FileForensics.generateSha256Manifest(manifestFiles, currentDir, outFile)
                                        res.onSuccess { (text, saved) ->
                                            manifestPreview = text
                                            statusMsg = "Saved manifest: ${saved?.name ?: "checksums.sha256sums"}"
                                            onManifestCreated(statusMsg!!)
                                        }.onFailure {
                                            statusMsg = "Manifest failed: ${it.message}"
                                        }
                                        loading = false
                                    }
                                },
                            ) { Text("Generate .sha256sums (${manifestFiles.size} files)") }
                            statusMsg?.let {
                                Text(it, fontSize = 11.sp, color = KaeruTokens.Emerald, fontFamily = FontFamily.Monospace)
                            }
                            manifestPreview?.let { preview ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    SelectionContainer {
                                        Text(
                                            preview.take(4096),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/** Selectable Shred Policy dialog (1-Pass Random, 2-Pass Random+Zero, 3-Pass DoD + optional filename obfuscation). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShredPolicyDialog(
    targets: List<File>,
    busy: Boolean,
    onConfirm: (CryptoOps.ShredPolicy, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var policy by remember { mutableStateOf(CryptoOps.ShredPolicy.TWO_PASS_RANDOM_ZERO) }
    var obfuscateName by remember { mutableStateOf(true) }

    val title = if (targets.size == 1) "Securely delete ${targets[0].name}?"
    else "Securely delete ${targets.size} item(s)?"

    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Overwrite Policy", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (p in CryptoOps.ShredPolicy.values()) {
                        FilterChip(
                            selected = policy == p,
                            onClick = { policy = p },
                            label = { Text(p.label, fontSize = 13.sp) },
                        )
                    }
                }
                Text(policy.description, fontSize = 11.sp, color = KaeruTokens.Cyan, fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = obfuscateName, onCheckedChange = { obfuscateName = it })
                    Text("Obfuscate filename before unlink (rename to random hex)", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Best effort on flash storage (wear leveling can keep old blocks until reused; Android FBE protects them). For strict deniability, store files inside a LUKS2 vault.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { onConfirm(policy, obfuscateName) },
            ) { Text("Shred (${policy.passes}-Pass)") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Offline Binary Triage, Stego/Polyglot, Entropy & ELF Hardening inspector dialog. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BinaryTriageDialog(
    file: File,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<BinaryTriage.TriageReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        loading = true
        error = null
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { BinaryTriage.triageFile(file) }
        }
        res.onSuccess { report = it }.onFailure { error = it.message ?: "Triage failed" }
        loading = false
    }

    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Binary Triage: ${file.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let {
                    Text("Error: $it", color = KaeruTokens.Crimson, fontSize = 13.sp)
                }
                report?.let { r ->
                    KvRow("Magic", "${r.magic.id} · ${r.magic.label}")
                    KvRow("Size", FileOps.formatBytes(r.size.toLong()))
                    KvRow("SHA-256", r.sha256.take(24) + "…")
                    KvRow("Whole entropy", String.format(Locale.US, "%.4f / 8.0", r.entropy.whole))
                    KvRow(
                        "4 KiB windows",
                        String.format(
                            Locale.US,
                            "peak %.4f · min %.4f (%d)",
                            r.entropy.peakWindow,
                            r.entropy.minWindow,
                            r.entropy.windowCount,
                        ),
                    )
                    if (r.trailing.containerType != "NONE") {
                        val trText = when {
                            r.trailing.truncated -> "${r.trailing.containerType} truncated (end marker missing)"
                            r.trailing.polyglotWarning -> "${r.trailing.trailingBytes} B trailing after ${r.trailing.containerType}" +
                                (r.trailing.trailingMagic?.let { " ($it)" } ?: "")
                            else -> "Clean after ${r.trailing.containerType} end (${r.trailing.markerOffset} B)"
                        }
                        KvRow("Polyglot check", trText)
                    }
                    r.elf?.takeIf { it.valid }?.let { elf ->
                        Text("ELF Hardening (ELF${elf.elfClass} ${elf.endian.uppercase(Locale.US)} ${elf.elfType})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (elf.hardeningApplies) {
                                StatusPill(if (elf.isPie) "PIE" else "NO PIE", if (elf.isPie) KaeruTokens.Emerald else KaeruTokens.Crimson)
                                StatusPill(if (elf.nxEnabled) "NX" else "NO NX", if (elf.nxEnabled) KaeruTokens.Emerald else KaeruTokens.Crimson)
                                StatusPill(if (elf.hasRelro) "RELRO" else "NO RELRO", if (elf.hasRelro) KaeruTokens.Emerald else KaeruTokens.Amber)
                            }
                            StatusPill(if (elf.stripped) "STRIPPED" else "SYMBOLS", if (elf.stripped) KaeruTokens.Cyan else KaeruTokens.Amber)
                        }
                    }
                    if (r.warnings.isNotEmpty()) {
                        HorizontalDivider(color = KaeruTokens.BorderSubtle)
                        for (w in r.warnings) {
                            Text("• $w", color = KaeruTokens.Crimson, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            report?.let { r ->
                TextButton(onClick = {
                    val summary = buildString {
                        appendLine("file=${r.name}")
                        appendLine("size=${r.size}")
                        appendLine("sha256=${r.sha256}")
                        appendLine("magic=${r.magic.id}")
                        appendLine("entropy_whole=${r.entropy.whole}")
                        appendLine("entropy_peak=${r.entropy.peakWindow}")
                        appendLine("trailing_bytes=${r.trailing.trailingBytes}")
                        r.warnings.forEach { appendLine("warning=$it") }
                    }.trimEnd()
                    copyText(ctx, "Binary triage", summary)
                }) { Text("Copy report") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Verifiable Secure-Wipe Receipt dialog (zero file contents, canonical sorted-key JSON). */
@Composable
internal fun WipeReceiptDialog(
    receipts: List<BinaryTriage.WipeReceipt>,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val jsonAll = remember(receipts) {
        if (receipts.size == 1) receipts[0].toCanonicalJson()
        else "[" + receipts.joinToString(",") { it.toCanonicalJson() } + "]"
    }
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Secure-Wipe Receipt${if (receipts.size > 1) "s (${receipts.size})" else ""}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (r in receipts.take(5)) {
                    KvRow(r.sanitizedName, "${r.originalBytes} B · ${r.passes}p · ${if (r.verified) "VERIFIED" else "UNVERIFIED"}")
                }
                if (receipts.size > 5) {
                    Text("+${receipts.size - 5} more receipt(s)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SelectionContainer {
                    Text(
                        jsonAll,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = KaeruTokens.Cyan,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { copyText(ctx, "Wipe receipt", jsonAll) }) {
                Text("Copy JSON")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** Batch Folder EXIF / GPS / PNG Metadata Scanner & Scrubber rendered inside the Metadata tab. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchMetadataScrubberSection(
    storageRoot: File,
    currentDir: File,
    busy: Boolean,
    onRunBusy: (suspend () -> Unit) -> Unit,
    onMessage: (String) -> Unit,
    onFilesChanged: () -> Unit,
) {
    val presetTargets = remember(storageRoot.absolutePath, currentDir.absolutePath) {
        listOf(
            "Current (${currentDir.name})" to currentDir,
            "DCIM" to File(storageRoot, "DCIM"),
            "Download" to File(storageRoot, "Download"),
            "Pictures" to File(storageRoot, "Pictures"),
        )
    }
    var selectedTargetIdx by remember { mutableIntStateOf(0) }
    var scanResult by remember { mutableStateOf<FileForensics.BatchMetadataScan?>(null) }
    var checkedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmOverwriteAll by remember { mutableStateOf(false) }

    val targetDir = presetTargets.getOrNull(selectedTargetIdx)?.second ?: currentDir

    KaeruCard(accent = KaeruTokens.Amber) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Batch Folder EXIF / GPS / PNG Scrubber", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                StatusPill("BATCH", KaeruTokens.Amber)
            }
            Text(
                "Scans JPEG, PNG, and WebP files recursively for GPS coordinates, camera serials/models, and ancillary PNG metadata chunks. Defaults to saving safe _clean copies.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                presetTargets.forEachIndexed { idx, (label, _) ->
                    FilterChip(
                        selected = selectedTargetIdx == idx,
                        onClick = { selectedTargetIdx = idx },
                        label = { Text(label, fontSize = 13.sp) },
                    )
                }
            }
            Button(
                enabled = !busy,
                onClick = {
                    if (!targetDir.exists() || !targetDir.isDirectory) {
                        onMessage("Folder does not exist: ${targetDir.absolutePath}")
                        return@Button
                    }
                    onRunBusy {
                        val res = FileForensics.scanFolderMetadata(targetDir)
                        res.onSuccess { rep ->
                            scanResult = rep
                            checkedPaths = rep.leakingItems.map { it.file.absolutePath }.toSet()
                        }.onFailure {
                            onMessage("Scan failed: ${it.message}")
                        }
                    }
                },
            ) { Text("Scan ${targetDir.name} for Metadata Leaks") }

            scanResult?.let { rep ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetricTile("Images", "${rep.totalImages}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                    MetricTile("Leaking", "${rep.leakingItems.size}", if (rep.leakingItems.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber, modifier = Modifier.weight(1f))
                    MetricTile("GPS Leaks", "${rep.gpsCount}", if (rep.gpsCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                }

                if (rep.leakingItems.isEmpty()) {
                    Text(
                        "Clean — 0 leaking images found in ${rep.root.name} (${rep.totalImages} scanned).",
                        color = KaeruTokens.Emerald,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(
                            enabled = !busy && checkedPaths.isNotEmpty(),
                            onClick = {
                                val targets = rep.leakingItems.map { it.file }.filter { it.absolutePath in checkedPaths }
                                onRunBusy {
                                    val res = FileForensics.batchScrubImages(targets, overwriteOriginals = false)
                                    res.onSuccess { (ok, errs) ->
                                        onMessage(
                                            "Saved $ok / ${targets.size} clean copy(ies) (originals kept)." +
                                                if (errs.isNotEmpty()) "\nErrors:\n" + errs.take(5).joinToString("\n") else "",
                                        )
                                        onFilesChanged()
                                    }.onFailure { onMessage("Batch scrub failed: ${it.message}") }
                                }
                            },
                        ) { Text("Save ${checkedPaths.size} Clean Copies", fontSize = 13.sp) }

                        OutlinedButton(
                            enabled = !busy && checkedPaths.isNotEmpty(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            onClick = { confirmOverwriteAll = true },
                        ) { Text("Overwrite Originals…", fontSize = 13.sp) }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (item in rep.leakingItems.take(40)) {
                            val checked = item.file.absolutePath in checkedPaths
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, if (item.gps != null) KaeruTokens.Crimson.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                                    checkedPaths = if (checked) checkedPaths - item.file.absolutePath else checkedPaths + item.file.absolutePath
                                },
                            ) {
                                Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null, // the whole row toggles
                                        modifier = Modifier.padding(12.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(item.relPath, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(item.summary, fontSize = 13.sp, color = if (item.gps != null) KaeruTokens.Crimson else MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (item.gps != null) StatusPill("GPS", KaeruTokens.Crimson)
                                        }
                                    }
                                }
                            }
                        }
                        if (rep.leakingItems.size > 40) {
                            Text(
                                "… and ${rep.leakingItems.size - 40} more leaking image(s) included in selection.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmOverwriteAll) {
        val rep = scanResult
        KaeruAlertDialog(
            onDismissRequest = { confirmOverwriteAll = false },
            title = { Text("Overwrite ${checkedPaths.size} original image(s)?") },
            text = {
                Text(
                    "This replaces the ${checkedPaths.size} selected original image(s) in-place with scrubbed versions (lossless segment/chunk stripping for JPEG/PNG). This cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmOverwriteAll = false
                        val targets = rep?.leakingItems?.map { it.file }?.filter { it.absolutePath in checkedPaths }.orEmpty()
                        onRunBusy {
                            val res = FileForensics.batchScrubImages(targets, overwriteOriginals = true)
                            res.onSuccess { (ok, errs) ->
                                onMessage(
                                    "Scrubbed $ok / ${targets.size} image(s) in-place." +
                                        if (errs.isNotEmpty()) "\nErrors:\n" + errs.take(5).joinToString("\n") else "",
                                )
                                onFilesChanged()
                                scanResult = FileForensics.scanFolderMetadata(targetDir).getOrNull()
                                checkedPaths = scanResult?.leakingItems?.map { it.file.absolutePath }?.toSet().orEmpty()
                            }.onFailure { onMessage("Batch scrub failed: ${it.message}") }
                        }
                    },
                ) { Text("Overwrite In-Place") }
            },
            dismissButton = { TextButton(onClick = { confirmOverwriteAll = false }) { Text("Cancel") } },
        )
    }
}
