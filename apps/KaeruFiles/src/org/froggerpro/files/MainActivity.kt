// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Hardened File & Vault Manager UI (zero INTERNET permission, FLAG_SECURE default).
package org.froggerpro.files

import androidx.compose.ui.res.stringResource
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File


private enum class FilesTab { FILES, VAULTS, METADATA }

private data class DirEntry(
    val file: File,
    val isDir: Boolean,
    val childCount: Int,
    val sizeBytes: Long,
)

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
                        lifecycle = this@MainActivity.lifecycle,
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
    lifecycle: Lifecycle,
    sharedImage: MutableState<Uri?>,
    secureScreen: Boolean,
    onToggleSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(FilesTab.FILES) }
    var curDir by remember { mutableStateOf(Environment.getExternalStorageDirectory()) }
    var entries by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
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
    var vaults by remember { mutableStateOf<List<CryptoOps.Vault>>(emptyList()) }
    var cryptsetupOk by remember { mutableStateOf(true) }
    var createVault by remember { mutableStateOf(false) }
    var openVaultTarget by remember { mutableStateOf<CryptoOps.Vault?>(null) }
    var shredVaultTarget by remember { mutableStateOf<CryptoOps.Vault?>(null) }

    fun reloadDir() {
        val dir = curDir
        scope.launch {
            entries = withContext(Dispatchers.IO) {
                dir.listFiles()
                    ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                    ?.map { f ->
                        val isDir = f.isDirectory
                        DirEntry(
                            file = f,
                            isDir = isDir,
                            childCount = if (isDir) f.list()?.size ?: 0 else 0,
                            sizeBytes = if (isDir) 0L else f.length(),
                        )
                    }
                    .orEmpty()
            }
        }
    }

    fun reloadVaults() {
        scope.launch {
            busy = true
            vaults = CryptoOps.listVaults().first
            cryptsetupOk = CryptoOps.hasCryptsetup()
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

    var hasAllFiles by remember {
        mutableStateOf(if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
                if (granted != hasAllFiles) {
                    hasAllFiles = granted
                    if (granted) reloadDir()
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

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
                        Text(stringResource(R.string.kaeru_files), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                NavigationBarItem(tab == FilesTab.FILES, { tab = FilesTab.FILES }, { Icon(Icons.Default.Folder, null) }, label = { Text(stringResource(R.string.app_name)) })
                NavigationBarItem(tab == FilesTab.VAULTS, { tab = FilesTab.VAULTS; reloadVaults() }, { Icon(Icons.Default.Lock, null) }, label = { Text(stringResource(R.string.vaults)) })
                NavigationBarItem(tab == FilesTab.METADATA, { tab = FilesTab.METADATA }, { Icon(Icons.Default.CleaningServices, null) }, label = { Text(stringResource(R.string.exif)) })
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
                        label = { Text(stringResource(R.string.filter_files)) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    )

                    val shown = remember(entries, query) {
                        val q = query.trim().lowercase()
                        if (q.isEmpty()) entries else entries.filter { it.file.name.lowercase().contains(q) }
                    }

                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(shown, key = { it.file.absolutePath }) { entry ->
                            val f = entry.file
                            val isEnc = f.name.endsWith(".kaeru")
                            val isImg = f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
                            Card(
                                Modifier.fillMaxWidth().clickable {
                                    if (entry.isDir) { curDir = f; query = "" } else selected = f
                                },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                border = BorderStroke(1.dp, if (isEnc) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        when {
                                            entry.isDir -> Icons.Default.Folder
                                            isEnc -> Icons.Default.EnhancedEncryption
                                            isImg -> Icons.Default.Image
                                            else -> Icons.Default.Description
                                        },
                                        null,
                                        tint = if (isEnc || entry.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (entry.isDir) "${entry.childCount} items" else formatSize(entry.sizeBytes),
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
                                    Text(stringResource(R.string.luks2_encrypted_vaults), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                                Text(stringResource(R.string.hardware_accelerated_dm_crypt_containers),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = !busy, onClick = { reloadVaults() }) { Text(stringResource(R.string.refresh)) }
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
                                    ) { Text(stringResource(R.string.lock_all_vaults)) }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                if (!cryptsetupOk) {
                                    Text(stringResource(R.string.vault_no_cryptsetup), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                                Button(enabled = !busy && cryptsetupOk, onClick = { createVault = true }) { Text(stringResource(R.string.vault_create)) }
                                if (vaults.isEmpty()) {
                                    Text(stringResource(R.string.vault_none), style = MaterialTheme.typography.bodySmall)
                                }
                                for (v in vaults) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        val stateText = when (v.state) {
                                            CryptoOps.Vault.State.OPEN -> stringResource(R.string.vault_state_open)
                                            CryptoOps.Vault.State.MAPPED -> stringResource(R.string.vault_state_mapped)
                                            CryptoOps.Vault.State.LOCKED -> stringResource(R.string.vault_state_locked)
                                        }
                                        Text(stringResource(R.string.vault_row_1_s_2_s_3_s, v.name, v.size, stateText), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (v.state == CryptoOps.Vault.State.OPEN) {
                                                v.mountPoint?.let { mp ->
                                                    AssistChip(onClick = { curDir = File(mp); tab = FilesTab.FILES }, label = { Text(stringResource(R.string.vault_browse)) })
                                                }
                                                AssistChip(enabled = !busy, onClick = {
                                                    scope.launch {
                                                        busy = true
                                                        val (_, out) = CryptoOps.closeVault(v.name)
                                                        busy = false
                                                        msg = out
                                                        reloadVaults()
                                                    }
                                                }, label = { Text(stringResource(R.string.vault_close)) })
                                            } else {
                                                AssistChip(enabled = !busy && cryptsetupOk, onClick = { openVaultTarget = v }, label = { Text(stringResource(R.string.vault_open)) })
                                            }
                                            AssistChip(enabled = !busy, onClick = { shredVaultTarget = v }, label = { Text(stringResource(R.string.vault_shred), color = MaterialTheme.colorScheme.error) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FilesTab.METADATA -> {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.image_metadata_exif_gps_scrubber), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.select_an_image_in_the_files_tab_or_shar),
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
                                        Text(stringResource(R.string.gps_leak_detected_1_s, r.gps), color = MaterialTheme.colorScheme.error, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                    }
                                    if (r.tags.isEmpty()) {
                                        Text(stringResource(R.string.clean_no_exif_gps_metadata_found), color = MaterialTheme.colorScheme.primary)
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
                                            }) { Text(stringResource(R.string.save_clean_copy)) }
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
                                            }) { Text(stringResource(R.string.strip_in_place)) }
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
                            Icon(Icons.Default.Lock, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.encrypt_aes_256_gcm))
                        }
                    } else {
                        Button(onClick = { selected = null; decryptTarget = file }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.LockOpen, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.decrypt_kaeru_file))
                        }
                    }
                    if (isImg) {
                        OutlinedButton(onClick = {
                            selected = null
                            exifFile = file
                            tab = FilesTab.METADATA
                            scope.launch { exifReport = CryptoOps.readExif(file).getOrNull() }
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.inspect_strip_exif_metadata)) }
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
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.compute_sha_256_sha_512)) }
                    OutlinedButton(
                        onClick = { selected = null; shredTarget = file },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.secure_delete)) }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(R.string.close)) } },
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
                    scope.launch {
                        busy = true
                        val res = CryptoOps.encryptFile(file, p, shredOrig)
                        busy = false
                        msg = res.fold({ "Encrypted and verified -> ${it.name}" }, { "Encrypt failed: ${it.message}" })
                        reloadDir()
                    }
                }) { Text(stringResource(R.string.encrypt)) }
            },
            dismissButton = { TextButton(onClick = { encryptTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    decryptTarget?.let { file ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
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
                    scope.launch {
                        busy = true
                        val res = CryptoOps.decryptFile(file, p)
                        busy = false
                        msg = res.fold({ "Decrypted -> ${it.name}" }, { it.message ?: "Decrypt failed" })
                        reloadDir()
                    }
                }) { Text(stringResource(R.string.decrypt)) }
            },
            dismissButton = { TextButton(onClick = { decryptTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    shredTarget?.let { file ->
        AlertDialog(
            onDismissRequest = { shredTarget = null },
            title = { Text(stringResource(R.string.securely_delete_1_s, file.name)) },
            text = { Text(stringResource(R.string.overwrites_the_file_with_random_data_and)) },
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
                ) { Text(stringResource(R.string.shred)) }
            },
            dismissButton = { TextButton(onClick = { shredTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (createVault) {
        var name by remember { mutableStateOf("") }
        var sizeMb by remember { mutableStateOf("1024") }
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        val nameOk = CryptoOps.validVaultName(name)
        val size = sizeMb.toIntOrNull() ?: 0
        val sizeOk = size >= CryptoOps.VAULT_MIN_MB
        val passOk = pass.length >= CryptoOps.VAULT_MIN_PASSPHRASE && pass == pass2
        AlertDialog(
            onDismissRequest = { createVault = false },
            title = { Text(stringResource(R.string.vault_create)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.trim() }, singleLine = true, isError = name.isNotEmpty() && !nameOk,
                        label = { Text(stringResource(R.string.vault_name_hint)) }, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (mb in listOf(256, 1024, 4096, 16384)) {
                            FilterChip(selected = size == mb, onClick = { sizeMb = mb.toString() },
                                label = { Text(if (mb < 1024) "$mb MB" else "${mb / 1024} GB") })
                        }
                    }
                    OutlinedTextField(sizeMb, { sizeMb = it.filter(Char::isDigit) }, singleLine = true, isError = !sizeOk,
                        label = { Text(stringResource(R.string.vault_size_hint_1_s, CryptoOps.VAULT_MIN_MB.toString())) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass, { pass = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.vault_pass_hint_1_s, CryptoOps.VAULT_MIN_PASSPHRASE.toString())) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass2, { pass2 = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        isError = pass2.isNotEmpty() && pass != pass2,
                        label = { Text(stringResource(R.string.vault_pass_confirm)) }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.vault_no_recovery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(enabled = nameOk && sizeOk && passOk && !busy, onClick = {
                    val n = name; val p = pass; createVault = false
                    scope.launch {
                        busy = true
                        val (code, out) = runCatching { CryptoOps.createVault(n, size, p) }.getOrElse { 1 to (it.message ?: "failed") }
                        busy = false
                        msg = if (code == 0) out.lines().lastOrNull { it.isNotBlank() } ?: "Vault created" else out
                        reloadVaults()
                    }
                }) { Text(stringResource(R.string.vault_create)) }
            },
            dismissButton = { TextButton(onClick = { createVault = false }) { Text("Cancel") } },
        )
    }

    openVaultTarget?.let { v ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { openVaultTarget = null },
            title = { Text(stringResource(R.string.vault_open_1_s, v.name)) },
            text = {
                OutlinedTextField(pass, { pass = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.vault_pass)) }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(enabled = pass.isNotEmpty() && !busy, onClick = {
                    val p = pass; openVaultTarget = null
                    scope.launch {
                        busy = true
                        val (_, out) = CryptoOps.openVault(v.name, p)
                        busy = false
                        msg = out
                        reloadVaults()
                    }
                }) { Text(stringResource(R.string.vault_open)) }
            },
            dismissButton = { TextButton(onClick = { openVaultTarget = null }) { Text("Cancel") } },
        )
    }

    shredVaultTarget?.let { v ->
        AlertDialog(
            onDismissRequest = { shredVaultTarget = null },
            title = { Text(stringResource(R.string.vault_shred_1_s, v.name)) },
            text = { Text(stringResource(R.string.vault_shred_warning)) },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                    shredVaultTarget = null
                    scope.launch {
                        busy = true
                        val (_, out) = CryptoOps.shredVault(v.name)
                        busy = false
                        msg = out
                        reloadVaults()
                    }
                }) { Text(stringResource(R.string.vault_shred)) }
            },
            dismissButton = { TextButton(onClick = { shredVaultTarget = null }) { Text("Cancel") } },
        )
    }

    msg?.let { text ->
        AlertDialog(
            onDismissRequest = { msg = null },
            confirmButton = { TextButton(onClick = { msg = null }) { Text(stringResource(R.string.ok)) } },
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
