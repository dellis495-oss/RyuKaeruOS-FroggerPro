// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS system-wide OS security postures (Ops, Dark/Ghost, Hardened/Travel, Lab/Sandbox,
// RF Silent) backed by /system_ext/bin/kaeru-mode, plus dedicated Quick UIs for Dark/Anonymity,
// Wireless/RF, Hardware/USB Gadget, and enhanced quick-settings cards for Lab/Network/Web/Cracker.
package org.froggerpro.ryuheart

import org.froggerpro.common.ConsoleChoices

import android.net.ConnectivityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import java.net.Inet4Address
import java.net.NetworkInterface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** System-wide Ryū KaeruOS security postures managed by /system_ext/bin/kaeru-mode. */
enum class OsMode(
    val id: String,
    val tag: String,
    val label: String,
    val short: String,
    val blurb: String,
    val accentHex: Long,
) {
    OPS("ops", "🗡️", "Ops", "OPS", "Standard pentest posture; firewall guards off, chroots ready.", 0xFF3DDC84),
    DARK("dark", "🕶️", "Dark / Ghost", "DARK", "Tor kill-switch, RAM workspace, and ADB, Bluetooth, NFC and Location off.", 0xFFA78BFA),
    HARDENED("hardened", "🛡️", "Hardened", "LOCK", "Travel lockdown: SELinux enforcing, ADB off, inbound firewall.", 0xFF38BDF8),
    LAB("lab", "🧪", "Lab", "LAB", "Sandbox/reversing workspace with optional OS-wide airgap.", 0xFF8AB4F8),
    RF("rf", "📡", "RF Silent", "RF", "Phone radios silent; USB OTG ready for external Wi-Fi & SDR.", 0xFFF59E0B);

    val accentColor get() = Color(accentHex)

    companion object {
        fun fromId(id: String?): OsMode = values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OPS
    }
}

data class OsModeStatus(
    val available: Boolean = false,
    val mode: OsMode = OsMode.OPS,
    val guard: String = "off",
    val selinux: String = "?",
    val torRunning: Boolean = false,
    val fridaServerRunning: Boolean = false,
    val darkTmpMounted: Boolean = false,
    val darkOverlays: List<String> = emptyList(),
    val adbUsb: Boolean = false,
    val adbWifi: Boolean = false,
    val adbTcp: String = "",
    val bluetoothOn: Boolean = false,
    val locationMode: String = "0",
    val airplaneOn: Boolean = false,
    val dnsMode: String = "",
    val dnsHost: String = "",
    val proxy: String = "",
    val vpn: String = "",
    val kptrRestrict: String = "",
    val sysctlFailed: String = "",
    val sysctlNa: String = "",
    val selinuxReenforced: Int = 0,
    val intrusionMonitor: String = "",
    val intrusionEvents: Set<String> = emptySet(),
    /** What each recorded alert found (for example the package that was added), by event id. */
    val intrusionDetails: Map<String, String> = emptyMap(),
    /** Detection timestamp (YYYY-MM-DD HH:MM:SS) per active event id. */
    val intrusionTimes: Map<String, String> = emptyMap(),
    /** Total persisted cross-boot intrusion history entries. */
    val intrusionHistoryCount: Int = 0,
    val ifaces: List<String> = emptyList(),
    val usbUdc: String = "",
    val usbFuncs: String = "",
    val usbSysConfig: String = "",
    /** USB adapter auto-load setting (auto|on|off), whether it is active now, and the last load. */
    val usbAutoload: String = "auto",
    val usbAutoloadActive: Boolean = false,
    val usbAutoloadLast: String = "",
    val usbSerials: List<String> = emptyList(),
) {
    val torGuardActive get() = guard == "dark_tor"
    val airgapActive get() = guard == "lab_airgap"
    val hardenedGuardActive get() = guard == "hardened"
    val selinuxEnforcing get() = selinux.equals("Enforcing", true)
    val adbAnyOn get() = adbUsb || adbWifi || (adbTcp.isNotBlank() && adbTcp != "-1" && adbTcp != "0")
    val externalWifiIfaces get() = ifaces.filter { it.startsWith("wlan") && it != "wlan0" }
}

/** Bridge to /system_ext/bin/kaeru-mode (see [Root.findTool] for the /data/local/kaeru fallback). */
object KaeruMode {
    private val FIND_BIN = Root.findTool("KM", "kaeru-mode")

    suspend fun exec(args: String, timeoutSec: Long = 45): Root.Result =
        Root.run("${FIND_BIN}sh \"\$KM\" $args", timeoutSec)

    fun overlayEnterCmd(c: Chroot): String =
        "${FIND_BIN}exec sh \"\$KM\" dark-overlay-enter ${c.id}"

    /**
     * Mount [c]'s amnesic RAM overlay (zero disk writes, no /mnt/sdcard, noswap tmpfs),
     * expose only the chroot's X11 socket dir inside the overlay's /tmp/.X11-unix, and
     * execute [inner] inside the overlay.
     */
    fun darkOverlayGuiCmd(dir: String, c: Chroot, inner: String): String =
        "${FIND_BIN}CHROOT=${c.id}; . $dir/ba-common.sh; " +
            "sh \"\$KM\" dark-overlay-mount ${c.id} >/dev/null || exit 1; " +
            "ovl=/data/local/kaeru/dark-overlay/${c.id}/merged; " +
            "mkdir -p \"\$ovl/tmp/.X11-unix\" && " +
            "if ! awk -v m=\"\$ovl/tmp/.X11-unix\" '\$2 == m { f=1 } END { exit !f }' /proc/mounts; then " +
            "mount -o bind \"\$BA_MNT/tmp/.X11-unix\" \"\$ovl/tmp/.X11-unix\" || exit 1; fi; " +
            "exec sh \"\$KM\" dark-overlay-enter ${c.id} /bin/sh -c ${Root.q(inner)}"

    suspend fun readStatus(): OsModeStatus {
        val r = exec("status", 25)
        if (!r.ok) return OsModeStatus(available = false)
        val kv = r.out.lines().mapNotNull { l ->
            l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1).trim() }
        }.toMap()
        fun clean(k: String) = kv[k].orEmpty().let { if (it == "null") "" else it }
        return OsModeStatus(
            available = true,
            mode = OsMode.fromId(clean("mode")),
            guard = clean("guard").ifBlank { "off" },
            selinux = clean("selinux").ifBlank { "?" },
            torRunning = clean("tor_running") == "1",
            fridaServerRunning = clean("frida_server_running") == "1",
            darkTmpMounted = clean("dark_tmp") == "1",
            darkOverlays = clean("dark_overlays").split(' ').filter { it.isNotBlank() },
            adbUsb = clean("adb_usb") == "1",
            adbWifi = clean("adb_wifi") == "1",
            adbTcp = clean("adb_tcp"),
            bluetoothOn = clean("bluetooth") == "1",
            locationMode = clean("location").ifBlank { "0" },
            airplaneOn = clean("airplane") == "1",
            dnsMode = clean("dns_mode"),
            dnsHost = clean("dns_host"),
            proxy = clean("proxy").let { if (it == ":0") "" else it },
            vpn = clean("vpn"),
            kptrRestrict = clean("kptr"),
            sysctlFailed = clean("sysctl_failed"),
            sysctlNa = clean("sysctl_na"),
            selinuxReenforced = clean("selinux_reenforced").toIntOrNull() ?: 0,
            intrusionMonitor = clean("intrusion_monitor"),
            intrusionEvents = clean("intrusion_events").split(' ').filter { it.isNotEmpty() }.toSet(),
            intrusionDetails = kv.filterKeys { it.startsWith("intrusion_detail_") }
                .mapKeys { it.key.removePrefix("intrusion_detail_") }
                .mapValues { it.value.take(300) }
                .filterValues { it.isNotBlank() },
            intrusionTimes = kv.filterKeys { it.startsWith("intrusion_time_") }
                .mapKeys { it.key.removePrefix("intrusion_time_") }
                .mapValues { it.value.take(32) }
                .filterValues { it.isNotBlank() },
            intrusionHistoryCount = clean("intrusion_history_count").toIntOrNull() ?: 0,
            ifaces = clean("ifaces").split(' ').filter { it.isNotBlank() },
            usbUdc = clean("usb_udc"),
            usbFuncs = clean("usb_funcs"),
            usbSysConfig = clean("usb_sys_config"),
            usbAutoload = clean("usb_autoload").substringBefore(':').ifBlank { "auto" },
            usbAutoloadActive = clean("usb_autoload").substringAfter(':', "") == "active",
            usbAutoloadLast = clean("usb_autoload_last"),
            usbSerials = clean("usb_serial").split(' ').filter { it.isNotBlank() },
        )
    }

    suspend fun setMode(mode: OsMode, unmountChroots: Boolean = false) =
        exec("set ${mode.id}" + if (unmountChroots) " --unmount-chroots" else "", 60)

    suspend fun torStart(c: Chroot) = exec("tor-start ${c.id}", 45)
    suspend fun torStop() = exec("tor-stop", 20)
    suspend fun torNewnym() = exec("tor-newnym", 20)
    suspend fun torGuard(on: Boolean) = exec("tor-guard ${if (on) "on" else "off"}", 25)
    suspend fun parrotTor(start: Boolean) = exec("parrot-tor ${if (start) "start" else "stop"}", 60)
    suspend fun anonsurfStatus() = exec("anonsurf-status", 15)
    suspend fun airgap(on: Boolean) = exec("airgap ${if (on) "on" else "off"}", 25)
    suspend fun darkOverlayUmount(target: String = "all"): Root.Result {
        if (target != "all" && Chroot.values().none { it.id == target }) return Root.Result(2, "", "unknown chroot '$target'")
        return exec("dark-overlay-umount ${Root.q(target)}", 30)
    }
    suspend fun rfMonitor(iface: String, on: Boolean) = exec("rf-monitor ${Root.q(iface)} ${if (on) "on" else "off"}", 25)
    suspend fun rfMac(iface: String) = exec("rf-mac ${Root.q(iface)}", 25)
    /** USB adapter driver auto-load: "auto" (by posture), "on" or "off". */
    suspend fun usbAutoloadSet(value: String) =
        exec("usb-autoload-set ${if (value in listOf("on", "off")) value else "auto"}", 15)
    suspend fun usbGadget(profile: String, iso: String = "") =
        exec("usb-gadget ${Root.q(profile)}" + if (iso.isNotBlank()) " ${Root.q(iso)}" else "", 25)
    // kaeru-mode finishes a burn even if this times out (it runs it in its own session).
    suspend fun burn() = exec("burn", 180)
    suspend fun intrusionCheck() = exec("intrusion-check", 25)
    suspend fun intrusionAck(event: String = "all") = exec("intrusion-ack ${Root.q(event)}", 15)
    suspend fun intrusionResetBaselines() = exec("intrusion-reset-baselines", 25)
    suspend fun intrusionHistory() = exec("intrusion-history", 15)
    suspend fun intrusionRemediate(event: String) = exec("intrusion-remediate ${Root.q(event)}", 20)

    private val FIND_COMP = Root.findTool("KC", "kaeru-compartment")

    suspend fun ejectContainer() = Root.run("${FIND_COMP}sh \"\$KC\" eject", 15)
    suspend fun ejectAndWipeContainer(userId: Int) =
        Root.run("${FIND_COMP}sh \"\$KC\" eject-wipe --detach $userId", 15)

    /** Create an ephemeral Dark compartment (isolated secondary Android user). */
    suspend fun createDarkContainer(name: String = "Kaeru Dark") =
        Root.run("${FIND_COMP}sh \"\$KC\" create-dark ${Root.q(name)}", 90)

    /** Create an isolated Lab compartment for detonating untrusted apps. */
    suspend fun createLabContainer(name: String = "Kaeru Lab") =
        Root.run("${FIND_COMP}sh \"\$KC\" create-lab ${Root.q(name)}", 90)
}

// ---------------------------------------------------------------- OS Posture Strip (top of Quick tab)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OsPostureCard(model: AppModel) {
    val st = model.osModeStatus.value
    val busy = model.osModeBusy.value
    var confirmBurn by remember { mutableStateOf(false) }
    var confirmEjectWipe by remember { mutableStateOf(false) }
    val myUserId = remember { android.os.Process.myUid() / 100000 }

    if (myUserId > 0) {
        Card(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.isolated_container_active_user_1_s, myUserId),
                    fontSize = 11.sp,
                    letterSpacing = 1.1.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(stringResource(R.string.running_inside_an_isolated_android_compa),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = { model.runKaeruAction("Ejecting to User 0") { KaeruMode.ejectContainer() } },
                    ) { Text(stringResource(R.string.eject_to_user_0)) }
                    Button(
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { confirmEjectWipe = true },
                    ) { Text(stringResource(R.string.eject_wipe)) }
                }
            }
        }
    }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (model.rootOk.value == false) {
        val shizRev = ShizukuBridge.revision.value
        var shiz by remember { mutableStateOf(ShizukuBridge.cachedStatus(ctx)) }
        LaunchedEffect(shizRev) { shiz = ShizukuBridge.statusAsync(ctx) }
        val prootReady = ProotRuntime.hasBinary(ctx)
        val installedCount = Chroot.values().count { model.status[it]?.exists == true }
        Card(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "ROOTLESS STANDALONE MODE",
                            fontSize = 11.sp,
                            letterSpacing = 1.1.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "PRoot Linux ($installedCount ready), Recon, Red Board, Mobile APK tools & USB OTG active without root.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(if (prootReady) "PRoot Ready" else "PRoot Missing", ok = prootReady, warn = !prootReady)
                    StatusPill(
                        when (shiz.state) {
                            ShizukuState.READY -> "Shizuku UID ${shiz.uid}"
                            ShizukuState.NEED_PERMISSION -> "Shizuku: Authorize"
                            ShizukuState.STOPPED -> "Shizuku: Stopped"
                            ShizukuState.NOT_INSTALLED -> "Shizuku: Optional"
                        },
                        ok = shiz.state == ShizukuState.READY,
                    )
                    if (model.darkNoTrace.value) StatusPill("No-Trace", ok = true, accent = OsMode.DARK.accentColor)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { model.tab.value = Tab.CHROOTS }, label = { Text("Chroots") })
                    if (shiz.state == ShizukuState.NEED_PERMISSION) {
                        AssistChip(
                            onClick = { scope.launch(Dispatchers.IO) { ShizukuBridge.requestPermission() } },
                            label = { Text("Authorize Shizuku") },
                        )
                    } else if (shiz.state != ShizukuState.READY) {
                        AssistChip(
                            onClick = { ShizukuBridge.openManager(ctx) },
                            label = { Text(if (shiz.state == ShizukuState.STOPPED) "Open Shizuku" else "Get Shizuku") },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { confirmBurn = true },
                    ) { Text(stringResource(R.string.burn_panic_session)) }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { model.wipeSessionTraces() },
                    ) { Text(stringResource(R.string.wipe_history)) }
                }
            }
        }
        if (confirmBurn) {
            AlertDialog(
                onDismissRequest = { confirmBurn = false },
                title = { Text(stringResource(R.string.burn_dark_session)) },
                text = {
                    Text(
                        "With root: Destroys the keys that decrypt all data, then factory resets the phone: every app, account, photo and file is gone for good. This cannot be undone. " +
                            "Without root: closes all terminal sessions, stops PRoot VNC displays, wipes Red Team engagements, " +
                            "pulled APKs & shared files, PRoot shell histories, clipboard, recent history and target variables."
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = { confirmBurn = false; model.burnDarkSession() },
                    ) { Text(stringResource(R.string.burn_now)) }
                },
                dismissButton = { TextButton(onClick = { confirmBurn = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        return
    }

    val activeMode = st.mode
    val borderCol = activeMode.accentColor.copy(alpha = 0.55f)

    Card(
        Modifier.fillMaxWidth().padding(bottom = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, borderCol),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(activeMode.accentColor))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.os_security_posture_1_s, activeMode.label.uppercase()),
                        fontSize = 11.sp,
                        letterSpacing = 1.1.sp,
                        fontWeight = FontWeight.Bold,
                        color = activeMode.accentColor,
                    )
                    Text(
                        activeMode.blurb,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(enabled = !busy, onClick = { model.refreshOsMode() }) { Text(stringResource(R.string.sync)) }
            }

            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (!st.available && model.rootOk.value == true) {
                Text(stringResource(R.string.kaeru_mode_not_installed_in_system_ext_b),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // One-tap OS mode chips.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in OsMode.values()) {
                    FilterChip(
                        selected = st.mode == m,
                        enabled = !busy,
                        onClick = {
                            val quickRole = when (m) {
                                OsMode.DARK -> Role.DARK
                                OsMode.HARDENED -> Role.BLUE
                                OsMode.RF -> Role.WIRELESS
                                else -> null
                            }
                            model.switchOsMode(m, quickRole = quickRole)
                        },
                        label = { Text("${m.tag} ${m.short}", fontSize = 12.sp) },
                    )
                }
            }

            // Live posture badges.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(
                    "SELinux: ${st.selinux}",
                    ok = st.selinuxEnforcing,
                    warn = !st.selinuxEnforcing && st.selinux != "?",
                )
                StatusPill(
                    "Guard: ${st.guard}",
                    ok = st.guard != "off",
                    warn = st.guard == "off" && (st.mode == OsMode.HARDENED || st.mode == OsMode.DARK),
                    accent = if (st.torGuardActive) OsMode.DARK.accentColor
                    else if (st.airgapActive) OsMode.LAB.accentColor
                    else if (st.hardenedGuardActive) OsMode.HARDENED.accentColor
                    else null,
                )
                if (st.torRunning) StatusPill("Tor ON", ok = true, accent = OsMode.DARK.accentColor)
                if (st.darkTmpMounted) StatusPill("RAM tmpfs", ok = true, accent = OsMode.DARK.accentColor)
                if (st.darkOverlays.isNotEmpty()) StatusPill("RAM Overlay: ${st.darkOverlays.joinToString(",")}", ok = true, accent = OsMode.DARK.accentColor)
                if (model.darkNoTrace.value || st.mode == OsMode.DARK) StatusPill("No-Trace", ok = true, accent = OsMode.DARK.accentColor)
                if (st.adbAnyOn) StatusPill("ADB ON", warn = true)
                if (st.fridaServerRunning) StatusPill("Frida server active", warn = true)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.weight(1f),
                    onClick = { confirmBurn = true },
                ) { Text(stringResource(R.string.burn_panic_session)) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { model.wipeSessionTraces() },
                ) { Text(stringResource(R.string.wipe_history)) }
            }
        }
    }

    if (confirmBurn) {
        AlertDialog(
            onDismissRequest = { confirmBurn = false },
            title = { Text(stringResource(R.string.burn_dark_session)) },
            text = {
                Text(
                    "Destroys the keys that decrypt all data, then factory resets the phone: every app, account, photo and file is gone for good. This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = { confirmBurn = false; model.burnDarkSession() },
                ) { Text(stringResource(R.string.burn_now)) }
            },
            dismissButton = { TextButton(onClick = { confirmBurn = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (confirmEjectWipe && myUserId > 0) {
        AlertDialog(
            onDismissRequest = { confirmEjectWipe = false },
            title = { Text(stringResource(R.string.eject_wipe_container_user_1_s, myUserId)) },
            text = {
                Text(stringResource(R.string.switches_back_to_user_0_stops_tor_ram_ov)
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmEjectWipe = false
                        model.runKaeruAction("Ejecting & wiping container $myUserId") {
                            KaeruMode.ejectAndWipeContainer(myUserId)
                        }
                    },
                ) { Text(stringResource(R.string.eject_wipe)) }
            },
            dismissButton = { TextButton(onClick = { confirmEjectWipe = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    ok: Boolean = false,
    warn: Boolean = false,
    accent: Color? = null,
) {
    val fg = when {
        warn -> MaterialTheme.colorScheme.error
        accent != null -> accent
        ok -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(fg.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = fg, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- Dark / Anonymity role screen

private fun darkWrapped(c: Chroot, t: Blue.Tool, forceTor: Boolean): String {
    val toolCheck = Blue.installCheck(c, t)
    val noHist = "export HISTFILE=/dev/null HISTSIZE=0; "
    val pcPkg = if (c.usesPacman || c.usesApk) "proxychains-ng" else "proxychains4"
    val torWrap = if (!forceTor) t.cmd else {
        "pgrep -x tor >/dev/null || { echo '[!] Tor is not running. Tap Start Tor above first.'; exit 1; }; " +
            "command -v proxychains4 >/dev/null || { printf 'proxychains4 missing. Install %s? [y/N] ' ${Root.q(pcPkg)}; " +
            "read a; case \"\$a\" in y|Y) ${Pkg.install(c, pcPkg)} || exit 1 ;; *) exit 127 ;; esac; }; " +
            "shbin=/bin/sh; [ -x /bin/bash ] && shbin=/bin/bash; proxychains4 -q \"\$shbin\" -c ${Root.q(t.cmd)}"
    }
    return noHist + toolCheck + torWrap
}

/** Tools that talk to Tor's SOCKS port themselves, or never touch the network, skip the proxychains wrap. */
private val DARK_LOCAL_EXES = setOf("exiftool", "mat2", "shred", "gpg", "sha256sum")

private fun darkDirect(t: Blue.Tool) =
    t.gui || t.exe in DARK_LOCAL_EXES || t.cmd.contains("--socks5-hostname") || t.cmd.contains("127.0.0.1 9051")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DarkQuick(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val st = model.osModeStatus.value
    val busy = model.osModeBusy.value
    val noTrace = model.darkNoTrace.value

    LaunchedEffect(model.rootOk.value) {
        if (model.rootOk.value == true) model.refreshOsMode()
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, OsMode.DARK.accentColor.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dark_anonymity_opsec),
                    style = MaterialTheme.typography.labelLarge,
                    color = OsMode.DARK.accentColor,
                    modifier = Modifier.weight(1f),
                )
                if (st.mode != OsMode.DARK) {
                    Button(
                        enabled = !busy,
                        onClick = { model.switchOsMode(OsMode.DARK) },
                    ) { Text(stringResource(R.string.arm_dark_os)) }
                }
            }
            Text(stringResource(R.string.isolates_deep_web_analysis_disables_adb),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AssistChip(
                enabled = !busy,
                onClick = { model.runKaeruAction("Creating Dark container") { KaeruMode.createDarkContainer() } },
                label = { Text(stringResource(R.string.new_dark_container)) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            SettingSwitchRow(
                title = "Tor / VPN Fail-Closed Kill-Switch",
                subtitle = if (st.torGuardActive) "ACTIVE — IPv6 blocked, clearnet egress dropped (Tor UID + VPN only)"
                else "Off — start Tor first, then enable to block all clearnet/IPv6 leaks",
                checked = st.torGuardActive,
                enabled = !busy,
                onCheckedChange = { on -> model.setTorGuard(on) },
            )
            SettingSwitchRow(
                title = "No-Trace Session History",
                subtitle = if (noTrace || st.mode == OsMode.DARK) "Commands skip Recent log and run with HISTFILE=/dev/null"
                else "Normal command logging",
                checked = noTrace || st.mode == OsMode.DARK,
                enabled = st.mode != OsMode.DARK,
                onCheckedChange = { model.setDarkNoTrace(it) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.tor_daemon_circuits_1_s, chroot.label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("Starting Tor (${chroot.label})") { KaeruMode.torStart(chroot) } },
                    label = { Text(if (st.torRunning) "Tor running" else "Start Tor") },
                )
                AssistChip(
                    enabled = !busy && st.torRunning,
                    onClick = { model.runKaeruAction("Rotating Tor circuit") { KaeruMode.torNewnym() } },
                    label = { Text(stringResource(R.string.new_circuit)) },
                )
                AssistChip(
                    enabled = !busy && st.torRunning,
                    onClick = { model.runKaeruAction("Stopping Tor") { KaeruMode.torStop() } },
                    label = { Text(stringResource(R.string.stop_tor)) },
                )
                AssistChip(
                    onClick = {
                        model.run(
                            chroot,
                            "Tor & Leak Check",
                            "export HISTFILE=/dev/null; echo '=== Tor Process ==='; pgrep -ax tor || echo 'Not running'; " +
                                "echo; echo '=== Tor Exit IP ==='; curl -s --max-time 15 --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip || echo 'SOCKS5 9050 unreachable'; " +
                                "echo; echo '=== Active Kill-Switch ==='; iptables -L KAERU_DARK_OUT -n -v 2>/dev/null | head -n 15 || echo 'Kill-switch off'",
                        )
                    },
                    label = { Text(stringResource(R.string.verify_tor_ip)) },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.amnesic_ram_overlay_chroot_zero_disk_wri), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        Sessions.open("DARK-RAM ${chroot.label}", KaeruMode.overlayEnterCmd(chroot))
                        model.tab.value = Tab.TERMINAL
                    },
                ) { Text(stringResource(R.string.open_ram_shell_1_s, chroot.label)) }
                if (st.darkOverlays.isNotEmpty()) {
                    TextButton(
                        enabled = !busy,
                        onClick = { model.runKaeruAction("Wiping RAM overlays") { KaeruMode.darkOverlayUmount("all") } },
                    ) { Text(stringResource(R.string.wipe_overlays)) }
                }
            }
        }
    }

    RoleVarsCard(model, Role.DARK.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    RoleToolList("dark", Role.DARK.tools) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd, ramOverlay = true, requiredExe = t.exe)
        else model.run(chroot, t.title, darkWrapped(chroot, t, forceTor = !darkDirect(t)))
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------- Wireless / RF role screen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WirelessQuick(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val st = model.osModeStatus.value
    val busy = model.osModeBusy.value
    val iface = model.vars["IFACE"].orEmpty().trim().ifBlank { st.externalWifiIfaces.firstOrNull() ?: "wlan1" }

    LaunchedEffect(model.rootOk.value) {
        if (model.rootOk.value == true) model.refreshOsMode()
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, OsMode.RF.accentColor.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wireless_rf_control), style = MaterialTheme.typography.labelLarge, color = OsMode.RF.accentColor, modifier = Modifier.weight(1f))
                if (st.mode != OsMode.RF) {
                    OutlinedButton(enabled = !busy, onClick = { model.switchOsMode(OsMode.RF) }) { Text(stringResource(R.string.rf_silent)) }
                }
            }
            Text(
                "Interfaces: " + if (st.ifaces.isEmpty()) "none detected" else st.ifaces.joinToString(", "),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "USB adapter auto-load: ${st.usbAutoload} (${if (st.usbAutoloadActive) "active" else "inactive in ${st.mode.label}"})" +
                    if (st.usbAutoloadLast.isNotBlank()) "\nLast: ${st.usbAutoloadLast}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in listOf("auto", "on", "off")) {
                    FilterChip(
                        enabled = !busy,
                        selected = st.usbAutoload == v,
                        onClick = { model.runKaeruAction("USB auto-load: $v") { KaeruMode.usbAutoloadSet(v) } },
                        label = { Text(v) },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in st.ifaces.filter { it.startsWith("wlan") }) {
                    FilterChip(
                        selected = iface == i,
                        onClick = { model.setVar("IFACE", i) },
                        label = { Text(i, fontFamily = FontFamily.Monospace) },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("Monitor ON ($iface)") { KaeruMode.rfMonitor(iface, true) } },
                    label = { Text(stringResource(R.string.monitor_on_1_s, iface)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("Monitor OFF ($iface)") { KaeruMode.rfMonitor(iface, false) } },
                    label = { Text(stringResource(R.string.managed_1_s, iface)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("Randomizing MAC ($iface)") { KaeruMode.rfMac(iface) } },
                    label = { Text(stringResource(R.string.random_mac)) },
                )
                AssistChip(
                    onClick = {
                        model.run(chroot, "USB & Wi-Fi adapters", "echo '=== lsusb ==='; lsusb 2>/dev/null; echo; echo '=== iw dev ==='; iw dev 2>/dev/null")
                    },
                    label = { Text(stringResource(R.string.detect_adapters)) },
                )
            }
        }
    }

    RoleVarsCard(model, Role.WIRELESS.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    RoleToolList("rf", Role.WIRELESS.tools) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd)
        else model.run(chroot, t.title, Blue.wrapped(chroot, t))
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------- Hardware / USB Gadget role screen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HardwareQuick(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val st = model.osModeStatus.value
    val busy = model.osModeBusy.value
    val isoPath = model.vars["FILE"].orEmpty().trim()

    LaunchedEffect(model.rootOk.value) {
        if (model.rootOk.value == true) model.refreshOsMode()
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usb_configfs_gadget_otg), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { model.refreshOsMode() }) { Text(stringResource(R.string.refresh)) }
            }
            Text(
                "UDC: ${st.usbUdc.ifBlank { "?" }} · Config: ${st.usbSysConfig.ifBlank { st.usbFuncs.ifBlank { "default" } }}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (st.usbSerials.isNotEmpty()) {
                Text(
                    "USB Serial devices: ${st.usbSerials.joinToString(", ")}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("USB -> Default") { KaeruMode.usbGadget("default") } },
                    label = { Text(stringResource(R.string.default_mtp_adb)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("USB -> RNDIS") { KaeruMode.usbGadget("rndis") } },
                    label = { Text(stringResource(R.string.rndis_ethernet)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("USB -> ECM") { KaeruMode.usbGadget("ecm") } },
                    label = { Text(stringResource(R.string.ecm_ethernet)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = { model.runKaeruAction("USB -> HID") { KaeruMode.usbGadget("hid") } },
                    label = { Text(stringResource(R.string.hid_keyboard)) },
                )
                AssistChip(
                    enabled = !busy,
                    onClick = {
                        if (isoPath.isBlank()) model.message.value = "Set \$FILE to an .iso/.img path first."
                        else model.runKaeruAction("USB -> Mass Storage") { KaeruMode.usbGadget("mass_storage", isoPath) }
                    },
                    label = { Text("Mount \$FILE ISO") },
                )
            }
        }
    }

    RoleVarsCard(model, Role.HARDWARE.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    var speed by rememberSaveable { mutableStateOf(115200) }
    org.froggerpro.common.BaudPicker(speed, true) { speed = it }
    val tools = remember(speed) {
        val rate = speed.takeIf { it in ConsoleChoices.rates } ?: 115200
        Role.HARDWARE.tools.map { tool ->
            if (tool.title == "Serial console (picocom)" || tool.title == "Serial console (screen)")
                tool.copy(desc = tool.desc.replace("115200", rate.toString()),
                    cmd = tool.cmd.replace("115200", rate.toString()))
            else tool
        }
    }
    RoleToolList("hw", tools) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd)
        else model.run(chroot, t.title, Blue.wrapped(chroot, t))
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------- Enhanced quick cards for existing roles

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AirgapQuickCard(model: AppModel, chroot: Chroot) {
    val st = model.osModeStatus.value
    val busy = model.osModeBusy.value
    val perCmdAirgap = model.labAirgap.value

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, OsMode.LAB.accentColor.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sandbox_isolation), style = MaterialTheme.typography.labelLarge, color = OsMode.LAB.accentColor)
            SettingSwitchRow(
                title = "Isolate commands offline (unshare -n)",
                subtitle = if (perCmdAirgap) "Tools run in an empty network namespace (no outbound sockets)" else "Normal chroot network",
                checked = perCmdAirgap,
                onCheckedChange = { model.setLabAirgap(it) },
            )
            SettingSwitchRow(
                title = "OS-Wide Airgap Firewall",
                subtitle = if (st.airgapActive) "ACTIVE — all non-loopback IPv4/IPv6 blocked device-wide" else "Off",
                checked = st.airgapActive,
                enabled = !busy,
                onCheckedChange = { on -> model.setLabOsAirgap(on) },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {
                        model.run(
                            chroot,
                            "Hash & Identify \$FILE",
                            "f=\"\${FILE:?set FILE}\"; ls -lh \"\$f\"; file \"\$f\"; sha256sum \"\$f\"; md5sum \"\$f\"",
                            airgap = perCmdAirgap,
                        )
                    },
                    label = { Text(stringResource(R.string.sha_256_file_info)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkQuickCard(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var subnet by remember { mutableStateOf("") }
    var iface by remember { mutableStateOf("wlan0") }
    var allIfaces by remember { mutableStateOf<List<String>>(emptyList()) }
    val st = model.osModeStatus.value

    fun readLocalNet(): Triple<String, String, List<String>> {
        var foundSub = ""
        var foundIf = "wlan0"
        val entries = mutableListOf<String>()
        runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val lp = cm?.getLinkProperties(cm.activeNetwork)
            val activeIf = lp?.interfaceName.orEmpty()
            for (la in lp?.linkAddresses.orEmpty()) {
                val addr = la.address
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val b = addr.address
                    val p = la.prefixLength.coerceIn(0, 32)
                    val mask = if (p == 0) 0 else (-1 shl (32 - p))
                    val ipInt = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                        ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
                    val net = ipInt and mask
                    val netStr = "${(net ushr 24) and 0xFF}.${(net ushr 16) and 0xFF}.${(net ushr 8) and 0xFF}.${net and 0xFF}/$p"
                    if (foundSub.isBlank()) {
                        foundSub = netStr
                        if (activeIf.isNotBlank()) foundIf = activeIf
                    }
                }
            }
        }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address
                    if (a is Inet4Address) {
                        entries += "${ni.name}: ${a.hostAddress}/${ia.networkPrefixLength}"
                        if (foundSub.isBlank() && !a.isLoopbackAddress && ni.name.startsWith("wlan")) {
                            val b = a.address
                            val p = ia.networkPrefixLength.toInt().coerceIn(0, 32)
                            val mask = if (p == 0) 0 else (-1 shl (32 - p))
                            val ipInt = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
                            val net = ipInt and mask
                            foundSub = "${(net ushr 24) and 0xFF}.${(net ushr 16) and 0xFF}.${(net ushr 8) and 0xFF}.${net and 0xFF}/$p"
                            foundIf = ni.name
                        }
                    }
                }
            }
        }
        return Triple(foundSub, foundIf, entries.distinct())
    }

    LaunchedEffect(model.rootOk.value) {
        val (s, i, list) = readLocalNet()
        if (s.isNotBlank()) { subnet = s; iface = i }
        allIfaces = list
        if (subnet.isBlank() && model.rootOk.value == true) {
            val r = Root.run("ip -4 -o route show scope link 2>/dev/null | grep -E 'wlan|usb|rndis|eth' | head -n 1 | awk '{print \$1 \"|\" \$3}'", 10)
            val parts = r.out.trim().split('|')
            if (parts.size == 2 && parts[0].isNotBlank()) {
                subnet = parts[0]
                iface = parts[1]
            }
        }
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.local_network_context), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                if (subnet.isNotBlank()) "Detected local subnet: $subnet on $iface"
                else "Interfaces: ${(allIfaces.ifEmpty { st.ifaces }).joinToString(", ").ifBlank { "none" }}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (subnet.isNotBlank()) {
                    AssistChip(
                        onClick = {
                            model.setVar("TARGET", subnet)
                            model.setVar("IFACE", iface)
                            model.message.value = "Set \$TARGET=$subnet and \$IFACE=$iface."
                        },
                        label = { Text("Use $subnet as \$TARGET") },
                    )
                }
                AssistChip(
                    onClick = {
                        scope.launch {
                            val (_, _, nativeList) = readLocalNet()
                            if (nativeList.isNotEmpty()) {
                                model.message.value = nativeList.joinToString("\n")
                            } else {
                                val r = Root.runReadOnly("ip -4 -o addr show 2>/dev/null | awk '{print \$2 \": \" \$4}'", 10)
                                model.message.value = r.out.trim().ifBlank { "No IPv4 addresses." }
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.show_all_ips)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrackerQuickCard(model: AppModel) {
    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.quick_wordlists), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, path) in listOf(
                    "rockyou.txt" to "/usr/share/wordlists/rockyou.txt",
                    "SecLists common" to "/usr/share/seclists/Passwords/Common-Credentials/10-million-password-list-top-10000.txt",
                    "dirb common" to "/usr/share/wordlists/dirb/common.txt",
                )) {
                    AssistChip(
                        onClick = {
                            model.setVar("WORDLIST", path)
                            model.message.value = "Set \$WORDLIST=$path"
                        },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
fun WebRoutingQuickCard(model: AppModel) {
    val useTor = model.webTor.value
    val saveOut = model.webSaveOutput.value
    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.engagement_routing_output), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SettingSwitchRow(
                title = "Route via Tor (proxychains4)",
                subtitle = if (useTor) "Commands run through proxychains4 -q" else "Direct connection",
                checked = useTor,
                onCheckedChange = { model.setWebTor(it) },
            )
            SettingSwitchRow(
                title = "Save output to \$WORKSPACE",
                subtitle = if (saveOut) "Tee output into \$WORKSPACE (or Download)" else "Terminal display only",
                checked = saveOut,
                onCheckedChange = { model.setWebSaveOutput(it) },
            )
        }
    }
}

/**
 * Lab board container control: spin up an isolated kaeru-compartment Lab user (a "container")
 * for detonating untrusted apps, mirroring Dark's compartment usage. Switch/wipe live in the
 * Security settings compartment manager.
 */
@Composable
fun LabContainerCard(model: AppModel) {
    val busy = model.osModeBusy.value
    LaunchedEffect(model.rootOk.value) {
        if (model.rootOk.value == true) model.refreshOsMode()
    }
    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, OsMode.LAB.accentColor.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.lab_container_title),
                style = MaterialTheme.typography.labelLarge,
                color = OsMode.LAB.accentColor,
            )
            Text(stringResource(R.string.lab_container_blurb),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                enabled = !busy && model.rootOk.value == true,
                onClick = { model.runKaeruAction("Creating Lab container") { KaeruMode.createLabContainer() } },
            ) { Text(stringResource(R.string.lab_create_container)) }
            Text(stringResource(R.string.lab_manage_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
