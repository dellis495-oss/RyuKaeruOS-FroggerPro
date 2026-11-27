// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Hardened File & Vault Manager UI (zero INTERNET permission, FLAG_SECURE default).
package org.froggerpro.files

import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruWindow
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File


private enum class FilesTab { FILES, VAULTS, METADATA }

class MainActivity : ComponentActivity() {
    private val sharedImage: MutableState<Uri?> = mutableStateOf(null)
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)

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
        setContent {
            MaterialTheme(colorScheme = KaeruColors) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KaeruFilesApp(
                        sharedImage = sharedImage,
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
        if (i?.action == Intent.ACTION_SEND && i.type?.startsWith("image/") == true) {
            val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            if (u != null) sharedImage.value = u
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaeruFilesApp(
    sharedImage: MutableState<Uri?>,
    secureScreen: Boolean,
    onToggleSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(FilesTab.FILES) }
    var curDir by remember { mutableStateOf(Environment.getExternalStorageDirectory()) }
    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    // Crypto / EXIF dialogs
    var encryptTarget by remember { mutableStateOf<File?>(null) }
    var decryptTarget by remember { mutableStateOf<File?>(null) }
    var shredTarget by remember { mutableStateOf<File?>(null) }
    var exifReport by remember { mutableStateOf<CryptoOps.ExifReport?>(null) }
    var exifFile by remember { mutableStateOf<File?>(null) }

    // Vault state
    var vaults by remember { mutableStateOf<List<String>>(emptyList()) }

    fun reloadDir() {
        val dir = curDir
        scope.launch {
            entries = withContext(Dispatchers.IO) {
                dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
            }
        }
    }

    fun reloadVaults() {
        scope.launch {
            busy = true
            val (_, out) = CryptoOps.runRoot("sh /system_ext/bin/kaeru-vault list")
            vaults = out.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("[kaeru-vault]") }
            busy = false
        }
    }

    LaunchedEffect(curDir) { reloadDir() }
    LaunchedEffect(sharedImage.value) {
        val u = sharedImage.value ?: return@LaunchedEffect
        tab = FilesTab.METADATA
        exifFile = null
        exifReport = CryptoOps.readExifUri(ctx, u).getOrElse { CryptoOps.ExifReport("Shared image", null, listOf("Error" to (it.message ?: "failed"))) }
    }

    val hasAllFiles = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "RY\u016a KAERUOS · OFFLINE",
                            fontSize = 10.sp,
                            letterSpacing = 1.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text("Kaeru Files", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    FilterChip(
                        selected = secureScreen,
                        onClick = { onToggleSecure(!secureScreen) },
                        leadingIcon = { Icon(Icons.Default.VisibilityOff, null) },
                        label = { Text(if (secureScreen) "Screen Lock" else "Unmasked", fontSize = 11.sp) },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                NavigationBarItem(tab == FilesTab.FILES, { tab = FilesTab.FILES }, { Icon(Icons.Default.Folder, null) }, label = { Text("Files") })
                NavigationBarItem(tab == FilesTab.VAULTS, { tab = FilesTab.VAULTS; reloadVaults() }, { Icon(Icons.Default.Lock, null) }, label = { Text("Vaults") })
                NavigationBarItem(tab == FilesTab.METADATA, { tab = FilesTab.METADATA }, { Icon(Icons.Default.CleaningServices, null) }, label = { Text("EXIF") })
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
                                Text("Grant All-Files access to browse & encrypt storage.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Button(onClick = {
                                    if (Build.VERSION.SDK_INT >= 30) {
                                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                                    }
                                }) { Text("Grant") }
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((label, path) in listOf(
                            "Storage" to Environment.getExternalStorageDirectory().absolutePath,
                            "Download" to File(Environment.getExternalStorageDirectory(), "Download").absolutePath,
                            "DCIM" to File(Environment.getExternalStorageDirectory(), "DCIM").absolutePath,
                            "Lab" to File(Environment.getExternalStorageDirectory(), "Download/kaeru-lab").absolutePath,
                        )) {
                            AssistChip(onClick = { val f = File(path); if (f.exists()) curDir = f }, label = { Text(label) })
                        }
                    }

                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        val parent = curDir.parentFile
                        if (parent != null && parent.canRead()) {
                            IconButton(onClick = { curDir = parent }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up") }
                        }
                        Text(curDir.absolutePath, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }

                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text("Filter files") },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    )

                    val shown = remember(entries, query) {
                        val q = query.trim().lowercase()
                        if (q.isEmpty()) entries else entries.filter { it.name.lowercase().contains(q) }
                    }

                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(shown, key = { it.absolutePath }) { f ->
                            val isEnc = f.name.endsWith(".kaeru")
                            val isImg = f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
                            Card(
                                Modifier.fillMaxWidth().clickable {
                                    if (f.isDirectory) { curDir = f; query = "" } else selected = f
                                },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                border = BorderStroke(1.dp, if (isEnc) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        when {
                                            f.isDirectory -> Icons.Default.Folder
                                            isEnc -> Icons.Default.EnhancedEncryption
                                            isImg -> Icons.Default.Image
                                            else -> Icons.Default.Description
                                        },
                                        null,
                                        tint = if (isEnc || f.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (f.isDirectory) "${f.list()?.size ?: 0} items" else formatSize(f.length()),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                FilesTab.VAULTS -> {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Shield, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("LUKS2 Encrypted Vaults", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    "Hardware-accelerated dm-crypt containers under /data/local/kaeru/vaults/ independent of Android FBE.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = !busy, onClick = { reloadVaults() }) { Text("Refresh") }
                                    Button(
                                        enabled = !busy,
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                val (_, out) = CryptoOps.runRoot("sh /system_ext/bin/kaeru-vault close-all")
                                                busy = false
                                                msg = out.ifBlank { "All vaults locked." }
                                                reloadVaults()
                                            }
                                        },
                                    ) { Text("Lock All Vaults") }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                if (vaults.isEmpty()) {
                                    Text("No vaults found. Create one in root shell:\n  kaeru-vault create work 1024", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                } else {
                                    for (v in vaults) Text(v, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                FilesTab.METADATA -> {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Image Metadata (EXIF / GPS) Scrubber", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Select an image in the Files tab (or share a photo from Gallery/Camera to Kaeru Files) to inspect and strip identifying camera/GPS metadata offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val r = exifReport
                        if (r != null) {
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                border = BorderStroke(1.dp, if (r.gps != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(r.label, fontWeight = FontWeight.Bold)
                                    if (r.gps != null) {
                                        Text("GPS LEAK DETECTED: ${r.gps}", color = MaterialTheme.colorScheme.error, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                    }
                                    if (r.tags.isEmpty()) {
                                        Text("Clean — no EXIF/GPS metadata found.", color = MaterialTheme.colorScheme.primary)
                                    } else {
                                        SelectionContainer {
                                            Column {
                                                for ((k, v) in r.tags) Text("$k = $v", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                    exifFile?.let { file ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !busy, onClick = {
                                                scope.launch {
                                                    busy = true
                                                    val res = CryptoOps.stripImageMetadata(file, overwrite = false)
                                                    busy = false
                                                    msg = res.fold({ "Saved clean copy: ${it.name}" }, { "Strip failed: ${it.message}" })
                                                    reloadDir()
                                                }
                                            }) { Text("Save Clean Copy") }
                                            OutlinedButton(enabled = !busy, onClick = {
                                                scope.launch {
                                                    busy = true
                                                    val res = CryptoOps.stripImageMetadata(file, overwrite = true)
                                                    busy = false
                                                    res.onSuccess {
                                                        exifFile = it
                                                        exifReport = CryptoOps.readExif(it).getOrNull()
                                                        msg = if (it == file) "Stripped metadata in place (original blocks overwritten)."
                                                        else "Stripped metadata; saved as ${it.name} (original blocks overwritten)."
                                                        reloadDir()
                                                    }.onFailure { msg = "Strip failed: ${it.message}" }
                                                }
                                            }) { Text("Strip In-Place") }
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

    // File actions dialog
    selected?.let { file ->
        val isEnc = file.name.endsWith(".kaeru")
        val isImg = file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${formatSize(file.length())} · ${file.absolutePath}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    if (!isEnc) {
                        Button(onClick = { selected = null; encryptTarget = file }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Lock, null); Spacer(Modifier.width(6.dp)); Text("Encrypt (AES-256-GCM)")
                        }
                    } else {
                        Button(onClick = { selected = null; decryptTarget = file }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.LockOpen, null); Spacer(Modifier.width(6.dp)); Text("Decrypt .kaeru File")
                        }
                    }
                    if (isImg) {
                        OutlinedButton(onClick = {
                            selected = null
                            exifFile = file
                            tab = FilesTab.METADATA
                            scope.launch { exifReport = CryptoOps.readExif(file).getOrNull() }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Inspect / Strip EXIF Metadata") }
                    }
                    OutlinedButton(onClick = {
                        selected = null
                        scope.launch {
                            busy = true
                            val res = CryptoOps.hashes(file)
                            busy = false
                            msg = res.fold(
                                { (s256, s512) -> "${file.name}\n\nSHA-256:\n$s256\n\nSHA-512:\n$s512" },
                                { "Hash error: ${it.message}" },
                            )
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Compute SHA-256 / SHA-512") }
                    OutlinedButton(
                        onClick = { selected = null; shredTarget = file },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Secure Delete") }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }

    encryptTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var shredOrig by remember { mutableStateOf(true) }
        val longEnough = pass.length >= CryptoOps.MIN_PASSPHRASE
        val matches = pass == pass2
        AlertDialog(
            onDismissRequest = { encryptTarget = null },
            title = { Text("Encrypt ${file.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Passphrase (min ${CryptoOps.MIN_PASSPHRASE} chars)") },
                        isError = pass.isNotEmpty() && !longEnough,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = { pass2 = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Confirm passphrase") },
                        isError = pass2.isNotEmpty() && !matches,
                        supportingText = { if (pass2.isNotEmpty() && !matches) Text("Passphrases do not match") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(shredOrig, { shredOrig = it })
                        Text("Securely delete the plaintext original after the encrypted copy is verified (best effort)", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("There is no recovery: without this passphrase the file cannot be opened.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(enabled = longEnough && matches && !busy, onClick = {
                    val p = pass; encryptTarget = null
                    scope.launch {
                        busy = true
                        val res = CryptoOps.encryptFile(file, p, shredOrig)
                        busy = false
                        msg = res.fold({ "Encrypted and verified -> ${it.name}" }, { "Encrypt failed: ${it.message}" })
                        reloadDir()
                    }
                }) { Text("Encrypt") }
            },
            dismissButton = { TextButton(onClick = { encryptTarget = null }) { Text("Cancel") } },
        )
    }

    decryptTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { decryptTarget = null },
            title = { Text("Decrypt ${file.name}") },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("Passphrase") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(enabled = pass.isNotEmpty() && !busy, onClick = {
                    val p = pass; decryptTarget = null
                    scope.launch {
                        busy = true
                        val res = CryptoOps.decryptFile(file, p)
                        busy = false
                        msg = res.fold({ "Decrypted -> ${it.name}" }, { it.message ?: "Decrypt failed" })
                        reloadDir()
                    }
                }) { Text("Decrypt") }
            },
            dismissButton = { TextButton(onClick = { decryptTarget = null }) { Text("Cancel") } },
        )
    }

    shredTarget?.let { file ->
        AlertDialog(
            onDismissRequest = { shredTarget = null },
            title = { Text("Securely delete ${file.name}?") },
            text = { Text("Overwrites the file with random data and zeros, syncs, and deletes it. Best effort: on flash storage the old blocks can survive until the file system reuses them; Android's file-based encryption is what protects them. For files that must never be recoverable, keep them only inside a LUKS2 vault (or encrypt them here before they are ever written in plaintext).") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        shredTarget = null
                        scope.launch {
                            busy = true
                            val res = CryptoOps.shredFile(file)
                            busy = false
                            msg = res.fold({ "Shredded ${file.name}." }, { "Shred failed: ${it.message}" })
                            reloadDir()
                        }
                    },
                ) { Text("Shred") }
            },
            dismissButton = { TextButton(onClick = { shredTarget = null }) { Text("Cancel") } },
        )
    }

    msg?.let { text ->
        AlertDialog(
            onDismissRequest = { msg = null },
            confirmButton = { TextButton(onClick = { msg = null }) { Text("OK") } },
            text = { SelectionContainer { Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp) } },
        )
    }
}

private fun formatSize(n: Long): String {
    if (n <= 0) return "0 B"
    val u = arrayOf("B", "KB", "MB", "GB")
    var v = n.toDouble(); var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$n B" else String.format("%.1f %s", v, u[i])
}
