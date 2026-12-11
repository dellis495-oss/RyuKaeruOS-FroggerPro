// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Offline Privacy Auditor UI (zero INTERNET permission, FLAG_SECURE default).
package org.froggerpro.privacyaudit

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StrengthMeter
import org.froggerpro.common.entropyTier
import androidx.compose.material3.Slider
import androidx.compose.runtime.DisposableEffect
import org.froggerpro.common.BarSegment
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch


private enum class PrivacyTab { APPS, POSTURE, HYGIENE }

class MainActivity : ComponentActivity() {
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private val incomingTarget: MutableState<String?> = mutableStateOf(null)
    private val incomingApk: MutableState<Uri?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        handleAuditIntent(intent)
        setContent {
            MaterialTheme(colorScheme = KaeruColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PrivacyApp(
                        incomingTarget = incomingTarget.value,
                        incomingApk = incomingApk.value,
                        onConsumeTarget = { incomingTarget.value = null; incomingApk.value = null },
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
        val uri = intent.data
        if (intent.type == "application/vnd.android.package-archive" &&
            uri?.scheme == android.content.ContentResolver.SCHEME_CONTENT &&
            checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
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

private fun wipeClipboard(ctx: Context) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    if (Build.VERSION.SDK_INT >= 28) {
        cm.clearPrimaryClip()
    } else {
        cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
    Toast.makeText(ctx, "Clipboard wiped", Toast.LENGTH_SHORT).show()
}

private fun copySecret(ctx: Context, label: String, value: String, sensitive: Boolean = true) {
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
private fun AppIconView(pkg: String) {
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

private suspend fun auditSharedApk(ctx: Context, uri: Uri): List<String> = withContext(Dispatchers.IO) {
    val staging = try {
        File.createTempFile("shared-audit-", ".apk", ctx.cacheDir)
    } catch (_: java.io.IOException) {
        return@withContext listOf("Could not prepare a temporary copy of the shared APK.")
    }
    try {
        val maxBytes = 512L * 1024 * 1024
        val input = ctx.contentResolver.openInputStream(uri)
            ?: return@withContext listOf("Could not open the shared APK.")
        input.use { source ->
            staging.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = maxBytes
                while (true) {
                    val size = source.read(buffer)
                    if (size == -1) break
                    if (size > remaining) return@withContext listOf("Shared APK exceeds 512 MiB.")
                    output.write(buffer, 0, size)
                    remaining -= size
                }
            }
        }
        java.util.zip.ZipFile(staging).use { zip ->
            if (zip.getEntry("AndroidManifest.xml") == null) return@withContext listOf("The file is not an Android APK.")
        }
        DexScanner.findTrackers(listOf(staging.path), PrivacyAuditEngine.TRACKER_SIGNATURES).toList()
    } catch (_: java.io.IOException) {
        listOf("Could not read the shared APK.")
    } catch (_: SecurityException) {
        listOf("Permission to read the shared APK expired.")
    } finally {
        staging.delete()
    }
}

@Composable
private fun PrivacyApp(
    incomingTarget: String?,
    incomingApk: Uri?,
    onConsumeTarget: () -> Unit,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(PrivacyTab.APPS) }
    var initialQuery by remember { mutableStateOf("") }
    var apkAuditReport by remember { mutableStateOf<Pair<String, List<String>>?>(null) }

    LaunchedEffect(incomingTarget, incomingApk) {
        if (incomingApk != null) {
            apkAuditReport = "Shared APK" to auditSharedApk(ctx, incomingApk)
        } else if (incomingTarget != null) {
            initialQuery = incomingTarget
            tab = PrivacyTab.APPS
        } else {
            return@LaunchedEffect
        }
        onConsumeTarget()
    }

    Scaffold(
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
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                NavigationBarItem(
                    selected = tab == PrivacyTab.APPS,
                    onClick = { tab = PrivacyTab.APPS },
                    icon = { Icon(Icons.Filled.Apps, null) },
                    label = { Text(stringResource(R.string.app_audit)) },
                )
                NavigationBarItem(
                    selected = tab == PrivacyTab.POSTURE,
                    onClick = { tab = PrivacyTab.POSTURE },
                    icon = { Icon(Icons.Filled.PrivacyTip, null) },
                    label = { Text(stringResource(R.string.posture)) },
                )
                NavigationBarItem(
                    selected = tab == PrivacyTab.HYGIENE,
                    onClick = { tab = PrivacyTab.HYGIENE },
                    icon = { Icon(Icons.Filled.Password, null) },
                    label = { Text(stringResource(R.string.hygiene)) },
                )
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
                PrivacyTab.APPS -> AppsAuditTab(initialQuery)
                PrivacyTab.POSTURE -> PostureTab()
                PrivacyTab.HYGIENE -> HygieneTab()
            }
        }
    }

    apkAuditReport?.let { (name, hits) ->
        AlertDialog(
            onDismissRequest = { apkAuditReport = null },
            title = { Text("Pre-Install APK Audit: $name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        if (hits.isEmpty()) "ZERO TRACKER SDKS DETECTED" else "${hits.size} TRACKER SDK(S) FOUND",
                        if (hits.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson,
                    )
                    if (hits.isEmpty()) {
                        Text("Deep DEX scan found no known ad/analytics tracker signatures in this APK.", fontSize = 12.sp)
                    } else {
                        Text(hits.joinToString("\n• ", prefix = "• "), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { apkAuditReport = null }) { Text("Close") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppsAuditTab(initialQuery: String = "") {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeSystem by remember { mutableStateOf(false) }
    var deepScan by remember { mutableStateOf(false) }
    var onlyTrackers by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("RISK") } // RISK | TRACKERS | NAME
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var apps by remember { mutableStateOf<List<PrivacyAuditEngine.AppAudit>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var selectedApp by remember { mutableStateOf<PrivacyAuditEngine.AppAudit?>(null) }
    var sandboxState by remember { mutableStateOf<PrivacyAuditEngine.AppSandboxState?>(null) }
    var sandboxBusy by remember { mutableStateOf(false) }
    var confirmBatchHarden by remember { mutableStateOf(false) }

    LaunchedEffect(selectedApp) {
        val target = selectedApp ?: run {
            sandboxState = null
            return@LaunchedEffect
        }
        sandboxBusy = true
        sandboxState = PrivacyAuditEngine.readAppSandbox(target.pkg)
        sandboxBusy = false
    }

    LaunchedEffect(includeSystem, deepScan) {
        busy = true
        apps = PrivacyAuditEngine.scanInstalledApps(ctx, includeSystem, deepScan)
        busy = false
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(stringResource(R.string.filter_apps_packages_or_trackers)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(
            selected = includeSystem,
            onClick = { includeSystem = !includeSystem },
            label = { Text(stringResource(R.string.system_apps), fontSize = 11.sp) },
        )
        FilterChip(
            selected = deepScan,
            onClick = { deepScan = !deepScan },
            label = { Text(stringResource(R.string.deep_code), fontSize = 11.sp) },
        )
        FilterChip(
            selected = onlyTrackers,
            onClick = { onlyTrackers = !onlyTrackers },
            label = { Text(stringResource(R.string.with_trackers), fontSize = 11.sp) },
        )
        OutlinedButton(onClick = {
            scope.launch {
                busy = true
                try {
                    apps = PrivacyAuditEngine.scanInstalledApps(ctx, includeSystem, deepScan)
                } finally {
                    busy = false
                }
            }
        }) { Text(stringResource(R.string.rescan), fontSize = 11.sp) }
        AssistChip(
            onClick = {
                sortMode = when (sortMode) {
                    "RISK" -> "TRACKERS"
                    "TRACKERS" -> "NAME"
                    else -> "RISK"
                }
            },
            label = { Text("Sort: $sortMode", fontSize = 11.sp) },
        )
        if (apps.isNotEmpty()) {
            AssistChip(
                onClick = {
                    val md = buildString {
                        appendLine("# Kaeru Privacy Audit Report")
                        appendLine("Scanned: ${apps.size} apps · Trackers: ${apps.count { it.trackers.isNotEmpty() }} · High risk: ${apps.count { it.riskScore >= 40 }}")
                        appendLine()
                        apps.sortedByDescending { it.riskScore }.forEach { a ->
                            appendLine("- **${a.label}** (`${a.pkg}`) — Risk ${a.riskScore} · ${if (a.hasInternet) "INTERNET" else "OFFLINE"} · SDK ${a.targetSdk}")
                            if (a.trackers.isNotEmpty()) appendLine("  - Trackers: ${a.trackers.joinToString(", ")}")
                            if (a.flags.isNotEmpty()) appendLine("  - Flags: ${a.flags.joinToString(", ")}")
                        }
                    }
                    copySecret(ctx, "Privacy Audit MD", md, sensitive = true)
                },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                label = { Text("Export MD", fontSize = 11.sp) },
            )
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))

    val filtered = remember(apps, query, onlyTrackers, sortMode) {
        val base = apps.filter { a ->
            if (onlyTrackers && a.trackers.isEmpty()) return@filter false
            if (query.isBlank()) return@filter true
            a.label.contains(query, true) ||
                a.pkg.contains(query, true) ||
                a.trackers.any { it.contains(query, true) }
        }
        when (sortMode) {
            "TRACKERS" -> base.sortedWith(compareByDescending<PrivacyAuditEngine.AppAudit> { it.trackers.size }.thenByDescending { it.riskScore })
            "NAME" -> base.sortedBy { it.label.lowercase() }
            else -> base.sortedByDescending { it.riskScore }
        }
    }
    val trackerAppCount = apps.count { it.trackers.isNotEmpty() }
    val highRiskApps = remember(apps) { apps.filter { it.riskScore >= 40 } }
    val medRiskCount = apps.count { it.riskScore in 18..39 }
    val lowRiskCount = apps.count { it.riskScore < 18 }
    if (apps.isNotEmpty()) {
        KaeruCard(modifier = Modifier.padding(vertical = 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Scanned", "${apps.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                MetricTile("Trackers", "$trackerAppCount", if (trackerAppCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                MetricTile("High Risk", "${highRiskApps.size}", if (highRiskApps.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            SegmentedBar(
                segments = listOf(
                    BarSegment("Clean", lowRiskCount.toFloat(), KaeruTokens.Emerald, "$lowRiskCount"),
                    BarSegment("Medium", medRiskCount.toFloat(), KaeruTokens.Amber, "$medRiskCount"),
                    BarSegment("High Risk", highRiskApps.size.toFloat(), KaeruTokens.Crimson, "${highRiskApps.size}"),
                ),
            )
            if (highRiskApps.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { confirmBatchHarden = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Batch Lock Sensors for ${highRiskApps.size} High-Risk App(s)", fontSize = 11.sp) }
            }
        }
    }
    Spacer(Modifier.height(4.dp))

    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
        if (filtered.isEmpty() && !busy) {
            item(key = "apps_empty") {
                EmptyStateCard(
                    icon = Icons.Filled.Apps,
                    title = if (apps.isEmpty()) "No apps scanned" else "No apps match filter",
                    subtitle = if (apps.isEmpty()) "Tap Rescan to audit installed packages and tracker SDKs." else "Adjust your search or tracker filter to view all ${apps.size} audited app(s).",
                    actionLabel = if (apps.isEmpty()) stringResource(R.string.rescan) else "Reset Filters",
                    onAction = {
                        query = ""
                        onlyTrackers = false
                    },
                )
            }
        }
        items(filtered, key = { it.pkg }) { a ->
            val riskColor = when {
                a.riskScore >= 40 -> KaeruTokens.Crimson
                a.riskScore >= 18 -> KaeruTokens.Amber
                else -> KaeruTokens.Emerald
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, if (a.trackers.isNotEmpty()) riskColor.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedApp = a },
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconView(a.pkg)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.label, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(a.pkg, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill("RISK ${a.riskScore}", riskColor)
                    }
                    Text(
                        "Net: ${if (a.hasInternet) "INTERNET" else "OFFLINE"} · SDK ${a.targetSdk} · Exported: ${a.unprotectedExported} · Cert: ${a.certSha256}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (a.trackers.isNotEmpty()) {
                        Text(
                            "Trackers (${a.trackers.size}): ${a.trackers.joinToString(", ")}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (a.grantedSensitivePerms.isNotEmpty()) {
                        Text(
                            "Granted: ${a.grantedSensitivePerms.joinToString(", ")}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (a.flags.isNotEmpty()) {
                        Text(
                            "Flags: ${a.flags.joinToString(", ")}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }
    }

    if (confirmBatchHarden) {
        AlertDialog(
            onDismissRequest = { confirmBatchHarden = false },
            title = { Text("Batch Lock Sensors (${highRiskApps.size} apps)") },
            text = {
                Text(
                    "Deny camera, mic, location, body sensors & clipboard access via appops for all ${highRiskApps.size} high-risk apps (risk >= 40)? Requires root.",
                    fontSize = 12.sp,
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmBatchHarden = false
                    scope.launch {
                        busy = true
                        try {
                            var ok = 0
                            for (app in highRiskApps) {
                                if (PrivacyAuditEngine.setAppSensorsBlock(app.pkg, true).first) ok++
                            }
                            Toast.makeText(ctx, "Hardened $ok / ${highRiskApps.size} high-risk apps", Toast.LENGTH_SHORT).show()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { confirmBatchHarden = false }) { Text("Cancel") } },
        )
    }

    selectedApp?.let { target ->
        val sb = sandboxState
        AlertDialog(
            onDismissRequest = { selectedApp = null },
            title = {
                Column {
                    Text(target.label, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(target.pkg, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (sandboxBusy || sb == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (!sb.rootAvailable) {
                        Text(
                            "Grant root to Kaeru Privacy in KernelSU-Next to toggle per-app firewall, sensor blocks, and Zygote exploit overrides.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Block Network (iptables)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("Drops all IPv4/IPv6 egress for this UID (persists across reboot)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = sb.netBlocked,
                                enabled = !sandboxBusy,
                                onCheckedChange = { blk ->
                                    scope.launch {
                                        sandboxBusy = true
                                        try {
                                            val (ok, err) = PrivacyAuditEngine.setAppNetBlock(target.pkg, blk)
                                            if (!ok) {
                                                android.widget.Toast.makeText(ctx, err.ifBlank { "Network rule update failed" }, android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                            val refreshed = PrivacyAuditEngine.readAppSandbox(target.pkg)
                                            if (selectedApp?.pkg == target.pkg) sandboxState = refreshed
                                        } finally {
                                            sandboxBusy = false
                                        }
                                    }
                                },
                            )
                        }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Block Sensors, Mic, Cam & Clipboard", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("Denies camera, mic, body sensors, location & clipboard via appops", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = sb.sensorsBlocked,
                                enabled = !sandboxBusy,
                                onCheckedChange = { blk ->
                                    scope.launch {
                                        sandboxBusy = true
                                        try {
                                            val (ok, err) = PrivacyAuditEngine.setAppSensorsBlock(target.pkg, blk)
                                            if (!ok) {
                                                android.widget.Toast.makeText(ctx, err.ifBlank { "Sensor block update failed" }, android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                            val refreshed = PrivacyAuditEngine.readAppSandbox(target.pkg)
                                            if (selectedApp?.pkg == target.pkg) sandboxState = refreshed
                                        } finally {
                                            sandboxBusy = false
                                        }
                                    }
                                },
                            )
                        }
                        HorizontalDivider()
                        Text(
                            "Zygote Exploit Override: ${sb.exploitOverride.ifBlank { "Global default" }}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((label, opt) in listOf(
                                "JIT Off" to "jit-off",
                                "JIT On" to "jit-on",
                                "DCL Strict" to "dcl-strict",
                                "DCL Normal" to "dcl-normal",
                                "Reset" to "clear",
                            )) {
                                AssistChip(
                                    enabled = !sandboxBusy,
                                    onClick = {
                                        scope.launch {
                                            sandboxBusy = true
                                            try {
                                                val (ok, err) = PrivacyAuditEngine.setAppExploitProt(target.pkg, opt)
                                                if (!ok) {
                                                    android.widget.Toast.makeText(ctx, err.ifBlank { "Exploit override failed" }, android.widget.Toast.LENGTH_SHORT).show()
                                                }
                                                val refreshed = PrivacyAuditEngine.readAppSandbox(target.pkg)
                                                if (selectedApp?.pkg == target.pkg) sandboxState = refreshed
                                            } finally {
                                                sandboxBusy = false
                                            }
                                        }
                                    },
                                    label = { Text(label, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedApp = null }) { Text("Done") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${target.pkg}"))
                            )
                        }
                    },
                ) { Text("App Info") }
            },
        )
    }
}

/** Why a failing check matters, and which Settings screen fixes it. */
private fun postureAdvice(label: String): Pair<Int, List<String>>? = when {
    label.startsWith("Private DNS") -> R.string.why_private_dns to listOf(Settings.ACTION_WIRELESS_SETTINGS)
    label.startsWith("VPN") -> R.string.why_vpn to listOf(Settings.ACTION_VPN_SETTINGS)
    label.startsWith("USB Debugging") -> R.string.why_adb to listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    label.contains("Wi-Fi Scanning") -> R.string.why_wifi_scan to listOf("android.settings.LOCATION_SCANNING_SETTINGS", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    label.contains("BLE Scanning") -> R.string.why_ble_scan to listOf("android.settings.LOCATION_SCANNING_SETTINGS", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    else -> null
}

private fun openFirstSetting(ctx: Context, actions: List<String>) {
    for (a in actions) {
        if (runCatching { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostureTab() {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<PrivacyAuditEngine.PostureItem>>(emptyList()) }
    var nonce by remember { mutableStateOf(0) }
    // Settings and interface reads happen off the main thread; re-read on every resume-driven
    // refresh so returning from a Fix screen updates the score.
    LaunchedEffect(nonce) {
        items = withContext(Dispatchers.IO) { PrivacyAuditEngine.readPosture(ctx) }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) nonce++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val passCount = items.count { !it.warn }
    val warnCount = items.count { it.warn }
    val postureScore = if (items.isEmpty()) 0 else ((passCount * 100) / items.size)
    val accent = if (postureScore >= 80) KaeruTokens.Emerald else if (postureScore >= 55) KaeruTokens.Amber else KaeruTokens.Crimson

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "posture_hero") {
            HeroPanel(
                eyebrow = stringResource(R.string.posture_eyebrow),
                title = if (warnCount == 0) stringResource(R.string.posture_all_clear) else stringResource(R.string.posture_n_to_fix, warnCount),
                body = stringResource(R.string.posture_body),
                accent = accent,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ScoreRing(score = postureScore, max = 100, label = "POSTURE", subtitle = "$passCount/${items.size} OK", color = accent)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Passed", "$passCount", KaeruTokens.Emerald, Icons.Filled.Shield, Modifier.fillMaxWidth())
                        MetricTile("To fix", "$warnCount", if (warnCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Filled.PrivacyTip, Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { nonce++ }, label = { Text(stringResource(R.string.refresh_posture)) })
                    AssistChip(
                        onClick = { wipeClipboard(ctx) },
                        label = { Text(stringResource(R.string.wipe_clipboard)) },
                        leadingIcon = { Icon(Icons.Filled.CleaningServices, null) },
                    )
                }
            }
        }
        val warns = items.filter { it.warn }
        val passes = items.filterNot { it.warn }
        if (warns.isNotEmpty()) {
            item(key = "h_warn") { SectionHeader(stringResource(R.string.needs_attention), count = warns.size, accent = KaeruTokens.Crimson) }
            items(warns, key = { "w_" + it.label }) { it ->
                val advice = postureAdvice(it.label)
                KaeruCard(accent = KaeruTokens.Crimson) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(it.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(it.value, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
                        }
                        if (advice != null) {
                            Button(onClick = { openFirstSetting(ctx, advice.second) }) { Text(stringResource(R.string.fix)) }
                        }
                    }
                    if (advice != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(advice.first), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (passes.isNotEmpty()) {
            item(key = "h_pass") { SectionHeader(stringResource(R.string.passing), count = passes.size) }
            items(passes, key = { "p_" + it.label }) { it ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill("PASS", KaeruTokens.Emerald)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.label, fontSize = 13.sp)
                        Text(it.value, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item(key = "links") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_PRIVACY_SETTINGS)) } },
                    label = { Text(stringResource(R.string.privacy_settings)) },
                    leadingIcon = { Icon(Icons.Filled.Settings, null) },
                )
                AssistChip(
                    onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) } },
                    label = { Text(stringResource(R.string.vpn_settings)) },
                    leadingIcon = { Icon(Icons.Filled.Shield, null) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HygieneTab() {
    val ctx = LocalContext.current
    var secret by remember { mutableStateOf("") }
    var pwLen by remember { mutableStateOf(24f) }
    var pwSymbols by remember { mutableStateOf(true) }
    var entropy by remember { mutableStateOf(0.0) }
    var rawText by remember { mutableStateOf("") }
    var sanitizeRes by remember { mutableStateOf<PrivacyAuditEngine.SanitizeResult?>(null) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.offline_csprng_password_passphrase), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.length_1_s, pwLen.toInt()), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(
                            value = pwLen,
                            onValueChange = { pwLen = it },
                            valueRange = 12f..64f,
                            steps = 51,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.symbols), fontSize = 12.sp)
                        Spacer(Modifier.width(4.dp))
                        Switch(checked = pwSymbols, onCheckedChange = { pwSymbols = it })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = {
                            val (p, e) = PrivacyAuditEngine.generatePassword(pwLen.toInt(), pwSymbols)
                            secret = p; entropy = e
                        }) { Text(stringResource(R.string.generate)) }
                        OutlinedButton(onClick = {
                            val (p, e) = PrivacyAuditEngine.generateStrongPassphrase(ctx)
                            secret = p; entropy = e
                        }) { Text(stringResource(R.string.passphrase_77_bits)) }
                    }
                    if (secret.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(secret, fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(6.dp))
                        StrengthMeter(
                            bits = entropy,
                            label = stringResource(
                                R.string.strength_1_s_2_s_bits,
                                stringResource(listOf(R.string.tier_0, R.string.tier_1, R.string.tier_2, R.string.tier_3, R.string.tier_4)[entropyTier(entropy)]),
                                "%.0f".format(entropy),
                            ),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(
                                onClick = { copySecret(ctx, "secret", secret) },
                                label = { Text(stringResource(R.string.copy)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            AssistChip(
                                onClick = { secret = ""; wipeClipboard(ctx) },
                                label = { Text(stringResource(R.string.clear_wipe_clipboard)) },
                                leadingIcon = { Icon(Icons.Filled.CleaningServices, null) },
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.invisible_unicode_homoglyph_sanitizer), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        label = { Text(stringResource(R.string.paste_text_or_domain_to_inspect_sanitize)) },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        enabled = rawText.isNotEmpty(),
                        onClick = { sanitizeRes = PrivacyAuditEngine.sanitizeText(rawText) },
                    ) { Text(stringResource(R.string.sanitize_inspect)) }
                    sanitizeRes?.let { r ->
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.removed_1_s_invisible_zero_width_char_s, r.removedInvisible),
                            fontSize = 12.sp,
                            color = if (r.removedInvisible > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        )
                        if (r.mixedScriptWarning) {
                            Text(stringResource(R.string.warning_mixed_latin_cyrillic_greek_chara),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        SelectionContainer {
                            Text(r.cleaned, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        AssistChip(
                            onClick = { copySecret(ctx, "sanitized text", r.cleaned, sensitive = false) },
                            label = { Text(stringResource(R.string.copy_clean)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                        )
                    }
                }
            }
        }
    }
}
