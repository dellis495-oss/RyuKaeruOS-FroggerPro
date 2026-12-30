// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// App Audit tab: selectable Risk Policy presets, Audit Lenses, Deep Per-App Static Inspector
// (works without root), Pre-Install APK Picker trigger, and Audit Baseline Snapshot & Diff.
package org.froggerpro.privacyaudit

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AuditLens(val title: String) {
    ALL("All"),
    HIGH_RISK("High risk 40+"),
    TRACKERS("With trackers"),
    EXPORTED("Exported surface"),
    RISKY_FLAGS("Cleartext/Debug/Backup"),
    SIDELOADED("Sideloaded"),
    NATIVE_LIBS("Native libs"),
}

private enum class InspectorSection(val title: String) {
    OVERVIEW("Overview"),
    COMPONENTS("Components"),
    PERMS("Perms"),
    CODE("Code / .so"),
    SANDBOX("Sandbox"),
    CONTROL("Control"),
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(Locale.US, bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatTimestamp(ms: Long): String =
    if (ms <= 0L) "Unknown"
    else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppsAuditTab(
    initialQuery: String = "",
    onPickApk: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeSystem by remember { mutableStateOf(false) }
    var deepScan by remember { mutableStateOf(false) }
    var activePolicy by remember { mutableStateOf(PrivacyAuditEngine.RiskPolicy.BALANCED) }
    var activeLens by remember { mutableStateOf(AuditLens.ALL) }
    var scanFailed by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("RISK") } // RISK | TRACKERS | NAME
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var apps by remember { mutableStateOf<List<PrivacyAuditEngine.AppAudit>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var scanTrigger by remember { mutableStateOf(0) }
    var selectedApp by remember { mutableStateOf<PrivacyAuditEngine.AppAudit?>(null) }
    var confirmBatchHarden by remember { mutableStateOf(false) }
    var baseline by remember { mutableStateOf<PrivacyAuditEngine.AuditSnapshot?>(null) }
    var showDiffDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        baseline = PrivacyAuditEngine.loadBaselineSnapshot(ctx)
    }

    LaunchedEffect(includeSystem, deepScan, scanTrigger) {
        busy = true
        try {
            scanFailed = false
            apps = emptyList()
            apps = PrivacyAuditEngine.scanInstalledApps(ctx, includeSystem, deepScan)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            scanFailed = true
        } finally {
            busy = false
        }
    }

    val scoredApps = remember(apps, activePolicy) {
        apps.map { a -> a to PrivacyAuditEngine.scoreApp(a, activePolicy) }
    }

    val snapshotDiff = remember(baseline, apps) {
        val snap = baseline
        if (snap != null && apps.isNotEmpty()) PrivacyAuditEngine.diffSnapshot(snap, apps) else null
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(stringResource(R.string.filter_apps_packages_or_trackers)) },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))

    // Row 1: Selectable Risk Policy Presets
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Policy:", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = KaeruTokens.SlateMuted)
        PrivacyAuditEngine.RiskPolicy.entries.forEach { policy ->
            FilterChip(
                selected = activePolicy == policy,
                onClick = { activePolicy = policy },
                label = { Text(policy.title, fontSize = 13.sp) },
            )
        }
    }

    // Row 2: Audit Lenses + Scan Mode Toggles
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AuditLens.entries.forEach { lens ->
            FilterChip(
                selected = activeLens == lens,
                onClick = { activeLens = lens },
                label = { Text(lens.title, fontSize = 13.sp) },
            )
        }
        FilterChip(
            selected = includeSystem,
            onClick = { includeSystem = !includeSystem },
            label = { Text(stringResource(R.string.system_apps), fontSize = 13.sp) },
        )
        FilterChip(
            selected = deepScan,
            onClick = { deepScan = !deepScan },
            label = { Text(stringResource(R.string.deep_code), fontSize = 13.sp) },
        )
    }

    // Row 3: Actions (Rescan, Sort, Pick APK, Baseline Diff, Copy Report)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            enabled = !busy,
            onClick = { scanTrigger++ },
        ) { Text(stringResource(R.string.rescan), fontSize = 13.sp) }
        AssistChip(
            onClick = {
                sortMode = when (sortMode) {
                    "RISK" -> "TRACKERS"
                    "TRACKERS" -> "NAME"
                    else -> "RISK"
                }
            },
            label = { Text("Sort: $sortMode", fontSize = 13.sp) },
        )
        AssistChip(
            onClick = onPickApk,
            leadingIcon = { Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(14.dp)) },
            label = { Text("Pick APK", fontSize = 13.sp) },
        )
        if (apps.isNotEmpty()) {
            AssistChip(
                onClick = {
                    if (baseline == null) {
                        scope.launch {
                            baseline = PrivacyAuditEngine.saveBaselineSnapshot(ctx, apps)
                            Toast.makeText(ctx, "Saved baseline (${apps.size} apps)", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        showDiffDialog = true
                    }
                },
                leadingIcon = {
                    Icon(
                        if (baseline == null) Icons.Filled.History else Icons.Filled.CompareArrows,
                        null,
                        modifier = Modifier.size(14.dp),
                    )
                },
                label = {
                    val diffCount = snapshotDiff?.totalChanges ?: 0
                    Text(
                        if (baseline == null) "Save Baseline" else "Baseline Diff ($diffCount)",
                        fontSize = 13.sp,
                    )
                },
            )
            AssistChip(
                onClick = {
                    val md = buildString {
                        appendLine("# Kaeru Privacy Audit Report")
                        appendLine("Policy: **${activePolicy.title}** · Scanned: ${apps.size} apps · Trackers: ${apps.count { it.trackers.isNotEmpty() || it.nativeTrackers.isNotEmpty() }} · High risk: ${scoredApps.count { it.second >= 40 }}")
                        appendLine()
                        scoredApps.sortedByDescending { it.second }.forEach { (a, score) ->
                            appendLine("- **${a.label}** (`${a.pkg}`) — Risk $score · ${if (a.hasInternet) "INTERNET" else "OFFLINE"} · SDK ${a.targetSdk} · ${a.installerSource}")
                            if (a.trackers.isNotEmpty()) appendLine("  - Trackers: ${a.trackers.joinToString(", ")}")
                            if (a.nativeTrackers.isNotEmpty()) appendLine("  - Native Trackers: ${a.nativeTrackers.joinToString(", ")}")
                            if (a.flags.isNotEmpty()) appendLine("  - Flags: ${a.flags.joinToString(", ")}")
                        }
                    }
                    copySecret(ctx, "Privacy Audit MD", md, sensitive = true)
                },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                label = { Text("Copy report", fontSize = 13.sp) },
            )
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))

    val filtered = remember(scoredApps, query, activeLens, sortMode) {
        val base = scoredApps.filter { (a, score) ->
            val lensMatch = when (activeLens) {
                AuditLens.ALL -> true
                AuditLens.HIGH_RISK -> score >= 40
                AuditLens.TRACKERS -> a.trackers.isNotEmpty() || a.nativeTrackers.isNotEmpty()
                AuditLens.EXPORTED -> a.unprotectedExported > 0
                AuditLens.RISKY_FLAGS -> a.flags.isNotEmpty()
                AuditLens.SIDELOADED -> a.isSideloaded
                AuditLens.NATIVE_LIBS -> a.nativeLibCount > 0
            }
            if (!lensMatch) return@filter false
            if (query.isBlank()) return@filter true
            a.label.contains(query, true) ||
                a.pkg.contains(query, true) ||
                a.installerSource.contains(query, true) ||
                a.trackers.any { it.contains(query, true) } ||
                a.nativeTrackers.any { it.contains(query, true) }
        }
        when (sortMode) {
            "TRACKERS" -> base.sortedWith(
                compareByDescending<Pair<PrivacyAuditEngine.AppAudit, Int>> { it.first.trackers.size + it.first.nativeTrackers.size }
                    .thenByDescending { it.second },
            )
            "NAME" -> base.sortedBy { it.first.label.lowercase(Locale.US) }
            else -> base.sortedWith(
                compareByDescending<Pair<PrivacyAuditEngine.AppAudit, Int>> { it.second }
                    .thenBy { it.first.label.lowercase(Locale.US) },
            )
        }
    }

    val trackerAppCount = apps.count { it.trackers.isNotEmpty() || it.nativeTrackers.isNotEmpty() }
    val highRiskApps = remember(scoredApps) { scoredApps.filter { it.second >= 40 }.map { it.first } }
    val medRiskCount = scoredApps.count { it.second in 18..39 }
    val lowRiskCount = scoredApps.count { it.second < 18 }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
        if (apps.isNotEmpty()) item(key = "audit_summary") {
            KaeruCard(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(
                    "${activePolicy.title}: ${activePolicy.subtitle}",
                    fontSize = 13.sp,
                    color = KaeruTokens.Cyan,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricTile("Scanned", "${apps.size}", KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                    MetricTile("Trackers", "$trackerAppCount", if (trackerAppCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                    MetricTile("High Risk", "${highRiskApps.size}", if (highRiskApps.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Emerald, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                SegmentedBar(
                    segments = listOf(
                        BarSegment("Low", lowRiskCount.toFloat(), KaeruTokens.Emerald, "$lowRiskCount"),
                        BarSegment("Medium", medRiskCount.toFloat(), KaeruTokens.Amber, "$medRiskCount"),
                        BarSegment("High Risk", highRiskApps.size.toFloat(), KaeruTokens.Crimson, "${highRiskApps.size}"),
                    ),
                )
                if (highRiskApps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { confirmBatchHarden = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Batch Lock Sensors for ${highRiskApps.size} High-Risk App(s)", fontSize = 13.sp) }
                }
            }
        }
        if (filtered.isEmpty() && !busy) {
            item(key = "apps_empty") {
                EmptyStateCard(
                    icon = Icons.Filled.Apps,
                    title = if (scanFailed) "Scan interrupted" else if (apps.isEmpty()) "No apps scanned" else "No apps match lens",
                    subtitle = if (apps.isEmpty()) "Tap Rescan to audit installed packages and tracker SDKs." else "Adjust your search or audit lens to view all ${apps.size} audited app(s).",
                    actionLabel = if (apps.isEmpty()) stringResource(R.string.rescan) else "Reset Filters",
                    onAction = {
                        query = ""
                        activeLens = AuditLens.ALL
                        if (apps.isEmpty()) scanTrigger++
                    },
                )
            }
        }
        if (filtered.isNotEmpty()) item(key = "showing_count") {
            Text(
                "Showing ${filtered.size} of ${apps.size} · Tap any app for deep static & DEX inspection",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(filtered, key = { it.first.pkg }) { (a, score) ->
            AppAuditRowCard(app = a, score = score, onClick = { selectedApp = a })
        }
    }

    if (confirmBatchHarden) {
        AlertDialog(
            onDismissRequest = { confirmBatchHarden = false },
            containerColor = Color(0xFF16161C),
            shape = RoundedCornerShape(14.dp),
            title = { Text("Batch Lock Sensors (${highRiskApps.size} apps)", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Deny camera, mic, location, body sensors & clipboard access via appops for all ${highRiskApps.size} high-risk apps (score >= 40 under ${activePolicy.title})? Requires root.",
                    fontSize = 14.sp,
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

    if (showDiffDialog && snapshotDiff != null) {
        BaselineDiffDialog(
            diff = snapshotDiff,
            onDismiss = { showDiffDialog = false },
            onSaveNewBaseline = {
                scope.launch {
                    baseline = PrivacyAuditEngine.saveBaselineSnapshot(ctx, apps)
                    Toast.makeText(ctx, "Baseline updated (${apps.size} apps)", Toast.LENGTH_SHORT).show()
                }
            },
            onClearBaseline = {
                scope.launch {
                    PrivacyAuditEngine.clearBaselineSnapshot(ctx)
                    baseline = null
                    showDiffDialog = false
                    Toast.makeText(ctx, "Baseline cleared", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    selectedApp?.let { target ->
        AppInspectorDialog(
            app = target,
            activePolicy = activePolicy,
            onDismiss = { selectedApp = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppAuditRowCard(
    app: PrivacyAuditEngine.AppAudit,
    score: Int,
    onClick: () -> Unit,
) {
    var expanded by remember(app.pkg) { mutableStateOf(false) }
    val riskColor = when {
        score >= 40 -> KaeruTokens.Crimson
        score >= 18 -> KaeruTokens.Amber
        else -> KaeruTokens.Emerald
    }
    val trackerTotal = app.trackers.size + app.nativeTrackers.size
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (trackerTotal > 0) riskColor.copy(alpha = 0.50f)
            else KaeruTokens.BorderSubtle,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open the audit", role = Role.Button, onClick = onClick),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF1C1C23))
                        .border(1.dp, riskColor.copy(alpha = 0.30f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIconView(app.pkg)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.label, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(app.pkg, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(6.dp))
                StatusPill("RISK $score", riskColor)
                if (trackerTotal > 0 || app.grantedSensitivePerms.isNotEmpty() || app.flags.isNotEmpty()) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Hide details" else "Show details",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = !expanded }
                            .padding(4.dp),
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatusPill(if (app.hasInternet) "INTERNET" else "OFFLINE", if (app.hasInternet) KaeruTokens.Cyan else KaeruTokens.Emerald)
                StatusPill(
                    if (trackerTotal == 0) "0 TRACKERS" else "$trackerTotal TRACKER${if (trackerTotal == 1) "" else "S"}",
                    if (trackerTotal == 0) KaeruTokens.Emerald else KaeruTokens.Crimson,
                )
                StatusPill(
                    "${app.grantedSensitivePerms.size} PERMS",
                    if (app.grantedSensitivePerms.isEmpty()) KaeruTokens.SlateMuted else KaeruTokens.Violet,
                )
                StatusPill("SDK ${app.targetSdk}", KaeruTokens.SlateMuted)
                if (app.unprotectedExported > 0) {
                    StatusPill("${app.unprotectedExported} EXP", KaeruTokens.Amber)
                }
                if (app.isSideloaded) {
                    StatusPill("SIDELOADED", KaeruTokens.Amber)
                }
            }
            if (expanded || trackerTotal > 0) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1C1C23))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "Installer: ${app.installerSource} · .so libs: ${app.nativeLibCount}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (app.trackers.isNotEmpty()) {
                        Text(
                            "Trackers (${app.trackers.size}): ${app.trackers.joinToString(", ")}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = KaeruTokens.Crimson,
                        )
                    }
                    if (app.nativeTrackers.isNotEmpty()) {
                        Text(
                            "Native Tracker .so (${app.nativeTrackers.size}): ${app.nativeTrackers.joinToString(", ")}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = KaeruTokens.Amber,
                        )
                    }
                    if (app.grantedSensitivePerms.isNotEmpty()) {
                        Text(
                            "Granted: ${app.grantedSensitivePerms.joinToString(", ")}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (app.flags.isNotEmpty()) {
                        Text(
                            "Flags: ${app.flags.joinToString(", ")}",
                            fontSize = 13.sp,
                            color = KaeruTokens.Amber,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppInspectorDialog(
    app: PrivacyAuditEngine.AppAudit,
    activePolicy: PrivacyAuditEngine.RiskPolicy,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var section by remember(app.pkg) { mutableStateOf(InspectorSection.OVERVIEW) }
    var deep by remember(app.pkg) { mutableStateOf<PrivacyAuditEngine.AppDeepDetails?>(null) }
    var deepLoading by remember(app.pkg) { mutableStateOf(true) }
    var sandboxState by remember(app.pkg) { mutableStateOf<PrivacyAuditEngine.AppSandboxState?>(null) }
    var sandboxBusy by remember(app.pkg) { mutableStateOf(false) }

    LaunchedEffect(app.pkg) {
        deepLoading = true
        deep = PrivacyAuditEngine.inspectAppDeep(ctx, app.pkg)
        deepLoading = false
    }

    LaunchedEffect(app.pkg, section) {
        if (section == InspectorSection.SANDBOX && sandboxState == null) {
            sandboxBusy = true
            sandboxState = PrivacyAuditEngine.readAppSandbox(app.pkg)
            sandboxBusy = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = {
            Column {
                Text(app.label, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(app.pkg, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    InspectorSection.entries.forEach { s ->
                        FilterChip(
                            selected = section == s,
                            onClick = { section = s },
                            label = { Text(s.title, fontSize = 13.sp) },
                        )
                    }
                }
                if (deepLoading && section != InspectorSection.SANDBOX) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (section) {
                        InspectorSection.OVERVIEW -> InspectorOverviewPane(app, deep, activePolicy)
                        InspectorSection.COMPONENTS -> InspectorComponentsPane(deep)
                        InspectorSection.PERMS -> InspectorPermsPane(deep)
                        InspectorSection.CODE -> InspectorCodePane(deep)
                        InspectorSection.CONTROL -> InspectorControlPane(pkg = app.pkg)
                        InspectorSection.SANDBOX -> InspectorSandboxPane(
                            pkg = app.pkg,
                            sandboxState = sandboxState,
                            sandboxBusy = sandboxBusy,
                            onRefresh = {
                                scope.launch {
                                    sandboxBusy = true
                                    sandboxState = PrivacyAuditEngine.readAppSandbox(app.pkg)
                                    sandboxBusy = false
                                }
                            },
                            onToggleNet = { blk ->
                                scope.launch {
                                    sandboxBusy = true
                                    try {
                                        val (ok, err) = PrivacyAuditEngine.setAppNetBlock(app.pkg, blk)
                                        if (!ok) Toast.makeText(ctx, err.ifBlank { "Network rule update failed" }, Toast.LENGTH_SHORT).show()
                                        sandboxState = PrivacyAuditEngine.readAppSandbox(app.pkg)
                                    } finally {
                                        sandboxBusy = false
                                    }
                                }
                            },
                            onToggleSensors = { blk ->
                                scope.launch {
                                    sandboxBusy = true
                                    try {
                                        val (ok, err) = PrivacyAuditEngine.setAppSensorsBlock(app.pkg, blk)
                                        if (!ok) Toast.makeText(ctx, err.ifBlank { "Sensor block update failed" }, Toast.LENGTH_SHORT).show()
                                        sandboxState = PrivacyAuditEngine.readAppSandbox(app.pkg)
                                    } finally {
                                        sandboxBusy = false
                                    }
                                }
                            },
                            onExploitOpt = { opt ->
                                scope.launch {
                                    sandboxBusy = true
                                    try {
                                        val (ok, err) = PrivacyAuditEngine.setAppExploitProt(app.pkg, opt)
                                        if (!ok) Toast.makeText(ctx, err.ifBlank { "Exploit override failed" }, Toast.LENGTH_SHORT).show()
                                        sandboxState = PrivacyAuditEngine.readAppSandbox(app.pkg)
                                    } finally {
                                        sandboxBusy = false
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val summary = buildString {
                            appendLine("Analyze this offline Android app privacy audit summary and suggest concrete hardening steps:")
                            appendLine("App: ${app.label} (${app.pkg}) v${app.versionName}")
                            appendLine("Risk score (${activePolicy.name}): ${PrivacyAuditEngine.scoreApp(app, activePolicy)}/100 · Target SDK ${app.targetSdk} · Internet=${app.hasInternet} · Sideloaded=${app.isSideloaded}")
                            if (app.flags.isNotEmpty()) appendLine("Flags: ${app.flags.joinToString(", ")}")
                            if (app.trackers.isNotEmpty()) appendLine("Trackers (${app.trackers.size}): ${app.trackers.take(12).joinToString(", ")}")
                            if (app.grantedSensitivePerms.isNotEmpty()) {
                                appendLine("Granted sensitive perms: ${app.grantedSensitivePerms.take(12).joinToString(", ")}")
                            }
                            appendLine("Unprotected exported components: ${app.unprotectedExported}")
                            deep?.let { d ->
                                val unprot = d.exportedComponents.filter { it.unprotected }.take(8)
                                if (unprot.isNotEmpty()) {
                                    appendLine("Exported: ${unprot.joinToString("; ") { "${it.kind}:${it.name.substringAfterLast('.')}" }}")
                                }
                            }
                        }
                        if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_ASSISTANT, summary, subject = "Privacy audit: ${app.pkg}", maxChars = 3000)) {
                            Toast.makeText(ctx, "Crybaby not installed", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text("Ask Crybaby") }
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")),
                        )
                    }
                },
            ) { Text("App Info") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InspectorOverviewPane(
    app: PrivacyAuditEngine.AppAudit,
    deep: PrivacyAuditEngine.AppDeepDetails?,
    activePolicy: PrivacyAuditEngine.RiskPolicy,
) {
    val ctx = LocalContext.current
    val fullCert = deep?.fullCertSha256 ?: app.fullCertSha256
    val verText = if (app.versionName.isNotBlank()) "${app.versionName} (${app.versionCode})" else "${app.versionCode}"

    Text("Version: $verText", fontSize = 14.sp)
    Text(
        "Provenance: ${deep?.installerLabel ?: app.installerSource}",
        fontSize = 14.sp,
        color = if (app.isSideloaded) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurface,
    )
    Text(
        "SDK: min ${deep?.minSdk ?: "?"} · target ${app.targetSdk} · Size: ${formatBytes(deep?.totalApkBytes ?: 0L)}",
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!app.sharedUserId.isNullOrBlank()) {
        Text("sharedUserId: ${app.sharedUserId}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Amber)
    }
    if (app.flags.isNotEmpty()) {
        Text("Manifest Flags: ${app.flags.joinToString(", ")}", fontSize = 14.sp, color = KaeruTokens.Crimson)
    }

    HorizontalDivider()
    Text("Risk Score by Policy", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Cyan)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PrivacyAuditEngine.RiskPolicy.entries.forEach { p ->
            val sc = PrivacyAuditEngine.scoreApp(app, p)
            val color = when {
                sc >= 40 -> KaeruTokens.Crimson
                sc >= 18 -> KaeruTokens.Amber
                else -> KaeruTokens.Emerald
            }
            val marker = if (p == activePolicy) "★ " else ""
            StatusPill("$marker${p.title}: $sc", color)
        }
    }

    HorizontalDivider()
    Text("Signing Certificate SHA-256", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    SelectionContainer {
        Text(fullCert, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (fullCert != "?") {
        AssistChip(
            onClick = { copySecret(ctx, "Cert SHA-256", fullCert, sensitive = false) },
            leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
            label = { Text("Copy SHA-256", fontSize = 13.sp) },
        )
    }
}

@Composable
private fun InspectorComponentsPane(deep: PrivacyAuditEngine.AppDeepDetails?) {
    if (deep == null) {
        Text("Loading exported components…", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val comps = deep.exportedComponents
    val unprotected = comps.count { it.unprotected }
    Text(
        "Exported Components: ${comps.size} total · $unprotected unprotected",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = if (unprotected > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
    )
    if (comps.isEmpty()) {
        Text("No exported Activities, Services, Receivers, or Providers.", fontSize = 14.sp, color = KaeruTokens.Emerald)
    } else {
        comps.forEach { c ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(c.kind.uppercase(Locale.US), if (c.unprotected) KaeruTokens.Crimson else KaeruTokens.Cyan)
                    StatusPill(if (c.unprotected) "UNPROTECTED" else "GUARDED", if (c.unprotected) KaeruTokens.Crimson else KaeruTokens.Emerald)
                }
                Text(c.name, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                if (c.permission != null) {
                    Text("Requires: ${c.permission}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun InspectorPermsPane(deep: PrivacyAuditEngine.AppDeepDetails?) {
    if (deep == null) {
        Text("Loading permissions…", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val perms = deep.permissions
    val highGranted = perms.count { it.highRiskLabel != null && it.granted }
    val totalGranted = perms.count { it.granted }
    Text(
        "Permissions: ${perms.size} requested · $totalGranted granted · $highGranted high-risk granted",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
    )
    if (perms.isEmpty()) {
        Text("No permissions declared.", fontSize = 14.sp, color = KaeruTokens.Emerald)
    } else {
        perms.forEach { p ->
            val accent = when {
                p.highRiskLabel != null && p.granted -> KaeruTokens.Crimson
                p.highRiskLabel != null -> KaeruTokens.Amber
                p.name == "android.permission.INTERNET" -> KaeruTokens.Cyan
                p.granted -> KaeruTokens.Emerald
                else -> KaeruTokens.SlateMuted
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(if (p.granted) "GRANTED" else "DENIED", accent)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (p.highRiskLabel != null) "${p.highRiskLabel} (${p.shortName})" else p.shortName,
                        fontSize = 11.sp,
                        fontWeight = if (p.highRiskLabel != null) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Text(p.name, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun InspectorCodePane(deep: PrivacyAuditEngine.AppDeepDetails?) {
    if (deep == null) {
        Text("Scanning DEX strings & native .so libraries offline…", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val art = deep.codeArtifacts

    Text("DEX Tracker SDKs (${art.trackers.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = if (art.trackers.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
    if (art.trackers.isEmpty()) {
        Text("None detected in classes*.dex.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text(art.trackers.sorted().joinToString(", "), fontSize = 13.sp, color = KaeruTokens.Crimson)
    }

    HorizontalDivider()
    val nativeTrackers = art.nativeLibs.filter { it.trackerMatch != null }
    Text(
        "Native .so Libraries (${art.nativeLibs.size} total · ${nativeTrackers.size} tracker matches)",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = if (nativeTrackers.isEmpty()) KaeruTokens.Cyan else KaeruTokens.Amber,
    )
    if (art.nativeLibs.isEmpty()) {
        Text("No native .so libraries bundled.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        art.nativeLibs.take(30).forEach { lib ->
            Text(
                buildString {
                    append("• ${lib.name} [${lib.abis.joinToString(",")}]")
                    if (lib.trackerMatch != null) append("  ⚠ ${lib.trackerMatch}")
                },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = if (lib.trackerMatch != null) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (art.nativeLibs.size > 30) {
            Text("…and ${art.nativeLibs.size - 30} more .so files", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    HorizontalDivider()
    Text(
        "Cleartext http:// URLs in DEX (${art.cleartextUrls.size})",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = if (art.cleartextUrls.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
    )
    if (art.cleartextUrls.isEmpty()) {
        Text("No non-schema cleartext HTTP endpoints found.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        art.cleartextUrls.take(15).forEach { u ->
            Text("• $u", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Amber)
        }
    }

    HorizontalDivider()
    Text(
        "Tracker / Telemetry Domains (${art.trackerDomains.size})",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = if (art.trackerDomains.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson,
    )
    if (art.trackerDomains.isEmpty()) {
        Text("No known tracker domains found in DEX strings.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text(art.trackerDomains.joinToString("\n• ", prefix = "• "), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
    }

    HorizontalDivider()
    Text(
        "Hardcoded Tokens / Endpoints (${art.suspiciousSecrets.size})",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = if (art.suspiciousSecrets.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson,
    )
    if (art.suspiciousSecrets.isEmpty()) {
        Text("No AWS/Firebase/API key patterns found in DEX strings.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        art.suspiciousSecrets.forEach { s ->
            Text("• [${s.kind}] ${s.redacted}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InspectorSandboxPane(
    pkg: String,
    sandboxState: PrivacyAuditEngine.AppSandboxState?,
    sandboxBusy: Boolean,
    onRefresh: () -> Unit,
    onToggleNet: (Boolean) -> Unit,
    onToggleSensors: (Boolean) -> Unit,
    onExploitOpt: (String) -> Unit,
) {
    if (sandboxBusy || sandboxState == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (!sandboxState.rootAvailable) {
        Text(
            "Grant root to Kaeru Privacy in KernelSU-Next to toggle per-app firewall, sensor blocks, and Zygote exploit overrides for $pkg. All static inspection tabs work without root.",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onRefresh) { Text("Retry Root Check", fontSize = 13.sp) }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Block Network (iptables)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Drops all IPv4/IPv6 egress for this UID (persists across reboot)", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = sandboxState.netBlocked, enabled = !sandboxBusy, onCheckedChange = onToggleNet)
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Block Sensors, Mic, Cam & Clipboard", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Denies camera, mic, body sensors, location & clipboard via appops", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = sandboxState.sensorsBlocked, enabled = !sandboxBusy, onCheckedChange = onToggleSensors)
    }
    HorizontalDivider()
    Text(
        "Zygote Exploit Override: ${sandboxState.exploitOverride.ifBlank { "Global default" }}",
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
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
                onClick = { onExploitOpt(opt) },
                label = { Text(label, fontSize = 13.sp) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InspectorControlPane(pkg: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var subMode by remember(pkg) { mutableStateOf("OPS") } // OPS | COMP | ACTIONS
    var busy by remember(pkg) { mutableStateOf(false) }
    var opsRootOk by remember(pkg) { mutableStateOf<Boolean?>(null) }
    var appOps by remember(pkg) { mutableStateOf<List<AppControlEngine.AppOpState>>(emptyList()) }
    var components by remember(pkg) { mutableStateOf<List<AppControlEngine.ManagedComponent>>(emptyList()) }
    var compFilter by remember(pkg) { mutableStateOf("TRACKERS") } // TRACKERS | DISABLED | ALL
    var appEnabled by remember(pkg) { mutableStateOf(AppControlEngine.isAppEnabled(ctx, pkg)) }
    var confirmWipeData by remember(pkg) { mutableStateOf(false) }

    fun reloadOps() {
        scope.launch {
            busy = true
            val (ok, list) = AppControlEngine.readAppOps(pkg)
            opsRootOk = ok
            appOps = list
            busy = false
        }
    }

    fun reloadComponents() {
        scope.launch {
            busy = true
            components = AppControlEngine.listComponents(ctx, pkg)
            busy = false
        }
    }

    LaunchedEffect(pkg, subMode) {
        if (subMode == "OPS" && appOps.isEmpty()) reloadOps()
        if (subMode == "COMP" && components.isEmpty()) reloadComponents()
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        FilterChip(selected = subMode == "OPS", onClick = { subMode = "OPS" }, label = { Text("App Ops", fontSize = 13.sp) })
        FilterChip(selected = subMode == "COMP", onClick = { subMode = "COMP" }, label = { Text("Component Blocker", fontSize = 13.sp) })
        FilterChip(selected = subMode == "ACTIONS", onClick = { subMode = "ACTIONS" }, label = { Text("Freeze / APK / Data", fontSize = 13.sp) })
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

    when (subMode) {
        "OPS" -> {
            if (opsRootOk == false) {
                Text(
                    "Turn on App access in RyuHeart and allow Kaeru Privacy, or allow it root, to see and change App Ops (background execution, clipboard, wakelock, sensors, overlays).",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { reloadOps() }) { Text("Retry", fontSize = 13.sp) }
            } else {
                appOps.forEach { st ->
                    val blocked = st.mode == "ignore" || st.mode == "deny"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(st.spec.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "${st.spec.description} · mode: ${st.mode}",
                                fontSize = 13.sp,
                                color = if (blocked) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = !blocked,
                            enabled = !busy,
                            onCheckedChange = { allow ->
                                scope.launch {
                                    busy = true
                                    val (ok, msg) = AppControlEngine.setAppOp(pkg, st.spec.op, if (allow) "allow" else "ignore")
                                    if (!ok) Toast.makeText(ctx, msg.ifBlank { "AppOp update failed" }, Toast.LENGTH_SHORT).show()
                                    val (rok, list) = AppControlEngine.readAppOps(pkg)
                                    opsRootOk = rok
                                    appOps = list
                                    busy = false
                                }
                            },
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
        "COMP" -> {
            val trackerCount = components.count { it.isTracker }
            val disabledCount = components.count { !it.enabled }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                FilterChip(selected = compFilter == "TRACKERS", onClick = { compFilter = "TRACKERS" }, label = { Text("Trackers ($trackerCount)", fontSize = 13.sp) })
                FilterChip(selected = compFilter == "DISABLED", onClick = { compFilter = "DISABLED" }, label = { Text("Blocked ($disabledCount)", fontSize = 13.sp) })
                FilterChip(selected = compFilter == "ALL", onClick = { compFilter = "ALL" }, label = { Text("All (${components.size})", fontSize = 13.sp) })
            }
            if (trackerCount > 0) {
                Button(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val (_, msg) = AppControlEngine.blockAllTrackerComponents(pkg, components)
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            components = AppControlEngine.listComponents(ctx, pkg)
                            busy = false
                        }
                    },
                ) { Text("Block All Tracker Components ($trackerCount)", fontSize = 13.sp) }
            }
            val shown = remember(components, compFilter) {
                when (compFilter) {
                    "TRACKERS" -> components.filter { it.isTracker }
                    "DISABLED" -> components.filter { !it.enabled }
                    else -> components
                }.take(80)
            }
            if (shown.isEmpty()) {
                Text("No matching components.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                shown.forEach { c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusPill(c.kind, if (c.isTracker) KaeruTokens.Crimson else KaeruTokens.Cyan)
                                if (c.isTracker) StatusPill("TRACKER", KaeruTokens.Amber)
                                if (!c.enabled) StatusPill("BLOCKED", KaeruTokens.Emerald)
                            }
                            Text(c.className.substringAfterLast('.'), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(c.className, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = c.enabled,
                            enabled = !busy,
                            onCheckedChange = { nextEnabled ->
                                scope.launch {
                                    busy = true
                                    val (ok, msg) = AppControlEngine.setComponentEnabled(pkg, c.className, nextEnabled)
                                    if (!ok) Toast.makeText(ctx, msg.ifBlank { "Root required to toggle components" }, Toast.LENGTH_SHORT).show()
                                    components = AppControlEngine.listComponents(ctx, pkg)
                                    busy = false
                                }
                            },
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
        "ACTIONS" -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val targetFreeze = appEnabled
                            val (ok, msg) = AppControlEngine.setAppFrozen(pkg, targetFreeze)
                            if (ok) appEnabled = !targetFreeze
                            Toast.makeText(ctx, if (ok) (if (targetFreeze) "App frozen" else "App unfrozen") else msg.ifBlank { "Android refused" }, Toast.LENGTH_SHORT).show()
                            busy = false
                        }
                    },
                ) { Text(if (appEnabled) "Freeze App" else "Unfreeze App", fontSize = 13.sp) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val (ok, msg) = AppControlEngine.forceStop(pkg)
                            Toast.makeText(ctx, if (ok) "Force-stopped" else msg.ifBlank { "Android refused" }, Toast.LENGTH_SHORT).show()
                            busy = false
                        }
                    },
                ) { Text("Force Stop", fontSize = 13.sp) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val (ok, msg) = AppControlEngine.clearCache(pkg)
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            busy = false
                        }
                    },
                ) { Text("Clear Cache", fontSize = 13.sp) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            AppControlEngine.exportApksToDownloads(ctx, pkg)
                                .onSuccess { n -> Toast.makeText(ctx, "Exported $n APK file(s) to Download/KaeruAudit", Toast.LENGTH_SHORT).show() }
                                .onFailure { err -> Toast.makeText(ctx, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show() }
                            busy = false
                        }
                    },
                ) { Text("Export APK(s)", fontSize = 13.sp) }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))
            if (!confirmWipeData) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { confirmWipeData = true },
                ) { Text("Wipe App Data (pm clear)", fontSize = 13.sp, color = KaeruTokens.Crimson) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            confirmWipeData = false
                            scope.launch {
                                busy = true
                                val (_, msg) = AppControlEngine.clearData(pkg)
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                busy = false
                            }
                        },
                    ) { Text("Confirm Wipe Data", fontSize = 13.sp) }
                    TextButton(onClick = { confirmWipeData = false }) { Text("Cancel", fontSize = 13.sp) }
                }
            }
        }
    }
}

@Composable
private fun BaselineDiffDialog(
    diff: PrivacyAuditEngine.SnapshotDiff,
    onDismiss: () -> Unit,
    onSaveNewBaseline: () -> Unit,
    onClearBaseline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = {
            Column {
                Text("Audit Baseline Diff", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "Baseline saved: ${formatTimestamp(diff.baselineTimestampMs)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (diff.totalChanges == 0) {
                    StatusPill("NO DRIFT DETECTED", KaeruTokens.Emerald)
                    Text(
                        "Installed apps, tracker SDKs, granted high-risk permissions, and risk scores match your saved baseline.",
                        fontSize = 14.sp,
                    )
                } else {
                    if (diff.newApps.isNotEmpty()) {
                        Text("New Apps (${diff.newApps.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = KaeruTokens.Cyan)
                        diff.newApps.forEach { d ->
                            Text(
                                "• ${d.label} (${d.pkg}) — Risk ${d.newRisk ?: 0}" +
                                    if (d.addedTrackers.isNotEmpty()) " · Trackers: ${d.addedTrackers.joinToString(", ")}" else "",
                                fontSize = 13.sp,
                            )
                        }
                    }
                    if (diff.changedApps.isNotEmpty()) {
                        Text("Changed Apps (${diff.changedApps.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = KaeruTokens.Amber)
                        diff.changedApps.forEach { d ->
                            val delta = (d.newRisk ?: 0) - (d.oldRisk ?: 0)
                            val deltaStr = if (delta > 0) "+$delta" else "$delta"
                            Column {
                                Text(
                                    "• ${d.label} (${d.pkg}): Risk ${d.oldRisk} → ${d.newRisk} ($deltaStr)" +
                                        if (d.versionChanged) " [updated]" else "",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (delta > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                                )
                                if (d.addedTrackers.isNotEmpty()) {
                                    Text("  + Trackers: ${d.addedTrackers.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Crimson)
                                }
                                if (d.removedTrackers.isNotEmpty()) {
                                    Text("  - Trackers: ${d.removedTrackers.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Emerald)
                                }
                                if (d.addedPerms.isNotEmpty()) {
                                    Text("  + High-Risk Perms: ${d.addedPerms.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Amber)
                                }
                                if (d.removedPerms.isNotEmpty()) {
                                    Text("  - Perms: ${d.removedPerms.joinToString(", ")}", fontSize = 13.sp, color = KaeruTokens.Emerald)
                                }
                            }
                        }
                    }
                    if (diff.removedApps.isNotEmpty()) {
                        Text("Removed Apps (${diff.removedApps.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = KaeruTokens.SlateMuted)
                        diff.removedApps.forEach { d ->
                            Text("• ${d.label} (${d.pkg})", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onSaveNewBaseline) { Text("Update Baseline") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            TextButton(onClick = onClearBaseline) { Text("Clear") }
        },
    )
}
