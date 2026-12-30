// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruAccess
import org.froggerpro.common.KaeruRoot
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Root explorer: browses the whole device through `su` in init's mount namespace (the app's own
 * namespace hides most mounts). Read-only until the user turns writes on for the session.
 */
object RootFs {
    data class Entry(
        val name: String,
        val path: String,
        val type: Type,
        val sizeBytes: Long,
        val mtimeSec: Long,
        val mode: String,
        val owner: String,
        val group: String,
        val linkTarget: String? = null,
        val linkToDir: Boolean = false,
    ) {
        val opensAsDir: Boolean get() = type == Type.DIR || (type == Type.LINK && linkToDir)
    }

    enum class Type { DIR, FILE, LINK, OTHER }

    /** Shared storage as seen from init's namespace: the FUSE view's backing directory. */
    const val SHARED_STORAGE = "/data/media/0"
    private const val USER_STORAGE = "/storage/emulated/0"

    /**
     * Working through App access, as the shell user, because there is no root. It sees shared
     * storage as apps do, with Android/data and Android/obb, but not other apps' private data.
     */
    @Volatile var asShell = false
        private set
    private val storage get() = if (asShell) USER_STORAGE else SHARED_STORAGE
    private val exportDir get() = "$storage/Download/KaeruRoot"
    private const val LINKS_MARK = "@@KAERU_LINKS@@"

    /** Paths that delete, rename and chmod refuse: losing one bricks or wipes the device. */
    private val PROTECTED = setOf(
        "/", "/system", "/system_ext", "/product", "/vendor", "/odm", "/apex", "/data", "/data/data",
        "/data/user", "/data/user/0", "/data/media", "/data/media/0", "/storage/emulated", "/storage/emulated/0",
        "/storage/emulated/0/Android", "/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb", "/data/app", "/data/system",
        "/data/misc", "/data/adb", "/metadata", "/persist", "/mnt", "/storage", "/proc", "/sys",
        "/dev", "/sdcard", "/cache", "/linkerconfig", "/bin", "/etc", "/sbin",
    )

    val bookmarks get() = if (asShell) shellBookmarks else rootBookmarks

    private val shellBookmarks = listOf(
        "Storage" to USER_STORAGE,
        "Android/data" to "$USER_STORAGE/Android/data",
        "Android/obb" to "$USER_STORAGE/Android/obb",
        "/data/local/tmp" to "/data/local/tmp",
        "/system" to "/system",
        "/vendor" to "/vendor",
    )

    private val rootBookmarks = listOf(
        "/" to "/",
        "Storage" to SHARED_STORAGE,
        "/data" to "/data",
        "App data" to "/data/data",
        "/data/adb" to "/data/adb",
        "/data/local/tmp" to "/data/local/tmp",
        "/system" to "/system",
        "/vendor" to "/vendor",
    )

    fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        for (p in path.split('/')) {
            when (p) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(p)
            }
        }
        return "/" + parts.joinToString("/")
    }

    fun parent(path: String): String = normalize("$path/..")

    fun child(dir: String, name: String): String = normalize("$dir/$name")

    fun isProtected(path: String): Boolean = normalize(path) in PROTECTED

    /** A single path component: no slash, not empty, not . or .., no control characters. */
    fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && '/' !in name && name.none { it.code < 32 }

    fun validMode(mode: String): Boolean = Regex("^[0-7]{3,4}$").matches(mode)

    /** Maps a path in the app's shared-storage view (/storage/emulated/0/...) to init's view. */
    fun fromAppStorage(file: File): String {
        val p = file.absolutePath
        if (asShell) return p
        val prefixes = listOf("/storage/emulated/0", "/sdcard", "/storage/self/primary")
        for (pre in prefixes) {
            if (p == pre || p.startsWith("$pre/")) return SHARED_STORAGE + p.removePrefix(pre)
        }
        return p
    }

    private suspend fun sh(cmd: String, timeoutSec: Long = 20, maxOut: Int = 1 shl 20): KaeruRoot.Out =
        withContext(Dispatchers.IO) {
            if (asShell) KaeruAccess.shell(cmd, timeoutSec, maxOut) ?: KaeruRoot.Out(KaeruRoot.EXIT_NO_ROOT, KaeruAccess.HINT)
            else KaeruRoot.exec(cmd, timeoutSec, initNamespace = true, maxOut = maxOut)
        }

    /** Root when there is any, else App access. False when there is neither. */
    suspend fun connect(): Boolean {
        asShell = false
        if (sh("id -u", 10).let { it.ok && it.text.trim() == "0" }) return true
        val shell = withContext(Dispatchers.IO) { KaeruAccess.shell("id -u", 10) }
        asShell = shell != null && shell.ok
        return asShell
    }

    /** Files made by root need an owner; those of the shell user get theirs from Android. */
    private fun asRoot(cmd: String) = if (asShell) "" else cmd

    /**
     * Lists [dir]: one `stat` for every entry, then the target and kind of each symlink. Names
     * containing a newline are skipped; they cannot be told apart from the next line.
     */
    suspend fun list(dir: String): Result<List<Entry>> = runCatching {
        val d = normalize(dir)
        val q = KaeruRoot.q(d)
        val cmd = "cd -- $q || exit 3\n" +
            "lf='\n'; cr=\$(printf '\\r')\n" +
            "set --\n" +
            "for f in .[!.]* ..?* *; do\n" +
            "  case \"\$f\" in *\"\$lf\"*|*\"\$cr\"*) continue;; esac\n" +
            "  set -- \"\$@\" \"\$f\"\n" +
            "done\n" +
            "stat -c '%F|%s|%Y|%A|%U|%G|%n' -- \"\$@\" 2>/dev/null\n" +
            "echo $LINKS_MARK\n" +
            "for f in \"\$@\"; do [ -L \"\$f\" ] || continue; " +
            "if [ -d \"\$f\" ]; then k=1; else k=0; fi; " +
            "t=\$(readlink -- \"\$f\") || continue; " +
            "printf '%s|%s\\n' \"\$k\" \"\$f\"; printf '%s' \"\$t\" | tr '\\r\\n' '?'; printf '\\n'; done\n" +
            "exit 0"
        val out = sh(cmd, 30)
        check(out.code != 3) { "Cannot open $d" }
        check(out.ok) { out.text.ifBlank { "Listing failed (${out.code})" } }
        parseListing(d, out.text)
    }.onFailure { if (it is CancellationException) throw it }

    fun parseListing(dir: String, output: String): List<Entry> {
        val lines = output.lines()
        val marker = lines.indexOf(LINKS_MARK)
        check(marker >= 0) { "Directory listing is incomplete" }

        val links = HashMap<String, Pair<Boolean, String>>()
        var i = marker + 1
        while (i + 1 < lines.size) {
            val head = lines[i].split('|', limit = 2)
            if (head.size == 2) links[head[1]] = (head[0] == "1") to lines[i + 1]
            i += 2
        }

        return lines.subList(0, marker).mapNotNull { line ->
            val p = line.split('|', limit = 7)
            if (p.size < 7) return@mapNotNull null
            val name = p[6]
            if (!validName(name)) return@mapNotNull null
            val type = when (p[0]) {
                "directory" -> Type.DIR
                "regular file", "regular empty file" -> Type.FILE
                "symbolic link" -> Type.LINK
                else -> Type.OTHER
            }
            val link = links[name]
            Entry(
                name = name,
                path = child(dir, name),
                type = type,
                sizeBytes = p[1].toLongOrNull() ?: 0L,
                mtimeSec = p[2].toLongOrNull() ?: 0L,
                mode = p[3],
                owner = p[4],
                group = p[5],
                linkTarget = link?.second,
                linkToDir = link?.first ?: false,
            )
        }.sortedWith(compareBy({ !it.opensAsDir }, { it.name.lowercase() }))
    }

    /** Text, or a hex dump when the start of the file holds a NUL byte. */
    suspend fun preview(path: String): Result<String> = runCatching {
        val q = KaeruRoot.q(path)
        val head = sh("head -c 131072 -- $q", 20, maxOut = 140_000)
        check(head.ok) { head.text.ifBlank { "Cannot read file" } }
        if ('\u0000' in head.text.take(8192)) {
            val hex = sh("xxd -l 4096 -- $q", 20, maxOut = 40_000)
            check(hex.ok) { hex.text.ifBlank { "Cannot read file" } }
            "Binary file: first 4 KB as hex\n\n" + hex.text
        } else {
            head.text.ifEmpty { "(empty file)" }
        }
    }

    suspend fun details(path: String, isFile: Boolean): String {
        val q = KaeruRoot.q(path)
        val hash = if (isFile) "; echo; echo SHA-256:; sha256sum -- $q | cut -d' ' -f1" else ""
        return sh("stat -- $q; echo; echo SELinux:; ls -dZ -- $q$hash", 60).text
    }

    private fun requireWritable(path: String) {
        require(!isProtected(path)) { "Refusing to change a system-critical path: $path" }
    }

    // Shell -e follows symlinks, so check -L as well to reserve dangling links.
    private fun requireVacantDestination(quotedPath: String): String =
        "if [ -e $quotedPath ] || [ -L $quotedPath ]; then echo 'An item with that name already exists here'; exit 1; fi"

    suspend fun mkdir(dir: String, name: String): KaeruRoot.Out {
        require(validName(name)) { "Invalid folder name" }
        val target = KaeruRoot.q(child(dir, name))
        val parent = KaeruRoot.q(normalize(dir))
        // New items take the parent's owner and SELinux label so the owning app can use them.
        return sh("mkdir -- $target || exit 1; " + asRoot("chown \"\$(stat -c %u:%g -- $parent)\" $target || exit 1; restorecon $target 2>/dev/null; ") + "exit 0")
    }

    suspend fun rename(path: String, newName: String): KaeruRoot.Out {
        requireWritable(path)
        require(validName(newName)) { "Invalid name" }
        val dest = child(parent(path), newName)
        val target = KaeruRoot.q(dest)
        return sh("${requireVacantDestination(target)}; mv -T -- ${KaeruRoot.q(path)} $target")
    }

    suspend fun delete(path: String): KaeruRoot.Out {
        requireWritable(path)
        return sh("rm -rf -- ${KaeruRoot.q(normalize(path))}", 120)
    }

    suspend fun chmod(path: String, mode: String): KaeruRoot.Out {
        requireWritable(path)
        require(validMode(mode)) { "Mode must be 3 or 4 octal digits, like 644" }
        return sh("chmod $mode -- ${KaeruRoot.q(path)}")
    }

    /** Copies [path] into Download/KaeruRoot in shared storage, owned so normal apps can read it. */
    suspend fun export(path: String): KaeruRoot.Out {
        val src = normalize(path)
        val base = src.substringAfterLast('/').ifEmpty { "root" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dest = KaeruRoot.q("$exportDir/$base")
        val alt = KaeruRoot.q("$exportDir/$stamp-$base")
        val target = "\"\$d\""
        val cmd = "mkdir -p ${KaeruRoot.q(exportDir)} || exit 1; d=$dest; " +
            "if [ -e $target ] || [ -L $target ]; then d=$alt; fi; ${requireVacantDestination(target)}; " +
            "cp -RT -- ${KaeruRoot.q(src)} $target || exit 1; " +
            asRoot(
                "chown -R media_rw:media_rw $target || exit 1; " +
                    "find \"\$d\" -type d -exec chmod 770 {} +; find \"\$d\" -type f -exec chmod 660 {} +; " +
                    "restorecon -R \"\$d\" 2>/dev/null; ",
            ) + "echo \"Exported to Download/KaeruRoot/\${d##*/}\""
        return sh(cmd, 300)
    }

    /** Copies (or moves) a file from shared storage into [dir], owned and labelled like [dir]. */
    suspend fun importInto(src: File, dir: String, move: Boolean): KaeruRoot.Out {
        require(validName(src.name)) { "Invalid file name" }
        val s = KaeruRoot.q(fromAppStorage(src))
        val d = normalize(dir)
        val dest = KaeruRoot.q(child(d, src.name))
        val op = if (move) "mv -T" else "cp -RT"
        val cmd = "${requireVacantDestination(dest)}; " +
            "$op -- $s $dest || exit 1; " +
            asRoot("chown -R \"\$(stat -c %u:%g -- ${KaeruRoot.q(d)})\" $dest || exit 1; restorecon -R $dest 2>/dev/null; ") +
            "printf '%s\\n' ${KaeruRoot.q("Pasted ${src.name}")}"
        return sh(cmd, 300)
    }
}

private enum class RootAction { RENAME, DELETE, CHMOD }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RootExplorerTab(
    pathState: MutableState<String>,
    clipboardFile: File?,
    clipboardMove: Boolean,
    onClipboardConsumed: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var path by pathState
    var listing by remember { mutableStateOf<Pair<String, List<RootFs.Entry>>?>(null) }
    var rootOk by remember { mutableStateOf<Boolean?>(null) }
    var busyCount by remember { mutableIntStateOf(0) }
    val busy = busyCount > 0
    var writes by remember { mutableStateOf(false) }
    var confirmWrites by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(true) }
    var nonce by remember { mutableIntStateOf(0) }
    var goTo by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<RootFs.Entry?>(null) }
    var action by remember { mutableStateOf<Pair<RootAction, RootFs.Entry>?>(null) }
    var actionText by remember { mutableStateOf("") }
    var viewer by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun work(block: suspend () -> Unit) {
        scope.launch {
            busyCount++
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(e.message ?: "Operation failed")
            } finally {
                busyCount = (busyCount - 1).coerceAtLeast(0)
            }
        }
    }

    fun reload() { nonce++ }

    fun report(out: KaeruRoot.Out, okText: String) {
        onMessage(
            when {
                out.code == KaeruRoot.EXIT_NO_ROOT -> KaeruAccess.HINT
                out.code == KaeruRoot.EXIT_TIMEOUT -> "Timed out."
                out.ok -> out.text.ifBlank { okText }
                else -> out.text.ifBlank { "Failed (${out.code})" }
            },
        )
        reload()
    }

    LaunchedEffect(Unit) {
        val ok = RootFs.connect()
        if (RootFs.asShell && path == "/") path = RootFs.bookmarks.first().second
        rootOk = ok
    }
    LaunchedEffect(path, nonce, rootOk) {
        if (rootOk != true) return@LaunchedEffect
        val requestedPath = path
        busyCount++
        try {
            val result = RootFs.list(requestedPath)
            if (path != requestedPath) return@LaunchedEffect
            result
                .onSuccess { listing = requestedPath to it }
                .onFailure {
                    listing = null
                    onMessage(it.message ?: "Cannot open $requestedPath")
                    if (requestedPath != "/") path = RootFs.parent(requestedPath)
                }
        } finally {
            busyCount = (busyCount - 1).coerceAtLeast(0)
        }
    }

    BackHandler(enabled = path != "/") { path = RootFs.parent(path) }

    Column(modifier.fillMaxSize()) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (rootOk) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Checking access…") }
            false -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "This needs root, or App access in RyuHeart for Android/data and the other folders ADB can open. Allow KaeruFiles there, then reopen this tab.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            true -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = path != "/", onClick = { path = RootFs.parent(path) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up")
                    }
                    Column(Modifier.weight(1f).clickable(onClickLabel = "Go to a path", role = Role.Button) { goTo = path }) {
                        Text(
                            (if (RootFs.asShell) "ADB RIGHTS" else "ROOT") + if (writes) " · WRITES ON" else " · READ-ONLY",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (writes) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Text(path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(enabled = !busy, onClick = { reload() }) { Icon(Icons.Default.Refresh, "Refresh") }
                    if (writes) {
                        IconButton(enabled = !busy, onClick = { newFolder = "" }) {
                            Icon(Icons.Default.CreateNewFolder, "New folder", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    RootFs.bookmarks.forEach { (label, target) ->
                        FilterChip(selected = path == target, onClick = { path = target }, label = { Text(label, fontSize = 13.sp) })
                    }
                    FilterChip(selected = showHidden, onClick = { showHidden = !showHidden }, label = { Text("Hidden", fontSize = 13.sp) })
                    FilterChip(
                        selected = writes,
                        onClick = { if (writes) writes = false else confirmWrites = true },
                        label = { Text(if (writes) "Writes on" else "Enable writes", fontSize = 13.sp) },
                    )
                    if (writes && clipboardFile != null) {
                        AssistChip(
                            enabled = !busy,
                            onClick = {
                                val destination = path
                                work {
                                    val out = RootFs.importInto(clipboardFile, destination, clipboardMove)
                                    if (out.ok) onClipboardConsumed()
                                    report(out, "Pasted.")
                                }
                            },
                            label = { Text("Paste '${clipboardFile.name}'", fontSize = 13.sp) },
                        )
                    }
                }
                val currentEntries = listing?.takeIf { it.first == path }?.second
                val entries = currentEntries.orEmpty()
                val shown = if (showHidden) entries else entries.filter { !it.name.startsWith('.') }
                if (currentEntries != null && shown.isEmpty() && !busy) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Empty folder", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(shown, key = { it.path }) { e ->
                            Card(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                    if (e.opensAsDir) path = e.path else selected = e
                                },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        when (e.type) {
                                            RootFs.Type.DIR -> Icons.Default.Folder
                                            RootFs.Type.LINK -> Icons.Default.Link
                                            RootFs.Type.OTHER -> Icons.Default.Memory
                                            RootFs.Type.FILE -> Icons.Default.Description
                                        },
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            buildString {
                                                append(e.mode).append("  ").append(e.owner).append(':').append(e.group)
                                                if (e.type == RootFs.Type.FILE) append("  ").append(FileOps.formatBytes(e.sizeBytes))
                                                e.linkTarget?.let { append("  → ").append(it) }
                                            },
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (e.opensAsDir) {
                                        TextButton(enabled = !busy, onClick = { selected = e }) { Text("•••", fontSize = 13.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmWrites) {
        KaeruAlertDialog(
            onDismissRequest = { confirmWrites = false },
            title = { Text("Enable root writes?") },
            text = {
                Text(
                    "Rename, delete, chmod, new folder and paste will run as root anywhere on the device. " +
                        "A wrong change in /data can wipe an app's data or stop the phone booting. " +
                        "Core system paths stay protected. Writes switch off again when you leave this tab.",
                )
            },
            confirmButton = {
                TextButton(onClick = { writes = true; confirmWrites = false }) {
                    Text("Enable", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmWrites = false }) { Text("Cancel") } },
        )
    }

    selected?.let { e ->
        val isFile = e.type == RootFs.Type.FILE || (e.type == RootFs.Type.LINK && !e.linkToDir)
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(e.path, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    if (isFile) {
                        TextButton(onClick = {
                            selected = null
                            work { RootFs.preview(e.path).onSuccess { viewer = e.name to it }.onFailure { onMessage(it.message ?: "Cannot read") } }
                        }) { Text("View") }
                    }
                    TextButton(onClick = {
                        selected = null
                        work { viewer = "Details: ${e.name}" to RootFs.details(e.path, isFile) }
                    }) { Text("Details and SHA-256") }
                    TextButton(onClick = {
                        selected = null
                        work { report(RootFs.export(e.path), "Exported.") }
                    }) { Text("Copy to Download/KaeruRoot") }
                    if (writes && !RootFs.isProtected(e.path)) {
                        TextButton(onClick = { selected = null; actionText = e.name; action = RootAction.RENAME to e }) { Text("Rename") }
                        TextButton(onClick = { selected = null; actionText = "644"; action = RootAction.CHMOD to e }) { Text("Change permissions") }
                        TextButton(onClick = { selected = null; action = RootAction.DELETE to e }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    } else if (writes) {
                        Text("Protected system path: changes are blocked.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }

    action?.let { (kind, e) ->
        val valid = when (kind) {
            RootAction.RENAME -> RootFs.validName(actionText) && actionText != e.name
            RootAction.CHMOD -> RootFs.validMode(actionText)
            RootAction.DELETE -> true
        }
        KaeruAlertDialog(
            onDismissRequest = { action = null },
            title = {
                Text(
                    when (kind) {
                        RootAction.RENAME -> "Rename"
                        RootAction.CHMOD -> "Change permissions"
                        RootAction.DELETE -> "Delete permanently?"
                    },
                )
            },
            text = {
                when (kind) {
                    RootAction.DELETE -> Text(
                        "${e.path} will be deleted as root" + (if (e.type == RootFs.Type.DIR) ", with everything inside it" else "") +
                            ". This cannot be undone.",
                    )
                    else -> OutlinedTextField(
                        value = actionText,
                        onValueChange = { actionText = it },
                        singleLine = true,
                        label = { Text(if (kind == RootAction.CHMOD) "Octal mode (now ${e.mode})" else "New name") },
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    action = null
                    val text = actionText
                    work {
                        when (kind) {
                            RootAction.RENAME -> report(RootFs.rename(e.path, text), "Renamed.")
                            RootAction.CHMOD -> report(RootFs.chmod(e.path, text), "Permissions changed.")
                            RootAction.DELETE -> report(RootFs.delete(e.path), "Deleted.")
                        }
                    }
                }) {
                    Text(
                        if (kind == RootAction.DELETE) "Delete" else "Apply",
                        color = if (kind == RootAction.DELETE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { action = null }) { Text("Cancel") } },
        )
    }

    newFolder?.let { name ->
        AlertDialog(
            onDismissRequest = { newFolder = null },
            title = { Text("New folder in $path") },
            text = { OutlinedTextField(value = name, onValueChange = { newFolder = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = RootFs.validName(name), onClick = {
                    newFolder = null
                    work { report(RootFs.mkdir(path, name), "Folder created.") }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newFolder = null }) { Text("Cancel") } },
        )
    }

    goTo?.let { text ->
        AlertDialog(
            onDismissRequest = { goTo = null },
            title = { Text("Go to path") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { goTo = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            confirmButton = {
                TextButton(enabled = text.startsWith("/"), onClick = { path = RootFs.normalize(text); goTo = null }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { goTo = null }) { Text("Cancel") } },
        )
    }

    viewer?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { viewer = null },
            title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Box(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(body, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewer = null }) { Text("Close") } },
        )
    }
}
