// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import android.content.Context
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText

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
) {
    val prefs = remember(ctx) { ctx.getSharedPreferences(PREF_BASELINE_NAME, Context.MODE_PRIVATE) }
    var baseline by remember { mutableStateOf(SiteBaseline.fromJson(prefs.getString(KEY_ACTIVE_BASELINE, null))) }
    var siteName by remember { mutableStateOf(baseline?.site ?: "home-lab") }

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
    val diff = remember(baseline, currentWifi, currentBle) {
        baseline?.let { SiteBaseline.diff(it, currentWifi, currentBle) }
    }
    val highCount = diff?.alerts?.count { it.severity == SiteBaseline.Severity.HIGH } ?: 0
    val accent = when {
        highCount > 0 -> KaeruTokens.Crimson
        diff != null && !diff.clean -> KaeruTokens.Amber
        baseline != null -> KaeruTokens.Emerald
        else -> KaeruTokens.Cyan
    }

    KaeruCard(accent = if (highCount > 0) KaeruTokens.Crimson else null) {
        SectionHeader(
            title = "Site Baseline & Diff",
            count = diff?.alerts?.size,
            accent = accent,
        )
        Text(
            "Save a baseline JSON compatible with Linux kaeru-recon to flag rogue APs, encryption downgrades, hidden SSIDs and Bluetooth devices that are new here. The Wi-Fi and Bluetooth pages share one baseline.",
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
                if (diff != null && diff.clean) {
                    StatusPill("NO DRIFT", KaeruTokens.Emerald)
                } else if (diff != null) {
                    StatusPill("${diff.alerts.size} ALERTS", if (highCount > 0) KaeruTokens.Crimson else KaeruTokens.Amber)
                }
            }
            if (diff != null && diff.alerts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    diff.alerts.take(6).forEach { alert ->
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        copyText(ctx, "Site Baseline JSON", SiteBaseline.toJson(active))
                        Toast.makeText(ctx, "Baseline JSON copied", Toast.LENGTH_SHORT).show()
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
