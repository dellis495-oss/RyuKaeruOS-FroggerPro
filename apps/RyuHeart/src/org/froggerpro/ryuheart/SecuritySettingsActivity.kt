// SPDX-License-Identifier: GPL-3.0-only
// Native Android Settings entry for Ryū KaeruOS Security: dynamically injected into
// Settings -> Security and Settings -> Privacy via com.android.settings.action.IA_SETTINGS.
// Manages OS posture (kaeru-mode), BFU auto-reboot & lock-screen USB lockdown (kaeru-bfu),
// Nothing Glyph hardware cues (kaeru-glyph), LUKS2 vaults (kaeru-vault), Qubes-style Android
// compartments (kaeru-compartment), and kernel hardening audit.
package org.froggerpro.ryuheart

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruWindow
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private data class OsSecuritySnapshot(
    val rootOk: Boolean = false,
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
)

private data class CompartmentInfo(val id: String, val name: String, val flags: String, val extra: String)

private object OsSecurityCtl {
    private fun findBin(name: String): String = Root.findTool("B", name)

    suspend fun runTool(name: String, args: String, timeoutSec: Long = 35): Root.Result =
        Root.run("${findBin(name)}sh \"\$B\" $args", timeoutSec)

    suspend fun readSnapshot(): OsSecuritySnapshot {
        val rootOk = Root.available()
        if (!rootOk) return OsSecuritySnapshot(rootOk = false)
        val posture = KaeruMode.readStatus()

        val bfuRes = runTool("kaeru-bfu", "status", 15)
        val bfuKv = parseKv(bfuRes.out)

        val glyphRes = runTool("kaeru-glyph", "status", 15)
        val glyphKv = parseKv(glyphRes.out)

        val vaultRes = runTool("kaeru-vault", "list", 15)
        val vaults = vaultRes.out.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("No encrypted") && !it.startsWith("[kaeru-vault]") }

        val compRes = runTool("kaeru-compartment", "list", 15)
        val comps = compRes.out.lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size >= 3 && p[0].trim().toIntOrNull() != null) CompartmentInfo(p[0].trim(), p[1].trim(), p[2].trim(), p.getOrElse(3) { "" }.trim())
            else null
        }

        val kRes = Root.run(
            "echo \"kptr=\$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null)\"; " +
                "echo \"dmesg=\$(cat /proc/sys/kernel/dmesg_restrict 2>/dev/null)\"; " +
                "echo \"yama=\$(cat /proc/sys/kernel/yama/ptrace_scope 2>/dev/null)\"; " +
                "echo \"bpf=\$(cat /proc/sys/kernel/unprivileged_bpf_disabled 2>/dev/null)\"; " +
                "echo \"lockdown_pm=\$(settings get secure lockdown_in_power_menu 2>/dev/null)\"; " +
                "echo \"landlock=\$([ -d /sys/kernel/security/landlock ] && echo on || echo off)\"",
            15,
        )
        val kKv = parseKv(kRes.out)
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

        val ramRes = Root.run(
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
        val ramKv = parseKv(ramRes.out)
        fun v(k: String) = ramKv[k].orEmpty().let { if (it == "null") "" else it }
        // AOSP mmd defaults zram.writeback.enabled to false when both device_config and prop are blank.
        val enabled = v("cfg_en").ifBlank { v("def_en") } == "true"
        val sizeBytes = v("cfg_size").ifBlank { v("def_size") }.toLongOrNull() ?: (2L shl 30)
        val ramMib = if (!ramRes.ok) null else if (!enabled) 0L else sizeBytes shr 20

        return OsSecuritySnapshot(
            rootOk = true,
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
        )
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

    fun refresh() {
        scope.launch {
            busy = true
            snap = OsSecurityCtl.readSnapshot()
            busy = false
        }
    }

    fun runAction(block: suspend () -> Root.Result) {
        scope.launch {
            busy = true
            val r = block()
            snap = OsSecurityCtl.readSnapshot()
            busy = false
            val txt = (r.out + "\n" + r.err).trim()
            if (!r.ok) note = txt.ifBlank { "Operation failed (${r.code})" }
            else if (txt.isNotBlank()) note = txt.lines().takeLast(3).joinToString("\n")
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "RY\u016a KAERUOS",
                            fontSize = 10.sp,
                            letterSpacing = 1.6.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        Text(stringResource(R.string.security_center),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    TextButton(enabled = !busy, onClick = { refresh() }) { Text(stringResource(R.string.refresh)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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

            // 1. OS Security Posture
            val mode = s.posture.mode
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, mode.accentColor.copy(alpha = 0.55f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(mode.accentColor))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.os_security_posture_1_s_2, mode.label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(mode.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (m in OsMode.values()) {
                            FilterChip(
                                selected = mode == m,
                                enabled = !busy,
                                onClick = { runAction { KaeruMode.setMode(m) } },
                                label = { Text("${m.tag} ${m.short}") },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!s.posture.selinuxEnforcing) {
                            Button(enabled = !busy, onClick = { runAction { Blue.setSelinuxEnforcing() } }) {
                                Text(stringResource(R.string.enforce_selinux))
                            }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            onClick = { confirmBurn = true },
                        ) { Text(stringResource(R.string.burn_panic_lockdown)) }
                    }
                }
            }

            // 2. BFU Auto-Reboot & Lock-Screen USB Lockdown
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.physical_idle_defense_kaeru_bfu), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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

            // RAM expansion (zram writeback, like stock Nothing OS's RAM Booster)
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.ram_expansion_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val myUserId = remember { android.os.Process.myUid() / 100000 }
                    Text(stringResource(R.string.android_compartments_qubes_style), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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
                                Text(c.extra.ifBlank { "flags ${c.flags}" }, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.encrypted_vaults_hardware_cues), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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
                        for (v in s.vaults) Text(v, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        OutlinedButton(enabled = !busy, onClick = { runAction { OsSecurityCtl.runTool("kaeru-vault", "close-all") } }) {
                            Text(stringResource(R.string.lock_all_open_vaults))
                        }
                    }
                }
            }

            // 5. Kernel & OS Hardening Audit
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.kernel_runtime_hardening), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    for ((k, v) in s.kernelFlags) {
                        val isAlert = v.startsWith("Failed:") || (k.startsWith("SELinux guard") && !v.startsWith("0"))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                v,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        }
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
        AlertDialog(
            onDismissRequest = { confirmBurn = false },
            title = { Text(stringResource(R.string.trigger_burn_panic_lockdown)) },
            text = { Text(stringResource(R.string.stops_tor_x11_wipes_ram_overlays_dark_co)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmBurn = false
                        wipeRyuHeartTraces(ctx)
                        runAction { KaeruMode.burn() }
                    },
                ) { Text(stringResource(R.string.burn_now)) }
            },
            dismissButton = { TextButton(onClick = { confirmBurn = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    confirmWipeUser?.let { u ->
        AlertDialog(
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
