// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS All-in-One Hardened File, Archive, Cloud (SAF) & LUKS2 Vault Manager UI
// (zero INTERNET permission, FLAG_SECURE default).
package org.froggerpro.files

import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.AnimatedVisibility
import org.froggerpro.common.HeroArt
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import java.io.File
import org.froggerpro.common.TabRequest

private enum class FilesTab { FILES, VAULTS, CLOUD, ROOT, METADATA }
private enum class SortMode(val label: String) { NAME("Name"), SIZE("Size"), DATE("Date") }

private data class SharedImageEvent(val uri: Uri, val seq: Long)

private data class SharedTextEvent(val text: String, val subject: String?, val seq: Long)

/** Deep link from another Kaeru app: open a folder/file or jump to the Vaults tab. */
private data class OpenRequest(val path: String?, val vaults: Boolean, val seq: Long)

private data class DirEntry(
    val file: File,
    val isDir: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
) {
    val sortName = file.name.lowercase()
}

private enum class FileGroup(val label: String, val extensions: Set<String> = emptySet()) {
    ALL("All"), FOLDERS("Folders"),
    IMAGES("Images", setOf("jpg","jpeg","webp","png","gif","avif","heic","bmp","svg")),
    DOCUMENTS("Documents", setOf("txt","md","pdf","doc","docx","odt","csv","xls","xlsx","ppt","pptx")),
    MEDIA("Audio & video", setOf("mp3","m4a","ogg","flac","wav","opus","mp4","mkv","mov","webm")),
    ARCHIVES("Archives", setOf("zip","tar","gz","xz","bz2","rar","7z","zst")), APKS("APKs", setOf("apk","apks","xapk"));
    fun accepts(entry: DirEntry) = when (this) {
        ALL -> true
        FOLDERS -> entry.isDir
        else -> !entry.isDir && entry.sortName.substringAfterLast('.', "") in extensions
    }
}

private data class ClipboardFile(val file: File, val move: Boolean)

class MainActivity : ComponentActivity() {
    private val sharedImage: MutableState<SharedImageEvent?> = mutableStateOf(null)
    private val sharedText: MutableState<SharedTextEvent?> = mutableStateOf(null)
    private val openRequest: MutableState<OpenRequest?> = mutableStateOf(null)
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private var shareSeq = 0L
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        // Hardened default: block screenshots and recents preview thumbnails.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        handleShare(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(FilesTab.FILES.name, "Browse files"),
                KaeruShortcuts.Entry(FilesTab.VAULTS.name, "Vaults"),
                KaeruShortcuts.Entry(FilesTab.METADATA.name, "Clean metadata", "Clean photo metadata"),
            ),
        )
        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KaeruFilesApp(
                        lifecycle = this@MainActivity.lifecycle,
                        sharedImage = sharedImage,
                        sharedText = sharedText,
                        openRequest = openRequest,
                        tabRequest = tabRequest,
                        secureScreen = secureFlag.value,
                        onToggleSecure = { on ->
                            secureFlag.value = on
                            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(i: Intent?) {
        if (i == null) return
        tabRequest.read(i)
        try {
            val openPath = i.getStringExtra("kaeru_open_path")?.takeIf { it.isNotBlank() && it.length <= 4096 }
            val openVaults = i.getBooleanExtra("kaeru_open_vaults", false)
            if (openPath != null || openVaults) openRequest.value = OpenRequest(openPath, openVaults, ++shareSeq)
            if (i.action == Intent.ACTION_SEND && i.type?.startsWith("image/") == true) {
                val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (u?.scheme == android.content.ContentResolver.SCHEME_CONTENT && !u.authority.isNullOrEmpty()) {
                    sharedImage.value = SharedImageEvent(u, ++shareSeq)
                }
            } else if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
                val text = i.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.take(256 * 1024)
                if (!text.isNullOrEmpty()) {
                    val subj = i.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.take(80)
                    sharedText.value = SharedTextEvent(text, subj, ++shareSeq)
                }
            }
        } catch (_: BadParcelableException) {
            return
        } catch (_: ClassCastException) {
            return
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun KaeruFilesApp(
    lifecycle: Lifecycle,
    sharedImage: MutableState<SharedImageEvent?>,
    sharedText: MutableState<SharedTextEvent?>,
    openRequest: MutableState<OpenRequest?>,
    tabRequest: TabRequest,
    secureScreen: Boolean,
    onToggleSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(FilesTab.FILES) }
    tabRequest.Handle { name -> FilesTab.entries.firstOrNull { it.name == name }?.let { tab = it } }

    // Local file browser state
    val storageRoot = remember { Environment.getExternalStorageDirectory() }
    var curDir by remember { mutableStateOf(storageRoot) }
    var dirNonce by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
    var canGoUp by remember { mutableStateOf(false) }
    var storageStats by remember { mutableStateOf(FileOps.StorageStats(0L, 0L)) }
    var query by remember { mutableStateOf("") }
    var deepSearch by remember { mutableStateOf(false) }
    var deepSearchMode by remember { mutableStateOf(FileForensics.DeepSearchMode.FILENAME) }
    var searchHits by remember { mutableStateOf<List<FileForensics.DeepSearchHit>>(emptyList()) }
    val viewPrefs = remember { ctx.getSharedPreferences("file_view", 0) }
    var group by remember(curDir, deepSearch) { mutableStateOf(FileGroup.ALL) }
    var sortMode by remember { mutableStateOf(SortMode.values().firstOrNull {
        it.name == viewPrefs.getString("sort", null)
    } ?: SortMode.NAME) }
    var showHidden by remember { mutableStateOf(false) }
    var gridMode by remember { mutableStateOf(viewPrefs.getBoolean("grid", false)) }
    LaunchedEffect(sortMode, gridMode) {
        viewPrefs.edit().putBoolean("grid", gridMode).putString("sort", sortMode.name).apply()
    }
    var multiSelected by remember(curDir, query, showHidden, deepSearch) { mutableStateOf<Set<String>>(emptySet()) }
    var imagePreviewFile by remember { mutableStateOf<File?>(null) }
    var viewerTarget by remember { mutableStateOf<Pair<File, ViewerTab>?>(null) }
    var storageAnalyzerDir by remember { mutableStateOf<File?>(null) }
    var showDuplicateFinder by remember { mutableStateOf(false) }
    var checksumStudioTarget by remember { mutableStateOf<Pair<File?, List<File>>?>(null) }
    var clipboard by remember { mutableStateOf<ClipboardFile?>(null) }
    val rootPath = remember { mutableStateOf("/") }

    // Selection & busy/message state (reference-counted so overlapping work never gets stuck)
    var selected by remember { mutableStateOf<File?>(null) }
    var busyCount by remember { mutableIntStateOf(0) }
    val busy = busyCount > 0
    var msg by remember { mutableStateOf<String?>(null) }
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewText by remember { mutableStateOf<String?>(null) }

    // File/folder creation & rename dialogs
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<File?>(null) }
    var trashTargets by remember { mutableStateOf<List<File>>(emptyList()) }
    var showTrash by remember { mutableStateOf(false) }
    val trash = remember { TrashBin(File(storageRoot, TrashBin.FOLDER)) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    var trashCount by remember { mutableStateOf(0) }

    // Crypto / EXIF / Metadata dialogs
    var encryptTarget by remember { mutableStateOf<File?>(null) }
    var encryptFolderTarget by remember { mutableStateOf<File?>(null) }
    var decryptTarget by remember { mutableStateOf<File?>(null) }
    var shredTargets by remember { mutableStateOf<List<File>>(emptyList()) }
    var wipeReceipts by remember { mutableStateOf<List<BinaryTriage.WipeReceipt>>(emptyList()) }
    var triageTarget by remember { mutableStateOf<File?>(null) }
    var exifReport by remember { mutableStateOf<CryptoOps.ExifReport?>(null) }
    var exifFile by remember { mutableStateOf<File?>(null) }
    var exifSharedUri by remember { mutableStateOf<Uri?>(null) }
    var pngMetadataReport by remember { mutableStateOf<FileForensics.PngMetadataReport?>(null) }
    var pdfMetadataReport by remember { mutableStateOf<FileForensics.PdfMetadataReport?>(null) }
    var metadataDocLabel by remember { mutableStateOf<String?>(null) }

    // Vault state & root-backed vault browser
    var vaults by remember { mutableStateOf<List<CryptoOps.Vault>>(emptyList()) }
    var rootOk by remember { mutableStateOf(true) }
    var cryptsetupOk by remember { mutableStateOf(true) }
    var createVault by remember { mutableStateOf(false) }
    var openVaultTarget by remember { mutableStateOf<CryptoOps.Vault?>(null) }
    var shredVaultTarget by remember { mutableStateOf<CryptoOps.Vault?>(null) }
    var activeVaultName by remember { mutableStateOf<String?>(null) }
    var vaultRelPath by remember { mutableStateOf("") }
    var vaultEntries by remember { mutableStateOf<List<FileOps.VaultEntry>>(emptyList()) }
    var showVaultNewFolder by remember { mutableStateOf(false) }
    var importToVaultFile by remember { mutableStateOf<File?>(null) }

    // Cloud / SAF Drives state
    var safMounts by remember { mutableStateOf<List<CloudSafOps.SafMount>>(emptyList()) }
    var activeSafMount by remember { mutableStateOf<CloudSafOps.SafMount?>(null) }
    var safDocStack by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) } // (docId, label)
    var safItems by remember { mutableStateOf<List<CloudSafOps.SafItem>>(emptyList()) }
    var showSafNewFolder by remember { mutableStateOf(false) }

    val snackbar = remember { SnackbarHostState() }

    /** Short confirmations. Errors and long output use [msg], a dialog that can be read and copied. */
    fun notice(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }

    fun <T> report(res: Result<T>, ok: (T) -> String, failed: (Throwable) -> String) {
        res.onSuccess { notice(ok(it)) }.onFailure { msg = failed(it) }
    }

    /** Result of a root helper: its own output when it printed any, else [ok] or [failed]. */
    fun reportRoot(rc: Int, out: String, ok: String, failed: String) {
        val text = out.trim()
        if (rc == 0 && '\n' !in text) notice(text.ifEmpty { ok }) else msg = text.ifEmpty { if (rc == 0) ok else "$failed ($rc)" }
    }

    fun withBusy(block: suspend () -> Unit) {
        scope.launch {
            busyCount++
            try {
                block()
            } catch (e: Exception) {
                msg = e.message ?: "Operation failed"
            } finally {
                busyCount = (busyCount - 1).coerceAtLeast(0)
            }
        }
    }

    fun triggerReloadDir() { dirNonce++ }

    fun reloadVaults() = withBusy {
        rootOk = CryptoOps.hasRoot()
        if (rootOk) {
            vaults = CryptoOps.listVaults().first
            cryptsetupOk = CryptoOps.hasCryptsetup()
            val av = activeVaultName
            if (av != null && vaults.none { it.name == av && it.state == CryptoOps.Vault.State.OPEN }) {
                activeVaultName = null
                vaultRelPath = ""
                vaultEntries = emptyList()
            }
        } else {
            vaults = emptyList()
            cryptsetupOk = false
            activeVaultName = null
        }
    }

    fun reloadVaultDir(vName: String, rel: String) = withBusy {
        val res = FileOps.listVaultDir(vName, rel)
        res.onSuccess { vaultEntries = it }
            .onFailure { msg = "Vault browse failed: ${it.message}" }
    }

    fun reloadSafMounts() {
        safMounts = CloudSafOps.listMounts(ctx)
    }

    fun reloadSafDir(mount: CloudSafOps.SafMount, docId: String?) = withBusy {
        val res = CloudSafOps.listChildren(ctx, mount.treeUri, docId)
        res.onSuccess { safItems = it }
            .onFailure { msg = "Cloud/SAF read failed: ${it.message}" }
    }

    // SAF tree picker (Nextcloud, Drive, OwnCloud, WebDAV/rclone SAF, USB OTG, SD card)
    val safTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            CloudSafOps.persistMount(ctx, uri)
            reloadSafMounts()
            val added = CloudSafOps.listMounts(ctx).firstOrNull { it.treeUri == uri }
            if (added != null) {
                activeSafMount = added
                val rootId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: ""
                safDocStack = listOf(rootId to added.label)
                reloadSafDir(added, rootId)
            }
        }
    }

    // Quick single-file import from any Cloud/SAF provider into current local folder
    val safQuickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            withBusy {
                val name = FileOps.queryDisplayName(ctx, uri) ?: "imported_file"
                val res = CloudSafOps.downloadToLocal(ctx, uri, name, curDir)
                report(
                    res,
                    { "Imported '${it.name}' to ${curDir.name}/" },
                    { "Import failed: ${it.message}" },
                )
                triggerReloadDir()
            }
        }
    }

    fun inspectLocalMetadata(file: File) {
        exifFile = file
        exifSharedUri = null
        metadataDocLabel = file.name
        pngMetadataReport = null
        pdfMetadataReport = null
        exifReport = null
        tab = FilesTab.METADATA
        withBusy {
            val magic = withContext(Dispatchers.IO) { FileForensics.detectMagic(file) }
            if (magic.id == "PDF" || file.extension.equals("pdf", ignoreCase = true)) {
                pdfMetadataReport = withContext(Dispatchers.IO) { FileForensics.inspectPdfMetadata(file) }
            } else {
                exifReport = CryptoOps.readExif(file).getOrElse {
                    CryptoOps.ExifReport(file.name, null, listOf("Error" to (it.message ?: "failed")))
                }
                if (magic.id == "PNG" || file.extension.equals("png", ignoreCase = true)) {
                    pngMetadataReport = withContext(Dispatchers.IO) {
                        runCatching { java.io.FileInputStream(file).buffered().use { FileForensics.inspectPngChunks(it) } }.getOrNull()
                    }
                }
            }
        }
    }

    // In-tab document picker for the Metadata tab (images, PNGs, and PDFs)
    val metadataDocPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            withBusy {
                val displayName = FileOps.queryDisplayName(ctx, uri) ?: "document"
                exifFile = null
                metadataDocLabel = displayName
                pngMetadataReport = null
                pdfMetadataReport = null
                exifReport = null
                val mime = ctx.contentResolver.getType(uri).orEmpty().lowercase()
                val isPdf = mime == "application/pdf" || displayName.lowercase().endsWith(".pdf")
                if (isPdf) {
                    exifSharedUri = null
                    val bytes = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                                val buf = ByteArray(512 * 1024)
                                val n = ins.read(buf).coerceAtLeast(0)
                                buf.copyOf(n)
                            }
                        }.getOrNull()
                    }
                    pdfMetadataReport = bytes?.let { FileForensics.inspectPdfMetadata(it) }
                        ?: FileForensics.PdfMetadataReport(null, listOf("Error" to "Could not read PDF header"), false)
                } else {
                    exifSharedUri = uri
                    exifReport = CryptoOps.readExifUri(ctx, uri).getOrElse {
                        CryptoOps.ExifReport(displayName, null, listOf("Error" to (it.message ?: "failed")))
                    }
                    if (mime == "image/png" || displayName.lowercase().endsWith(".png")) {
                        pngMetadataReport = withContext(Dispatchers.IO) {
                            runCatching {
                                ctx.contentResolver.openInputStream(uri)?.buffered()?.use { FileForensics.inspectPngChunks(it) }
                            }.getOrNull()
                        }
                    }
                }
            }
        }
    }

    // Auto-cancelling directory load (re-sorts in memory when only sortMode changes)
    var rawEntries by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
    LaunchedEffect(curDir, dirNonce, showHidden) {
        val dir = curDir
        val (loaded, parentReadable, stats) = withContext(Dispatchers.IO) {
            val raw = dir.listFiles().orEmpty()
                .filter { showHidden || !it.name.startsWith(".") }
                .map { f ->
                    val isDir = f.isDirectory
                    DirEntry(f, isDir, if (isDir) 0L else f.length(), f.lastModified())
                }
            val p = dir.parentFile
            val canUp = p != null && p.canRead()
            Triple(raw, canUp, FileOps.storageStats(storageRoot))
        }
        rawEntries = loaded
        trashCount = withContext(Dispatchers.IO) {
            trash.removeOlderThan(TrashBin.KEEP_MS)
            trash.list().size
        }
        canGoUp = parentReadable
        storageStats = stats
    }
    LaunchedEffect(rawEntries, sortMode) {
        entries = when (sortMode) {
            SortMode.NAME -> rawEntries.sortedWith(compareBy({ !it.isDir }, { it.sortName }))
            SortMode.SIZE -> rawEntries.sortedWith(compareBy<DirEntry> { !it.isDir }.thenByDescending { it.sizeBytes }.thenBy { it.sortName })
            SortMode.DATE -> rawEntries.sortedWith(compareBy<DirEntry> { !it.isDir }.thenByDescending { it.lastModified }.thenBy { it.sortName })
        }
    }

    // Auto-cancelling recursive / advanced search
    LaunchedEffect(curDir, query, deepSearch, deepSearchMode, showHidden) {
        if (!deepSearch) {
            searchHits = emptyList()
            return@LaunchedEffect
        }
        val needsQuery = deepSearchMode == FileForensics.DeepSearchMode.FILENAME ||
            deepSearchMode == FileForensics.DeepSearchMode.CONTENT
        if (needsQuery && query.trim().length < 2) {
            searchHits = emptyList()
            return@LaunchedEffect
        }
        if (query.isNotBlank()) delay(250)
        busyCount++
        try {
            searchHits = FileForensics.searchAdvanced(
                root = curDir,
                mode = deepSearchMode,
                query = query,
                includeHidden = showHidden,
            )
        } finally {
            busyCount = (busyCount - 1).coerceAtLeast(0)
        }
    }

    LaunchedEffect(sharedImage.value) {
        val ev = sharedImage.value ?: return@LaunchedEffect
        tab = FilesTab.METADATA
        exifFile = null
        exifSharedUri = ev.uri
        pdfMetadataReport = null
        pngMetadataReport = null
        metadataDocLabel = FileOps.queryDisplayName(ctx, ev.uri) ?: "Shared image"
        exifReport = CryptoOps.readExifUri(ctx, ev.uri)
            .getOrElse { CryptoOps.ExifReport("Shared image", null, listOf("Error" to (it.message ?: "failed"))) }
        pngMetadataReport = withContext(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openInputStream(ev.uri)?.buffered()?.use { FileForensics.inspectPngChunks(it) }
            }.getOrNull()
        }
    }

    // Deep links from other Kaeru apps. Only paths inside shared storage are honoured: the
    // launcher activity is exported, so any app can send these extras.
    LaunchedEffect(openRequest.value) {
        val req = openRequest.value ?: return@LaunchedEffect
        if (req.vaults) {
            tab = FilesTab.VAULTS
            selected = null
            openRequest.value = null
            return@LaunchedEffect
        }
        val path = checkNotNull(req.path)
        val target = withContext(Dispatchers.IO) {
            runCatching {
                val root = storageRoot.canonicalFile
                val file = File(path).canonicalFile
                file.takeIf { (it == root || it.path.startsWith(root.path + "/")) && it.exists() }
            }.getOrNull()
        }
        if (openRequest.value != req) return@LaunchedEffect
        openRequest.value = null
        if (target == null) {
            msg = ctx.getString(R.string.cannot_open_path, path)
            return@LaunchedEffect
        }
        tab = FilesTab.FILES
        deepSearch = false
        query = ""
        multiSelected = emptySet()
        selected = null
        if (target.isDirectory) {
            curDir = target
        } else {
            target.parentFile?.let { curDir = it }
            selected = target
        }
    }

    var hasAllFiles by remember {
        mutableStateOf(if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
                if (granted != hasAllFiles) {
                    hasAllFiles = granted
                    if (granted) triggerReloadDir()
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // Back navigation across local directories, deep search, vault browser, and Cloud/SAF folders
    BackHandler(
        enabled = (tab == FilesTab.FILES && (deepSearch || (canGoUp && curDir != storageRoot))) ||
            (tab == FilesTab.VAULTS && activeVaultName != null) ||
            (tab == FilesTab.CLOUD && activeSafMount != null),
    ) {
        when (tab) {
            FilesTab.FILES -> {
                if (deepSearch) {
                    deepSearch = false
                } else {
                    curDir.parentFile?.takeIf { it.canRead() }?.let { curDir = it; query = "" }
                }
            }
            FilesTab.VAULTS -> {
                val vn = activeVaultName ?: return@BackHandler
                if (vaultRelPath.isBlank()) {
                    activeVaultName = null
                    vaultEntries = emptyList()
                } else {
                    val up = vaultRelPath.substringBeforeLast('/', "")
                    vaultRelPath = up
                    reloadVaultDir(vn, up)
                }
            }
            FilesTab.CLOUD -> {
                val m = activeSafMount ?: return@BackHandler
                if (safDocStack.size <= 1) {
                    activeSafMount = null
                    safDocStack = emptyList()
                    safItems = emptyList()
                } else {
                    val next = safDocStack.dropLast(1)
                    safDocStack = next
                    reloadSafDir(m, next.last().first)
                }
            }
            FilesTab.ROOT, FilesTab.METADATA -> {}
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_files),
                subtitle = "OFFLINE · ${if (secureScreen) "SCREEN LOCK ON" else "UNMASKED"} · ${entries.size} ITEMS",
                icon = Icons.Default.Folder,
                accent = KaeruTokens.Emerald,
                flagSecure = secureScreen,
                onToggleFlagSecure = onToggleSecure,
                actions = {
                    if (tab == FilesTab.FILES) {
                        IconButton(onClick = { gridMode = !gridMode }) {
                            Icon(
                                if (gridMode) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                contentDescription = "Toggle grid/list",
                                tint = KaeruTokens.Emerald,
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            val navColors = NavigationBarItemDefaults.colors(
                selectedIconColor = KaeruTokens.Emerald,
                selectedTextColor = KaeruTokens.Emerald,
                indicatorColor = Color(0xFF0F3524),
                unselectedIconColor = KaeruTokens.SlateMuted,
                unselectedTextColor = KaeruTokens.SlateMuted,
            )
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                NavigationBar(containerColor = Color(0xFF0D0D11), tonalElevation = 0.dp) {
                    NavigationBarItem(tab == FilesTab.FILES, { tab = FilesTab.FILES }, { Icon(Icons.Default.Folder, null) }, label = { Text(stringResource(R.string.app_name)) }, colors = navColors)
                    NavigationBarItem(tab == FilesTab.VAULTS, { tab = FilesTab.VAULTS; reloadVaults() }, { Icon(Icons.Default.Lock, null) }, label = { Text(stringResource(R.string.vaults)) }, colors = navColors)
                    NavigationBarItem(tab == FilesTab.CLOUD, { tab = FilesTab.CLOUD; reloadSafMounts() }, { Icon(Icons.Default.Cloud, null) }, label = { Text(stringResource(R.string.cloud_tab)) }, colors = navColors)
                    NavigationBarItem(tab == FilesTab.ROOT, { tab = FilesTab.ROOT }, { Icon(Icons.Default.Shield, null) }, label = { Text(stringResource(R.string.root_tab)) }, colors = navColors)
                    NavigationBarItem(tab == FilesTab.METADATA, { tab = FilesTab.METADATA }, { Icon(Icons.Default.CleaningServices, null) }, label = { Text(stringResource(R.string.exif)) }, colors = navColors)
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            when (tab) {
                FilesTab.FILES -> {
                    if (!hasAllFiles) {
                        Card(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.grant_all_files_access_to_browse_encrypt), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Button(onClick = {
                                    if (Build.VERSION.SDK_INT >= 30) {
                                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                                    }
                                }) { Text(stringResource(R.string.grant)) }
                            }
                        }
                    }

                    // Artwork and free space, only at the top folder and only until the list is scrolled
                    val listTop by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemIndex == 0 } }
                    AnimatedVisibility(curDir == storageRoot && listTop && !deepSearch && query.isBlank() && multiSelected.isEmpty()) {
                        HeroPanel(
                            eyebrow = "",
                            title = if (storageStats.totalBytes > 0L) FileOps.formatBytes(storageStats.freeBytes) + " free" else "This phone",
                            body = if (storageStats.totalBytes > 0L) "of " + FileOps.formatBytes(storageStats.totalBytes) else "",
                            accent = if (storageStats.usedFraction > 0.92f) KaeruTokens.Amber else KaeruTokens.Emerald,
                            modifier = Modifier.padding(bottom = 8.dp),
                            art = HeroArt.STANCE,
                        ) {
                            LinearProgressIndicator(progress = { storageStats.usedFraction }, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    // Quick shortcuts
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(onClick = { showTrash = true }, label = { Text(if (trashCount > 0) "Trash ($trashCount)" else "Trash", fontSize = 13.sp) })
                        for ((label, path) in listOf(
                            "Storage" to storageRoot.absolutePath,
                            "Download" to File(storageRoot, "Download").absolutePath,
                            "Documents" to File(storageRoot, "Documents").absolutePath,
                            "DCIM" to File(storageRoot, "DCIM").absolutePath,
                            "Lab" to File(storageRoot, "Download/kaeru-lab").absolutePath,
                        )) {
                            AssistChip(
                                onClick = {
                                    val f = File(path)
                                    if (f.exists()) {
                                        curDir = f
                                        query = ""
                                        deepSearch = false
                                    } else {
                                        notice("$label folder does not exist yet ($path).")
                                    }
                                },
                                label = { Text(label, fontSize = 13.sp) },
                            )
                        }
                    }

                    // Breadcrumb bar + New Folder
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (canGoUp) {
                            IconButton(onClick = { curDir.parentFile?.let { curDir = it; query = ""; multiSelected = emptySet() } }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up")
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            BreadcrumbBar(root = storageRoot, current = curDir) { dest ->
                                curDir = dest
                                query = ""
                                deepSearch = false
                                multiSelected = emptySet()
                            }
                        }
                        IconButton(onClick = { showNewFolderDialog = true }) {
                            Icon(Icons.Default.CreateNewFolder, "New folder", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    FolderBreakdownBar(remember(entries) { entries.map { it.file } })

                    if (multiSelected.isNotEmpty()) {
                        Card(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${multiSelected.size} selected", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { multiSelected = emptySet() }) { Text("Clear", fontSize = 13.sp) }
                                }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TextButton(enabled = !busy, onClick = {
                                        val targets = multiSelected.map(::File).filter { it.exists() }
                                        multiSelected = emptySet()
                                        withBusy {
                                            val res = FileOps.createCombinedZip(targets, curDir, "bundle_${curDir.name}")
                                            report(
                                                res,
                                                { "Created combined ZIP: ${it.name} (${targets.size} item(s))" },
                                                { "Combined ZIP failed: ${it.message}" },
                                            )
                                            triggerReloadDir()
                                        }
                                    }) { Text("1 ZIP", fontSize = 13.sp) }
                                    TextButton(enabled = !busy, onClick = {
                                        val targets = multiSelected.map(::File).filter { it.exists() }
                                        multiSelected = emptySet()
                                        withBusy {
                                            val res = FileOps.createCombinedTarGz(targets, curDir, "bundle_${curDir.name}")
                                            report(
                                                res,
                                                { "Created combined TAR.GZ: ${it.name} (${targets.size} item(s))" },
                                                { "Combined TAR.GZ failed: ${it.message}" },
                                            )
                                            triggerReloadDir()
                                        }
                                    }) { Text("1 TAR.GZ", fontSize = 13.sp) }
                                    TextButton(enabled = !busy, onClick = {
                                        val targets = multiSelected.map(::File).filter { it.isFile }
                                        if (targets.isEmpty()) {
                                            notice("Select at least one regular file for .sha256sums manifest.")
                                        } else {
                                            checksumStudioTarget = targets.firstOrNull() to targets
                                        }
                                    }) { Text(".sha256", fontSize = 13.sp) }
                                    TextButton(enabled = !busy, onClick = {
                                        val targets = multiSelected.map(::File).filter { it.exists() }
                                        if (targets.isNotEmpty()) trashTargets = targets
                                    }) { Text("Trash", fontSize = 13.sp) }
                                    TextButton(enabled = !busy, onClick = {
                                        val targets = multiSelected.map(::File).filter { it.exists() }
                                        if (targets.isNotEmpty()) shredTargets = targets
                                    }) { Text("Shred…", fontSize = 13.sp, color = KaeruTokens.Crimson) }
                                }
                            }
                        }
                    }

                    // Search + Sort + Hidden + Recursive Search + Offline Forensics/Storage Toolbelt
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        label = {
                            Text(
                                if (!deepSearch) stringResource(R.string.filter_files)
                                else when (deepSearchMode) {
                                    FileForensics.DeepSearchMode.FILENAME -> "Filename search under ${curDir.name} (min 2 chars)"
                                    FileForensics.DeepSearchMode.CONTENT -> "Content grep inside text/code under ${curDir.name}"
                                    FileForensics.DeepSearchMode.LARGE -> "Optional name filter (showing files >10 MB)"
                                    FileForensics.DeepSearchMode.RECENT -> "Optional name filter (showing modified in 24h)"
                                    FileForensics.DeepSearchMode.ENCRYPTED -> "Optional name filter (showing .kaeru files)"
                                },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        FilterChip(
                            selected = deepSearch,
                            onClick = { deepSearch = !deepSearch },
                            label = { Text("Deep Search", fontSize = 13.sp) },
                        )
                        AssistChip(
                            onClick = { storageAnalyzerDir = curDir },
                            label = { Text("Storage", fontSize = 13.sp) },
                        )
                        AssistChip(
                            onClick = { showDuplicateFinder = true },
                            label = { Text("Duplicates", fontSize = 13.sp) },
                        )
                        AssistChip(
                            onClick = {
                                val filesInDir = entries.filter { !it.isDir }.map { it.file }
                                checksumStudioTarget = null to filesInDir
                            },
                            label = { Text("Checksum", fontSize = 13.sp) },
                        )
                        FilterChip(
                            selected = showHidden,
                            onClick = { showHidden = !showHidden },
                            label = { Text("Hidden", fontSize = 13.sp) },
                        )
                        AssistChip(
                            onClick = {
                                val all = SortMode.values()
                                sortMode = all[(sortMode.ordinal + 1) % all.size]
                            },
                            label = { Text("Sort: ${sortMode.label}", fontSize = 13.sp) },
                        )
                        AssistChip(
                            onClick = { safQuickImport.launch(arrayOf("*/*")) },
                            label = { Text("Import Cloud/SAF", fontSize = 13.sp) },
                        )
                    }
                    if (deepSearch) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                        ) {
                            for (modeOpt in FileForensics.DeepSearchMode.values()) {
                                FilterChip(
                                    selected = deepSearchMode == modeOpt,
                                    onClick = { deepSearchMode = modeOpt },
                                    label = { Text(modeOpt.label, fontSize = 13.sp) },
                                )
                            }
                        }
                    }

                    // Clipboard Paste banner
                    clipboard?.let { cb ->
                        Card(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${if (cb.move) "Move" else "Copy"}: ${cb.file.name}",
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 14.sp,
                                )
                                TextButton(enabled = !busy, onClick = {
                                    clipboard = null
                                    withBusy {
                                        val res = FileOps.copyOrMove(cb.file, curDir, cb.move)
                                        report(
                                            res,
                                            { "${if (cb.move) "Moved" else "Copied"} to ${it.name}" },
                                            { "Paste failed: ${it.message}" },
                                        )
                                        triggerReloadDir()
                                    }
                                }) { Text("Paste Here") }
                                TextButton(onClick = { clipboard = null }) { Text(stringResource(R.string.cancel)) }
                            }
                        }
                    }

                    if (deepSearch) {
                        val needsQuery = deepSearchMode == FileForensics.DeepSearchMode.FILENAME ||
                            deepSearchMode == FileForensics.DeepSearchMode.CONTENT
                        if (needsQuery && query.trim().length < 2) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(
                                    if (deepSearchMode == FileForensics.DeepSearchMode.CONTENT) {
                                        "Type at least 2 characters to grep inside text/code files (up to 2 MB each)."
                                    } else {
                                        "Type at least 2 characters to search recursively."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (searchHits.isEmpty() && !busy) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("No matches found under ${curDir.name} (${deepSearchMode.label}).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(searchHits, key = { it.file.absolutePath }) { hit ->
                                    Card(
                                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                            if (hit.isDir) {
                                                curDir = hit.file
                                                deepSearch = false
                                                query = ""
                                            } else {
                                                selected = hit.file
                                            }
                                        },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    ) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                if (hit.isDir) Icons.Default.Folder
                                                else if (hit.file.name.endsWith(".kaeru")) Icons.Default.EnhancedEncryption
                                                else Icons.Default.Description,
                                                null,
                                                tint = if (hit.isDir || hit.file.name.endsWith(".kaeru")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(hit.file.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                    hit.lineNumber?.let { ln ->
                                                        StatusPill("L$ln", KaeruTokens.Cyan)
                                                    }
                                                }
                                                Text(
                                                    "${hit.relPath}${if (!hit.isDir) " · ${FileOps.formatBytes(hit.sizeBytes)}" else ""}",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                hit.snippet?.let { sn ->
                                                    Text(
                                                        sn,
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = KaeruTokens.Emerald,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val shown = remember(entries, query, group) {
                            val q = query.trim().lowercase()
                            if (q.isEmpty() && group == FileGroup.ALL) entries
                            else entries.filter { group.accepts(it) && it.sortName.contains(q) }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (choice in FileGroup.values()) {
                                FilterChip(selected = group == choice, onClick = {
                                    if (group != choice) multiSelected = emptySet()
                                    group = choice
                                }, label = { Text(if (group == choice) "${choice.label} · ${shown.size}" else choice.label) })
                            }
                        }
                        val filtering = group != FileGroup.ALL || query.isNotBlank()
                        if (shown.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                EmptyStateCard(
                                    icon = Icons.Default.Folder,
                                    title = if (filtering) "No matching files" else "Empty folder",
                                    subtitle = if (filtering) "Try another category or clear the search." else "Create a new folder or import from Cloud/SAF.",
                                    actionLabel = if (filtering) "Clear Filter" else "New Folder",
                                    onAction = { if (filtering) { query = ""; group = FileGroup.ALL } else showNewFolderDialog = true },
                                )
                            }
                        } else if (gridMode) {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Adaptive(minSize = 104.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                gridItems(shown, key = { it.file.absolutePath }) { entry ->
                                    val f = entry.file
                                    val isSel = f.absolutePath in multiSelected
                                    val isEnc = !entry.isDir && f.name.endsWith(".kaeru")
                                    Card(
                                        Modifier.fillMaxWidth().semantics { this.selected = isSel }.combinedClickable(
                                            role = Role.Button,
                                            onLongClickLabel = if (isSel) "Deselect" else "Select",
                                            onClick = {
                                                if (multiSelected.isNotEmpty()) {
                                                    multiSelected = if (isSel) multiSelected - f.absolutePath else multiSelected + f.absolutePath
                                                } else if (entry.isDir) {
                                                    curDir = f; query = ""
                                                } else if (isImageFile(f)) {
                                                    imagePreviewFile = f
                                                } else {
                                                    selected = f
                                                }
                                            },
                                            onLongClick = {
                                                multiSelected = if (isSel) multiSelected - f.absolutePath else multiSelected + f.absolutePath
                                            },
                                        ),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                        ),
                                        border = BorderStroke(
                                            1.dp,
                                            when {
                                                isSel -> KaeruTokens.Emerald
                                                isEnc -> KaeruTokens.Emerald.copy(alpha = 0.45f)
                                                else -> MaterialTheme.colorScheme.outlineVariant
                                            },
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Column(
                                            Modifier.padding(8.dp).fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Box {
                                                FileThumb(file = f, isDir = entry.isDir, size = 64.dp)
                                                if (isSel) {
                                                    Icon(
                                                        Icons.Default.CheckCircle,
                                                        contentDescription = null,
                                                        tint = KaeruTokens.Emerald,
                                                        modifier = Modifier.align(Alignment.TopEnd).size(18.dp),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                f.name,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                if (entry.isDir) "Folder" else FileOps.formatBytes(entry.sizeBytes),
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), state = listState) {
                                items(shown, key = { it.file.absolutePath }) { entry ->
                                    val f = entry.file
                                    val isSel = f.absolutePath in multiSelected
                                    val isEnc = f.name.endsWith(".kaeru")
                                    val isApk = f.extension.equals("apk", ignoreCase = true)
                                    Column(
                                        Modifier.fillMaxWidth().semantics { this.selected = isSel }.combinedClickable(
                                            role = Role.Button,
                                            onLongClickLabel = if (isSel) "Deselect" else "Select",
                                            onClick = {
                                                if (multiSelected.isNotEmpty()) {
                                                    multiSelected = if (isSel) multiSelected - f.absolutePath else multiSelected + f.absolutePath
                                                } else if (entry.isDir) {
                                                    curDir = f; query = ""
                                                } else if (isImageFile(f)) {
                                                    imagePreviewFile = f
                                                } else {
                                                    selected = f
                                                }
                                            },
                                            onLongClick = {
                                                multiSelected = if (isSel) multiSelected - f.absolutePath else multiSelected + f.absolutePath
                                            },
                                        ).background(if (isSel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                                    ) {
                                        Row(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            FileThumb(file = f, isDir = entry.isDir, size = 40.dp)
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(f.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        (if (entry.isDir) "Folder" else FileOps.formatBytes(entry.sizeBytes)) +
                                                            " · " + relativeAge(entry.lastModified),
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                    if (isEnc) StatusPill("AES-GCM", KaeruTokens.Emerald)
                                                    if (isApk) StatusPill("APK", KaeruTokens.Cyan)
                                                }
                                            }
                                            IconButton(onClick = { selected = f }) {
                                                Icon(Icons.Default.MoreVert, "Actions", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        HorizontalDivider(color = KaeruTokens.BorderSubtle)
                                    }
                                }
                            }
                        }
                    }
                }

                FilesTab.VAULTS -> {
                    val browsingVault = activeVaultName
                    if (browsingVault != null) {
                        // Root-backed LUKS2 Vault File Browser
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                if (vaultRelPath.isBlank()) {
                                    activeVaultName = null
                                    vaultEntries = emptyList()
                                } else {
                                    val up = vaultRelPath.substringBeforeLast('/', "")
                                    vaultRelPath = up
                                    reloadVaultDir(browsingVault, up)
                                }
                            }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                            Column(Modifier.weight(1f)) {
                                Text("Vault: $browsingVault", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    "/${vaultRelPath.trimStart('/')}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { showVaultNewFolder = true }) {
                                Icon(Icons.Default.CreateNewFolder, "New vault folder", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                            AssistChip(enabled = !busy, onClick = { reloadVaultDir(browsingVault, vaultRelPath) }, label = { Text("Refresh", fontSize = 13.sp) })
                            clipboard?.let { cb ->
                                AssistChip(
                                    enabled = !busy,
                                    onClick = {
                                        withBusy {
                                            val (rc, out) = FileOps.vaultImport(browsingVault, cb.file, vaultRelPath)
                                            val cleanup = if (rc == 0 && cb.move) {
                                                if (cb.file.isFile) CryptoOps.shredFile(cb.file) else FileOps.deletePath(cb.file)
                                            } else null
                                            if (cleanup?.isSuccess == true) {
                                                clipboard = null
                                            }
                                            if (cleanup?.isFailure == true) {
                                                msg = "Imported into vault, but could not remove the original: ${cleanup.exceptionOrNull()?.message.orEmpty()}"
                                            } else reportRoot(rc, out, "Imported into vault.", "Import failed")
                                            reloadVaultDir(browsingVault, vaultRelPath)
                                        }
                                    },
                                    label = { Text("Import '${cb.file.name}'", fontSize = 13.sp) },
                                )
                            }
                            AssistChip(
                                enabled = !busy,
                                onClick = {
                                    withBusy {
                                        val (rc, out) = CryptoOps.closeVault(browsingVault)
                                        activeVaultName = null
                                        vaultRelPath = ""
                                        vaultEntries = emptyList()
                                        reportRoot(rc, out, "Vault locked.", "Could not lock the vault")
                                        reloadVaults()
                                    }
                                },
                                label = { Text("Lock Vault", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) },
                            )
                        }
                        if (vaultEntries.isEmpty() && !busy) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                EmptyStateCard(
                                    icon = Icons.Default.LockOpen,
                                    title = "Vault folder is empty",
                                    subtitle = "Copy a file in the Files tab (or use Import into Vault) to store files inside this encrypted LUKS2 volume.",
                                    actionLabel = "New Folder",
                                    onAction = { showVaultNewFolder = true },
                                )
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(vaultEntries, key = { it.relPath }) { ve ->
                                    Card(
                                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                            if (ve.isDir) {
                                                vaultRelPath = ve.relPath
                                                reloadVaultDir(browsingVault, ve.relPath)
                                            }
                                        },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    ) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                if (ve.isDir) Icons.Default.Folder else Icons.Default.Lock,
                                                null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(ve.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    if (ve.isDir) "Vault folder" else FileOps.formatBytes(ve.sizeBytes),
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            TextButton(enabled = !busy, onClick = {
                                                withBusy {
                                                    val exportDir = File(storageRoot, "Download/KaeruVaultExport")
                                                    val (rc, out) = FileOps.vaultExport(browsingVault, ve.relPath, exportDir)
                                                    reportRoot(rc, out, "Exported to Download/KaeruVaultExport", "Export failed")
                                                }
                                            }) { Text("Export", fontSize = 13.sp) }
                                            TextButton(enabled = !busy, onClick = {
                                                withBusy {
                                                    val (rc, out) = FileOps.vaultRemove(browsingVault, ve.relPath)
                                                    reportRoot(rc, out, "Removed from vault.", "Remove failed")
                                                    reloadVaultDir(browsingVault, vaultRelPath)
                                                }
                                            }) { Text("Shred", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val openVaultCount = vaults.count { it.state == CryptoOps.Vault.State.OPEN }
                        val lockedVaultCount = vaults.size - openVaultCount
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HeroPanel(
                                eyebrow = "",
                                title = stringResource(R.string.luks2_encrypted_vaults),
                                body = stringResource(R.string.hardware_accelerated_dm_crypt_containers),
                                accent = if (openVaultCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
                            ) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(if (rootOk) "ROOT OK" else "NO ROOT", if (rootOk) KaeruTokens.Emerald else KaeruTokens.Crimson)
                                    StatusPill(if (cryptsetupOk) "CRYPTSETUP OK" else "NO CRYPTSETUP", if (cryptsetupOk) KaeruTokens.Cyan else KaeruTokens.Crimson)
                                    StatusPill("$openVaultCount UNLOCKED", if (openVaultCount > 0) KaeruTokens.Amber else KaeruTokens.SlateMuted)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MetricTile("Vaults", "${vaults.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                                MetricTile("Unlocked", "$openVaultCount", if (openVaultCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                                MetricTile("Locked", "$lockedVaultCount", KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                            }
                            KaeruCard(accent = KaeruTokens.Emerald) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(enabled = !busy && cryptsetupOk, onClick = { createVault = true }) { Text(stringResource(R.string.vault_create)) }
                                        OutlinedButton(enabled = !busy, onClick = { reloadVaults() }) { Text(stringResource(R.string.refresh)) }
                                        Button(
                                            enabled = !busy,
                                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                            onClick = {
                                                withBusy {
                                                    val (rc, out) = CryptoOps.runRoot("sh /system_ext/bin/kaeru-vault close-all")
                                                    reportRoot(rc, out, "All vaults locked.", "Could not lock every vault")
                                                    reloadVaults()
                                                }
                                            },
                                        ) { Text(stringResource(R.string.lock_all_vaults)) }
                                    }
                                    if (!rootOk) {
                                        Text(
                                            "Root access is required for LUKS2 vaults. Grant root to Kaeru Files in KernelSU-Next and tap Refresh.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    } else if (!cryptsetupOk) {
                                        Text(stringResource(R.string.vault_no_cryptsetup), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                    if (vaults.isEmpty()) {
                                        Text(stringResource(R.string.vault_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    for (v in vaults) {
                                        val isOpen = v.state == CryptoOps.Vault.State.OPEN
                                        val stateText = when (v.state) {
                                            CryptoOps.Vault.State.OPEN -> stringResource(R.string.vault_state_open)
                                            CryptoOps.Vault.State.MAPPED -> stringResource(R.string.vault_state_mapped)
                                            CryptoOps.Vault.State.LOCKED -> stringResource(R.string.vault_state_locked)
                                        }
                                        val stateColor = when (v.state) {
                                            CryptoOps.Vault.State.OPEN -> KaeruTokens.Amber
                                            CryptoOps.Vault.State.MAPPED -> KaeruTokens.Cyan
                                            CryptoOps.Vault.State.LOCKED -> KaeruTokens.Emerald
                                        }
                                        val vShape = RoundedCornerShape(14.dp)
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(vShape)
                                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                .border(1.dp, stateColor.copy(alpha = 0.35f), vShape)
                                                .padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Box(
                                                    Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(stateColor.copy(alpha = 0.14f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        if (isOpen) Icons.Default.LockOpen else Icons.Default.Lock,
                                                        contentDescription = null,
                                                        tint = stateColor,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(v.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Spacer(Modifier.height(2.dp))
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        StatusPill(v.size, KaeruTokens.Cyan)
                                                        StatusPill(stateText.uppercase(), stateColor)
                                                    }
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (isOpen) {
                                                    AssistChip(
                                                        enabled = !busy,
                                                        onClick = {
                                                            activeVaultName = v.name
                                                            vaultRelPath = ""
                                                            reloadVaultDir(v.name, "")
                                                        },
                                                        label = { Text(stringResource(R.string.vault_browse)) },
                                                    )
                                                    AssistChip(enabled = !busy, onClick = {
                                                        withBusy {
                                                            val (rc, out) = CryptoOps.closeVault(v.name)
                                                            reportRoot(rc, out, "Vault locked.", "Could not lock the vault")
                                                            reloadVaults()
                                                        }
                                                    }, label = { Text(stringResource(R.string.vault_close)) })
                                                } else {
                                                    AssistChip(enabled = !busy && cryptsetupOk, onClick = { openVaultTarget = v }, label = { Text(stringResource(R.string.vault_open)) })
                                                }
                                                AssistChip(enabled = !busy, onClick = { shredVaultTarget = v }, label = { Text(stringResource(R.string.vault_shred), color = KaeruTokens.Crimson) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FilesTab.CLOUD -> {
                    val mount = activeSafMount
                    if (mount != null && safDocStack.isNotEmpty()) {
                        val curDocId = safDocStack.last().first
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                if (safDocStack.size <= 1) {
                                    activeSafMount = null
                                    safDocStack = emptyList()
                                    safItems = emptyList()
                                } else {
                                    val next = safDocStack.dropLast(1)
                                    safDocStack = next
                                    reloadSafDir(mount, next.last().first)
                                }
                            }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                            Column(Modifier.weight(1f)) {
                                Text(mount.label, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(safDocStack.joinToString(" / ") { it.second }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { showSafNewFolder = true }) {
                                Icon(Icons.Default.CreateNewFolder, "New cloud folder", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                            AssistChip(enabled = !busy, onClick = { reloadSafDir(mount, curDocId) }, label = { Text("Refresh", fontSize = 13.sp) })
                            clipboard?.takeIf { it.file.isFile }?.let { cb ->
                                AssistChip(
                                    enabled = !busy,
                                    onClick = {
                                        withBusy {
                                            val res = CloudSafOps.uploadLocalFile(ctx, mount.treeUri, curDocId, cb.file)
                                            report(
                                                res,
                                                { "Uploaded '$it' to ${mount.label}" },
                                                { "Upload failed: ${it.message}" },
                                            )
                                            reloadSafDir(mount, curDocId)
                                        }
                                    },
                                    label = { Text("Upload '${cb.file.name}'", fontSize = 13.sp) },
                                )
                            }
                        }
                        if (safItems.isEmpty() && !busy) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("Empty folder. Copy a local file (or encrypted .kaeru archive) in Files tab to upload here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(safItems, key = { it.docId }) { item ->
                                    Card(
                                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                            if (item.isDir) {
                                                safDocStack = safDocStack + (item.docId to item.name)
                                                reloadSafDir(mount, item.docId)
                                            }
                                        },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    ) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                if (item.isDir) Icons.Default.Folder else Icons.Default.Cloud,
                                                null,
                                                tint = if (item.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    if (item.isDir) "Folder" else FileOps.formatBytes(item.sizeBytes),
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (!item.isDir) {
                                                TextButton(enabled = !busy, onClick = {
                                                    withBusy {
                                                        val dl = File(storageRoot, "Download")
                                                        val res = CloudSafOps.downloadToLocal(ctx, item.uri, item.name, dl)
                                                        report(
                                                            res,
                                                            { "Downloaded to Download/${it.name}" },
                                                            { "Download failed: ${it.message}" },
                                                        )
                                                    }
                                                }) { Text("Download", fontSize = 13.sp) }
                                            }
                                            TextButton(enabled = !busy, onClick = {
                                                withBusy {
                                                    val res = CloudSafOps.deleteDocument(ctx, item.uri)
                                                    report(
                                                        res,
                                                        { "Deleted '${item.name}'" },
                                                        { "Delete failed: ${it.message}" },
                                                    )
                                                    reloadSafDir(mount, curDocId)
                                                }
                                            }) { Text("Delete", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HeroPanel(
                                eyebrow = "",
                                title = "Cloud & External Drives",
                                body = "Attach Nextcloud, ownCloud, Syncthing, WebDAV/rclone SAF providers, USB OTG drives, or SD cards while keeping Kaeru Files 100% offline. Encrypt sensitive files to .kaeru before upload.",
                                accent = KaeruTokens.Cyan,
                            ) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill("ZERO INTERNET", KaeruTokens.Emerald)
                                    StatusPill("${safMounts.size} ATTACHED", KaeruTokens.Cyan)
                                }
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = { safTreePicker.launch(null) }) { Text("Attach Cloud / Drive Folder") }
                                    OutlinedButton(onClick = { safQuickImport.launch(arrayOf("*/*")) }) { Text("Pick Single Cloud File") }
                                }
                            }
                            if (safMounts.isEmpty()) {
                                EmptyStateCard(
                                    icon = Icons.Default.Cloud,
                                    title = "No external drives attached",
                                    subtitle = "Tap Attach Cloud / Drive Folder to mount any SAF provider or USB-C drive.",
                                    actionLabel = "Attach Folder",
                                    onAction = { safTreePicker.launch(null) },
                                )
                            } else {
                                SectionHeader("Attached Mounts", count = safMounts.size, accent = KaeruTokens.Cyan)
                                for (m in safMounts) {
                                    KaeruCard(accent = KaeruTokens.Cyan.copy(alpha = 0.55f)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(Icons.Default.Cloud, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(m.label, fontWeight = FontWeight.SemiBold)
                                                Text(m.authority, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            TextButton(onClick = {
                                                activeSafMount = m
                                                val rootId = runCatching { DocumentsContract.getTreeDocumentId(m.treeUri) }.getOrNull() ?: ""
                                                safDocStack = listOf(rootId to m.label)
                                                reloadSafDir(m, rootId)
                                            }) { Text("Open") }
                                            TextButton(onClick = {
                                                CloudSafOps.releaseMount(ctx, m.treeUri)
                                                reloadSafMounts()
                                            }) { Text("Detach", color = KaeruTokens.Crimson) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FilesTab.ROOT -> RootExplorerTab(
                    pathState = rootPath,
                    clipboardFile = clipboard?.file,
                    clipboardMove = clipboard?.move ?: false,
                    onClipboardConsumed = { clipboard = null },
                    onMessage = { msg = it },
                    modifier = Modifier.weight(1f),
                )
                FilesTab.METADATA -> {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HeroPanel(
                            eyebrow = "",
                            title = stringResource(R.string.image_metadata_exif_gps_scrubber),
                            body = stringResource(R.string.select_an_image_in_the_files_tab_or_shar),
                            accent = if (exifReport?.gps != null) KaeruTokens.Crimson else KaeruTokens.Violet,
                        ) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill("OFFLINE SCRUB", KaeruTokens.Emerald)
                                exifReport?.let { rep ->
                                    StatusPill(
                                        if (rep.gps != null) "GPS LEAK" else if (rep.tags.isEmpty()) "CLEAN" else "${rep.tags.size} TAGS",
                                        if (rep.gps != null) KaeruTokens.Crimson else if (rep.tags.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
                                    )
                                }
                                pngMetadataReport?.let { png ->
                                    StatusPill(
                                        if (png.metadataEntries.isEmpty()) "PNG CLEAN" else "${png.metadataEntries.size} PNG CHUNKS",
                                        if (png.metadataEntries.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
                                    )
                                }
                                pdfMetadataReport?.let { pdf ->
                                    StatusPill(
                                        "PDF ${pdf.entries.size} TAGS",
                                        if (pdf.entries.isEmpty() && !pdf.hasXmp) KaeruTokens.Emerald else KaeruTokens.Amber,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(
                                enabled = !busy,
                                onClick = { metadataDocPicker.launch(arrayOf("image/*", "application/pdf")) },
                            ) { Text("Pick Image / PNG / PDF") }
                        }
                        val r = exifReport
                        if (r != null) {
                            KaeruCard(accent = if (r.gps != null) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(r.label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    if (r.gps != null) {
                                        Text(stringResource(R.string.gps_leak_detected_1_s, r.gps), color = KaeruTokens.Crimson, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                    }
                                    if (r.tags.isEmpty()) {
                                        Text(stringResource(R.string.clean_no_exif_gps_metadata_found), color = KaeruTokens.Emerald, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        SelectionContainer {
                                            Column {
                                                for ((k, v) in r.tags) KvRow(k, v)
                                            }
                                        }
                                    }
                                    val file = exifFile
                                    val sUri = exifSharedUri
                                    if (file != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !busy, onClick = {
                                                withBusy {
                                                    val res = CryptoOps.stripImageMetadata(file, overwrite = false)
                                                    report(res, { "Saved clean copy: ${it.name}" }, { "Strip failed: ${it.message}" })
                                                    triggerReloadDir()
                                                }
                                            }) { Text(stringResource(R.string.save_clean_copy)) }
                                            OutlinedButton(enabled = !busy, onClick = {
                                                withBusy {
                                                    val res = CryptoOps.stripImageMetadata(file, overwrite = true)
                                                    res.onSuccess {
                                                        exifFile = it
                                                        exifReport = CryptoOps.readExif(it).getOrNull()
                                                        pngMetadataReport = if (it.extension.equals("png", true)) {
                                                            withContext(Dispatchers.IO) {
                                                                runCatching { java.io.FileInputStream(it).buffered().use { ins -> FileForensics.inspectPngChunks(ins) } }.getOrNull()
                                                            }
                                                        } else null
                                                        notice(
                                                            if (it == file) "Stripped metadata in place (original blocks overwritten)."
                                                            else "Stripped metadata; saved as ${it.name} (original blocks overwritten).",
                                                        )
                                                        triggerReloadDir()
                                                    }.onFailure { msg = "Strip failed: ${it.message}" }
                                                }
                                            }) { Text(stringResource(R.string.strip_in_place)) }
                                        }
                                    } else if (sUri != null) {
                                        Button(enabled = !busy, onClick = {
                                            withBusy {
                                                val dest = File(storageRoot, "Pictures/KaeruClean")
                                                val res = FileOps.stripSharedImageToDir(ctx, sUri, dest)
                                                res.onSuccess { cleaned ->
                                                    exifFile = cleaned
                                                    exifSharedUri = null
                                                    exifReport = CryptoOps.readExif(cleaned).getOrNull()
                                                    notice("Saved clean copy: Pictures/KaeruClean/${cleaned.name}")
                                                    triggerReloadDir()
                                                }.onFailure { msg = "Strip failed: ${it.message}" }
                                            }
                                        }) { Text(stringResource(R.string.save_clean_copy)) }
                                    }
                                }
                            }
                        }

                        // Lossless PNG Metadata Chunk Inspector & Stripper
                        val pngRep = pngMetadataReport
                        if (pngRep != null) {
                            KaeruCard(accent = if (pngRep.metadataEntries.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "PNG Chunks (${pngRep.chunks.size} total)",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        StatusPill("LOSSLESS CHUNK STRIP", KaeruTokens.Cyan)
                                    }
                                    if (pngRep.metadataEntries.isEmpty()) {
                                        Text("Clean — no tEXt, iTXt, zTXt, eXIf, or tIME metadata chunks.", color = KaeruTokens.Emerald, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    } else {
                                        SelectionContainer {
                                            Column {
                                                for ((k, v) in pngRep.metadataEntries) KvRow(k, v)
                                            }
                                        }
                                    }
                                    val localPng = exifFile
                                    if (localPng != null && localPng.isFile) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !busy, onClick = {
                                                withBusy {
                                                    val res = FileForensics.stripPngFileLossless(localPng, overwrite = false)
                                                    report(
                                                        res,
                                                        { (outFile, removed) -> "Lossless PNG strip: removed $removed chunk(s) → ${outFile.name}" },
                                                        { "PNG strip failed: ${it.message}" },
                                                    )
                                                    triggerReloadDir()
                                                }
                                            }) { Text("Lossless Strip Copy", fontSize = 14.sp) }
                                            OutlinedButton(enabled = !busy, onClick = {
                                                withBusy {
                                                    val res = FileForensics.stripPngFileLossless(localPng, overwrite = true)
                                                    res.onSuccess { (outFile, removed) ->
                                                        pngMetadataReport = withContext(Dispatchers.IO) {
                                                            runCatching { java.io.FileInputStream(outFile).buffered().use { FileForensics.inspectPngChunks(it) } }.getOrNull()
                                                        }
                                                        exifReport = CryptoOps.readExif(outFile).getOrNull()
                                                        notice("Lossless PNG strip in-place: removed $removed metadata chunk(s) without re-encoding.")
                                                        triggerReloadDir()
                                                    }.onFailure { msg = "PNG strip failed: ${it.message}" }
                                                }
                                            }) { Text("Strip Chunks In-Place", fontSize = 14.sp) }
                                        }
                                    }
                                }
                            }
                        }

                        // PDF /Info & XMP Metadata Inspector
                        val pdfRep = pdfMetadataReport
                        if (pdfRep != null) {
                            KaeruCard(accent = if (pdfRep.entries.isEmpty() && !pdfRep.hasXmp) KaeruTokens.Emerald else KaeruTokens.Amber) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(metadataDocLabel ?: "PDF Document", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                        StatusPill("PDF ${pdfRep.version ?: "?"}", KaeruTokens.Cyan)
                                    }
                                    KvRow("XMP Stream", if (pdfRep.hasXmp) "Present" else "Not detected")
                                    if (pdfRep.entries.isEmpty()) {
                                        Text("No plain /Info metadata entries detected.", color = KaeruTokens.Emerald, fontSize = 14.sp)
                                    } else {
                                        SelectionContainer {
                                            Column {
                                                for ((k, v) in pdfRep.entries) KvRow(k, v)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Batch Folder EXIF / GPS / PNG Scanner & Scrubber
                        BatchMetadataScrubberSection(
                            storageRoot = storageRoot,
                            currentDir = curDir,
                            busy = busy,
                            onRunBusy = { block -> withBusy(block) },
                            onMessage = { msg = it },
                            onFilesChanged = { triggerReloadDir() },
                        )
                    }
                }
            }
        }
    }

    // File & Folder actions dialog
    selected?.let { file ->
        val isDir = file.isDirectory
        val isEnc = !isDir && file.name.endsWith(".kaeru")
        val isApk = !isDir && file.extension.equals("apk", ignoreCase = true)
        val isArc = !isDir && FileOps.isArchive(file)
        val isImg = !isDir && file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
        val isTxt = !isDir && FileOps.isTextPreviewable(file)
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FileThumb(file = file, isDir = isDir, size = 36.dp)
                    Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "${if (isDir) "Folder" else FileOps.formatBytes(file.length())} · ${file.absolutePath}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                    if (!isDir) {
                        Button(
                            onClick = {
                                selected = null
                                FileOps.openOrInstallFile(ctx, file).onFailure { msg = it.message ?: "No app can open this file" }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (isApk) Icons.Default.Android else Icons.Default.Description, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (isApk) "Install APK" else "Open With…")
                        }
                    }
                    if (isImg) {
                        OutlinedButton(
                            onClick = { selected = null; imagePreviewFile = file },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Built-in Image Viewer (Zoom / Pan)") }
                    }
                    if (!isDir) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (isTxt) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = { selected = null; viewerTarget = file to ViewerTab.TEXT },
                                ) { Text("Text / Edit", fontSize = 13.sp) }
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { selected = null; viewerTarget = file to ViewerTab.HEX },
                            ) { Text("Hex / Strings", fontSize = 13.sp) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { selected = null; viewerTarget = file to ViewerTab.FORENSICS },
                            ) { Text("Forensics", fontSize = 13.sp) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { selected = null; storageAnalyzerDir = file },
                            ) { Text("Analyze Size", fontSize = 13.sp) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { selected = null; encryptFolderTarget = file },
                            ) { Text("Encrypt .tar.gz.kaeru", fontSize = 13.sp) }
                        }
                    }
                    if (isApk) {
                        OutlinedButton(
                            onClick = {
                                selected = null
                                val uri = runCatching { FileOps.uriForFile(ctx, file) }.getOrNull()
                                if (uri == null || !KaeruIntents.openApkInPrivacyAudit(ctx, uri)) {
                                    msg = "Could not share the APK with KaeruPrivacyAudit."
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Audit APK in KaeruPrivacyAudit") }
                    }
                    if (isArc) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    selected = null
                                    withBusy {
                                        val res = FileOps.extractArchive(file)
                                        report(res, { "Extracted to ${it.name}/" }, { "Extract failed: ${it.message}" })
                                        triggerReloadDir()
                                    }
                                },
                            ) { Text("Extract Here", fontSize = 14.sp) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    selected = null
                                    withBusy {
                                        val res = FileOps.listArchiveEntries(file)
                                        res.onSuccess { list ->
                                            previewTitle = "Archive: ${file.name}"
                                            previewText = if (list.isEmpty()) "(empty archive)" else list.joinToString("\n")
                                        }.onFailure { msg = "Inspect failed: ${it.message}" }
                                    }
                                },
                            ) { Text("Inspect", fontSize = 14.sp) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selected = null
                                withBusy {
                                    val res = FileOps.createZip(file)
                                    report(res, { "Created ${it.name}" }, { "ZIP failed: ${it.message}" })
                                    triggerReloadDir()
                                }
                            },
                        ) { Text("Compress ZIP", fontSize = 14.sp) }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selected = null
                                withBusy {
                                    val res = FileOps.createTarGz(file)
                                    report(res, { "Created ${it.name}" }, { "TAR.GZ failed: ${it.message}" })
                                    triggerReloadDir()
                                }
                            },
                        ) { Text("Compress TAR.GZ", fontSize = 14.sp) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { selected = null; clipboard = ClipboardFile(file, move = false) }) {
                            Text("Copy", fontSize = 14.sp)
                        }
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { selected = null; clipboard = ClipboardFile(file, move = true) }) {
                            Text("Move", fontSize = 14.sp)
                        }
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { selected = null; renameTarget = file }) {
                            Text("Rename", fontSize = 14.sp)
                        }
                    }
                    if (!isDir) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    selected = null
                                    FileOps.shareFile(ctx, file).onFailure { msg = "Share failed: ${it.message}" }
                                },
                            ) { Text("Share", fontSize = 14.sp) }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    selected = null
                                    importToVaultFile = file
                                    reloadVaults()
                                },
                            ) { Text("To Vault…", fontSize = 14.sp) }
                        }
                        if (!isEnc) {
                            OutlinedButton(onClick = { selected = null; encryptTarget = file }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Lock, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.encrypt_aes_256_gcm))
                            }
                        } else {
                            OutlinedButton(onClick = { selected = null; decryptTarget = file }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.LockOpen, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.decrypt_kaeru_file))
                            }
                        }
                        val isPdf = file.extension.equals("pdf", ignoreCase = true)
                        if (isImg || isPdf) {
                            OutlinedButton(onClick = {
                                selected = null
                                inspectLocalMetadata(file)
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (isPdf) "Inspect PDF /Info Metadata" else stringResource(R.string.inspect_strip_exif_metadata))
                            }
                        }
                        OutlinedButton(onClick = {
                            selected = null
                            val siblings = file.parentFile?.listFiles()?.filter { it.isFile }.orEmpty().ifEmpty { listOf(file) }
                            checksumStudioTarget = file to siblings
                        }, modifier = Modifier.fillMaxWidth()) { Text("Checksum Studio & Verify (MD5 / SHA / CRC32)") }
                        OutlinedButton(onClick = {
                            selected = null
                            triageTarget = file
                        }, modifier = Modifier.fillMaxWidth()) { Text("Binary Triage & Polyglot Inspector") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = { selected = null; trashTargets = listOf(file) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) { Text("Delete", fontSize = 14.sp) }
                        if (!isDir) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { selected = null; shredTargets = listOf(file) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) { Text(stringResource(R.string.secure_delete), fontSize = 14.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(R.string.close)) } },
        )
    }

    // New folder dialog (local)
    if (showNewFolderDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text("New Folder", fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Folder name") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                Button(enabled = FileOps.validFileName(name.trim()) && !busy, onClick = {
                    val n = name.trim(); showNewFolderDialog = false
                    withBusy {
                        val res = FileOps.createFolder(curDir, n)
                        report(res, { "Created folder '${it.name}'" }, { "Create failed: ${it.message}" })
                        triggerReloadDir()
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // New folder dialog (Vault)
    if (showVaultNewFolder && activeVaultName != null) {
        var name by remember { mutableStateOf("") }
        val vn = activeVaultName!!
        AlertDialog(
            onDismissRequest = { showVaultNewFolder = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text("New Folder in Vault '$vn'", fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Folder name") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                Button(enabled = FileOps.validFileName(name.trim()) && !busy, onClick = {
                    val n = name.trim(); showVaultNewFolder = false
                    val rel = if (vaultRelPath.isBlank()) n else "$vaultRelPath/$n"
                    withBusy {
                        val (rc, out) = FileOps.vaultMkdir(vn, rel)
                        reportRoot(rc, out, "Folder created.", "mkdir failed")
                        reloadVaultDir(vn, vaultRelPath)
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showVaultNewFolder = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // New folder dialog (Cloud/SAF)
    if (showSafNewFolder && activeSafMount != null && safDocStack.isNotEmpty()) {
        var name by remember { mutableStateOf("") }
        val m = activeSafMount!!
        val parentDocId = safDocStack.last().first
        AlertDialog(
            onDismissRequest = { showSafNewFolder = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text("New Folder in ${m.label}", fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Folder name") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                Button(enabled = FileOps.validFileName(name.trim()) && !busy, onClick = {
                    val n = name.trim(); showSafNewFolder = false
                    withBusy {
                        val res = CloudSafOps.createFolder(ctx, m.treeUri, parentDocId, n)
                        report(res, { "Created '$it'" }, { "Create failed: ${it.message}" })
                        reloadSafDir(m, parentDocId)
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showSafNewFolder = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // Rename dialog
    renameTarget?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text("Rename ${target.name}", fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("New name") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                Button(enabled = FileOps.validFileName(newName.trim()) && newName.trim() != target.name && !busy, onClick = {
                    val n = newName.trim(); renameTarget = null
                    withBusy {
                        val res = FileOps.renameFile(target, n)
                        report(res, { "Renamed to ${it.name}" }, { "Rename failed: ${it.message}" })
                        triggerReloadDir()
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (trashTargets.isNotEmpty()) {
        val targets = trashTargets
        MoveToTrashDialog(
            targets = targets,
            inTrash = targets.any { trash.contains(it) },
            busy = busy,
            onTrash = {
                trashTargets = emptyList()
                multiSelected = emptySet()
                withBusy {
                    val errs = targets.mapNotNull { f -> trash.put(f).exceptionOrNull()?.let { "${f.name}: ${it.message}" } }
                    if (errs.isEmpty()) notice(if (targets.size == 1) "${targets[0].name} is in the trash" else "${targets.size} items are in the trash")
                    else msg = "Could not move to the trash:\n" + errs.take(5).joinToString("\n")
                    triggerReloadDir()
                }
            },
            onDeleteNow = {
                trashTargets = emptyList()
                multiSelected = emptySet()
                withBusy {
                    val errs = targets.mapNotNull { f -> FileOps.deletePath(f).exceptionOrNull()?.let { "${f.name}: ${it.message}" } }
                    if (errs.isEmpty()) notice(if (targets.size == 1) "Deleted ${targets[0].name}" else "Deleted ${targets.size} items")
                    else msg = "Delete failed:\n" + errs.take(5).joinToString("\n")
                    triggerReloadDir()
                }
            },
            onDismiss = { trashTargets = emptyList() },
        )
    }
    if (showTrash) TrashScreen(trash, onClose = { showTrash = false; triggerReloadDir() })

    // Import local file directly into an open LUKS2 vault
    importToVaultFile?.let { srcFile ->
        val openVaults = vaults.filter { it.state == CryptoOps.Vault.State.OPEN }
        AlertDialog(
            onDismissRequest = { importToVaultFile = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text("Import '${srcFile.name}' to Vault", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (openVaults.isEmpty()) {
                        Text("No open LUKS2 vaults right now. Open a vault in the Vaults tab first.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        for (v in openVaults) {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    importToVaultFile = null
                                    withBusy {
                                        val (rc, out) = FileOps.vaultImport(v.name, srcFile, "")
                                        reportRoot(rc, out, "Imported into vault '${v.name}'", "Import failed")
                                    }
                                },
                            ) { Text("Copy into ${v.name}") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { importToVaultFile = null }) { Text(stringResource(R.string.close)) } },
        )
    }

    // Text / Archive preview dialog
    if (previewTitle != null && previewText != null) {
        AlertDialog(
            onDismissRequest = { previewTitle = null; previewText = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = { Text(previewTitle!!, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(previewText!!, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { previewTitle = null; previewText = null }) { Text(stringResource(R.string.close)) } },
        )
    }

    sharedText.value?.let { ev ->
        val defaultName = remember(ev.seq) {
            val base = (ev.subject ?: "kaeru_report")
                .lowercase()
                .replace(Regex("[^a-z0-9._-]"), "_")
                .trim('_')
                .ifBlank { "kaeru_report" }
                .take(48)
            if (base.endsWith(".md") || base.endsWith(".txt")) base else "$base.md"
        }
        var reportName by remember(ev.seq) { mutableStateOf(defaultName) }
        var pass by remember(ev.seq) { mutableStateOf("") }
        var pass2 by remember(ev.seq) { mutableStateOf("") }
        val longEnough = pass.length >= CryptoOps.MIN_PASSPHRASE
        val matches = pass == pass2
        val safeName = reportName.trim().replace('/', '_').replace("..", "_")
        val validName = safeName.isNotEmpty() && !safeName.startsWith(".")
        KaeruAlertDialog(
            onDismissRequest = { sharedText.value = null },
            title = { Text("Encrypt Evidence Report (.kaeru)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Received ${ev.text.length} chars · saves AES-256-GCM .kaeru in ${curDir.name.ifBlank { "storage" }} and shreds the plaintext staging file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = reportName,
                        onValueChange = { reportName = it },
                        singleLine = true,
                        label = { Text("Report filename (.kaeru added)") },
                        isError = !validName,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.passphrase_min_1_s_chars, CryptoOps.MIN_PASSPHRASE)) },
                        isError = pass.isNotEmpty() && !longEnough,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = { pass2 = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.confirm_passphrase)) },
                        isError = pass2.isNotEmpty() && !matches,
                        supportingText = { if (pass2.isNotEmpty() && !matches) Text(stringResource(R.string.passphrases_do_not_match)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = validName && longEnough && matches && !busy,
                    onClick = {
                        val destDir = curDir
                        val name = safeName
                        val p = pass
                        val body = ev.text
                        sharedText.value = null
                        scope.launch {
                            busyCount++
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val staging = File(destDir, name)
                                        if (staging.exists()) {
                                            error("File already exists: $name")
                                        }
                                        staging.writeText(body, Charsets.UTF_8)
                                        val enc = CryptoOps.encryptFile(staging, p, shredOriginal = true)
                                        if (enc.isFailure) {
                                            runCatching { CryptoOps.shredFile(staging) }
                                        }
                                        enc.getOrThrow()
                                    }
                                }
                                report(
                                    result,
                                    ok = { out ->
                                        tab = FilesTab.FILES
                                        dirNonce++
                                        "Encrypted evidence bundle: ${out.name}"
                                    },
                                    failed = { err -> "Encrypt failed: ${err.message}" },
                                )
                            } finally {
                                busyCount = (busyCount - 1).coerceAtLeast(0)
                            }
                        }
                    },
                ) { Text("Encrypt") }
            },
            dismissButton = {
                TextButton(onClick = { sharedText.value = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    encryptTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var shredOrig by remember { mutableStateOf(true) }
        val longEnough = pass.length >= CryptoOps.MIN_PASSPHRASE
        val matches = pass == pass2
        KaeruAlertDialog(
            onDismissRequest = { encryptTarget = null },
            title = { Text(stringResource(R.string.encrypt_1_s, file.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.passphrase_min_1_s_chars, CryptoOps.MIN_PASSPHRASE)) },
                        isError = pass.isNotEmpty() && !longEnough,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = { pass2 = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.confirm_passphrase)) },
                        isError = pass2.isNotEmpty() && !matches,
                        supportingText = { if (pass2.isNotEmpty() && !matches) Text(stringResource(R.string.passphrases_do_not_match)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(shredOrig, { shredOrig = it })
                        Text(stringResource(R.string.securely_delete_the_plaintext_original_a), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.there_is_no_recovery_without_this_passph), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(enabled = longEnough && matches && !busy, onClick = {
                    val p = pass; encryptTarget = null
                    withBusy {
                        val res = CryptoOps.encryptFile(file, p, shredOrig)
                        report(
                            res,
                            { "Encrypted to ${it.name}${if (shredOrig) " (plaintext shredded)" else ""}" },
                            { "Encrypt failed: ${it.message}" },
                        )
                        triggerReloadDir()
                    }
                }) { Text(stringResource(R.string.encrypt)) }
            },
            dismissButton = { TextButton(onClick = { encryptTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    decryptTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        KaeruAlertDialog(
            onDismissRequest = { decryptTarget = null },
            title = { Text(stringResource(R.string.decrypt_1_s, file.name)) },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.passphrase)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(enabled = pass.isNotEmpty() && !busy, onClick = {
                    val p = pass; decryptTarget = null
                    withBusy {
                        val res = CryptoOps.decryptFile(file, p)
                        report(res, { "Decrypted to ${it.name}" }, { "Decrypt failed: ${it.message}" })
                        triggerReloadDir()
                    }
                }) { Text(stringResource(R.string.decrypt)) }
            },
            dismissButton = { TextButton(onClick = { decryptTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    encryptFolderTarget?.let { folder ->
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var deleteOrig by remember { mutableStateOf(false) }
        val longEnough = pass.length >= CryptoOps.MIN_PASSPHRASE
        val matches = pass == pass2
        KaeruAlertDialog(
            onDismissRequest = { encryptFolderTarget = null },
            title = { Text("Encrypt Folder: ${folder.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Archives '${folder.name}' into a temporary TAR.GZ, encrypts it with AES-256-GCM (KAERUENC3) as ${folder.name}.tar.gz.kaeru, and shreds the temporary archive.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.passphrase_min_1_s_chars, CryptoOps.MIN_PASSPHRASE)) },
                        isError = pass.isNotEmpty() && !longEnough,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = { pass2 = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.confirm_passphrase)) },
                        isError = pass2.isNotEmpty() && !matches,
                        supportingText = { if (pass2.isNotEmpty() && !matches) Text(stringResource(R.string.passphrases_do_not_match)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(deleteOrig, { deleteOrig = it })
                        Text("Delete original folder after encrypted archive is verified", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.there_is_no_recovery_without_this_passph), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(enabled = longEnough && matches && !busy, onClick = {
                    val p = pass; val del = deleteOrig; encryptFolderTarget = null
                    withBusy {
                        val res = CryptoOps.encryptFolderAsTarGz(folder, p, deleteOriginalFolder = del)
                        report(
                            res,
                            { "Encrypted folder to ${it.name}${if (del) " (original folder removed)" else ""}" },
                            { "Encrypt folder failed: ${it.message}" },
                        )
                        triggerReloadDir()
                    }
                }) { Text(stringResource(R.string.encrypt)) }
            },
            dismissButton = { TextButton(onClick = { encryptFolderTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (shredTargets.isNotEmpty()) {
        val currentTargets = shredTargets
        ShredPolicyDialog(
            targets = currentTargets,
            busy = busy,
            onConfirm = { policy, obfuscate ->
                shredTargets = emptyList()
                multiSelected = emptySet()
                withBusy {
                    var ok = 0
                    val errs = mutableListOf<String>()
                    val receipts = mutableListOf<BinaryTriage.WipeReceipt>()
                    for (f in currentTargets) {
                        val preInfo = if (f.isFile && java.nio.file.Files.isRegularFile(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    val size = f.length()
                                    val md = java.security.MessageDigest.getInstance("SHA-256")
                                    java.io.FileInputStream(f).use { input ->
                                        val buf = ByteArray(65536)
                                        while (true) {
                                            val n = input.read(buf)
                                            if (n <= 0) break
                                            md.update(buf, 0, n)
                                        }
                                    }
                                    val sha = md.digest().joinToString("") { "%02x".format(it) }
                                    size to sha
                                }.getOrNull()
                            }
                        } else null
                        val res = if (f.isFile) CryptoOps.shredFileWithPolicy(f, policy, obfuscate)
                        else FileOps.deletePath(f)
                        if (res.isSuccess) {
                            ok++
                            preInfo?.let { (origBytes, sha) ->
                                receipts += BinaryTriage.buildWipeReceipt(
                                    filename = f.name,
                                    originalBytes = origBytes,
                                    preWipeSha256 = sha,
                                    passes = policy.passes,
                                    verified = !java.nio.file.Files.exists(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS),
                                )
                            }
                        } else errs.add("${f.name}: ${res.exceptionOrNull()?.message ?: "failed"}")
                    }
                    val summary = "Shredded/deleted $ok / ${currentTargets.size} item(s) (${policy.label}${if (obfuscate) ", name obfuscated" else ""})."
                    if (errs.isEmpty()) notice(summary) else msg = summary + "\n" + errs.take(5).joinToString("\n")
                    if (receipts.isNotEmpty()) wipeReceipts = receipts
                    triggerReloadDir()
                }
            },
            onDismiss = { shredTargets = emptyList() },
        )
    }

    triageTarget?.let { target ->
        BinaryTriageDialog(file = target, onDismiss = { triageTarget = null })
    }

    if (wipeReceipts.isNotEmpty()) {
        WipeReceiptDialog(receipts = wipeReceipts, onDismiss = { wipeReceipts = emptyList() })
    }

    if (createVault) {
        var name by remember { mutableStateOf("") }
        var sizeStr by remember { mutableStateOf("256") }
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        val nameOk = CryptoOps.validVaultName(name)
        val sizeMb = sizeStr.toIntOrNull() ?: 0
        val sizeOk = sizeMb >= CryptoOps.VAULT_MIN_MB
        val passOk = pass.length >= CryptoOps.VAULT_MIN_PASSPHRASE
        val matches = pass == pass2
        KaeruAlertDialog(
            onDismissRequest = { createVault = false },
            title = { Text(stringResource(R.string.vault_create)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, singleLine = true, isError = name.isNotEmpty() && !nameOk,
                        label = { Text(stringResource(R.string.vault_name_hint)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(sizeStr, { sizeStr = it.filter(Char::isDigit) }, singleLine = true, isError = sizeStr.isNotEmpty() && !sizeOk,
                        label = { Text(stringResource(R.string.vault_size_hint_1_s, CryptoOps.VAULT_MIN_MB)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass, { pass = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        isError = pass.isNotEmpty() && !passOk,
                        label = { Text(stringResource(R.string.vault_pass_hint_1_s, CryptoOps.VAULT_MIN_PASSPHRASE)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass2, { pass2 = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        isError = pass2.isNotEmpty() && !matches,
                        supportingText = { if (pass2.isNotEmpty() && !matches) Text(stringResource(R.string.passphrases_do_not_match)) },
                        label = { Text(stringResource(R.string.vault_pass_confirm)) }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.vault_no_recovery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(enabled = nameOk && sizeOk && passOk && matches && !busy, onClick = {
                    val n = name; val mb = sizeMb; val p = pass; createVault = false
                    withBusy {
                        val (rc, out) = CryptoOps.createVault(n, mb, p)
                        reportRoot(rc, out, "Vault created.", "Could not create the vault")
                        reloadVaults()
                    }
                }) { Text(stringResource(R.string.vault_create)) }
            },
            dismissButton = { TextButton(onClick = { createVault = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    openVaultTarget?.let { v ->
        var pass by remember { mutableStateOf("") }
        KaeruAlertDialog(
            onDismissRequest = { openVaultTarget = null },
            title = { Text(stringResource(R.string.vault_open_1_s, v.name)) },
            text = {
                OutlinedTextField(pass, { pass = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.vault_pass)) }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(enabled = pass.isNotEmpty() && !busy, onClick = {
                    val p = pass; openVaultTarget = null
                    withBusy {
                        val (rc, out) = CryptoOps.openVault(v.name, p)
                        reportRoot(rc, out, "Vault opened.", "Could not open the vault")
                        reloadVaults()
                        if (rc == 0) {
                            activeVaultName = v.name
                            vaultRelPath = ""
                            reloadVaultDir(v.name, "")
                        }
                    }
                }) { Text(stringResource(R.string.vault_open)) }
            },
            dismissButton = { TextButton(onClick = { openVaultTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    shredVaultTarget?.let { v ->
        KaeruAlertDialog(
            onDismissRequest = { shredVaultTarget = null },
            title = { Text(stringResource(R.string.vault_shred_1_s, v.name)) },
            text = { Text(stringResource(R.string.vault_shred_warning)) },
            confirmButton = {
                Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                    shredVaultTarget = null
                    withBusy {
                        val (rc, out) = CryptoOps.shredVault(v.name)
                        if (activeVaultName == v.name) {
                            activeVaultName = null
                            vaultRelPath = ""
                            vaultEntries = emptyList()
                        }
                        reportRoot(rc, out, "Vault destroyed.", "Could not destroy the vault")
                        reloadVaults()
                    }
                }) { Text(stringResource(R.string.vault_shred)) }
            },
            dismissButton = { TextButton(onClick = { shredVaultTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    imagePreviewFile?.let { img ->
        ImagePreviewDialog(
            file = img,
            onDismiss = { imagePreviewFile = null },
            onInspectExif = { inspectLocalMetadata(img) },
        )
    }

    viewerTarget?.let { (targetFile, startTab) ->
        HexAndTextViewerDialog(
            file = targetFile,
            startInHex = startTab == ViewerTab.HEX,
            startTab = startTab,
            onFileSaved = { triggerReloadDir() },
            onDismiss = { viewerTarget = null },
        )
    }

    storageAnalyzerDir?.let { dir ->
        StorageAnalyzerDialog(
            rootDir = dir,
            includeHidden = showHidden,
            onJumpFolder = { dest ->
                curDir = dest
                query = ""
                deepSearch = false
                multiSelected = emptySet()
            },
            onInspectFile = { f -> selected = f },
            onDismiss = { storageAnalyzerDir = null },
        )
    }

    if (showDuplicateFinder) {
        DuplicateFinderDialog(
            rootDir = curDir,
            includeHidden = showHidden,
            onFilesChanged = { triggerReloadDir() },
            onDismiss = { showDuplicateFinder = false },
        )
    }

    checksumStudioTarget?.let { (targetFile, manifestFiles) ->
        ChecksumStudioDialog(
            targetFile = targetFile,
            currentDir = targetFile?.parentFile ?: curDir,
            manifestFiles = manifestFiles,
            onManifestCreated = { triggerReloadDir() },
            onDismiss = { checksumStudioTarget = null },
        )
    }

    msg?.let { text ->
        AlertDialog(
            onDismissRequest = { msg = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            confirmButton = { TextButton(onClick = { msg = null }) { Text(stringResource(R.string.ok), color = KaeruTokens.Emerald) } },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                ) {
                    SelectionContainer { Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                }
            },
        )
    }
}

/** Compact "3m", "5h", "2d", or a date for anything older than a month. */
private fun relativeAge(ms: Long): String {
    if (ms <= 0L) return "–"
    val d = System.currentTimeMillis() - ms
    return when {
        d < 0 -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))
        d < 60_000L -> "now"
        d < 3_600_000L -> "${d / 60_000L}m ago"
        d < 86_400_000L -> "${d / 3_600_000L}h ago"
        d < 30L * 86_400_000L -> "${d / 86_400_000L}d ago"
        else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))
    }
}
