// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun Dashboard(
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
            text = { Text("Reverts Assistant model, profile, per-app refresh hints and saved allowlisted ROM settings to your last-known-good snapshot.") },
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
                        "Signer SHA-256: ${update.signerFingerprint}… (matched installed ROM signer)\n" +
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (section) {
                "Health" -> {
                    org.froggerpro.common.DevicePulse()
                    Text("Device health", style = MaterialTheme.typography.titleLarge)
                    Text(report)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { refresh++ }) { Text("Refresh") }
                        if (report.isNotBlank()) {
                            TextButton(onClick = {
                                val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(report).take(2200)
                                onAskLocal("Analyze this device health and recent exits report and note anything unusual:\n\n$redacted")
                            }) { Text("Ask Local Assistant") }
                        }
                    }
                    var wear by remember { mutableStateOf("") }
                    TextButton(enabled = wear != "Reading…", onClick = {
                        wear = "Reading…"
                        scope.launch { wear = storageWear() }
                    }) { Text("Read storage wear with root") }
                    if (wear.isNotEmpty()) Text(wear)
                    TextButton(enabled = trends != "Reading…", onClick = {
                        trends = "Reading…"
                        scope.launch { trends = backgroundTrends() }
                    }) { Text("Read background trends & drain (root)") }
                    if (trends.isNotEmpty()) {
                        Text(trends)
                        TextButton(onClick = {
                            val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(trends).take(2200)
                            onAskLocal("Summarize the top battery or background drain items in this report:\n\n$redacted")
                        }) { Text("Analyze drain locally") }
                    }
                }
                "Apps" -> {
                    Text("App diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text("Reads aggregate frame, launch, memory and exit counters using root. Stays on this phone.")
                    Box {
                        OutlinedButton(enabled = !checking, onClick = { expanded = true }) { Text("org.froggerpro.$selected  ▾") }
                        DropdownMenu(expanded, { expanded = false }) {
                            packages.forEach { name ->
                                DropdownMenuItem(text = { Text(name) }, onClick = { selected = name; expanded = false; sample = "" })
                            }
                        }
                    }
                    Button(enabled = !checking, onClick = {
                        checking = true
                        scope.launch {
                            try { sample = counters(selected) } finally { checking = false }
                        }
                    }) { Text(if (checking) "Reading…" else "Read counters") }
                    if (sample.isNotEmpty()) {
                        Text(sample)
                        TextButton(onClick = {
                            val redacted = org.froggerpro.assistant.core.ReportRedactor.redact(sample).take(2200)
                            onAskLocal("Interpret these diagnostics counters for org.froggerpro.$selected:\n\n$redacted")
                        }) { Text("Analyze counters locally") }
                    }
                    TextButton(onClick = { exportCrashReport.launch("kaeru-redacted-report.txt") }) {
                        Text("Export redacted crash & health report")
                    }
                    if (crashExportStatus.isNotBlank()) Text(crashExportStatus)
                    TextButton(onClick = { activity.runAuth(true) { _, msg -> biometric = msg } }) { Text("Test strong biometric prompt") }
                    TextButton(onClick = {
                        scope.launch {
                            val probe = withContext(Dispatchers.IO) { runCatching { probeCipher() } }
                            probe.onSuccess { cipher ->
                                activity.runAuth(true, cipher) { _, msg -> biometric = msg }
                            }.onFailure { biometric = "Keystore could not prepare the test. Check enrollment and retry." }
                        }
                    }) { Text("Test biometric with Keystore") }
                    if (biometric.isNotBlank()) Text(biometric)
                }
                "Power" -> {
                    Text("Power and display", style = MaterialTheme.typography.titleMedium)
                    PowerProfiles()
                    TextButton(onClick = { openSettings(ctx.getString(R.string.charging_settings_action), Settings.ACTION_BATTERY_SAVER_SETTINGS) }) { Text("Charging limit and schedule") }
                    TextButton(onClick = { openSettings(Intent.ACTION_POWER_USAGE_SUMMARY) }) { Text("Battery usage by app") }
                    TextButton(onClick = { openSettings(Settings.ACTION_APPLICATION_SETTINGS) }) { Text("Background app controls") }
                }
                "Updates" -> {
                    Text("Privacy and updates", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { app("org.froggerpro.privacyaudit") }) { Text("Privacy Audit") }
                    TextButton(onClick = { openSettings(Settings.ACTION_PRIVACY_SETTINGS) }) { Text("Permissions and privacy") }
                    TextButton(onClick = { openSettings("com.android.settings.BACKUP_SETTINGS") }) { Text("Backup and restore") }
                    TextButton(onClick = { openSettings("android.settings.SYSTEM_UPDATE_SETTINGS") }) { Text("System updates") }
                    TextButton(onClick = { app("org.fdroid.fdroid") }) { Text("App updates · F-Droid") }
                    TextButton(onClick = { pickKaeruApk.launch(arrayOf("application/vnd.android.package-archive", "*/*")) }) {
                        Text("Install verified Kaeru APK update")
                    }
                    if (apkStatus.isNotBlank()) Text(apkStatus)
                }
                "Recovery" -> {
                    Text("Recovery", style = MaterialTheme.typography.titleMedium)
                    Text(lkgSummary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                runCatching { Recovery.saveLastKnownGood(ctx) }
                                    .onSuccess { lkgStatus = "Saved last-known-good snapshot."; refresh++ }
                                    .onFailure { lkgStatus = "Could not save last-known-good snapshot." }
                            }
                        }) { Text("Save baseline") }
                        TextButton(onClick = { confirmLkgRestore = true }) { Text("Rollback to baseline") }
                    }
                    if (lkgStatus.isNotBlank()) Text(lkgStatus)
                    Text("For a third-party app boot loop, open the power menu and touch and hold Power off to request safe mode. Restart to leave it. Verify your backup before a reset.")
                    TextButton(onClick = { openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }) { Text("Manage storage") }
                }
            }
        }
    }
}
