// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

private const val PREF_BASELINE_NAME = "kaeru_recon_baselines"
private const val KEY_ACTIVE_BASELINE = "active_baseline_json"

/**
 * Obsidian tactical card for saving a cross-OS Site Baseline (`version=1`) and diffing live
 * Wi-Fi APs / BLE devices for rogue APs, encryption downgrades, hidden SSIDs, and new Bluetooth devices.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SiteBaselineCard(
    ctx: Context,
    wifiAps: List<ReconEngine.WifiAp> = emptyList(),
    bleDevices: List<ReconEngine.BleDevice> = emptyList(),
    bleSeenCounts: Map<String, Int> = emptyMap(),
    bleSightings: List<SiteBaseline.BleWindowSighting> = emptyList(),
) {
    val prefs = remember(ctx) { ctx.getSharedPreferences(PREF_BASELINE_NAME, Context.MODE_PRIVATE) }
    var baseline by remember { mutableStateOf(SiteBaseline.fromJson(prefs.getString(KEY_ACTIVE_BASELINE, null))) }
    var siteName by remember { mutableStateOf(baseline?.site ?: "home-lab") }
    var pendingExportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            exportPassphrase = ""
            exportError = null
            pendingExportUri = uri
        }
    }

    val currentWifi = remember(wifiAps) {
        wifiAps.map { ap ->
            SiteBaseline.WifiEntry(
                bssid = ap.bssid.uppercase(),
                ssid = ap.ssid,
                band = ap.band,
                channel = ap.channel,
                rssi = ap.rssi,
                security = ap.security,
                hidden = ap.hidden || ap.ssid.isBlank(),
            )
        }
    }
    val currentBle = remember(bleDevices, bleSeenCounts) {
        bleDevices.map { d ->
            val addr = d.address.uppercase()
            SiteBaseline.BleEntry(
                address = addr,
                name = d.name,
                rssi = d.rssi,
                seenCount = (bleSeenCounts[addr] ?: bleSeenCounts[d.address] ?: 1).coerceAtLeast(1),
            )
        }
    }
    val report = remember(baseline, currentWifi, currentBle, bleSightings) {
        baseline?.let {
            SiteBaseline.watch(
                baseline = it,
                currentWifi = currentWifi,
                currentBle = currentBle,
                bleSightings = bleSightings,
                generatedAtUtc = KcaseExporter.utcIsoNow(),
            )
        }
    }
    val timeline = remember(report) {
        report?.let { IncidentTimeline.correlate(it) }
    }
    val channelRisk = remember(currentWifi) {
        if (currentWifi.isNotEmpty()) SiteBaseline.analyzeChannelRisk(currentWifi) else null
    }
    val rogueOuiCount = remember(currentWifi) {
        currentWifi.count { SiteBaseline.classifyMacOui(it.bssid).rogueRisk }
    }
    val highCount = report?.alerts?.count { it.severity == SiteBaseline.Severity.HIGH } ?: 0
    val trackerCount = report?.persistentTrackers?.size ?: 0
    val accent = when {
        highCount > 0 -> KaeruTokens.Crimson
        report != null && !report.clean -> KaeruTokens.Amber
        baseline != null -> KaeruTokens.Emerald
        else -> KaeruTokens.Cyan
    }

    val uriToWrite = pendingExportUri
    val activeReport = report
    if (uriToWrite != null && activeReport != null) {
        AlertDialog(
            onDismissRequest = {
                if (!exporting) {
                    exportPassphrase = ""
                    exportError = null
                    pendingExportUri = null
                }
            },
            title = { Text("Export Anomaly Report (.kcase)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Encrypts ${activeReport.alerts.size} anomaly finding(s) into a KCASE1 bundle (AES-256-GCM, PBKDF2-HMAC-SHA256 210k).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = exportPassphrase,
                        onValueChange = {
                            exportPassphrase = it
                            exportError = null
                        },
                        label = { Text("Bundle passphrase") },
                        singleLine = true,
                        enabled = !exporting,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    exportError?.let {
                        Text(it, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !exporting,
                    onClick = {
                        val pwChars = exportPassphrase.toCharArray()
                        exportPassphrase = ""
                        if (pwChars.isEmpty()) {
                            pwChars.fill('\u0000')
                            exportError = "Passphrase must not be empty"
                            return@Button
                        }
                        exporting = true
                        exportError = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    val blob = KcaseExporter.packAnomalyReport(activeReport, pwChars)
                                    val os = ctx.contentResolver.openOutputStream(uriToWrite, "wt")
                                        ?: error("Could not open destination file")
                                    os.use { it.write(blob) }
                                    Result.success(blob.size)
                                } catch (e: Exception) {
                                    Result.failure(e)
                                } finally {
                                    pwChars.fill('\u0000')
                                }
                            }
                            exporting = false
                            result.onSuccess { size ->
                                pendingExportUri = null
                                Toast.makeText(ctx, "Exported encrypted .kcase ($size B)", Toast.LENGTH_SHORT).show()
                            }.onFailure { e ->
                                exportError = e.message ?: "Export failed"
                            }
                        }
                    },
                ) { Text(if (exporting) "Encrypting…" else "Encrypt & Save") }
            },
            dismissButton = {
                TextButton(
                    enabled = !exporting,
                    onClick = {
                        exportPassphrase = ""
                        exportError = null
                        pendingExportUri = null
                    },
                ) { Text("Cancel") }
            },
        )
    }

    KaeruCard(accent = if (highCount > 0) KaeruTokens.Crimson else null) {
        SectionHeader(
            title = "Site Baseline & Anomaly Watch",
            count = report?.alerts?.size,
            accent = accent,
        )
        Text(
            "Save a baseline JSON compatible with Linux kaeru-recon to flag evil-twin APs, encryption downgrades, hidden/rogue APs and persistent BLE trackers across time windows. Wi-Fi and Bluetooth share one baseline.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = siteName,
                onValueChange = { siteName = it.take(36) },
                label = { Text("Site name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = currentWifi.isNotEmpty() || currentBle.isNotEmpty(),
                onClick = {
                    val saved = SiteBaseline.fromJson(prefs.getString(KEY_ACTIVE_BASELINE, null))
                    val snap = SiteBaseline.merge(saved, SiteBaseline.capture(siteName, wifiAps, bleDevices, bleSeenCounts))
                    prefs.edit().putString(KEY_ACTIVE_BASELINE, SiteBaseline.toJson(snap)).apply()
                    baseline = snap
                    Toast.makeText(ctx, "Baseline saved: ${snap.site}", Toast.LENGTH_SHORT).show()
                },
            ) {
                Icon(Icons.Filled.Save, contentDescription = null)
                Spacer(Modifier.height(0.dp))
                Text(" Save")
            }
        }
        val active = baseline
        if (active != null) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill("SITE: ${active.site}", accent)
                StatusPill("${active.wifi.size} WIFI", KaeruTokens.Emerald)
                StatusPill("${active.ble.size} BLE", KaeruTokens.Cyan)
                if (report != null && report.clean) {
                    StatusPill("WATCH CLEAN", KaeruTokens.Emerald)
                } else if (report != null) {
                    StatusPill("${report.alerts.size} ANOMALIES", if (highCount > 0) KaeruTokens.Crimson else KaeruTokens.Amber)
                }
                if (trackerCount > 0) {
                    StatusPill("$trackerCount TRACKERS", KaeruTokens.Crimson)
                }
                if (timeline != null && timeline.totalEvents > 0) {
                    val tlCol = when (timeline.compositeLevel) {
                        IncidentTimeline.Level.CRITICAL, IncidentTimeline.Level.HIGH -> KaeruTokens.Crimson
                        IncidentTimeline.Level.MEDIUM -> KaeruTokens.Amber
                        IncidentTimeline.Level.LOW -> KaeruTokens.Emerald
                    }
                    StatusPill("TL: ${timeline.compositeLevel.label} ${timeline.compositeScore}", tlCol)
                    if (timeline.recommendedGlyph != "NONE") {
                        StatusPill("GLYPH: ${timeline.recommendedGlyph}", KaeruTokens.Amber)
                    }
                }
                if (rogueOuiCount > 0) {
                    // A maker board or lab radio is often harmless, so this is a hint, not an alarm.
                    StatusPill("$rogueOuiCount LAB HARDWARE", KaeruTokens.Amber)
                }
                if (channelRisk != null) {
                    val chCol = when (channelRisk.riskLevel) {
                        "HIGH" -> KaeruTokens.Crimson
                        "MODERATE" -> KaeruTokens.Amber
                        else -> KaeruTokens.Emerald
                    }
                    StatusPill("CH ${channelRisk.riskLevel} · 2G:${channelRisk.best24GhzChannel} 5G:${channelRisk.best5GhzChannel}", chCol)
                }
            }
            if (report != null && report.alerts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    report.alerts.take(8).forEach { alert ->
                        val col = when (alert.severity) {
                            SiteBaseline.Severity.HIGH -> KaeruTokens.Crimson
                            SiteBaseline.Severity.WARN -> KaeruTokens.Amber
                            SiteBaseline.Severity.INFO -> KaeruTokens.Cyan
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                if (alert.severity == SiteBaseline.Severity.HIGH) Icons.Filled.Warning else Icons.Filled.Shield,
                                contentDescription = null,
                                tint = col,
                                modifier = Modifier.height(15.dp),
                            )
                            Text(
                                "${alert.kind.label}: ${alert.summary}",
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (alert.severity == SiteBaseline.Severity.HIGH) FontWeight.Bold else FontWeight.Normal,
                                color = col,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    enabled = report != null,
                    onClick = {
                        val safeSite = active.site.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "site" }
                        exportLauncher.launch("recon-anomalies-$safeSite.kcase")
                    },
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null)
                    Text(" Export .kcase")
                }
                OutlinedButton(
                    onClick = {
                        copyText(ctx, "Site Baseline JSON", SiteBaseline.toJson(active))
                    },
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Text(" Copy JSON")
                }
                OutlinedButton(
                    onClick = {
                        prefs.edit().remove(KEY_ACTIVE_BASELINE).apply()
                        baseline = null
                    },
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                    Text(" Clear")
                }
            }
        }
    }
}
