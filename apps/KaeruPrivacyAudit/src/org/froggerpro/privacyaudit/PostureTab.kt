// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Device Privacy & Security Posture tab: 16 live offline checks grouped by category
// (System & Boot, Services & Spyware, Network & Radio, App Hygiene) with direct Settings Fix links.
package org.froggerpro.privacyaudit

import org.froggerpro.common.HeroArt
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.io.File
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill

/** Why a failing check matters, and which Android Settings screen fixes it. */
private fun postureAdvice(label: String): Pair<Int, List<String>>? = when {
    label.startsWith("Private DNS") -> R.string.why_private_dns to listOf(Settings.ACTION_WIRELESS_SETTINGS)
    label.startsWith("VPN") -> R.string.why_vpn to listOf(Settings.ACTION_VPN_SETTINGS)
    label.startsWith("Added Certificates") -> R.string.why_added_certs to listOf("com.android.settings.TRUSTED_CREDENTIALS_USER", Settings.ACTION_SECURITY_SETTINGS)
    label.startsWith("USB Debugging") -> R.string.why_adb to listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    label.contains("Wi-Fi Scanning") -> R.string.why_wifi_scan to listOf("android.settings.LOCATION_SCANNING_SETTINGS", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    label.contains("BLE Scanning") -> R.string.why_ble_scan to listOf("android.settings.LOCATION_SCANNING_SETTINGS", Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    label.startsWith("Lock Screen") -> R.string.why_lock_screen to listOf(Settings.ACTION_SECURITY_SETTINGS)
    label.startsWith("SELinux") -> R.string.why_selinux to listOf(Settings.ACTION_DEVICE_INFO_SETTINGS)
    label.startsWith("Verified Boot") -> R.string.why_verified_boot to listOf(Settings.ACTION_DEVICE_INFO_SETTINGS)
    label.startsWith("Security Patch") -> R.string.why_security_patch to listOf("android.settings.SYSTEM_UPDATE_SETTINGS", Settings.ACTION_DEVICE_INFO_SETTINGS)
    label.contains("Accessibility") -> R.string.why_accessibility to listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    label.contains("Notification Listeners") -> R.string.why_notification_listeners to listOf(
        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
        "android.settings.NOTIFICATION_SETTINGS",
        Settings.ACTION_SETTINGS,
    )
    label.contains("Device Admins") -> R.string.why_device_admins to listOf("android.app.action.DEVICE_ADMIN_SETTINGS", Settings.ACTION_SECURITY_SETTINGS)
    label.contains("Keyboard (IME)") -> R.string.why_ime_internet to listOf(Settings.ACTION_INPUT_METHOD_SETTINGS)
    label.contains("App Flag Hygiene") -> R.string.why_app_hygiene to listOf(Settings.ACTION_APPLICATION_SETTINGS)
    else -> null
}

private fun openFirstSetting(ctx: Context, actions: List<String>) {
    for (a in actions) {
        if (runCatching { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PostureTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<PrivacyAuditEngine.PostureItem>>(emptyList()) }
    var selectedCategory by remember { mutableStateOf(PrivacyAuditEngine.PostureCategory.ALL) }
    var nonce by remember { mutableStateOf(0) }
    var currentSnap by remember { mutableStateOf<PostureSnapshot?>(null) }
    var savedBaseline by remember { mutableStateOf<PostureSnapshot?>(null) }
    var driftReport by remember { mutableStateOf<PostureDriftReport?>(null) }
    var baselineStatus by remember { mutableStateOf("") }
    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    val baselineFile = remember { File(ctx.filesDir, "posture_baseline.kpa1.json") }

    val kcaseSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) pendingExportUri = uri
    }

    // Settings and interface reads happen off the main thread; re-read on every resume-driven
    // refresh so returning from a Fix screen updates the score.
    LaunchedEffect(nonce) {
        items = withContext(Dispatchers.IO) { PrivacyAuditEngine.readPosture(ctx) }
        val captured = runCatching { PrivacyAuditEngine.capturePostureSnapshot(ctx) }
        captured.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        val snap = captured.getOrNull()
        // A damaged baseline is not the same as none: say so instead of offering a fresh start.
        val loaded = withContext(Dispatchers.IO) {
            if (java.nio.file.Files.exists(baselineFile.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                runCatching { PostureBaseline.load(baselineFile) }
            } else {
                null
            }
        }
        val base = loaded?.getOrNull()
        val problem = captured.exceptionOrNull()?.let { "Scan failed: ${it.message ?: it.javaClass.simpleName}" }
            ?: loaded?.exceptionOrNull()?.let { "The saved baseline is damaged: ${it.message ?: it.javaClass.simpleName}" }
        if (problem != null) baselineStatus = problem
        currentSnap = snap
        savedBaseline = base
        driftReport = if (snap != null && base != null) PostureBaseline.diff(base, snap) else null
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) nonce++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val visibleItems = remember(items, selectedCategory) {
        if (selectedCategory == PrivacyAuditEngine.PostureCategory.ALL) items
        else items.filter { it.category == selectedCategory }
    }

    val passCount = items.count { !it.warn }
    val warnCount = items.count { it.warn }
    val postureScore = if (items.isEmpty()) 0 else ((passCount * 100) / items.size)
    val accent = if (postureScore >= 80) KaeruTokens.Emerald else if (postureScore >= 55) KaeruTokens.Amber else KaeruTokens.Crimson

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "posture_hero") {
            HeroPanel(
                eyebrow = "",
                art = HeroArt.FACE,
                title = if (warnCount == 0) stringResource(R.string.posture_all_clear) else stringResource(R.string.posture_n_to_fix, warnCount),
                body = stringResource(R.string.posture_body),
                accent = accent,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ScoreRing(score = postureScore, max = 100, label = "Score", subtitle = "$passCount/${items.size} OK", color = accent, size = 112.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Passed", "$passCount", KaeruTokens.Emerald, Icons.Filled.Shield, Modifier.fillMaxWidth())
                        MetricTile("To fix", "$warnCount", if (warnCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Filled.PrivacyTip, Modifier.fillMaxWidth())
                    }
                }
                if (items.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    SegmentedBar(
                        segments = listOf(
                            BarSegment("Passing", passCount.toFloat(), KaeruTokens.Emerald, "$passCount"),
                            BarSegment("Needs Fix", warnCount.toFloat(), if (warnCount > 0) KaeruTokens.Crimson else KaeruTokens.SlateMuted, "$warnCount"),
                        ),
                    )
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { nonce++ }, label = { Text(stringResource(R.string.refresh_posture)) })
                    AssistChip(
                        onClick = { wipeClipboard(ctx) },
                        label = { Text(stringResource(R.string.wipe_clipboard)) },
                        leadingIcon = { Icon(Icons.Filled.CleaningServices, null) },
                    )
                    if (items.isNotEmpty()) {
                        AssistChip(
                            onClick = {
                                val report = buildString {
                                    appendLine("# Kaeru Device Posture Report ($postureScore/100 · $passCount/${items.size} OK)")
                                    appendLine()
                                    items.forEach { p ->
                                        appendLine("- [${if (p.warn) "WARN" else "PASS"}] **${p.label}** (${p.category.title}): `${p.value}`")
                                    }
                                }
                                copySecret(ctx, "Posture Report", report, sensitive = false)
                            },
                            label = { Text("Copy Report") },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                        )
                    }
                }
            }
        }

        item(key = "category_filters") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PrivacyAuditEngine.PostureCategory.entries.forEach { cat ->
                    val catWarns = if (cat == PrivacyAuditEngine.PostureCategory.ALL) warnCount
                    else items.count { it.category == cat && it.warn }
                    val labelText = if (catWarns > 0) "${cat.title} ($catWarns)" else cat.title
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(labelText, fontSize = 13.sp) },
                    )
                }
            }
        }

        item(key = "perm_timeline") {
            PermissionTimelineCard()
        }

        item(key = "posture_baseline") {
            PostureBaselineCard(
                current = currentSnap,
                baseline = savedBaseline,
                drift = driftReport,
                statusText = baselineStatus,
                onSaveBaseline = {
                    val snap = currentSnap ?: return@PostureBaselineCard
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            runCatching { PostureBaseline.saveAtomic(baselineFile, snap) }
                        }
                        res.onSuccess {
                            savedBaseline = snap
                            driftReport = PostureBaseline.diff(snap, snap)
                            baselineStatus = "Baseline saved (score ${snap.score}/100)."
                        }.onFailure {
                            baselineStatus = "Save failed: ${it.message ?: it.javaClass.simpleName}"
                        }
                    }
                },
                onCopyDrift = {
                    val rep = driftReport ?: return@PostureBaselineCard
                    val txt = PostureBaseline.serializeDrift(rep)
                    copySecret(ctx, "Posture Drift JSON", txt, sensitive = true)
                },
                onExportKcase = {
                    runCatching { kcaseSaver.launch("privacy-posture-audit.kcase") }
                        .onFailure { Toast.makeText(ctx, "No file picker available", Toast.LENGTH_SHORT).show() }
                },
            )
        }

        val warns = visibleItems.filter { it.warn }
        val passes = visibleItems.filterNot { it.warn }
        if (warns.isNotEmpty()) {
            item(key = "h_warn") { SectionHeader(stringResource(R.string.needs_attention), count = warns.size, accent = KaeruTokens.Crimson) }
            items(warns, key = { "w_" + it.label }) { item ->
                PostureWarnCard(item = item)
            }
        }
        if (passes.isNotEmpty()) {
            item(key = "h_pass") { SectionHeader(stringResource(R.string.passing), count = passes.size) }
            items(passes, key = { "p_" + it.label }) { item ->
                PosturePassRow(item = item)
            }
        }
        item(key = "links") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                AssistChip(
                    onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
                    label = { Text("Accessibility") },
                    leadingIcon = { Icon(Icons.Filled.PrivacyTip, null) },
                )
            }
        }
    }

    val exportUri = pendingExportUri
    val snapForExport = currentSnap
    if (exportUri != null && snapForExport != null) {
        PrivacyKcaseExportDialog(
            onDismiss = { pendingExportUri = null },
            onConfirm = { passChars, done ->
                scope.launch {
                    val err = withContext(Dispatchers.IO) {
                        val pwCopy = passChars.copyOf()
                        passChars.fill('\u0000')
                        try {
                            val blob = PrivacyCaseBundle.pack(
                                caseId = "privacy-posture",
                                snapshot = snapForExport,
                                passphrase = pwCopy,
                                driftReport = driftReport,
                            )
                            val out = ctx.contentResolver.openOutputStream(exportUri)
                                ?: error("Cannot open destination")
                            out.use { it.write(blob) }
                            blob.fill(0)
                            null
                        } catch (t: Throwable) {
                            t.message ?: t.javaClass.simpleName
                        } finally {
                            pwCopy.fill('\u0000')
                        }
                    }
                    if (err == null) {
                        pendingExportUri = null
                        baselineStatus = "Exported encrypted .kcase bundle."
                        Toast.makeText(ctx, "Audit .kcase exported", Toast.LENGTH_SHORT).show()
                    } else {
                        done(err)
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostureBaselineCard(
    current: PostureSnapshot?,
    baseline: PostureSnapshot?,
    drift: PostureDriftReport?,
    statusText: String,
    onSaveBaseline: () -> Unit,
    onCopyDrift: () -> Unit,
    onExportKcase: () -> Unit,
) {
    KaeruCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Posture Baseline & Drift (KPA1)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            val score = current?.score
            val color = when {
                score == null -> KaeruTokens.SlateMuted
                score >= 80 -> KaeruTokens.Emerald
                score >= 55 -> KaeruTokens.Amber
                else -> KaeruTokens.Crimson
            }
            StatusPill(if (score == null) "NOT SCANNED" else "SCORE $score/100", color)
        }
        Spacer(Modifier.height(6.dp))
        if (baseline != null && drift == null) {
            Text("The saved baseline cannot be compared until this phone is scanned.", fontSize = 12.sp, color = KaeruTokens.SlateMuted)
        } else if (baseline == null || drift == null) {
            Text("No saved baseline yet. Save one to detect permission, tracker, CA cert, and flag drift.", fontSize = 12.sp, color = KaeruTokens.SlateMuted)
        } else {
            val alerts = drift.alerts
            val delta = drift.scoreDelta
            val deltaText = if (delta > 0) "+$delta" else "$delta"
            Text(
                "Baseline ${drift.baselineScore} -> Current ${drift.currentScore} ($deltaText) · ${alerts.size} drift alert(s)",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = if (alerts.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
            )
            alerts.take(8).forEach { a ->
                val sevColor = when (a.severity) {
                    "CRITICAL", "HIGH" -> KaeruTokens.Crimson
                    "MEDIUM" -> KaeruTokens.Amber
                    else -> KaeruTokens.Cyan
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(a.kind, sevColor)
                    Text(a.target, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = KaeruTokens.TextSecondary)
                }
            }
        }
        if (statusText.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(statusText, fontSize = 11.sp, color = KaeruTokens.Cyan)
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = onSaveBaseline, enabled = current != null, label = { Text("Save Baseline") })
            AssistChip(onClick = onCopyDrift, enabled = drift != null, label = { Text("Copy Drift") })
            AssistChip(onClick = onExportKcase, enabled = current != null, label = { Text("Export .kcase") })
        }
    }
}

@Composable
private fun PrivacyKcaseExportDialog(
    onDismiss: () -> Unit,
    onConfirm: (CharArray, (String) -> Unit) -> Unit,
) {
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { pass = "" } }
    AlertDialog(
        onDismissRequest = { pass = ""; onDismiss() },
        containerColor = KaeruTokens.Surface,
        title = { Text("Export Audit .kcase", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Encrypts KPA1 posture snapshot and drift report with AES-256-GCM (PBKDF2 210k).", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it; err = "" },
                    label = { Text("Bundle passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (err.isNotEmpty()) Text(err, fontSize = 12.sp, color = KaeruTokens.Crimson)
            }
        },
        confirmButton = {
            Button(
                enabled = pass.isNotEmpty(),
                onClick = {
                    val chars = pass.toCharArray()
                    pass = ""
                    onConfirm(chars) { msg -> err = msg }
                },
            ) { Text("Encrypt & Save") }
        },
        dismissButton = {
            TextButton(onClick = { pass = ""; onDismiss() }) { Text("Cancel") }
        },
    )
}

@Composable
private fun PostureWarnCard(item: PrivacyAuditEngine.PostureItem) {
    val ctx = LocalContext.current
    val advice = postureAdvice(item.label)
    KaeruCard(accent = KaeruTokens.Crimson) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
                Text(item.category.title, fontSize = 13.sp, color = KaeruTokens.SlateMuted)
                Text(item.value, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson)
            }
            if (advice != null) {
                Spacer(Modifier.width(8.dp))
                Button(onClick = { openFirstSetting(ctx, advice.second) }) { Text(stringResource(R.string.fix)) }
            }
        }
        if (advice != null) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(advice.first), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PosturePassRow(item: PrivacyAuditEngine.PostureItem) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF16161C))
            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusPill("PASS", KaeruTokens.Emerald)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("· ${item.category.title}", fontSize = 13.sp, color = KaeruTokens.SlateMuted)
            }
            Text(item.value, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
