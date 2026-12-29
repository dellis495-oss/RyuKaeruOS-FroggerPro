// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Offline Privacy Auditor UI (zero INTERNET permission, FLAG_SECURE default).
package org.froggerpro.privacyaudit

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.util.LruCache
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.StatusPill
import java.io.File
import java.util.Locale
import org.froggerpro.common.SuiteKind
import org.froggerpro.common.SuiteRoutes
import org.froggerpro.common.SuiteSendChip
import org.froggerpro.common.TabRequest

private enum class PrivacyTab { APPS, POSTURE, HYGIENE }

class MainActivity : ComponentActivity() {
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private val incomingTarget: MutableState<String?> = mutableStateOf(null)
    private val incomingApk: MutableState<Uri?> = mutableStateOf(null)
    private val incomingText: MutableState<String?> = mutableStateOf(null)
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        handleAuditIntent(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(PrivacyTab.APPS.name, "Audit apps"),
                KaeruShortcuts.Entry(PrivacyTab.POSTURE.name, "Device check", "Device security check"),
                KaeruShortcuts.Entry(PrivacyTab.HYGIENE.name, "Clean a link", "Clean links and text"),
            ),
        )
        setContent {
            KaeruTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PrivacyApp(
                        incomingTarget = incomingTarget.value,
                        incomingApk = incomingApk.value,
                        onConsumeTarget = { incomingTarget.value = null; incomingApk.value = null },
                        incomingText = incomingText.value,
                        onConsumeText = { incomingText.value = null },
                        tabRequest = tabRequest,
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAuditIntent(intent)
    }

    private fun handleAuditIntent(intent: Intent?) {
        if (intent == null) return
        tabRequest.read(intent)
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()
                ?.trim()?.take(SuiteRoutes.MAX_TEXT)
            if (text.isNullOrEmpty()) return
            if (SuiteRoutes.classify(text) == SuiteKind.PACKAGE) {
                incomingApk.value = null
                incomingTarget.value = text
            } else {
                incomingText.value = text
            }
            return
        }
        val uri = intent.data
        if (intent.type == "application/vnd.android.package-archive" &&
            uri?.scheme == android.content.ContentResolver.SCHEME_CONTENT &&
            checkUriPermission(
                uri,
                android.os.Process.myPid(),
                android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            incomingTarget.value = null
            incomingApk.value = uri
            return
        }
        try {
            val pkg = intent.getStringExtra("kaeru_audit_target") ?: return
            if (pkg.length > 255 || !pkg.matches(Regex("[A-Za-z0-9_.]+"))) return
            incomingApk.value = null
            incomingTarget.value = pkg
        } catch (_: BadParcelableException) {
            return
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

internal fun wipeClipboard(ctx: Context) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    if (Build.VERSION.SDK_INT >= 28) {
        cm.clearPrimaryClip()
    } else {
        cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
    Toast.makeText(ctx, "Clipboard wiped", Toast.LENGTH_SHORT).show()
}

internal fun copySecret(ctx: Context, label: String, value: String, sensitive: Boolean = true) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, value)
    if (sensitive && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(ctx, "Copied $label", Toast.LENGTH_SHORT).show()
}

internal fun readClipboardText(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    val item = runCatching { cm.primaryClip?.getItemAt(0) }.getOrNull() ?: return ""
    return runCatching { item.coerceToText(ctx)?.toString().orEmpty() }.getOrDefault("")
}

private object AppIconCache {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    suspend fun load(ctx: Context, pkg: String): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(pkg)?.let { return@withContext it }
        val bmp = runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96) }.getOrNull()
        if (bmp != null) cache.put(pkg, bmp)
        bmp
    }
}

@Composable
internal fun AppIconView(pkg: String) {
    val ctx = LocalContext.current
    var bmp by remember(pkg) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pkg) { bmp = AppIconCache.load(ctx, pkg) }
    val loaded = bmp
    if (loaded != null) {
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = pkg,
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
        )
    } else {
        Icon(Icons.Filled.Apps, contentDescription = null, tint = KaeruTokens.SlateMuted, modifier = Modifier.size(32.dp))
    }
}

private fun resolveDisplayName(ctx: Context, uri: Uri): String {
    val queried = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "APK File"
}

private suspend fun auditSharedApk(ctx: Context, uri: Uri): PrivacyAuditEngine.ApkArchiveAudit = withContext(Dispatchers.IO) {
    val staging = try {
        File.createTempFile("shared-audit-", ".apk", ctx.cacheDir)
    } catch (_: java.io.IOException) {
        return@withContext PrivacyAuditEngine.ApkArchiveAudit(error = "Could not prepare a temporary copy of the APK.")
    }
    try {
        val maxBytes = 512L * 1024 * 1024
        val input = ctx.contentResolver.openInputStream(uri)
            ?: return@withContext PrivacyAuditEngine.ApkArchiveAudit(error = "Could not open the selected APK.")
        input.use { source ->
            staging.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = maxBytes
                while (true) {
                    val size = source.read(buffer)
                    if (size == -1) break
                    if (size > remaining) {
                        return@withContext PrivacyAuditEngine.ApkArchiveAudit(error = "APK exceeds 512 MiB limit.")
                    }
                    output.write(buffer, 0, size)
                    remaining -= size
                }
            }
        }
        java.util.zip.ZipFile(staging).use { zip ->
            if (zip.getEntry("AndroidManifest.xml") == null) {
                return@withContext PrivacyAuditEngine.ApkArchiveAudit(error = "The selected file is not a valid Android APK.")
            }
        }
        PrivacyAuditEngine.inspectApkArchive(ctx, staging)
    } catch (_: java.io.IOException) {
        PrivacyAuditEngine.ApkArchiveAudit(error = "Could not read the APK file.")
    } catch (_: SecurityException) {
        PrivacyAuditEngine.ApkArchiveAudit(error = "Permission to read the APK expired.")
    } finally {
        staging.delete()
    }
}

@Composable
private fun PrivacyApp(
    incomingTarget: String?,
    incomingApk: Uri?,
    onConsumeTarget: () -> Unit,
    incomingText: String?,
    onConsumeText: () -> Unit,
    tabRequest: TabRequest,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(PrivacyTab.APPS) }
    var hygieneText by remember { mutableStateOf<String?>(null) }
    var initialQuery by remember { mutableStateOf("") }
    var apkAuditBusy by remember { mutableStateOf(false) }
    var apkAuditReport by remember { mutableStateOf<Pair<String, PrivacyAuditEngine.ApkArchiveAudit>?>(null) }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val name = resolveDisplayName(ctx, uri)
            scope.launch {
                apkAuditBusy = true
                try {
                    apkAuditReport = name to auditSharedApk(ctx, uri)
                } finally {
                    apkAuditBusy = false
                }
            }
        }
    }

    tabRequest.Handle { name -> PrivacyTab.entries.firstOrNull { it.name == name }?.let { tab = it } }
    // Back returns to the first tab before it leaves the app.
    BackHandler(enabled = tab != PrivacyTab.APPS) { tab = PrivacyTab.APPS }
    LaunchedEffect(incomingText) {
        if (incomingText != null) {
            hygieneText = incomingText
            tab = PrivacyTab.HYGIENE
            onConsumeText()
        }
    }

    LaunchedEffect(incomingTarget, incomingApk) {
        if (incomingApk != null) {
            apkAuditBusy = true
            try {
                val name = resolveDisplayName(ctx, incomingApk)
                apkAuditReport = name to auditSharedApk(ctx, incomingApk)
            } finally {
                apkAuditBusy = false
            }
        } else if (incomingTarget != null) {
            initialQuery = incomingTarget
            tab = PrivacyTab.APPS
        } else {
            return@LaunchedEffect
        }
        onConsumeTarget()
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = KaeruTokens.Emerald,
        selectedTextColor = KaeruTokens.Emerald,
        indicatorColor = Color(0xFF0F3524),
        unselectedIconColor = KaeruTokens.SlateMuted,
        unselectedTextColor = KaeruTokens.SlateMuted,
    )

    Scaffold(
        containerColor = Color(0xFF08080B),
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_privacy),
                subtitle = stringResource(R.string.offline_auditor_zero_internet_permission),
                subtitleColor = KaeruTokens.Emerald,
                icon = Icons.Filled.Shield,
                accent = KaeruTokens.Emerald,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = Color(0xFF2A2B33), thickness = 1.dp)
                NavigationBar(
                    containerColor = Color(0xFF0D0D11),
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = tab == PrivacyTab.APPS,
                        onClick = { tab = PrivacyTab.APPS },
                        icon = { Icon(Icons.Filled.Apps, null) },
                        label = { Text(stringResource(R.string.app_audit)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == PrivacyTab.POSTURE,
                        onClick = { tab = PrivacyTab.POSTURE },
                        icon = { Icon(Icons.Filled.PrivacyTip, null) },
                        label = { Text(stringResource(R.string.posture)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == PrivacyTab.HYGIENE,
                        onClick = { tab = PrivacyTab.HYGIENE },
                        icon = { Icon(Icons.Filled.Password, null) },
                        label = { Text(stringResource(R.string.hygiene)) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            when (tab) {
                PrivacyTab.APPS -> AppsAuditTab(
                    initialQuery = initialQuery,
                    onPickApk = {
                        runCatching {
                            apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
                        }.onFailure {
                            Toast.makeText(ctx, "No file picker available", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                PrivacyTab.POSTURE -> PostureTab()
                PrivacyTab.HYGIENE -> HygieneTab(hygieneText) { hygieneText = null }
            }
        }
    }

    if (apkAuditBusy) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = Color(0xFF16161C),
            shape = RoundedCornerShape(14.dp),
            title = { Text("Auditing APK Offline…", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        "Inspecting manifest, signing cert, exported IPC, native .so libraries, DEX trackers, and embedded endpoints…",
                        fontSize = 14.sp,
                    )
                }
            },
            confirmButton = {},
        )
    }

    apkAuditReport?.let { (name, report) ->
        PreInstallApkAuditDialog(
            fileName = name,
            report = report,
            onDismiss = { apkAuditReport = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreInstallApkAuditDialog(
    fileName: String,
    report: PrivacyAuditEngine.ApkArchiveAudit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = {
            Column {
                Text("Pre-Install APK Audit", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(fileName, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (report.error != null) {
                    StatusPill("AUDIT FAILED", KaeruTokens.Amber)
                    Text(report.error, fontSize = 14.sp, color = KaeruTokens.Amber)
                } else {
                    val art = report.codeArtifacts
                    val allTrackers = art.trackers.sorted()
                    val nativeTrackers = art.nativeLibs.filter { it.trackerMatch != null }
                    val unprotected = report.exportedComponents.filter { it.unprotected }
                    val riskColor = when {
                        report.riskScore >= 40 -> KaeruTokens.Crimson
                        report.riskScore >= 18 -> KaeruTokens.Amber
                        else -> KaeruTokens.Emerald
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill("RISK ${report.riskScore}", riskColor)
                        StatusPill(if (report.hasInternet) "INTERNET" else "OFFLINE", if (report.hasInternet) KaeruTokens.Amber else KaeruTokens.Emerald)
                        StatusPill(
                            if (allTrackers.isEmpty()) "0 TRACKERS" else "${allTrackers.size} TRACKER(S)",
                            if (allTrackers.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson,
                        )
                    }

                    if (report.packageName.isNotBlank()) {
                        Text("${report.label} (${report.packageName})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        val mb = "%.1f MB".format(Locale.US, report.apkSizeBytes / (1024.0 * 1024.0))
                        Text(
                            "v${report.versionName} (${report.versionCode}) · minSDK ${report.minSdk} · targetSDK ${report.targetSdk} · $mb",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (report.flags.isNotEmpty()) {
                        Text("Flags: ${report.flags.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Crimson, fontWeight = FontWeight.SemiBold)
                    }

                    HorizontalDivider()
                    Text("Signing Cert SHA-256", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    SelectionContainer {
                        Text(report.fullCertSha256, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    HorizontalDivider()
                    Text("Tracker SDKs (${allTrackers.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = if (allTrackers.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
                    if (allTrackers.isEmpty()) {
                        Text("No known ad/analytics tracker signatures in manifest or DEX.", fontSize = 13.sp)
                    } else {
                        Text(allTrackers.joinToString("\n• ", prefix = "• "), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
                    }

                    HorizontalDivider()
                    Text(
                        "Permissions (${report.allPermissions.size} total · ${report.requestedHighRiskPerms.size} high-risk)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    if (report.requestedHighRiskPerms.isNotEmpty()) {
                        Text("High-Risk: ${report.requestedHighRiskPerms.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Amber)
                    } else {
                        Text("No high-risk permissions declared.", fontSize = 13.sp, color = KaeruTokens.Emerald)
                    }

                    HorizontalDivider()
                    Text(
                        "Exported Components (${report.exportedComponents.size} · ${unprotected.size} unprotected)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    if (unprotected.isNotEmpty()) {
                        unprotected.take(10).forEach { c ->
                            Text("• [${c.kind}] ${c.name}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                    } else {
                        Text("No unprotected exported components.", fontSize = 13.sp, color = KaeruTokens.Emerald)
                    }

                    HorizontalDivider()
                    Text(
                        "Native .so Libraries (${art.nativeLibs.size} · ${nativeTrackers.size} tracker matches)",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    if (art.nativeLibs.isEmpty()) {
                        Text("No bundled native libraries.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        art.nativeLibs.take(15).forEach { lib ->
                            Text(
                                "• ${lib.name} [${lib.abis.joinToString(",")}]" + if (lib.trackerMatch != null) " ⚠ ${lib.trackerMatch}" else "",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (lib.trackerMatch != null) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (art.cleartextUrls.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Cleartext http:// URLs (${art.cleartextUrls.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Amber)
                        art.cleartextUrls.take(10).forEach { u ->
                            Text("• $u", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                    }

                    if (art.trackerDomains.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Tracker Domains in DEX (${art.trackerDomains.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Crimson)
                        Text(art.trackerDomains.joinToString(", "), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
                    }

                    if (art.suspiciousSecrets.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Hardcoded Tokens / Endpoints (${art.suspiciousSecrets.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Crimson)
                        art.suspiciousSecrets.forEach { s ->
                            Text("• [${s.kind}] ${s.redacted}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
                        }
                    }

                    fun summary() = buildString {
                        appendLine("# Pre-Install APK Audit: $fileName")
                        appendLine("Package: ${report.packageName} v${report.versionName} (${report.versionCode}) · Risk: ${report.riskScore}")
                        appendLine("Cert SHA-256: ${report.fullCertSha256}")
                        appendLine("Trackers (${allTrackers.size}): ${allTrackers.joinToString(", ").ifEmpty { "None" }}")
                        appendLine("High-Risk Perms: ${report.requestedHighRiskPerms.joinToString(", ").ifEmpty { "None" }}")
                        appendLine("Flags: ${report.flags.joinToString(", ").ifEmpty { "None" }}")
                        appendLine("Native .so: ${art.nativeLibs.size} (${nativeTrackers.size} tracker matches)")
                        appendLine("Cleartext URLs: ${art.cleartextUrls.size} · Secrets: ${art.suspiciousSecrets.size}")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(
                            onClick = { copySecret(ctx, "APK Audit Report", summary(), sensitive = false) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                            label = { Text("Copy APK Report", fontSize = 13.sp) },
                        )
                        SuiteSendChip(text = { summary() }, subject = "APK audit: $fileName")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
