// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import android.net.Uri
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.*

enum class Transfer(val label: String, val suffix: String, val verb: String) {
    OTA("Recovery ZIP", ".zip", "sideload"),
    INSTALL("New APK", ".apk", "install"),
    UPDATE("Update APK", ".apk", "install -r")
}

fun transferPath(value: String, type: Transfer): String? {
    val path = value.trim()
    if (path.length > 512 || path.any { it.isISOControl() } || !path.endsWith(type.suffix, true)) return null
    val root = listOf("/mnt/sdcard/", "/sdcard/", "/storage/emulated/0/").firstOrNull { path.startsWith(it) }
        ?: return null
    val relative = path.removePrefix(root)
    if (relative.split('/').any { it.isBlank() || it == "." || it == ".." }) return null
    return "/mnt/sdcard/$relative"
}

fun transferCommand(type: Transfer, path: String, target: String, digest: String): String {
    require(target.isBlank() || target.matches(Regex("[A-Za-z0-9._:%\\[\\]-]{1,160}")))
    require(digest.isEmpty() || digest.matches(Regex("[a-fA-F0-9]{64}")))
    val source = Root.q(requireNotNull(transferPath(path, type)))
    val destination = if (target.isBlank()) "-d" else "-s " + Root.q(target)
    val verify = if (digest.isEmpty()) "" else
        "actual=\$(sha256sum < $source) && [ \"\${actual%% *}\" = '${digest.lowercase()}' ] || { echo 'SHA-256 verification failed'; exit 1; }; "
    return "[ -f $source ] && [ -r $source ] || { echo 'Package unavailable in /mnt/sdcard'; exit 1; }; " +
        verify + "adb $destination ${type.verb} $source"
}

private data class Picked(val path: String, val name: String, val hash: String, val bytes: Long)
private const val FOLDER = "Download/KaeruTransfers/"
private fun staging(ctx: Context) = ctx.getSharedPreferences("adb_staging", 0)

private fun cleanupPackages(ctx: Context): Boolean {
    val prefs = staging(ctx)
    val cr = ctx.contentResolver
    var ok = true
    for ((name, raw) in prefs.all) {
        if (raw !is String || !name.matches(Regex("package-[a-f0-9-]{36}[.](zip|apk)"))) continue
        val uri = Uri.parse(raw)
        val removed = runCatching {
            val keys = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
            val exists = requireNotNull(cr.query(uri, keys, null, null, null)).use { cursor ->
                if (!cursor.moveToFirst()) false else {
                    require(cursor.getString(0) == name && cursor.getString(1) == FOLDER)
                    true
                }
            }
            !exists || cr.delete(uri, null, null) == 1
        }.getOrDefault(false)
        if (removed) prefs.edit().remove(name).apply() else ok = false
    }
    return ok
}

private suspend fun importPackage(ctx: Context, uri: Uri, kind: Transfer, progress: (Long) -> Unit): Picked =
    withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val resolver = ctx.contentResolver
        val column = android.provider.OpenableColumns.DISPLAY_NAME
        val display = resolver.query(uri, arrayOf(column), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: error("Missing name")
        require(display.endsWith(kind.suffix, true))
        require(Build.VERSION.SDK_INT >= 29)
        val name = "package-" + java.util.UUID.randomUUID() + kind.suffix
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.MIME_TYPE, if (kind == Transfer.OTA) "application/zip" else "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val dest = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            val limit = minOf(ctx.filesDir.usableSpace - 512L * 1024 * 1024, 16L * 1024 * 1024 * 1024)
            val hash = MessageDigest.getInstance("SHA-256")
            var size = 0L
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                requireNotNull(resolver.openOutputStream(dest, "w")).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var next = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        require(size <= limit)
                        hash.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        if (size >= next) {
                            withContext(Dispatchers.Main) { progress(size) }
                            next = size + 16L * 1024 * 1024
                        }
                    }
                    out.flush()
                }
            }
            ensureActive()
            requireNotNull(resolver.openFileDescriptor(dest, "r")).use { fd ->
                ZipFile("/proc/self/fd/${fd.fd}").use { zip ->
                    if (kind == Transfer.OTA) require(zip.getEntry("payload.bin") != null ||
                        zip.getEntry("META-INF/com/google/android/update-binary") != null)
                    else require(zip.getEntry("AndroidManifest.xml") != null)
                }
            }
            staging(ctx).edit().putString(name, dest.toString()).apply()
            check(resolver.update(dest, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
            Picked("/mnt/sdcard/$FOLDER$name", display, hash.digest().joinToString("") { "%02x".format(it) }, size)
        } catch (e: Exception) {
            runCatching { resolver.delete(dest, null, null) }
            throw e
        }
    }

@Composable internal fun PackageTransfer(
    target: String, initialPath: String, initialType: Transfer, close: () -> Unit,
    execute: (String, String) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(initialType) }
    var path by remember { mutableStateOf(initialPath) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    var expected by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var review by remember(target) { mutableStateOf(false) }
    var cleanup by remember { mutableStateOf(false) }
    val transferScroll = rememberScrollState()
    LaunchedEffect(review) { transferScroll.scrollTo(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            job = scope.launch {
                path = ""
                picked = null
                status = "Reading package…"
                try {
                    val item = importPackage(ctx, uri, kind) { status = "Preparing ${it / 1048576} MiB…" }
                    picked = item
                    path = item.path
                    status = ""
                } catch (e: CancellationException) {
                    status = "Import cancelled"
                    throw e
                } catch (_: Exception) {
                    status = "Check the package type, storage space and file access."
                } finally { job = null }
            }
        }
    }
    val item = picked?.takeIf { it.path == path }
    val digest = expected.trim().ifEmpty { item?.hash.orEmpty() }
    val matches = item == null || item.hash.equals(digest, true)
    val command = remember(kind, path, target, digest) {
        runCatching { transferCommand(kind, path, target, digest) }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = { if (job == null) close() },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text(if (review) "Confirm package transfer" else "ADB package transfer", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(transferScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Target", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    StatusPill(target.ifBlank { "Single USB (-d)" }, KaeruTokens.Cyan)
                }
                if (!review) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (choice in Transfer.values()) {
                            FilterChip(kind == choice, {
                                if (kind.suffix != choice.suffix) {
                                    path = ""; picked = null; expected = ""
                                }
                                kind = choice
                                status = ""
                            }, { Text(choice.label) }, enabled = job == null)
                        }
                    }
                    OutlinedButton(enabled = job == null, onClick = {
                        runCatching { picker.launch(arrayOf("*/*")) }.onFailure { status = "No document picker available" }
                    }) {
                        Icon(Icons.Default.FileUpload, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choose ${kind.suffix} file")
                    }
                    Text("The picker saves a copy in Download/KaeruTransfers. Typed paths use the original. Default chroots can access Download only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(path, { path = it }, enabled = job == null, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Path · /sdcard/Download/…") }, maxLines = 4)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(enabled = job == null, onClick = { path = "/sdcard/Download/" }) { Text("Downloads path") }
                        TextButton(enabled = job == null, onClick = { path = "/sdcard/Download/KaeruTransfers/" }) { Text("Staging path") }
                        TextButton(enabled = job == null, onClick = { path = ""; expected = ""; picked = null }) { Text("Reset") }
                    }
                    OutlinedTextField(expected, { expected = it.trim() }, enabled = job == null, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Publisher SHA-256 (optional)") }, maxLines = 4)
                    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Cyan)
                    if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = KaeruTokens.Cyan)
                    if (!matches) Notice("Digest mismatch", "The SHA-256 does not match the picked file.", Tone.BAD)
                    if (command == null && path.isNotBlank()) Text("Check the device serial, shared path, extension and digest.", style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Amber)
                    TextButton(enabled = job == null, onClick = { cleanup = true }) { Text("Clean up staged files") }
                }
                if (item != null) Panel(title = item.name, action = { StatusPill(if (matches) "SHA OK" else "Mismatch", if (matches) KaeruTokens.Emerald else KaeruTokens.Crimson) }) {
                    KvRow("Size", "${item.bytes} bytes")
                    SelectionContainer { KvRow("SHA-256", item.hash, if (matches) KaeruTokens.Emerald else KaeruTokens.Crimson) }
                }
                Text(if (kind == Transfer.OTA)
                    "Use a trusted OTA for this device. Select Apply update from ADB in recovery first. Recovery decides whether to accept the package."
                    else "Android must authorize this ADB connection. Installation changes the selected device.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (review && command != null) {
                    Text(if (expected.isBlank()) "No publisher digest supplied." else "The digest will be checked before transfer.", style = MaterialTheme.typography.bodySmall)
                    SelectionContainer {
                        Text(
                            command,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = command != null && matches && job == null, onClick = {
                if (!review) review = true
                else if (command != null && matches) {
                    close()
                    execute("ADB · ${kind.label}", command)
                }
            }) { Text(if (!review) "Review command" else if (kind == Transfer.OTA) "Send ZIP" else "Install APK") }
        },
        dismissButton = {
            TextButton(onClick = { if (job != null) job?.cancel() else if (review) review = false else close() }) {
                Text(if (review) "Back" else "Cancel")
            }
        },
    )
    if (cleanup) KaeruAlertDialog(
        onDismissRequest = { cleanup = false }, title = { Text("Remove staged packages?") },
        text = { Text("Wait for transfers to finish first. Original files are preserved.") },
        confirmButton = { TextButton(onClick = {
            cleanup = false
            job = scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { cleanupPackages(ctx) }.getOrDefault(false)
                }
                if (picked?.path == path) path = ""
                picked = null
                status = if (ok) "Staged files cleared" else "Some files could not be removed"
                job = null
            }
        }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { cleanup = false }) { Text("Cancel") } },
    )
}
