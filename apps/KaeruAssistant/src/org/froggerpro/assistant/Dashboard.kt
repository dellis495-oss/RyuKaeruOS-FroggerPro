// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Shop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.froggerpro.common.ActionTileRow
import org.froggerpro.common.DevicePulse
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader

@Composable
private fun ReadoutBox(text: String) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(12.dp),
    ) {
        Text(
            text.trim(),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
        )
    }
}

@Composable
internal fun Dashboard(
    activity: MainActivity,
    hidden: Boolean,
    onAskLocal: (String) -> Unit = {},
    onRestored: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf("") }
    var sample by remember { mutableStateOf("") }
    var trends by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("assistant") }
    var checking by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var biometric by remember { mutableStateOf("") }
    var lkgSummary by remember { mutableStateOf("") }
    var lkgStatus by remember { mutableStateOf("") }
    var confirmLkgRestore by remember { mutableStateOf(false) }
    var crashExportStatus by remember { mutableStateOf("") }
    var apkStatus by remember { mutableStateOf("") }
    var pendingApk by remember { mutableStateOf<AppUpdater.StagedUpdate?>(null) }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(refresh) {
        val loaded = withContext(Dispatchers.IO) {
            val h = health(activity)
            val e = exits(ctx)
            val lkg = Recovery.describeLastKnownGood(ctx)
            Triple(h, e, lkg)
        }
        report = loaded.first + "\n\nRecent Assistant exits\n" + loaded.second
        lkgSummary = loaded.third
    }
    DisposableEffect(Unit) {
        onDispose { AppUpdater.discard(pendingApk) }
    }

    val exportCrashReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        crashExportStatus = "Building redacted report…"
        scope.launch {
            crashExportStatus = runCatching { Recovery.exportRedactedCrashReport(ctx, uri) }
                .getOrElse { "Could not export crash report." }
        }
    }
    val pickKaeruApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        apkStatus = "Verifying APK signature and version…"
        scope.launch {
            AppUpdater.discard(pendingApk)
            pendingApk = null
            when (val res = AppUpdater.stageAndVerify(ctx, uri)) {
                is AppUpdater.CheckResult.Ready -> {
                    pendingApk = res.update
                    apkStatus = "Verified: ${res.update.summary}"
                }
                is AppUpdater.CheckResult.Rejected -> {
                    apkStatus = res.reason
                }
            }
        }
    }

    fun openSettings(action: String, fallback: String = Settings.ACTION_SETTINGS) {
        if (runCatching { ctx.startActivity(Intent(action)) }.isFailure) {
            runCatching { ctx.startActivity(Intent(fallback)) }.onFailure {
                Toast.makeText(ctx, "Unavailable on this build", Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun app(pkg: String) {
        val target = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (target != null) ctx.startActivity(target) else Toast.makeText(ctx, "Unavailable on this build", Toast.LENGTH_SHORT).show()
    }

    var section by remember { mutableStateOf("Health") }
    if (hidden) return
    if (confirmLkgRestore) {
        AlertDialog(
            onDismissRequest = { confirmLkgRestore = false },
            title = { Text("Restore last-known-good config?") },
            text = { Text("Reverts Crybaby model, profile, per-app refresh hints and saved allowlisted ROM settings to your last-known-good snapshot.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLkgRestore = false
                    scope.launch {
                        lkgStatus = runCatching { Recovery.restoreLastKnownGood(ctx) }
                            .onSuccess { onRestored() }.getOrDefault("Could not restore the baseline.")
                        refresh++
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirmLkgRestore = false }) { Text("Cancel") } },
        )
    }

    pendingApk?.let { update ->
        AlertDialog(
            onDismissRequest = { AppUpdater.discard(update); pendingApk = null },
            title = { Text("Install verified Kaeru update?") },
            text = {
                Text(
                    "Package: ${update.packageName}\n" +
                        "Version: ${update.installedVersionName} (${update.installedVersionCode}) -> " +
                        "${update.candidateVersionName} (${update.candidateVersionCode})\n" +
                        "Signer SHA-256: ${update.signerFingerprint}… (matched installed signer)\n" +
                        "APK SHA-256: ${update.apkSha256.take(24)}…\n\n" +
                        "Android Package Installer will ask for final confirmation.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingApk = null
                    scope.launch { apkStatus = AppUpdater.commitVerified(ctx, update) }
                }) { Text("Continue to installer") }
            },
            dismissButton = {
                TextButton(onClick = { AppUpdater.discard(update); pendingApk = null; apkStatus = "Update cancelled." }) {
                    Text("Cancel")
                }
            },
        )
    }

    SectionPicker(listOf("Health", "Apps", "Power", "Updates", "Recovery"), section) { section = it }
    key(section) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (section) {
                "Health" -> {
                    DevicePulse()
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "System snapshot",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { refresh++ }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = KaeruTokens.Emerald)
                            }
                        }
                        if (report.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            ReadoutBox(report)
                            Spacer(Modifier.height(10.dp))
                            FilledTonalButton(
                                onClick = {
                                    val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(report).take(2200)
                                    onAskLocal("Analyze this device health and recent exits report and note anything unusual:\n\n$redacted")
                                },
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Analyze with local AI")
                            }
                        }
                    }
                    var wear by remember { mutableStateOf("") }
                    KaeruCard {
                        SectionHeader("Root diagnostics", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.Storage,
                            title = "Storage wear",
                            subtitle = if (wear.isNotEmpty()) "Last reading available below" else "Inspect UFS flash health via root",
                            accent = KaeruTokens.Violet,
                            enabled = wear != "Reading…",
                            onClick = {
                                wear = "Reading…"
                                scope.launch { wear = storageWear() }
                            },
                        )
                        if (wear.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            ReadoutBox(wear)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.TrendingDown,
                            title = "Background trends & drain",
                            subtitle = if (trends.isNotEmpty()) "Last reading available below" else "Check wakelocks and background drain via root",
                            accent = KaeruTokens.Amber,
                            enabled = trends != "Reading…",
                            onClick = {
                                trends = "Reading…"
                                scope.launch { trends = backgroundTrends() }
                            },
                        )
                        if (trends.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            ReadoutBox(trends)
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(trends).take(2200)
                                    onAskLocal("Summarize the top battery or background drain items in this report:\n\n$redacted")
                                },
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Analyze drain locally")
                            }
                        }
                    }
                }
                "Apps" -> {
                    KaeruCard {
                        SectionHeader("App counters", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Reads aggregate frame, launch, memory and exit counters with App access or root. Stays on this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                OutlinedButton(
                                    enabled = !checking,
                                    onClick = { expanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("${ctx.suitePackage(selected)} ▾", maxLines = 1) }
                                DropdownMenu(expanded, { expanded = false }) {
                                    packages.forEach { name ->
                                        DropdownMenuItem(text = { Text(name) }, onClick = { selected = name; expanded = false; sample = "" })
                                    }
                                }
                            }
                            Button(
                                enabled = !checking,
                                onClick = {
                                    checking = true
                                    scope.launch {
                                        try { sample = counters(ctx, selected) } finally { checking = false }
                                    }
                                },
                            ) { Text(if (checking) "Reading…" else "Inspect") }
                        }
                        if (sample.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            ReadoutBox(sample)
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(sample).take(2200)
                                    onAskLocal("Interpret these diagnostics counters for ${ctx.suitePackage(selected)}:\n\n$redacted")
                                },
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Analyze counters locally")
                            }
                        }
                    }
                    KaeruCard {
                        SectionHeader("Verification & reports", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.BugReport,
                            title = "Export redacted crash & health report",
                            subtitle = crashExportStatus.ifBlank { "Save a privacy-redacted report for troubleshooting" },
                            accent = KaeruTokens.Cyan,
                            onClick = { exportCrashReport.launch("kaeru-redacted-report.txt") },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Fingerprint,
                            title = "Test strong biometric prompt",
                            subtitle = "Verify Class 3 biometric authentication",
                            accent = KaeruTokens.Emerald,
                            onClick = { activity.runAuth(true) { _, msg -> biometric = msg } },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Key,
                            title = "Test biometric with Keystore",
                            subtitle = biometric.ifBlank { "Verify hardware-backed Keystore cipher binding" },
                            accent = KaeruTokens.Violet,
                            onClick = {
                                scope.launch {
                                    val probe = withContext(Dispatchers.IO) { runCatching { probeCipher() } }
                                    probe.onSuccess { cipher ->
                                        activity.runAuth(true, cipher) { _, msg -> biometric = msg }
                                    }.onFailure { biometric = "Keystore could not prepare the test. Check enrollment and retry." }
                                }
                            },
                        )
                    }
                }
                "Power" -> {
                    KaeruCard {
                        SectionHeader("Performance profile", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(8.dp))
                        PowerProfiles()
                    }
                    KaeruCard {
                        SectionHeader("Power controls", accent = KaeruTokens.Amber)
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.BatteryChargingFull,
                            title = "Charging limit and schedule",
                            subtitle = "Protect OLED & battery longevity",
                            accent = KaeruTokens.Emerald,
                            onClick = { openSettings(ctx.getString(R.string.charging_settings_action), Settings.ACTION_BATTERY_SAVER_SETTINGS) },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.BatteryStd,
                            title = "Battery usage by app",
                            subtitle = "Inspect foreground and background draw",
                            accent = KaeruTokens.Amber,
                            onClick = { openSettings(Intent.ACTION_POWER_USAGE_SUMMARY) },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Apps,
                            title = "Background app controls",
                            subtitle = "Manage restrictions and standby buckets",
                            accent = KaeruTokens.Cyan,
                            onClick = { openSettings(Settings.ACTION_APPLICATION_SETTINGS) },
                        )
                    }
                }
                "Updates" -> {
                    KaeruCard {
                        SectionHeader("Privacy & updates", accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.Shield,
                            title = "Privacy Audit",
                            subtitle = "Run offline device posture and app checks",
                            accent = KaeruTokens.Emerald,
                            onClick = { app(ctx.suitePackage("privacyaudit")) },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.PrivacyTip,
                            title = "Permissions and privacy",
                            subtitle = "System permission manager and sensors",
                            accent = KaeruTokens.Cyan,
                            onClick = { openSettings(Settings.ACTION_PRIVACY_SETTINGS) },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Backup,
                            title = "Backup and restore",
                            subtitle = "Device backup settings",
                            accent = KaeruTokens.Violet,
                            onClick = { openSettings("com.android.settings.BACKUP_SETTINGS") },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.SystemUpdate,
                            title = "System updates",
                            subtitle = if (ctx.standalone) "Open this phone's system updates" else "Check Ryū KaeruOS ROM updates",
                            accent = KaeruTokens.Emerald,
                            onClick = { openSettings("android.settings.SYSTEM_UPDATE_SETTINGS") },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.Shop,
                            title = "App updates · F-Droid",
                            subtitle = "Open bundled open-source app store",
                            accent = KaeruTokens.Cyan,
                            onClick = { app("org.fdroid.fdroid") },
                        )
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ActionTileRow(
                            icon = Icons.Filled.UploadFile,
                            title = "Install verified Kaeru APK update",
                            subtitle = apkStatus.ifBlank { "Checks signing key and version before installing" },
                            accent = KaeruTokens.Amber,
                            onClick = { pickKaeruApk.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                        )
                    }
                }
                "Recovery" -> {
                    KaeruCard {
                        SectionHeader("Last-known-good baseline", accent = KaeruTokens.Cyan)
                        Spacer(Modifier.height(8.dp))
                        if (lkgSummary.isNotBlank()) ReadoutBox(lkgSummary)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        runCatching { Recovery.saveLastKnownGood(ctx) }
                                            .onSuccess { lkgStatus = "Saved last-known-good snapshot."; refresh++ }
                                            .onFailure { lkgStatus = "Could not save last-known-good snapshot." }
                                    }
                                },
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save baseline")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { confirmLkgRestore = true },
                            ) {
                                Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Rollback")
                            }
                        }
                        if (lkgStatus.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(lkgStatus, style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Emerald)
                        }
                    }
                    KaeruCard {
                        SectionHeader("Safe mode & storage", accent = KaeruTokens.Amber)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "For a third-party app boot loop, open the power menu and touch and hold Power off to request safe mode. Restart to leave it. Verify your backup before a reset.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        ActionTileRow(
                            icon = Icons.Filled.Storage,
                            title = "Manage storage",
                            subtitle = "Inspect device storage and cached files",
                            accent = KaeruTokens.Violet,
                            onClick = { openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) },
                        )
                    }
                }
            }
        }
    }
}
