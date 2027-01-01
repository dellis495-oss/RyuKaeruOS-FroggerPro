// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Android Settings entry for Ryū KaeruOS Security: dynamically injected into
// Settings -> Security and Settings -> Privacy via com.android.settings.action.IA_SETTINGS.
// Manages OS posture (kaeru-mode), BFU auto-reboot & lock-screen USB lockdown (kaeru-bfu),
// Nothing Glyph hardware cues (kaeru-glyph), LUKS2 vaults (kaeru-vault), Qubes-style Android
// compartments (kaeru-compartment), and kernel hardening audit.
package org.froggerpro.ryuheart

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.StatusPill
import android.content.Intent
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class SecuritySettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            ChrootsTheme {
                SecuritySettingsScreen(onBack = { finish() })
            }
        }
    }
}

private data class IntrusionMeta(
    val id: String,
    val titleRes: Int,
    val severity: String, // CRITICAL | HIGH | INFO
    val shortLabel: String,
    val autoRemediateLabel: String? = null,
    val settingsAction: String? = null,
)

private val INTRUSION_CATALOG: List<IntrusionMeta> = listOf(
    IntrusionMeta("selinux_restore_failed", R.string.intrusion_selinux_restore_failed, "CRITICAL", "SELinux restore fail", autoRemediateLabel = "Enforce SELinux"),
    IntrusionMeta("guard_restore_failed", R.string.intrusion_guard_restore_failed, "CRITICAL", "Firewall not restored"),
    IntrusionMeta("adb_root", R.string.intrusion_adb_root, "CRITICAL", "ADB root daemon", autoRemediateLabel = "Disable ADB"),
    IntrusionMeta("system_mount", R.string.intrusion_system_mount, "CRITICAL", "System mount tamper"),
    IntrusionMeta("root_grants", R.string.intrusion_root_grants, "CRITICAL", "Root grant change"),
    IntrusionMeta("ksu_modules", R.string.intrusion_ksu_modules, "CRITICAL", "KSU/Magisk module"),
    IntrusionMeta("ld_preload", R.string.intrusion_ld_preload, "CRITICAL", "ld.so.preload hook"),
    IntrusionMeta("instrumentation", R.string.intrusion_instrumentation, "CRITICAL", "Frida server"),
    IntrusionMeta("device_admin", R.string.intrusion_device_admin, "CRITICAL", "Device admin/owner", settingsAction = Settings.ACTION_SECURITY_SETTINGS),
    IntrusionMeta("user_ca", R.string.intrusion_user_ca, "CRITICAL", "User CA cert", settingsAction = Settings.ACTION_SECURITY_SETTINGS),
    IntrusionMeta("setuid_tmp", R.string.intrusion_setuid_tmp, "CRITICAL", "SUID in /tmp", autoRemediateLabel = "Strip SUID"),
    IntrusionMeta("selinux_restored", R.string.intrusion_selinux_restored, "HIGH", "SELinux Permissive", autoRemediateLabel = "Re-verify"),
    IntrusionMeta("guard_restored", R.string.intrusion_guard_restored, "HIGH", "Firewall rules removed"),
    IntrusionMeta("adb_exposure", R.string.intrusion_adb_exposure, "HIGH", "ADB in Dark/Hardened", autoRemediateLabel = "Disable ADB"),
    IntrusionMeta("adb_keys", R.string.intrusion_adb_keys, "HIGH", "ADB RSA key added"),
    IntrusionMeta("accessibility", R.string.intrusion_accessibility, "HIGH", "Accessibility service", settingsAction = Settings.ACTION_ACCESSIBILITY_SETTINGS),
    IntrusionMeta("notification_listener", R.string.intrusion_notification_listener, "HIGH", "Notif listener", settingsAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
    IntrusionMeta("proxy_hijack", R.string.intrusion_proxy_hijack, "HIGH", "HTTP proxy change", autoRemediateLabel = "Clear Proxy"),
    IntrusionMeta("private_dns", R.string.intrusion_private_dns, "HIGH", "Private DNS change", settingsAction = Settings.ACTION_WIRELESS_SETTINGS),
    IntrusionMeta("net_listener", R.string.intrusion_net_listener, "HIGH", "Open network port"),
    IntrusionMeta("always_on_vpn", R.string.intrusion_always_on_vpn, "HIGH", "Always-on VPN", settingsAction = Settings.ACTION_VPN_SETTINGS),
    IntrusionMeta("new_user", R.string.intrusion_new_user, "HIGH", "New user/profile"),
    IntrusionMeta("unknown_apk_sources", R.string.intrusion_unknown_apk_sources, "HIGH", "Unknown APK grant"),
    IntrusionMeta("input_method", R.string.intrusion_input_method, "INFO", "New keyboard", settingsAction = Settings.ACTION_INPUT_METHOD_SETTINGS),
    IntrusionMeta("boot_integrity", R.string.intrusion_boot_integrity, "INFO", "Boot integrity"),
)

@Composable
private fun SecurityCardHeader(
    icon: ImageVector,
    title: String,
    accent: Color = KaeruTokens.Emerald,
    badge: String? = null,
    badgeAccent: Color = accent,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).asHeading(),
        )
        if (badge != null) StatusPill(badge, badgeAccent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntrusionMonitorCard(
    posture: OsModeStatus,
    busy: Boolean,
    onRunAction: (suspend () -> Root.Result) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSignals by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var historyLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmReset by remember { mutableStateOf(false) }

    val activeMetas = INTRUSION_CATALOG.filter { it.id in posture.intrusionEvents }
    val running = posture.intrusionMonitor == "running"
    val borderAccent = when {
        activeMetas.any { it.severity == "CRITICAL" } -> KaeruTokens.Crimson
        activeMetas.isNotEmpty() -> KaeruTokens.Amber
        running -> KaeruTokens.Emerald
        else -> KaeruTokens.SlateMuted
    }

    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, borderAccent.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(borderAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (activeMetas.isNotEmpty()) Icons.Default.Warning else Icons.Default.Radar,
                        contentDescription = null,
                        tint = borderAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    stringResource(R.string.intrusion_monitor),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    if (running) "ACTIVE" else posture.intrusionMonitor.ifBlank { "OFF" }.uppercase(),
                    if (running) KaeruTokens.Emerald else KaeruTokens.Crimson,
                )
                StatusPill(
                    if (activeMetas.isEmpty()) "0 ALERTS" else "${activeMetas.size} ACTIVE",
                    if (activeMetas.isEmpty()) KaeruTokens.Cyan else borderAccent,
                )
            }
            val status = when (posture.intrusionMonitor) {
                "running" -> R.string.intrusion_monitor_running
                "stopped", "stopping", "restarting" -> R.string.intrusion_monitor_inactive
                else -> R.string.intrusion_monitor_unavailable
            }
            Text(stringResource(status), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // Action row: Scan Now, History, Ack All, Reset Baselines, Watched Signals
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(
                    enabled = !busy,
                    onClick = { onRunAction { KaeruMode.intrusionCheck() } },
                    label = { Text("Scan Now") },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            val r = KaeruMode.intrusionHistory()
                            historyLines = r.out.lines().map { it.trim() }.filter { it.isNotEmpty() }.reversed()
                            showHistory = true
                        }
                    },
                    label = { Text("History (${posture.intrusionHistoryCount})") },
                )
                if (activeMetas.isNotEmpty()) {
                    AssistChip(
                        enabled = !busy,
                        onClick = { onRunAction { KaeruMode.intrusionAck("all") } },
                        label = { Text("Ack All") },
                    )
                }
                AssistChip(
                    enabled = !busy,
                    onClick = { confirmReset = true },
                    label = { Text("Reset Baselines") },
                )
                AssistChip(
                    onClick = { showSignals = !showSignals },
                    label = { Text(if (showSignals) "Hide Signals" else "Signals (${INTRUSION_CATALOG.size})") },
                )
            }

            if (activeMetas.isEmpty() && running) {
                Text(stringResource(R.string.intrusion_no_events), style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Emerald)
            }

            // Active alerts with severity, timestamp, forensic detail, remediation, and Ack
            for (meta in activeMetas) {
                val sevColor = when (meta.severity) {
                    "CRITICAL" -> KaeruTokens.Crimson
                    "HIGH" -> KaeruTokens.Amber
                    else -> KaeruTokens.Cyan
                }
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = sevColor.copy(alpha = 0.10f)),
                    border = BorderStroke(1.dp, sevColor.copy(alpha = 0.45f)),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(meta.severity, sevColor)
                            Text(meta.shortLabel, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            posture.intrusionTimes[meta.id]?.let { ts ->
                                Text(ts, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(stringResource(meta.titleRes), style = MaterialTheme.typography.bodySmall, color = sevColor)
                        posture.intrusionDetails[meta.id]?.let { detail ->
                            Text(detail, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            meta.autoRemediateLabel?.let { remLabel ->
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { onRunAction { KaeruMode.intrusionRemediate(meta.id) } },
                                ) { Text(remLabel) }
                            }
                            meta.settingsAction?.let { act ->
                                OutlinedButton(
                                    onClick = { runCatching { ctx.startActivity(Intent(act)) } },
                                ) { Text("Inspect Settings") }
                            }
                            TextButton(
                                enabled = !busy,
                                onClick = { onRunAction { KaeruMode.intrusionAck(meta.id) } },
                            ) { Text("Ack") }
                        }
                    }
                }
            }

            if (showSignals) {
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    INTRUSION_CATALOG.forEach { m ->
                        val triggered = m.id in posture.intrusionEvents
                        StatusPill(
                            m.shortLabel,
                            if (triggered) KaeruTokens.Crimson else KaeruTokens.SlateMuted,
                        )
                    }
                }
            }
        }
    }

    if (confirmReset) {
        KaeruAlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset intrusion baselines?") },
            text = {
                Text("Re-snapshots all persistent and per-boot baselines (root grants, KSU modules, ADB keys, accessibility, VPN, proxy, DNS, CA certs, users) and clears current alerts. Only do this when you trust the device's current state.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmReset = false
                    onRunAction { KaeruMode.intrusionResetBaselines() }
                }) { Text("Reset Baselines") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("Intrusion Audit History (${historyLines.size})") },
            text = {
                LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (historyLines.isEmpty()) {
                        item { Text("No historical intrusion events logged yet.", style = MaterialTheme.typography.bodySmall) }
                    } else {
                        items(historyLines) { line ->
                            val parts = line.split('|', limit = 4)
                            if (parts.size == 4) {
                                val (ts, sev, sig, msg) = parts
                                val col = when (sev) {
                                    "CRITICAL" -> KaeruTokens.Crimson
                                    "HIGH" -> KaeruTokens.Amber
                                    else -> KaeruTokens.Cyan
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        StatusPill(sev, col)
                                        Text(sig, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                        Text(ts, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(msg, style = MaterialTheme.typography.bodySmall)
                                }
                                HorizontalDivider()
                            } else {
                                Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text("Close") } },
        )
    }
}

private data class OsSecuritySnapshot(
    val rootOk: Boolean = false,
    val takeover: RootTakeoverStatus = RootTakeoverStatus(),
    val suiteRoot: SuiteRootStatus = SuiteRootStatus(),
    val posture: OsModeStatus = OsModeStatus(),
    val bfuHours: Int = 0,
    val usbLockdown: Boolean = false,
    val bfuDaemonRunning: Boolean = false,
    val glyphEnabled: Boolean = true,
    val glyphHw: Boolean = false,
    val vaults: List<String> = emptyList(),
    val compartments: List<CompartmentInfo> = emptyList(),
    val kernelFlags: List<Pair<String, String>> = emptyList(),
    /** RAM expansion as configured for the next boot: MiB of zram writeback, 0 = off, null = unknown. */
    val ramExpansionMib: Long? = null,
    /** Writeback device mmd actually set up this boot (MiB; it may shrink it to keep /data free). */
    val ramExpansionActiveMib: Long = 0,
    // Hardware side button (kaeru-button)
    val buttonRunning: Boolean = false,
    val buttonDevice: String = "",
    val buttonEnabled: Boolean = true,
    val buttonHoldMs: Int = 4000,
    val buttonRapidBurn: Boolean = true,
    val buttonBurnReboot: Boolean = false,
    val buttonShortWhenLocked: Boolean = false,
    // Lock-screen Duress PIN (kaeru-duress)
    val duressConfigured: Boolean = false,
    val duressReboot: Boolean = false,
    val duressShredVaults: Boolean = false,
    val duressFactoryReset: Boolean = true,
    // Tier 2/3 Exploit protections (kaeru-mode exploit-prot)
    val jitDisabled: Boolean = false,
    val dclRestricted: Boolean = false,
    val heapZeroInit: Boolean = false,
    val nativeDebugEnabled: Boolean = true,
    val exploitAppOverrides: List<String> = emptyList(),
    // Network compatibility switches (kaeru-mode net-compat)
    val netcDarkIms: Boolean = true,
    val netcHardenedIms: Boolean = true,
    val imsIfaces: String = "",
    // Privacy & network telemetry controls (folded from FroggerProPrivacy)
    val assistedGpsEnabled: Boolean = false,
    val wifiScanAlwaysEnabled: Boolean = false,
    val bleScanAlwaysEnabled: Boolean = false,
    val captivePortalEnabled: Boolean = true,
    val autoTimeEnabled: Boolean = true,
    val privateDnsMode: String = "opportunistic",
    val privateDnsHost: String = "",
)

private data class CompartmentInfo(val id: String, val name: String, val flags: String, val extra: String)

private object OsSecurityCtl {
    private fun findBin(name: String): String = Root.findTool("B", name)

    suspend fun runTool(name: String, args: String, timeoutSec: Long = 35): Root.Result =
        Root.run("${findBin(name)}sh \"\$B\" $args", timeoutSec)

    suspend fun runBin(name: String, args: String, timeoutSec: Long = 35): Root.Result =
        Root.run("${findBin(name)}\"\$B\" $args", timeoutSec)

    suspend fun setDuressPin(pin: String): Root.Result =
        // PIN on stdin, not in the command line (visible in /proc/<pid>/cmdline while it runs).
        Root.run("${findBin("kaeru-duress")}\"\$B\" set", 20, stdin = pin + "\n")

    suspend fun readSnapshot(ctx: Context): OsSecuritySnapshot = coroutineScope {
        val rootOk = Root.available()
        if (!rootOk) return@coroutineScope OsSecuritySnapshot(rootOk = false)

        val takeoverJob = async { RootTakeover.probe() }
        val suiteRootJob = async { SuiteRootAccess.probe(ctx) }
        val postureJob = async { KaeruMode.readStatus() }
        val bfuJob = async { runTool("kaeru-bfu", "status", 15) }
        val glyphJob = async { runTool("kaeru-glyph", "status", 15) }
        val vaultJob = async { runTool("kaeru-vault", "list", 15) }
        val compJob = async { runTool("kaeru-compartment", "list", 15) }
        val kJob = async {
            Root.run(
                "echo \"kptr=\$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null)\"; " +
                    "echo \"dmesg=\$(cat /proc/sys/kernel/dmesg_restrict 2>/dev/null)\"; " +
                    "echo \"yama=\$(cat /proc/sys/kernel/yama/ptrace_scope 2>/dev/null)\"; " +
                    "echo \"bpf=\$(cat /proc/sys/kernel/unprivileged_bpf_disabled 2>/dev/null)\"; " +
                    "echo \"lockdown_pm=\$(settings get secure lockdown_in_power_menu 2>/dev/null)\"; " +
                    "echo \"landlock=\$([ -d /sys/kernel/security/landlock ] && echo on || echo off)\"",
                15,
            )
        }
        val ramJob = async {
            Root.run(
                "echo \"cfg_en=\$(device_config get mmd_native zram.writeback.enabled)\"; " +
                    "echo \"cfg_size=\$(device_config get mmd_native zram.writeback.device_size)\"; " +
                    "echo \"def_en=\$(getprop mmd.zram.writeback.enabled)\"; " +
                    "echo \"def_size=\$(getprop mmd.zram.writeback.device_size)\"; " +
                    "echo \"active=\$(getprop mmd.status.zram.writeback.device_size)\"; " +
                    // mmd does not always fill its status property: fall back to the real backing device.
                    "bd=\$(cat /sys/block/zram0/backing_dev 2>/dev/null); " +
                    "case \"\$bd\" in /dev/*) echo \"backing=\$(blockdev --getsize64 \$bd 2>/dev/null)\" ;; esac",
                15,
            )
        }
        val btnJob = async { runBin("kaeru-button", "status", 10) }
        val durJob = async { runBin("kaeru-duress", "status", 10) }
        val epJob = async { runTool("kaeru-mode", "exploit-prot status", 10) }
        val epAppsJob = async { runTool("kaeru-mode", "exploit-prot apps", 10) }
        val netcJob = async { runTool("kaeru-mode", "net-compat status", 15) }
        val privJob = async {
            Root.run(
                "echo \"agps=\$(settings get global assisted_gps_enabled 2>/dev/null)\"; " +
                    "echo \"wifi_scan=\$(settings get global wifi_scan_always_enabled 2>/dev/null)\"; " +
                    "echo \"ble_scan=\$(settings get global ble_scan_always_enabled 2>/dev/null)\"; " +
                    "echo \"captive=\$(settings get global captive_portal_mode 2>/dev/null)\"; " +
                    "echo \"auto_time=\$(settings get global auto_time 2>/dev/null)\"; " +
                    "echo \"dns_mode=\$(settings get global private_dns_mode 2>/dev/null)\"; " +
                    "echo \"dns_host=\$(settings get global private_dns_specifier 2>/dev/null)\"",
                10,
            )
        }

        val posture = postureJob.await()
        val bfuKv = parseKv(bfuJob.await().out)
        val glyphKv = parseKv(glyphJob.await().out)
        val vaultRes = vaultJob.await()
        val vaults = if (vaultRes.ok) {
            vaultRes.out.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("No encrypted") && !it.startsWith("[kaeru-vault]") }
        } else emptyList()

        val compRes = compJob.await()
        val comps = compRes.out.lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size >= 3 && p[0].trim().toIntOrNull() != null) CompartmentInfo(p[0].trim(), p[1].trim(), p[2].trim(), p.getOrElse(3) { "" }.trim())
            else null
        }

        val kKv = parseKv(kJob.await().out)
        val kFlags = listOf(
            "SELinux" to posture.selinux,
            "SELinux guard re-enforcements" to if (posture.selinuxReenforced > 0) "${posture.selinuxReenforced} (check selinux-guard.log)" else "0 (clean)",
            "Hardening sysctls" to if (posture.sysctlFailed.isBlank()) "All applied" else "Failed: ${posture.sysctlFailed}",
            "kptr_restrict" to kKv["kptr"].orEmpty().ifBlank { "?" },
            "dmesg_restrict" to kKv["dmesg"].orEmpty().ifBlank { "?" },
            "Yama ptrace_scope" to kKv["yama"].orEmpty().ifBlank { "GKI default" },
            "unprivileged_bpf_disabled" to kKv["bpf"].orEmpty().ifBlank { "?" },
            "Landlock LSM" to kKv["landlock"].orEmpty().let { if (it == "on") "on" else "GKI default (off)" },
            "Power-menu Lockdown" to if (kKv["lockdown_pm"] == "1") "Enabled" else "Off",
        )

        val ramRes = ramJob.await()
        val ramKv = parseKv(ramRes.out)
        fun v(k: String) = ramKv[k].orEmpty().let { if (it == "null") "" else it }
        // AOSP mmd defaults zram.writeback.enabled to false when both device_config and prop are blank.
        val enabled = v("cfg_en").ifBlank { v("def_en") } == "true"
        val sizeBytes = v("cfg_size").ifBlank { v("def_size") }.toLongOrNull() ?: (2L shl 30)
        val ramMib = if (!ramRes.ok) null else if (!enabled) 0L else sizeBytes shr 20

        val btnKv = parseKv(btnJob.await().out)
        val durKv = parseKv(durJob.await().out)
        val epKv = parseKv(epJob.await().out)
        val netcKv = parseKv(netcJob.await().out)
        val epOverrides = epAppsJob.await().out
            .lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val privKv = parseKv(privJob.await().out)
        fun pClean(k: String) = privKv[k].orEmpty().let { if (it == "null") "" else it }

        OsSecuritySnapshot(
            rootOk = true,
            takeover = takeoverJob.await(),
            suiteRoot = suiteRootJob.await(),
            ramExpansionMib = ramMib,
            ramExpansionActiveMib = ((v("active").toLongOrNull() ?: 0L).takeIf { it > 0 }
                ?: v("backing").toLongOrNull() ?: 0L) shr 20,
            posture = posture,
            bfuHours = bfuKv["bfu_hours"]?.toIntOrNull() ?: 0,
            usbLockdown = bfuKv["usb_lockdown"] == "1",
            bfuDaemonRunning = bfuKv["daemon_running"] == "1",
            glyphEnabled = glyphKv["glyph_cues_enabled"] != "0",
            glyphHw = glyphKv["glyph_hw_present"] == "1",
            vaults = vaults,
            compartments = comps,
            kernelFlags = kFlags,
            buttonRunning = btnKv["button_daemon_running"] == "1",
            buttonDevice = listOfNotNull(
                btnKv["button_device"]?.takeIf { it.isNotBlank() && it != "not_found" },
                btnKv["button_device_name"]?.takeIf { it.isNotBlank() && it != "unknown" }?.let { "($it)" },
            ).joinToString(" "),
            buttonEnabled = btnKv["enabled"] != "0",
            buttonHoldMs = btnKv["hold_ms"]?.toIntOrNull() ?: 4000,
            buttonRapidBurn = btnKv["rapid_burn"] != "0",
            buttonBurnReboot = btnKv["burn_reboot"] == "1",
            buttonShortWhenLocked = btnKv["short_when_locked"] == "1",
            duressConfigured = durKv["duress_configured"] == "1",
            duressReboot = durKv["duress_reboot"] == "1",
            duressShredVaults = durKv["duress_shred_vaults"] == "1",
            duressFactoryReset = durKv["duress_factory_reset"] != "0",
            jitDisabled = epKv["jit_disabled"] == "1",
            dclRestricted = epKv["dcl_restricted"] == "1",
            // The tool reports the ROM default when the flag is unset; no answer is not "on".
            heapZeroInit = epKv["heap_zero_init"] == "1",
            nativeDebugEnabled = epKv["native_debug"] != "0",
            exploitAppOverrides = epOverrides,
            netcDarkIms = netcKv["netc_dark_ims"] != "0",
            netcHardenedIms = netcKv["netc_hardened_ims"] != "0",
            imsIfaces = netcKv["ims_ifaces"].orEmpty(),
            assistedGpsEnabled = pClean("agps") == "1",
            wifiScanAlwaysEnabled = pClean("wifi_scan") == "1",
            bleScanAlwaysEnabled = pClean("ble_scan") == "1",
            captivePortalEnabled = pClean("captive") != "0",
            autoTimeEnabled = pClean("auto_time") != "0",
            privateDnsMode = pClean("dns_mode").ifBlank { "opportunistic" },
            privateDnsHost = pClean("dns_host"),
        )
    }

    suspend fun setGlobalSetting(key: String, value: String): Root.Result =
        Root.run("settings put global ${Root.q(key)} ${Root.q(value)}", 15)

    suspend fun setAutoTime(enabled: Boolean): Root.Result {
        val v = if (enabled) "1" else "0"
        return Root.run("settings put global auto_time $v && settings put global auto_time_zone $v", 15)
    }

    suspend fun setPrivateDns(mode: String, host: String = ""): Root.Result =
        if (mode == "hostname" && host.isNotBlank()) {
            Root.run(
                "settings put global private_dns_mode hostname && settings put global private_dns_specifier ${Root.q(host)}",
                15,
            )
        } else {
            Root.run("settings put global private_dns_mode ${Root.q(mode)}", 15)
        }

    /** Off and the sizes offered, in GiB (stock Nothing OS offers the same kind of steps). */
    val RAM_EXPANSION_GIB = listOf(0, 2, 4, 8, 12)

    /**
     * RAM expansion = Android mmd's zram writeback device. The choice is stored as a device_config
     * flag (persist.device_config.mmd_native.*), which mmd reads before the ROM default
     * (mmd.zram.writeback.* in vendor props) and applies at the next boot.
     */
    suspend fun setRamExpansion(gib: Int): Root.Result = if (gib <= 0) {
        Root.run("device_config put mmd_native zram.writeback.enabled false", 20)
    } else {
        val bytes = gib.toLong() shl 30
        Root.run(
            "device_config put mmd_native zram.writeback.enabled true && " +
                "device_config put mmd_native zram.writeback.device_size $bytes && " +
                "echo 'RAM expansion set to $gib GB: reboot to apply.'",
            20,
        )
    }

    private fun parseKv(text: String): Map<String, String> = text.lines().mapNotNull { l ->
        l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() }
    }.toMap()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecuritySettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var snap by remember { mutableStateOf<OsSecuritySnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var confirmBurn by remember { mutableStateOf(false) }
    var confirmWipeUser by remember { mutableStateOf<CompartmentInfo?>(null) }
    var showDuressDialog by remember { mutableStateOf(false) }
    var duressPin1 by remember { mutableStateOf("") }
    var duressPin2 by remember { mutableStateOf("") }
    var duressErr by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            busy = true
            try {
                snap = OsSecurityCtl.readSnapshot(ctx)
            } finally {
                busy = false
            }
        }
    }

    fun runAction(block: suspend () -> Root.Result) {
        scope.launch {
            busy = true
            try {
                val r = block()
                snap = OsSecurityCtl.readSnapshot(ctx)
                val txt = (r.out + "\n" + r.err).trim()
                if (!r.ok) note = txt.ifBlank { "Operation failed (${r.code})" }
                else if (txt.isNotBlank()) note = txt.lines().takeLast(3).joinToString("\n")
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            val headerAccent = snap?.posture?.mode?.accentColor ?: KaeruTokens.Emerald
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(headerAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            snap?.posture?.mode?.vectorIcon() ?: Icons.Default.Shield,
                            contentDescription = null,
                            tint = headerAccent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "RY\u016a KAERUOS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = headerAccent,
                            letterSpacing = 0.9.sp,
                        )
                        Text(stringResource(R.string.security_center),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    snap?.let { st ->
                        StatusPill(st.posture.mode.short, headerAccent)
                    }
                    TextButton(enabled = !busy, onClick = { refresh() }) { Text(stringResource(R.string.refresh)) }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    headerAccent.copy(alpha = 0.55f),
                                    KaeruTokens.BorderSubtle,
                                    Color.Transparent,
                                )
                            )
                        ),
                )
            }
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            val s = snap
            if (s == null) {
                Text(stringResource(R.string.reading_os_security_state), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            if (!s.rootOk) {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        "Grant root to RyuHeart in KernelSU-Next to manage system-wide Ry\u016b KaeruOS security controls.",
                        Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                return@Column
            }

            IntrusionMonitorCard(s.posture, busy = busy, onRunAction = ::runAction)

            // 1. OS Security Posture Hero + Interactive Mode Cards + KPI Telemetry
            val mode = s.posture.mode
            HeroPanel(
                eyebrow = "",
                title = stringResource(R.string.os_security_posture_1_s_2, mode.label),
                body = mode.blurb,
                accent = mode.accentColor,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(mode.accentColor.copy(alpha = 0.16f))
                            .border(1.dp, mode.accentColor.copy(alpha = 0.42f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(mode.vectorIcon(), contentDescription = null, tint = mode.accentColor, modifier = Modifier.size(22.dp))
                    }
                    FlowRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusPill(
                            if (s.posture.selinuxEnforcing) "SELINUX ENFORCING" else "SELINUX ${s.posture.selinux.uppercase()}",
                            if (s.posture.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson,
                        )
                        StatusPill(
                            if (s.usbLockdown) "USB LOCKDOWN" else "USB OPEN",
                            if (s.usbLockdown) KaeruTokens.Cyan else KaeruTokens.Amber,
                        )
                        if (s.duressConfigured) StatusPill("DURESS ARMED", KaeruTokens.Crimson)
                        if (s.buttonRunning) StatusPill("SIDE BTN LIVE", KaeruTokens.Violet)
                    }
                }
                Spacer(Modifier.height(10.dp))
                // 5-up interactive posture mode cards
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in OsMode.values()) {
                        val selected = mode == m
                        val bg by animateColorAsState(
                            if (selected) m.accentColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerLow,
                            label = "secPostureBg",
                        )
                        val borderCol by animateColorAsState(
                            if (selected) m.accentColor.copy(alpha = 0.65f) else KaeruTokens.BorderSubtle,
                            label = "secPostureBorder",
                        )
                        val tileShape = RoundedCornerShape(14.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(tileShape)
                                .background(bg)
                                .border(1.dp, borderCol, tileShape)
                                .clickable(enabled = !busy) { runAction { KaeruMode.setMode(m) } }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(m.accentColor.copy(alpha = if (selected) 0.24f else 0.10f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    m.vectorIcon(),
                                    contentDescription = null,
                                    tint = if (selected) m.accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                m.short,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) m.accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!s.posture.selinuxEnforcing) {
                        Button(enabled = !busy, onClick = { runAction { Blue.setSelinuxEnforcing() } }) {
                            Text(stringResource(R.string.enforce_selinux))
                        }
                    }
                    OutlinedButton(
                        enabled = !busy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = KaeruTokens.Crimson),
                        border = BorderStroke(1.dp, KaeruTokens.Crimson.copy(alpha = 0.5f)),
                        onClick = { confirmBurn = true },
                    ) { Text(stringResource(R.string.burn_panic_lockdown)) }
                }
            }

            // Guard Status MetricTiles (Firewall / Tor / Radios / SELinux)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile(
                    "Firewall",
                    when (s.posture.guard) {
                        "dark_tor" -> "TOR"
                        "lab_airgap" -> "GAP"
                        "hardened" -> "LOCK"
                        else -> "OFF"
                    },
                    when (s.posture.guard) {
                        "dark_tor" -> OsMode.DARK.accentColor
                        "lab_airgap" -> KaeruTokens.Cyan
                        "hardened" -> OsMode.HARDENED.accentColor
                        else -> KaeruTokens.SlateMuted
                    },
                    Icons.Default.Shield,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    "Tor",
                    if (s.posture.torRunning) "ON" else "OFF",
                    if (s.posture.torRunning) OsMode.DARK.accentColor else KaeruTokens.SlateMuted,
                    Icons.Default.VpnLock,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    "Radios",
                    if (s.posture.airplaneOn) "OFF" else if (s.posture.bluetoothOn) "BT" else "ON",
                    if (s.posture.airplaneOn) KaeruTokens.Amber else KaeruTokens.Cyan,
                    Icons.Default.Sensors,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    "SELinux",
                    if (s.posture.selinuxEnforcing) "ENF" else "WARN",
                    if (s.posture.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson,
                    Icons.Default.Lock,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile("BFU", if (s.bfuHours == 0) "OFF" else "${s.bfuHours}h", if (s.bfuHours > 0) KaeruTokens.Cyan else KaeruTokens.SlateMuted, Icons.Default.Timer, modifier = Modifier.weight(1f))
                MetricTile("Vaults", "${s.vaults.size}", KaeruTokens.Violet, Icons.Default.VpnKey, modifier = Modifier.weight(1f))
                MetricTile("Button", if (s.buttonRunning) "LIVE" else "OFF", if (s.buttonRunning) KaeruTokens.Amber else KaeruTokens.SlateMuted, Icons.Default.TouchApp, modifier = Modifier.weight(1f))
                MetricTile("Duress", if (s.duressConfigured) "ARMED" else "OFF", if (s.duressConfigured) KaeruTokens.Crimson else KaeruTokens.SlateMuted, Icons.Default.LockReset, modifier = Modifier.weight(1f))
            }

            // Root Takeover Mode & Dual-Boot Slot Switcher (Ryu Linux)
            RootTakeoverCard(
                status = s.takeover,
                busy = busy,
                onEnable = { withModule -> runAction { RootTakeover.enable(ctx, withModule) } },
                onDisable = { runAction { RootTakeover.disable() } },
                onSwitchSlot = { runAction { RootTakeover.switchSlotAndReboot(s.takeover.activeSlot) } },
            )

            // Kaeru Suite & RyuHeart KernelSU Superuser Activation
            SuiteRootAccessCard(
                status = s.suiteRoot,
                busy = busy,
                onActivateAll = { runAction { SuiteRootAccess.activateAll(ctx) } },
                onRevokeSuite = { runAction { SuiteRootAccess.revokeSuite(ctx) } },
                onToggleApp = { pkg, on -> runAction { SuiteRootAccess.setAppRoot(ctx, pkg, on) } },
            )

            // 2. BFU Auto-Reboot & Lock-Screen USB Lockdown
            KaeruCard(accent = if (s.usbLockdown || s.bfuHours > 0) KaeruTokens.Cyan else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.Timer,
                        stringResource(R.string.physical_idle_defense_kaeru_bfu),
                        KaeruTokens.Cyan,
                        badge = if (s.bfuHours > 0) "${s.bfuHours}H" else if (s.usbLockdown) "USB LOCK" else "OFF",
                        badgeAccent = if (s.usbLockdown || s.bfuHours > 0) KaeruTokens.Cyan else KaeruTokens.SlateMuted,
                    )
                    SettingSwitchRow(
                        title = "Lock-screen USB data lockdown",
                        subtitle = if (s.usbLockdown) "Active — forces charging-only USB while locked" else "Off — USB data stays allowed while locked",
                        checked = s.usbLockdown,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-bfu", "usb-lockdown ${if (on) "on" else "off"}") } },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        "Auto-reboot to BFU (evicts FBE keys from RAM when continuously locked): " +
                            if (s.bfuHours == 0) "Disabled" else "${s.bfuHours}h",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (h in listOf(0, 8, 18, 24, 72)) {
                            FilterChip(
                                selected = s.bfuHours == h,
                                enabled = !busy,
                                onClick = { runAction { OsSecurityCtl.runTool("kaeru-bfu", "set-hours $h") } },
                                label = { Text(if (h == 0) "Off" else "${h}h") },
                            )
                        }
                    }
                }
            }

            // 2b. Hardware Security Side Button (kaeru-button)
            KaeruCard(accent = if (s.buttonRunning) KaeruTokens.Violet else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.TouchApp,
                        "Hardware Security Button (kaeru-button)",
                        KaeruTokens.Violet,
                        badge = if (s.buttonRunning) "LIVE" else "OFF",
                        badgeAccent = if (s.buttonRunning) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                    )
                    Text(
                        if (s.buttonRunning) "Active on ${s.buttonDevice.ifBlank { "gpio-keys" }} • Short: cycle mode • Double: Dark+Tor+Lock • Hold/5×: Panic Burn"
                        else "Daemon not running (${s.buttonDevice.ifBlank { "no keycode 250 device" }})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "Enable side button gestures",
                        subtitle = "Double-press lockdown & panic gestures work even while screen is locked",
                        checked = s.buttonEnabled,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-button", "set enabled ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Allow short-press while locked",
                        subtitle = if (s.buttonShortWhenLocked) "Short-press cycles mode even locked" else "Pocket guard active — short-press requires unlock",
                        checked = s.buttonShortWhenLocked,
                        enabled = !busy && s.buttonEnabled,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-button", "set short-when-locked ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "5× rapid press Hardware Panic",
                        subtitle = "5 rapid presses, even when locked, erase Android and Linux and factory reset the phone (Burn)",
                        checked = s.buttonRapidBurn,
                        enabled = !busy && s.buttonEnabled,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-button", "set rapid-burn ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Reboot to BFU after Hardware Panic",
                        subtitle = "Evicts FBE keys from RAM after burn finishes",
                        checked = s.buttonBurnReboot,
                        enabled = !busy && s.buttonEnabled,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-button", "set burn-reboot ${if (on) "on" else "off"}") } },
                    )
                    Text("Long-hold panic countdown: ${s.buttonHoldMs / 1000}s (release early to cancel)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (ms in listOf(3000, 4000, 5000)) {
                            FilterChip(
                                selected = s.buttonHoldMs == ms,
                                enabled = !busy && s.buttonEnabled,
                                onClick = { runAction { OsSecurityCtl.runBin("kaeru-button", "set hold-ms $ms") } },
                                label = { Text("${ms / 1000}s") },
                            )
                        }
                        AssistChip(
                            enabled = !busy,
                            onClick = { runAction { OsSecurityCtl.runBin("kaeru-button", "test-haptic") } },
                            label = { Text("Test Haptic") },
                        )
                    }
                }
            }

            // 2c. Lock-Screen Duress PIN & Cryptographic Vault Shred (kaeru-duress)
            KaeruCard(accent = if (s.duressConfigured) KaeruTokens.Crimson else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.LockReset,
                        "Lock-Screen Duress PIN (kaeru-duress)",
                        KaeruTokens.Crimson,
                        badge = if (s.duressConfigured) "ARMED" else "NOT SET",
                        badgeAccent = if (s.duressConfigured) KaeruTokens.Crimson else KaeruTokens.SlateMuted,
                    )
                    Text(
                        if (!s.duressConfigured) "Not configured — set a secondary PIN/password distinct from your real unlock PIN."
                        else if (s.duressFactoryReset) "Armed (salted PBKDF2-SHA256). Entering the duress PIN on the lock screen destroys the keys " +
                            "that decrypt Android's storage, overwrites the Linux system and factory resets the phone. Linux will not start until it is flashed again."
                        else "Armed (salted PBKDF2-SHA256). Entering the duress PIN on the lock screen silently deletes Private Space, " +
                            "every Lab and Dark compartment and any other profile, all chroot and proot containers and the Lab workspace, then runs Burn. " +
                            "Your main profile's apps and files are kept."
                        ,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy,
                            onClick = {
                                duressPin1 = ""; duressPin2 = ""; duressErr = null
                                showDuressDialog = true
                            },
                        ) { Text(if (s.duressConfigured) "Change Duress PIN" else "Set Duress PIN") }
                        if (s.duressConfigured) {
                            OutlinedButton(
                                enabled = !busy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                onClick = { runAction { OsSecurityCtl.runBin("kaeru-duress", "clear") } },
                            ) { Text("Clear PIN") }
                        }
                    }
                    SettingSwitchRow(
                        title = "Wipe everything on duress (factory reset)",
                        subtitle = "Destroys the storage keys first, then overwrites Linux, then recovery erases /data. Off: only compartments, containers and vaults are wiped",
                        checked = s.duressFactoryReset,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-duress", "factory-reset ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Reboot to BFU after duress burn",
                        subtitle = "Reboots as soon as the wipe finishes, skipping the rest of Burn; evicts FBE keys from RAM",
                        checked = s.duressReboot,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-duress", "reboot ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Shred vault headers on burn",
                        subtitle = "Overwrites first 16 MiB of every vault image in /data/local/kaeru/vaults/ and deletes it. Best effort: flash storage can keep old copies of what was overwritten",
                        checked = s.duressShredVaults,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runBin("kaeru-duress", "shred-vaults ${if (on) "on" else "off"}") } },
                    )
                }
            }

            // 2d. Exploit Protections (Tier 2 / 3)
            KaeruCard(accent = if (s.jitDisabled || s.dclRestricted || s.heapZeroInit || !s.nativeDebugEnabled) KaeruTokens.Amber else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.BugReport,
                        "Exploit protections",
                        KaeruTokens.Amber,
                        badge = "${listOf(s.jitDisabled, s.dclRestricted, s.heapZeroInit, !s.nativeDebugEnabled).count { it }}/4",
                        badgeAccent = KaeruTokens.Amber,
                    )
                    Text(
                        "For apps started from now on. These switches set flags that Ryū KaeruOS reads; on another ROM they do nothing. Per-app overrides are in Kaeru Privacy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "Disable ART JIT compiler globally",
                        subtitle = "Apps no longer compile code while they run. Some get slower",
                        checked = s.jitDisabled,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-mode", "exploit-prot jit ${if (on) "off" else "on"}") } },
                    )
                    SettingSwitchRow(
                        title = "Ignore precompiled app code",
                        subtitle = "Apps outside the system run without their precompiled code. Does not stop an app from loading its own code. Kaeru, Termux and NetHunter are exempt",
                        checked = s.dclRestricted,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-mode", "exploit-prot dcl ${if (on) "strict" else "normal"}") } },
                    )
                    if (s.jitDisabled && s.dclRestricted) {
                        Text(
                            "With both on, other apps run fully interpreted: expect severe slowdowns, and Android may stop them for using too much CPU.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    SettingSwitchRow(
                        title = "Zero native memory in 32-bit apps",
                        subtitle = "64-bit apps have freed memory zeroed either way",
                        checked = s.heapZeroInit,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-mode", "exploit-prot zero-init ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Lock native debugging",
                        subtitle = "Stops adb shell profilers from attaching to apps that allow profiling. Apps built as debuggable stay debuggable",
                        checked = !s.nativeDebugEnabled,
                        enabled = !busy,
                        onCheckedChange = { locked -> runAction { OsSecurityCtl.runTool("kaeru-mode", "exploit-prot native-debug ${if (locked) "off" else "on"}") } },
                    )
                    if (s.exploitAppOverrides.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Per-app overrides (${s.exploitAppOverrides.size}):", style = MaterialTheme.typography.labelMedium)
                        for (line in s.exploitAppOverrides.take(6)) {
                            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.exploitAppOverrides.size > 6) {
                            Text(
                                "… +${s.exploitAppOverrides.size - 6} more (manage in Kaeru Privacy)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 2d-bis. Network compatibility for OS mode switches (kaeru-mode net-compat)
            KaeruCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.CellTower,
                        "Mode Switch Network Compatibility",
                        KaeruTokens.Cyan,
                        badge = if (s.imsIfaces.isNotBlank()) "IMS UP" else "IDLE",
                        badgeAccent = if (s.imsIfaces.isNotBlank()) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                    )
                    Text(
                        "OS modes keep your Private DNS settings. The carrier exceptions below apply immediately when a firewall guard is active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "Keep carrier calls & SMS in Dark",
                        subtitle = "Allows IPv6 link upkeep and the carrier voice (IMS) network past the Tor kill-switch; all other traffic stays Tor-only",
                        checked = s.netcDarkIms,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-mode", "net-compat dark-ims ${if (on) "on" else "off"}") } },
                    )
                    SettingSwitchRow(
                        title = "Allow incoming calls in Hardened",
                        subtitle = "Accepts inbound traffic on the carrier voice (IMS) network only",
                        checked = s.netcHardenedIms,
                        enabled = !busy,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-mode", "net-compat hardened-ims ${if (on) "on" else "off"}") } },
                    )
                    Text(
                        "Carrier voice network: ${s.imsIfaces.ifBlank { "not connected" }}",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { runAction { OsSecurityCtl.runTool("kaeru-mode", "net-compat refresh") } },
                    ) { Text("Re-apply after the carrier network reconnects") }
                }
            }

            // 2e. Privacy & Network Telemetry (folded from FroggerProPrivacy)
            KaeruCard(accent = KaeruTokens.Emerald) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val privCount = listOf(!s.assistedGpsEnabled, !s.wifiScanAlwaysEnabled, !s.bleScanAlwaysEnabled, !s.captivePortalEnabled, !s.autoTimeEnabled).count { it }
                    SecurityCardHeader(
                        Icons.Default.PrivacyTip,
                        "Privacy & Network Telemetry",
                        KaeruTokens.Emerald,
                        badge = "$privCount/5 ON",
                        badgeAccent = if (privCount >= 3) KaeruTokens.Emerald else KaeruTokens.Amber,
                    )
                    Text(
                        "Direct system privacy toggles for radio scanning, GNSS assistance, captive-portal probing, time sync, and DNS-over-TLS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitchRow(
                        title = "Block network-assisted GPS (AGPS / XTRA)",
                        subtitle = "Stops Qualcomm XTRA almanac downloads; standalone GPS & emergency calls still work",
                        checked = !s.assistedGpsEnabled,
                        enabled = !busy,
                        onCheckedChange = { block -> runAction { OsSecurityCtl.setGlobalSetting("assisted_gps_enabled", if (block) "0" else "1") } },
                    )
                    SettingSwitchRow(
                        title = "Block background Wi-Fi scanning",
                        subtitle = "Prevents apps & services from scanning Wi-Fi while Wi-Fi is off",
                        checked = !s.wifiScanAlwaysEnabled,
                        enabled = !busy,
                        onCheckedChange = { block -> runAction { OsSecurityCtl.setGlobalSetting("wifi_scan_always_enabled", if (block) "0" else "1") } },
                    )
                    SettingSwitchRow(
                        title = "Block background Bluetooth scanning",
                        subtitle = "Prevents BLE beacon scanning while Bluetooth is off",
                        checked = !s.bleScanAlwaysEnabled,
                        enabled = !busy,
                        onCheckedChange = { block -> runAction { OsSecurityCtl.setGlobalSetting("ble_scan_always_enabled", if (block) "0" else "1") } },
                    )
                    SettingSwitchRow(
                        title = "Block captive-portal network probing",
                        subtitle = "Disables automatic connectivity checks (open browser manually on hotel/public Wi-Fi)",
                        checked = !s.captivePortalEnabled,
                        enabled = !busy,
                        onCheckedChange = { block -> runAction { OsSecurityCtl.setGlobalSetting("captive_portal_mode", if (block) "0" else "1") } },
                    )
                    SettingSwitchRow(
                        title = "Disable automatic network time & timezone",
                        subtitle = "Stops periodic NTP and carrier time sync queries (set clock manually)",
                        checked = !s.autoTimeEnabled,
                        enabled = !busy,
                        onCheckedChange = { disable -> runAction { OsSecurityCtl.setAutoTime(!disable) } },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        "Private DNS (DoT): ${s.privateDnsMode}" +
                            if (s.privateDnsMode == "hostname" && s.privateDnsHost.isNotBlank()) " (${s.privateDnsHost})" else "",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val dnsPresets = listOf(
                            Triple("Quad9", "hostname", "dns.quad9.net"),
                            Triple("Mullvad", "hostname", "dns.mullvad.net"),
                            Triple("Cloudflare", "hostname", "1dot1dot1dot1.cloudflare-dns.com"),
                            Triple("Auto", "opportunistic", ""),
                            Triple("Off", "off", ""),
                        )
                        for ((label, mode, host) in dnsPresets) {
                            val selected = s.privateDnsMode == mode && (mode != "hostname" || s.privateDnsHost.equals(host, ignoreCase = true))
                            FilterChip(
                                selected = selected,
                                enabled = !busy,
                                onClick = { runAction { OsSecurityCtl.setPrivateDns(mode, host) } },
                                label = { Text(label) },
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(android.content.Intent("android.intent.action.REVIEW_PERMISSION_USAGE"))
                                }
                            },
                            label = { Text("System Privacy Dashboard") },
                        )
                        AssistChip(
                            onClick = {
                                ctx.packageManager.getLaunchIntentForPackage("org.froggerpro.privacyaudit")?.let {
                                    runCatching { ctx.startActivity(it) }
                                }
                            },
                            label = { Text("Open Kaeru Privacy") },
                        )
                        // The calculator itself never mentions its vault; this is the only way in to set it up.
                        val calculator = remember { KaeruSuite.resolvePackage(ctx, KaeruSuite.PKG_CALCULATOR) }
                        if (calculator != null) AssistChip(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        android.content.Intent().setClassName(calculator, "org.froggerpro.calculator.SetupActivity"),
                                    )
                                }.onFailure {
                                    android.widget.Toast.makeText(ctx, "The vault setup could not be opened", android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                            label = { Text("Hidden vault setup") },
                        )
                    }
                }
            }

            // RAM expansion (zram writeback, like stock Nothing OS's RAM Booster)
            KaeruCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.Memory,
                        stringResource(R.string.ram_expansion_title),
                        KaeruTokens.Violet,
                        badge = if (s.ramExpansionActiveMib > 0) "${(s.ramExpansionActiveMib + 512) / 1024}GB" else "OFF",
                        badgeAccent = if (s.ramExpansionActiveMib > 0) KaeruTokens.Violet else KaeruTokens.SlateMuted,
                    )
                    Text(stringResource(R.string.ram_expansion_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val chosenGib = s.ramExpansionMib?.let { (it + 512) / 1024 }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (g in OsSecurityCtl.RAM_EXPANSION_GIB) {
                            FilterChip(
                                selected = chosenGib == g.toLong(),
                                enabled = !busy,
                                onClick = { runAction { OsSecurityCtl.setRamExpansion(g) } },
                                label = { Text(if (g == 0) stringResource(R.string.ram_expansion_off) else stringResource(R.string.ram_expansion_gb_1_s, g.toString())) },
                            )
                        }
                    }
                    val activeGib = String.format(java.util.Locale.US, "%.1f", s.ramExpansionActiveMib / 1024.0)
                    Text(
                        if (s.ramExpansionActiveMib > 0) stringResource(R.string.ram_expansion_active_1_s, activeGib)
                        else stringResource(R.string.ram_expansion_inactive),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (chosenGib != null && chosenGib != (s.ramExpansionActiveMib + 512) / 1024) {
                        Text(stringResource(R.string.ram_expansion_reboot), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }

            // 3. Qubes-Style Android Compartments
            KaeruCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val myUserId = remember { android.os.Process.myUid() / 100000 }
                    SecurityCardHeader(
                        Icons.Default.Layers,
                        stringResource(R.string.android_compartments_qubes_style),
                        KaeruTokens.Cyan,
                        badge = "${s.compartments.size} USERS",
                        badgeAccent = KaeruTokens.Cyan,
                    )
                    Text(stringResource(R.string.minimal_base_necessity_secondary_users_w),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (myUserId > 0) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                onClick = { runAction { OsSecurityCtl.runTool("kaeru-compartment", "eject") } },
                            ) { Text(stringResource(R.string.eject_to_user_0)) }
                            Button(
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val cur = s.compartments.firstOrNull { it.id == myUserId.toString() }
                                        ?: CompartmentInfo(myUserId.toString(), "Container", "", "")
                                    confirmWipeUser = cur
                                },
                            ) { Text(stringResource(R.string.eject_wipe)) }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            enabled = !busy,
                            onClick = { runAction { OsSecurityCtl.runTool("kaeru-compartment", "create-dark") } },
                            label = { Text(stringResource(R.string.dark_ephemeral)) },
                        )
                        AssistChip(
                            enabled = !busy,
                            onClick = { runAction { OsSecurityCtl.runTool("kaeru-compartment", "create-lab 'Kaeru Lab' 127.0.0.1:8080") } },
                            label = { Text(stringResource(R.string.lab_proxy)) },
                        )
                    }
                    for (c in s.compartments) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.s_1_s_user_2_s, c.name, c.id), fontWeight = FontWeight.Medium)
                                Text(c.extra.ifBlank { "flags ${c.flags}" }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (c.id != "0") {
                                if (c.id != myUserId.toString()) {
                                    TextButton(enabled = !busy, onClick = { runAction { OsSecurityCtl.runTool("kaeru-compartment", "switch ${c.id}") } }) {
                                        Text(stringResource(R.string.switch_label))
                                    }
                                }
                                TextButton(enabled = !busy, onClick = { confirmWipeUser = c }) {
                                    Text(stringResource(R.string.eject_wipe), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            // 4. LUKS2 Encrypted Vaults & Nothing Glyph Hardware Cues
            KaeruCard(accent = if (s.vaults.isNotEmpty()) KaeruTokens.Violet else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecurityCardHeader(
                        Icons.Default.VpnKey,
                        stringResource(R.string.encrypted_vaults_hardware_cues),
                        KaeruTokens.Violet,
                        badge = "${s.vaults.size} VAULTS",
                        badgeAccent = if (s.vaults.isNotEmpty()) KaeruTokens.Violet else KaeruTokens.SlateMuted,
                    )
                    SettingSwitchRow(
                        title = "Nothing Glyph hardware security cues",
                        subtitle = if (s.glyphHw) (if (s.glyphEnabled) "Matrix LEDs pulse on mode changes & burn" else "Disabled") else "Matrix LED sysfs not present",
                        checked = s.glyphEnabled,
                        enabled = !busy && s.glyphHw,
                        onCheckedChange = { on -> runAction { OsSecurityCtl.runTool("kaeru-glyph", if (on) "enable" else "disable") } },
                    )
                    if (s.glyphHw && s.glyphEnabled) {
                        AssistChip(
                            enabled = !busy,
                            onClick = { runAction { OsSecurityCtl.runTool("kaeru-glyph", "cue hardened") } },
                            label = { Text(stringResource(R.string.test_glyph_cue)) },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(stringResource(R.string.luks2_vaults_data_local_kaeru_vaults), style = MaterialTheme.typography.labelMedium)
                    if (s.vaults.isEmpty()) {
                        Text(stringResource(R.string.no_vaults_yet_create_interactively_in_a),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        for (v in s.vaults) Text(v, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled = !busy, onClick = { runAction { OsSecurityCtl.runTool("kaeru-vault", "close-all") } }) {
                            Text(stringResource(R.string.lock_all_open_vaults))
                        }
                    }
                }
            }

            // 5. Kernel & OS Hardening Audit
            KaeruCard(accent = KaeruTokens.Emerald) {
                val failCount = s.kernelFlags.count { (k, v) -> v.startsWith("Failed:") || (k.startsWith("SELinux guard") && !v.startsWith("0")) }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SecurityCardHeader(
                        Icons.Default.VerifiedUser,
                        stringResource(R.string.kernel_runtime_hardening),
                        if (failCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                        badge = if (failCount > 0) "$failCount ALERT" else "VERIFIED",
                        badgeAccent = if (failCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    )
                    Spacer(Modifier.height(4.dp))
                    for ((k, v) in s.kernelFlags) {
                        val isAlert = v.startsWith("Failed:") || (k.startsWith("SELinux guard") && !v.startsWith("0"))
                        KvRow(
                            key = k,
                            value = v,
                            valueColor = if (isAlert) KaeruTokens.Crimson else MaterialTheme.colorScheme.onSurface,
                        )
                        HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    note?.let { msg ->
        AlertDialog(
            onDismissRequest = { note = null },
            confirmButton = { TextButton(onClick = { note = null }) { Text(stringResource(R.string.ok)) } },
            text = { Text(msg) },
        )
    }

    if (confirmBurn) {
        KaeruAlertDialog(
            onDismissRequest = { confirmBurn = false },
            title = { Text(stringResource(R.string.trigger_burn_panic_lockdown)) },
            text = { Text(stringResource(R.string.stops_tor_x11_wipes_ram_overlays_dark_co)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmBurn = false
                        runAction {
                            wipeRyuHeartTraces(ctx)
                            KaeruMode.burn()
                        }
                    },
                ) { Text(stringResource(R.string.burn_now)) }
            },
            dismissButton = { TextButton(onClick = { confirmBurn = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (showDuressDialog) {
        KaeruAlertDialog(
            onDismissRequest = {
                duressPin1 = ""; duressPin2 = ""; duressErr = null
                showDuressDialog = false
            },
            title = { Text("Configure Duress PIN / Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Must be 4–128 characters and different from your real unlock PIN. Entering it on the lock screen immediately triggers Burn.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = duressPin1,
                        onValueChange = { duressPin1 = it; duressErr = null },
                        label = { Text("Duress PIN / Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    OutlinedTextField(
                        value = duressPin2,
                        onValueChange = { duressPin2 = it; duressErr = null },
                        label = { Text("Confirm Duress PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    duressErr?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when {
                            duressPin1.length < 4 -> duressErr = "Minimum 4 characters required."
                            duressPin1.length > 128 -> duressErr = "Maximum 128 characters allowed."
                            duressPin1.any { it == '\n' || it == '\r' } -> duressErr = "Newlines are not allowed."
                            duressPin1 != duressPin2 -> duressErr = "Entries do not match."
                            else -> {
                                val pin = duressPin1
                                duressPin1 = ""; duressPin2 = ""; duressErr = null
                                showDuressDialog = false
                                runAction { OsSecurityCtl.setDuressPin(pin) }
                            }
                        }
                    },
                ) { Text("Save Duress PIN") }
            },
            dismissButton = {
                TextButton(onClick = {
                    duressPin1 = ""; duressPin2 = ""; duressErr = null
                    showDuressDialog = false
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    confirmWipeUser?.let { u ->
        KaeruAlertDialog(
            onDismissRequest = { confirmWipeUser = null },
            title = { Text(stringResource(R.string.eject_wipe_1_s_user_2_s, u.name, u.id)) },
            text = { Text(stringResource(R.string.switches_back_to_user_0_clears_clipboard)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmWipeUser = null
                        val selfUid = android.os.Process.myUid() / 100000
                        val flag = if (u.id == selfUid.toString()) "--detach " else ""
                        runAction { OsSecurityCtl.runTool("kaeru-compartment", "eject-wipe $flag${u.id}") }
                    },
                ) { Text(stringResource(R.string.eject_wipe)) }
            },
            dismissButton = { TextButton(onClick = { confirmWipeUser = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
