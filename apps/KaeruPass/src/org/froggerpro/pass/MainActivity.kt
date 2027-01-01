// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruPass: Offline encrypted KPV1 password vault, RFC 6238 TOTP ring, SSH key inspector, generator.
package org.froggerpro.pass

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
import org.froggerpro.common.YubiKeyOathCode
import org.froggerpro.pass.core.ImportFile
import org.froggerpro.pass.core.PassEntry
import org.froggerpro.pass.core.PassVault
import org.froggerpro.pass.core.PassVaultCodec
import org.froggerpro.pass.core.PasswordGen
import org.froggerpro.pass.core.SshInspector
import org.froggerpro.pass.core.Totp
import org.froggerpro.pass.core.TotpRingCodec
import org.froggerpro.pass.core.TotpSpec
import org.froggerpro.pass.core.VaultHealthAudit
import org.froggerpro.pass.core.VaultHealthReport
import org.froggerpro.pass.core.VaultSyncEngine
import androidx.compose.ui.text.input.PasswordVisualTransformation

class MainActivity : ComponentActivity() {
    /** An otpauth:// link or shared text that waits until the vault is open. */
    private var incoming by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("otpauth://", ignoreCase = true) }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        if (!text.isNullOrBlank()) incoming = text.trim().take(MAX_INCOMING)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState == null) take(intent)
        setContent {
            KaeruTheme {
                KaeruPassApp(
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

internal fun resolveVaultFile(context: Context): File {
    val shared = File("/data/local/ryu-shared/vaults/kaerupass.kpv")
    if (shared.canWrite() || shared.parentFile?.canWrite() == true) return shared
    val local = File(context.filesDir, "vaults/kaerupass.kpv")
    local.parentFile?.mkdirs()
    return local
}

private const val MAX_INCOMING = 20_000
private const val MAX_IMPORT_BYTES = 32 * 1024 * 1024

private fun incomingEntry(text: String): PassEntry {
    if (!text.startsWith("otpauth://", ignoreCase = true)) return PassEntry(title = "Shared text", notes = text)
    val issuer = runCatching { Totp.parseOtpAuth(text).issuer }.getOrDefault("")
    return PassEntry(title = issuer.ifBlank { "Imported 2FA" }, totpUri = text, group = "2FA")
}

private fun readFile(context: Context, uri: Uri): ByteArray =
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val block = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            out.write(block, 0, n)
            require(out.size() <= MAX_IMPORT_BYTES) { "The file is too large" }
        }
        out.toByteArray()
    } ?: error("Could not read the file")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaeruPassApp(
    incoming: String?,
    onIncomingTaken: () -> Unit,
    onFlagSecureChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val vaultFile = remember { resolveVaultFile(context) }

    var flagSecure by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }
    val session = remember { PassVaultSession(vaultFile, context) }
    val vault = session.value

    var searchQuery by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("All") }
    var editingEntry by remember { mutableStateOf<PassEntry?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf<String?>(null) }
    var exportTitle by remember { mutableStateOf("") }

    var nowEpoch by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var clipSecondsLeft by remember { mutableIntStateOf(0) }

    var sshInput by remember { mutableStateOf("") }
    var genMode by remember { mutableIntStateOf(0) }
    var generated by remember { mutableStateOf(PasswordGen.generatePassword(20)) }
    var ykUsbStatus by remember { mutableStateOf<String?>(null) }
    var ykVaultHeader by remember { mutableStateOf<org.froggerpro.common.YubiKeyVaultHeader?>(null) }
    var ykOathCodes by remember { mutableStateOf<List<YubiKeyOathCode>>(emptyList()) }
    var ykStatusMsg by remember { mutableStateOf("") }
    var syncStatusMsg by remember { mutableStateOf("") }
    /** An encrypted file from another password manager that waits for its password. */
    var lockedImport by remember { mutableStateOf<ByteArray?>(null) }
    var showDuressDialog by remember { mutableStateOf(false) }
    var showShamirDialog by remember { mutableStateOf(false) }
    var showTotpRingDialog by remember { mutableStateOf(false) }
    var showHealthDetails by remember { mutableStateOf(false) }
    var healthReport by remember { mutableStateOf<VaultHealthReport?>(null) }

    LaunchedEffect(tab, vault) {
        if (tab == 2 && vault != null) {
            healthReport = withContext(Dispatchers.Default) { VaultHealthAudit.audit(vault) }
        } else if (vault == null) {
            healthReport = null
            showHealthDetails = false
            showTotpRingDialog = false
        }
    }

    LaunchedEffect(tab, vault) {
        if (tab == 2) {
            ykUsbStatus = withContext(Dispatchers.IO) { YubiKeyBridge.attachedUsbYubiKey(context) }
            ykVaultHeader = withContext(Dispatchers.IO) {
                if (!vaultFile.isFile) null
                else runCatching {
                    vaultFile.inputStream().use { ins ->
                        val head = ByteArray(PassVaultCodec.HEADER_LEN + 4 + 4096)
                        val n = ins.read(head)
                        if (n > 0) PassVaultCodec.peekYubiKeyHeader(head.copyOf(n)) else null
                    }
                }.getOrNull()
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            nowEpoch = System.currentTimeMillis() / 1000L
            if (clipSecondsLeft > 0) {
                clipSecondsLeft -= 1
            }
        }
    }

    LaunchedEffect(incoming, vault != null) {
        if (incoming != null && vault != null) {
            editingEntry = incomingEntry(incoming)
            showEditor = true
            onIncomingTaken()
        }
    }

    fun lock() {
        session.lock()
        showEditor = false
        editingEntry = null
        exportText = null
        lockedImport = null
        searchQuery = ""
        selectedGroup = "All"
    }
    AutoLock(active = vault != null) { lock() }

    fun copySecret(label: String, secret: String) {
        copySecretToClipboard(context, label, secret)
        clipSecondsLeft = PassVaultCodec.CLIPBOARD_CLEAR_SECONDS
        scope.launch { snackbar.showSnackbar("Copied. Auto-clears in 45s.") }
    }

    fun change(message: String, edit: (PassVault) -> PassVault) =
        session.update(edit) { failure -> scope.launch { snackbar.showSnackbar(failure ?: message) } }

    /** Returns what went wrong, so the password can be typed again. */
    suspend fun takeImport(bytes: ByteArray, password: String): String? {
        val read = withContext(Dispatchers.Default) {
            try { Result.success(ImportFile.read(bytes, password)) }
            catch (_: OutOfMemoryError) { Result.failure(Exception("This file needs more memory than the app gets")) }
            catch (e: Exception) { Result.failure(e) }
        }
        val got = read.getOrElse {
            val problem = it.message ?: "Import failed"
            if (password.isEmpty()) scope.launch { snackbar.showSnackbar(problem) }
            return problem
        }
        val open = session.value ?: return "Vault locked"
        val fresh = ImportFile.missing(open, got.entries)
        val known = got.entries.size - fresh.size
        val told = (listOf("Imported ${fresh.size} entries" + if (known > 0) ", $known were already here" else "") + got.notes).joinToString(". ")
        if (fresh.isEmpty()) scope.launch { snackbar.showSnackbar(told) }
        else change(told) { v -> fresh.fold(v) { all, e -> all.upsert(e) } }
        return null
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { readFile(context, uri).let { it to ImportFile.needsPassword(it) } } }
                    .onSuccess { (bytes, locked) -> if (locked) lockedImport = bytes else takeImport(bytes, "") }
                    .onFailure { snackbar.showSnackbar(it.message ?: "Import failed") }
            }
        }
    }

    lockedImport?.let { bytes ->
        ImportPasswordDialog(onDismiss = { lockedImport = null }) { password ->
            takeImport(bytes, password).also { if (it == null) lockedImport = null }
        }
    }

    val navItems = remember(vault) {
        val totpCount = vault?.entries?.count { it.totpUri.isNotBlank() } ?: 0
        listOf(
            KaeruNavItem("Vault", Icons.Filled.Lock),
            KaeruNavItem("TOTP", Icons.Filled.Schedule, badgeCount = totpCount),
            KaeruNavItem("Tools", Icons.Filled.Terminal),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            KaeruTopBar(
                title = "KaeruPass",
                subtitle = if (vault == null) "Vault Locked" else "${vault.entries.size} encrypted entries",
                icon = Icons.Filled.Key,
                liveDot = vault != null,
                flagSecure = flagSecure,
                onToggleFlagSecure = {
                    flagSecure = it
                    onFlagSecureChanged(it)
                },
                actions = {
                    if (vault != null) {
                        IconButton(onClick = {
                            editingEntry = null
                            showEditor = true
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = "New entry", tint = KaeruTokens.EmeraldGlow)
                        }
                        IconButton(onClick = { lock() }) {
                            Icon(Icons.Filled.Lock, contentDescription = "Lock vault", tint = KaeruTokens.TextSecondary)
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding()) {
                if (clipSecondsLeft > 0) {
                    val frac = clipSecondsLeft.toFloat() / PassVaultCodec.CLIPBOARD_CLEAR_SECONDS.toFloat()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(KaeruTokens.Surface)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Clipboard auto-clear", fontSize = 11.sp, color = KaeruTokens.Cyan, fontWeight = FontWeight.Bold)
                            Text("${clipSecondsLeft}s", fontSize = 11.sp, color = KaeruTokens.EmeraldGlow, fontFamily = FontFamily.Monospace)
                        }
                        Spacer(Modifier.height(3.dp))
                        LinearProgressIndicator(
                            progress = { frac.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = KaeruTokens.Emerald,
                            trackColor = KaeruTokens.BorderSubtle,
                        )
                    }
                }
                KaeruNavBar(items = navItems, selectedIndex = tab, onSelect = { tab = it })
            }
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
                            eyebrow = "ZERO-NETWORK VAULT",
                            title = if (session.exists) "Unlock Encrypted Vault" else "Create Vault",
                            body = "PBKDF2-HMAC-SHA256 (600k) + AES-256-GCM. Byte-compatible with Linux kaeru-pass.",
                            accent = KaeruTokens.Emerald,
                        )
                        PassUnlockCard(session, "Master Passphrase", "Create Vault")
                    } else {
                        val totpCount = active.entries.count { it.totpUri.isNotBlank() }
                        val sshCount = active.entries.count { it.sshKey.isNotBlank() }
                        HeroPanel(
                            eyebrow = "ENCRYPTED VAULT",
                            title = "${active.entries.size} Secrets Stored",
                            body = "$totpCount TOTP authenticators · $sshCount SSH keys · 45s clipboard auto-wipe",
                        )
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text("Search vault") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val groups = listOf("All") + active.groups()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            groups.forEach { g ->
                                FilterChip(
                                    selected = selectedGroup == g,
                                    onClick = { selectedGroup = g },
                                    label = { Text(g) },
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    editingEntry = null
                                    showEditor = true
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add")
                            }
                            OutlinedButton(
                                onClick = {
                                    exportTitle = "CSV export (not encrypted)"
                                    exportText = PassVaultCodec.exportCsv(active)
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("CSV") }
                            OutlinedButton(
                                onClick = {
                                    exportTitle = "KeePass XML export (not encrypted)"
                                    exportText = PassVaultCodec.exportKeePassXml(active)
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("XML") }
                            OutlinedButton(
                                onClick = { importer.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1.2f),
                            ) { Text("Import") }
                        }
                        val shown = active.search(searchQuery, selectedGroup)
                        if (shown.isEmpty()) {
                            EmptyStateCard(
                                icon = Icons.Filled.LockOpen,
                                title = "No matching entries",
                                subtitle = "Add credentials, otpauth:// TOTP secrets, or SSH public keys.",
                            )
                        } else {
                            shown.forEach { item ->
                                EntryRowCard(
                                    entry = item,
                                    onCopySecret = { lbl, sec -> copySecret(lbl, sec) },
                                    onEdit = {
                                        editingEntry = item
                                        showEditor = true
                                    },
                                )
                            }
                        }
                    }
                }
                1 -> {
                    val totpEntries = vault?.entries?.filter { it.totpUri.isNotBlank() }.orEmpty()
                    HeroPanel(
                        eyebrow = "RFC 6238 AUTHENTICATOR",
                        title = "Live TOTP Codes",
                        body = "30-second rotating codes decoded strictly offline with zero telemetry.",
                    )
                    if (totpEntries.isEmpty()) {
                        EmptyStateCard(
                            icon = Icons.Filled.Schedule,
                            title = "No TOTP entries yet",
                            subtitle = "Unlock your vault and add an otpauth:// URI to any entry.",
                        )
                    } else {
                        totpEntries.forEach { item ->
                            val parsed = remember(item.totpUri) { runCatching { Totp.parseOtpAuth(item.totpUri) } }
                            parsed.onSuccess { spec ->
                                val (code, rem) = Totp.code(spec.secret, nowEpoch, spec.period, spec.digits, spec.algorithm)
                                val ringColor = if (rem <= 5) KaeruTokens.Crimson else KaeruTokens.Emerald
                                KaeruCard(accent = if (rem <= 5) KaeruTokens.Crimson else null) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(item.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                            Text(spec.issuer.ifEmpty { item.group }, color = KaeruTokens.TextSecondary, fontSize = 12.sp)
                                            Spacer(Modifier.height(6.dp))
                                            val formatted = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code
                                            Text(
                                                formatted,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 26.sp,
                                                color = KaeruTokens.EmeraldGlow,
                                            )
                                        }
                                        TotpCountdownRing(remaining = rem, period = spec.period, color = ringColor)
                                        Spacer(Modifier.width(8.dp))
                                        IconButton(onClick = { copySecret("TOTP", code) }) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy TOTP", tint = KaeruTokens.Cyan)
                                        }
                                    }
                                }
                            }.onFailure {
                                KaeruCard(accent = KaeruTokens.Crimson) {
                                    Text(item.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                    Text(it.message ?: "Invalid otpauth URI", color = KaeruTokens.Crimson, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                2 -> {
                    val (genOutput, genBits) = generated
                    val tier = PasswordGen.tier(genBits)
                    val tierColor = when (tier) {
                        "Very Strong", "Strong" -> KaeruTokens.Emerald
                        "Good" -> KaeruTokens.Cyan
                        "Fair" -> KaeruTokens.Amber
                        else -> KaeruTokens.Crimson
                    }
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Password & Diceware Generator", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                            StatusPill(tier, tierColor)
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Password", "No Symbols", "Diceware").forEachIndexed { idx, label ->
                                FilterChip(
                                    selected = genMode == idx,
                                    onClick = {
                                        genMode = idx
                                        generated = generate(idx)
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            genOutput,
                            fontFamily = FontFamily.Monospace,
                            color = KaeruTokens.EmeraldGlow,
                            fontSize = 15.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KaeruTokens.CodeSurface)
                                .padding(12.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (genBits / 128.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = tierColor,
                            trackColor = KaeruTokens.BorderSubtle,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${genOutput.length} characters · ${genBits.toInt()} bits of randomness",
                            color = KaeruTokens.TextSecondary,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { copySecret("Password", genOutput) }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy (45s)")
                            }
                            OutlinedButton(
                                onClick = {
                                    generated = generate(genMode)
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New")
                            }
                        }
                    }

                    val autofill = remember { context.getSystemService(AutofillManager::class.java) }
                    if (autofill?.isAutofillSupported == true) {
                        val on = remember(nowEpoch) { autofill.hasEnabledAutofillServices() }
                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Fill In Logins", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                StatusPill(if (on) "ON" else "OFF", if (on) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (on) "Tap a login field in an app or Kaeru Browser and choose Unlock Kaeru Pass."
                                else "Let Pass fill in names, passwords and codes in apps and Kaeru Browser. It asks for your passphrase every time.",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                            if (!on) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}")))
                                        }.onFailure { scope.launch { snackbar.showSnackbar("Android has no setting for this here") } }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Choose Pass in Settings") }
                            }
                        }
                    }

                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("YubiKey & Cross-Slot Sync", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                            StatusPill(
                                if (ykUsbStatus != null) "USB READY" else "NFC / STANDBY",
                                if (ykUsbStatus != null) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            ykUsbStatus?.let { "Detected: $it" }
                                ?: "No USB-C YubiKey (VID 0x1050) attached. NFC IsoDep OATH & KPV2 challenge-response supported.",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        val vaultHeader = ykVaultHeader
                        if (vaultHeader != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Vault bound to YubiKey ${vaultHeader.serial.ifEmpty { "any" }} (slot ${vaultHeader.slot}, ${vaultHeader.mode})",
                                fontSize = 11.sp,
                                color = KaeruTokens.Cyan,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        if (ykStatusMsg.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(ykStatusMsg, fontSize = 11.sp, color = KaeruTokens.Cyan)
                        }
                        if (ykOathCodes.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            ykOathCodes.forEach { c ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        listOf(c.issuer, c.account).filter { it.isNotBlank() }.joinToString(": "),
                                        fontSize = 12.sp,
                                        color = KaeruTokens.TextPrimary,
                                    )
                                    Text(
                                        if (c.touchRequired) "TAP KEY" else c.code,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = KaeruTokens.EmeraldGlow,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    ykUsbStatus = YubiKeyBridge.attachedUsbYubiKey(context)
                                    ykStatusMsg = if (ykUsbStatus != null) "YubiKey attached." else "No USB-C YubiKey detected."
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Check Key") }
                            OutlinedButton(
                                enabled = vault != null,
                                onClick = {
                                    val syncDir = File("/data/local/${VaultSyncEngine.SHARED_SYNC_REL}")
                                    session.syncWithShared(syncDir) { msg ->
                                        syncStatusMsg = msg
                                        scope.launch { snackbar.showSnackbar(msg) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Backup & Sync") }
                        }
                        if (syncStatusMsg.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(syncStatusMsg, fontSize = 11.sp, color = KaeruTokens.TextSecondary)
                        }
                    }

                    // The same cards in a decoy session: missing ones give the real vault away.
                    if (vault != null) {
                        val hr = healthReport
                        val hrColor = when (hr?.rating) {
                            "Strong" -> KaeruTokens.Emerald
                            "Good" -> KaeruTokens.Cyan
                            "Fair" -> KaeruTokens.Amber
                            else -> KaeruTokens.Crimson
                        }
                        KaeruCard(accent = hrColor.takeIf { hr != null && hr.score < 65 }) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Vault Health Scorecard", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                StatusPill(
                                    if (hr != null) "${hr.score}/100 · ${hr.rating}" else "CHECKING",
                                    if (hr != null) hrColor else KaeruTokens.SlateMuted,
                                )
                            }
                            if (hr != null) {
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { (hr.score / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                    color = hrColor,
                                    trackColor = KaeruTokens.BorderSubtle,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Reused: ${hr.reusedCount} · Weak (<50b): ${hr.weakEntries.size} · Stale (>180d): ${hr.staleEntries.size} · No TOTP: ${hr.missingTotpEntries.size}",
                                    fontSize = 11.sp,
                                    color = KaeruTokens.TextSecondary,
                                )
                                if (showHealthDetails) {
                                    Spacer(Modifier.height(6.dp))
                                    if (hr.reusedGroups.isNotEmpty()) {
                                        hr.reusedGroups.forEach { g ->
                                            Text(
                                                "Reused (${g.count}): ${g.entries.joinToString(", ") { it.title }}",
                                                fontSize = 11.sp,
                                                color = KaeruTokens.Crimson,
                                            )
                                        }
                                    }
                                    if (hr.weakEntries.isNotEmpty()) {
                                        Text(
                                            "Weak: ${hr.weakEntries.joinToString(", ") { "${it.title} (${it.bits.toInt()}b)" }}",
                                            fontSize = 11.sp,
                                            color = KaeruTokens.Amber,
                                        )
                                    }
                                    if (hr.staleEntries.isNotEmpty()) {
                                        Text(
                                            "Stale: ${hr.staleEntries.joinToString(", ") { "${it.title} (${it.ageDays}d)" }}",
                                            fontSize = 11.sp,
                                            color = KaeruTokens.TextSecondary,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showHealthDetails = !showHealthDetails },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(if (showHealthDetails) "Hide Details" else "Details") }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                healthReport = withContext(Dispatchers.Default) { VaultHealthAudit.audit(vault) }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Re-audit") }
                                }
                            }
                        }

                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Encrypted TOTP Ring", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                StatusPill("KOTP1", KaeruTokens.Cyan)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Export or import otpauth:// authenticator seeds in an AES-256-GCM KOTP1 bundle shared with Linux.",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showTotpRingDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Export / Import KOTP1") }
                        }

                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Secondary / Duress Vault", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                StatusPill(
                                    if (session.hasDualSlots) "DUAL-SLOT" else "SINGLE",
                                    if (session.hasDualSlots) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Store an indistinguishable decoy vault behind a separate passphrase. Unlocking the decoy triggers covert cleanup silently.",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showDuressDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (session.hasDualSlots) "Update Decoy Vault" else "Enable Decoy Vault")
                            }
                        }
                    }

                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Recovery Split (M-of-N)", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                            StatusPill("KSS1 · GF(256)", KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Split or reconstruct recovery passphrases with threshold Shamir shares. Byte-compatible with Linux kaeru_shamir.",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showShamirDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Split / Combine Shares") }
                    }

                    KaeruCard {
                        Text("SSH Key Fingerprint Inspector", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = sshInput,
                            onValueChange = { sshInput = it },
                            label = { Text("Paste OpenSSH public key") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (sshInput.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            val inspected = remember(sshInput) { runCatching { SshInspector.inspect(sshInput) } }
                            inspected.onSuccess { info ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(
                                        if (info.isPrivate) "PRIVATE" else "${info.keyType} · ${info.bits}b",
                                        if (info.warning.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Emerald,
                                    )
                                }
                                if (info.warning.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(info.warning, color = KaeruTokens.Crimson, fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(info.fingerprintSha256, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = KaeruTokens.Cyan)
                                if (info.comment.isNotEmpty()) {
                                    Text("Comment: ${info.comment}", fontSize = 11.sp, color = KaeruTokens.TextSecondary)
                                }
                                if (!info.isPrivate) {
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedButton(onClick = { copySecret("SSH FP", info.fingerprintSha256) }) {
                                        Text("Copy Fingerprint")
                                    }
                                }
                            }.onFailure {
                                Text(it.message ?: "Invalid SSH key", color = KaeruTokens.Crimson, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor && vault != null) {
        EntryEditorDialog(
            initial = editingEntry,
            onDismiss = { showEditor = false },
            onSave = { nextEntry ->
                change("Entry saved") { it.upsert(nextEntry) }
                showEditor = false
            },
            onDelete = editingEntry?.takeIf { e -> vault.entries.any { it.id == e.id } }?.let { entry ->
                {
                    change("Entry deleted") { it.delete(entry.id) }
                    showEditor = false
                }
            },
        )
    }

    if (exportText != null) {
        AlertDialog(
            onDismissRequest = { exportText = null },
            containerColor = KaeruTokens.Surface,
            title = { Text(exportTitle, color = KaeruTokens.TextPrimary) },
            text = {
                Text(
                    exportText!!,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = KaeruTokens.TextSecondary,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    copySecret(exportTitle, exportText!!)
                    exportText = null
                }) { Text("Copy (45s)") }
            },
            dismissButton = {
                TextButton(onClick = { exportText = null }) { Text("Close") }
            },
        )
    }

    if (showDuressDialog && vault != null) {
        DuressSetupDialog(
            onDismiss = { showDuressDialog = false },
            onSave = { dp, dr, name, title, user, pw, reportError ->
                session.configureDuress(dp, dr, name, title, user, pw) { err ->
                    if (err != null) {
                        reportError(err)
                    } else {
                        showDuressDialog = false
                        scope.launch { snackbar.showSnackbar("Dual-slot vault updated.") }
                    }
                }
            },
        )
    }

    if (showShamirDialog) {
        ShamirRecoveryDialog(
            onCopySecret = { lbl, sec -> copySecret(lbl, sec) },
            onDismiss = { showShamirDialog = false },
        )
    }

    if (showTotpRingDialog && vault != null) {
        TotpRingDialog(
            vault = vault,
            onCopySecret = { lbl, sec -> copySecret(lbl, sec) },
            onImportSpecs = { specs: List<TotpSpec> ->
                val added = TotpRingCodec.missingSpecs(vault, specs).size
                if (added == 0) {
                    scope.launch { snackbar.showSnackbar("All TOTP entries in this ring are already present.") }
                } else {
                    change("Imported $added new TOTP entry(s).") { TotpRingCodec.addSpecs(it, specs) }
                }
            },
            onDismiss = { showTotpRingDialog = false },
        )
    }
}

@Composable
internal fun PassUnlockCard(session: PassVaultSession, title: String, createLabel: String) {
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
private fun DuressSetupDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, (String) -> Unit) -> Unit,
) {
    var dp by remember { mutableStateOf("") }
    var dr by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("Personal Vault") }
    var entryTitle by remember { mutableStateOf("") }
    var entryUser by remember { mutableStateOf("") }
    var entryPass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = {
            dp = ""
            dr = ""
            entryPass = ""
            onDismiss()
        },
        containerColor = KaeruTokens.Surface,
        title = { Text("Configure Decoy Vault", color = KaeruTokens.TextPrimary) },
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
                OutlinedTextField(name, { name = it }, label = { Text("Decoy vault name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(entryTitle, { entryTitle = it }, label = { Text("Starter entry title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(entryUser, { entryUser = it }, label = { Text("Starter username (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    entryPass, { entryPass = it },
                    label = { Text("Starter password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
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
                    val ep = entryPass
                    dp = ""
                    dr = ""
                    entryPass = ""
                    onSave(p, r, name, entryTitle, entryUser, ep) { msg -> err = msg }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = {
                dp = ""
                dr = ""
                entryPass = ""
                onDismiss()
            }) { Text("Cancel") }
        },
    )
}

private fun generate(mode: Int): Pair<String, Double> = when (mode) {
    1 -> PasswordGen.generatePassword(20, symbols = false)
    2 -> PasswordGen.generateDiceware()
    else -> PasswordGen.generatePassword(20)
}

@Composable
private fun TotpCountdownRing(remaining: Int, period: Int, color: Color) {
    val fraction = (remaining.toFloat() / period.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    val pad = 4.dp.toPx()
                    val sz = Size(size.width - pad * 2, size.height - pad * 2)
                    val tl = Offset(pad, pad)
                    val track = KaeruTokens.BorderSubtle
                    onDrawBehind {
                        drawArc(track, 0f, 360f, false, tl, sz, style = stroke)
                        drawArc(color, -90f, 360f * fraction, false, tl, sz, style = stroke)
                    }
                },
        )
        Text("$remaining", color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun EntryRowCard(
    entry: PassEntry,
    onCopySecret: (String, String) -> Unit,
    onEdit: () -> Unit,
) {
    var revealed by remember { mutableStateOf(false) }
    KaeruCard(onClick = onEdit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(entry.title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    listOf(entry.username, entry.group).filter { it.isNotBlank() }.joinToString(" · "),
                    color = KaeruTokens.TextSecondary,
                    fontSize = 12.sp,
                )
            }
            if (entry.totpUri.isNotBlank()) StatusPill("2FA", KaeruTokens.Emerald)
            else if (entry.sshKey.isNotBlank()) StatusPill("SSH", KaeruTokens.Cyan)
        }
        if (entry.password.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (revealed) entry.password else "••••••••••••",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = KaeruTokens.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { revealed = !revealed }) {
                    Icon(if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle password", tint = KaeruTokens.TextMuted)
                }
                IconButton(onClick = { onCopySecret(entry.title, entry.password) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy password", tint = KaeruTokens.EmeraldGlow)
                }
            }
        }
    }
}

@Composable
private fun EntryEditorDialog(
    initial: PassEntry?,
    onDismiss: () -> Unit,
    onSave: (PassEntry) -> Unit,
    /** Null for an entry that is not in the vault yet. */
    onDelete: (() -> Unit)?,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var url by remember { mutableStateOf(initial?.url ?: "") }
    var totpUri by remember { mutableStateOf(initial?.totpUri ?: "") }
    var sshKey by remember { mutableStateOf(initial?.sshKey ?: "") }
    var group by remember { mutableStateOf(initial?.group ?: "General") }
    var tags by remember { mutableStateOf(initial?.tags?.joinToString(",") ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KaeruTokens.Surface,
        title = { Text(if (onDelete == null) "New Entry" else "Edit Entry", color = KaeruTokens.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(totpUri, { totpUri = it }, label = { Text("otpauth:// URI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(sshKey, { sshKey = it }, label = { Text("SSH public key") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(group, { group = it }, label = { Text("Group") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tags, { tags = it }, label = { Text("Tags (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank(),
                onClick = {
                    val base = initial ?: PassEntry(title = title.trim())
                    onSave(
                        base.copy(
                            title = title.trim(),
                            username = username.trim(),
                            password = password,
                            url = url.trim(),
                            totpUri = totpUri.trim(),
                            sshKey = sshKey.trim(),
                            group = group.trim().ifEmpty { "General" },
                            tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                            notes = notes,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }) {
                        Text(if (confirmDelete) "Tap again to delete" else "Delete", color = KaeruTokens.Crimson)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun ImportPasswordDialog(onDismiss: () -> Unit, onPassword: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Password of this file") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The password you used in KeePass or Aegis. Files that also need a key file can't be opened.")
                OutlinedTextField(
                    pass, { pass = it; problem = null }, Modifier.fillMaxWidth(), label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                )
                problem?.let { Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch { problem = onPassword(pass); busy = false }
            }, enabled = !busy && pass.isNotEmpty()) { Text(if (busy) "Opening…" else "Import") }
        },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}
