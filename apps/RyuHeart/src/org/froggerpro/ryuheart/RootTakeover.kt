// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Root Takeover Mode for standalone RyuHeart on any rooted ARM64 Android device
// (KernelSU / KernelSU-Next / Magisk / APatch): opt-in deployment of Kaeru security postures,
// 23-signal Intrusion Detection, LUKS2 vaults, NetHunter Arsenal & root Linux chroot helpers,
// plus optional boot-persistent KSU/Magisk module and clean 1-tap revert.
package org.froggerpro.ryuheart

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

data class RootTakeoverStatus(
    val rootAvailable: Boolean = false,
    val isKaeruRom: Boolean = false,
    val rootManager: String = "None",
    val takeoverEnabled: Boolean = false,
    val scriptsDeployed: Boolean = false,
    val bootModuleSupported: Boolean = false,
    val bootModuleInstalled: Boolean = false,
    val idsRunning: Boolean = false,
    val activeSlot: String = "",
    val bootctlAvailable: Boolean = false,
    val otherSlotIsLinux: Boolean = false,
)

object RootTakeover {
    private const val MARKER = "/data/local/kaeru/takeover.enabled"
    private const val MOD_DIR = "/data/adb/modules/kaeru_takeover"
    private const val TOOL = "/data/local/kaeru/kaeru-mode"

    suspend fun probe(): RootTakeoverStatus = withContext(Dispatchers.IO) {
        if (!Root.available()) return@withContext RootTakeoverStatus(rootAvailable = false)
        val r = Root.run(
            """
            kaeru_rom=0
            [ "$(getprop ro.kaeru.name 2>/dev/null)" = "RyuKaeruOS" ] || [ -f /system_ext/bin/kaeru-mode ] && kaeru_rom=1
            mgr=su
            if [ -d /data/adb/ksu ] || [ -x /data/adb/ksud ]; then
              mgr=KernelSU
              /data/adb/ksud --version 2>/dev/null | grep -qi next && mgr=KernelSU-Next
            elif [ -d /data/adb/ap ] || [ -x /data/adb/apd ]; then
              mgr=APatch
            elif [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then
              mgr=Magisk
            fi
            echo "kaeru_rom=${'$'}kaeru_rom"
            echo "mgr=${'$'}mgr"
            echo "enabled=$([ -f $MARKER ] && echo 1 || echo 0)"
            echo "scripts=$([ -x /data/local/kaeru/kaeru-mode ] && [ -f /data/local/chroots/ba-common.sh ] && echo 1 || echo 0)"
            echo "mod_sup=$([ -d /data/adb/modules ] && echo 1 || echo 0)"
            echo "mod_inst=$([ -f $MOD_DIR/module.prop ] && echo 1 || echo 0)"
            svc=$(getprop init.svc.kaeru_selinux_guard 2>/dev/null)
            ids=0
            if [ -n "${'$'}svc" ]; then
              [ "${'$'}svc" = running ] && ids=1
            elif [ -f $TOOL ] && sh $TOOL intrusion status 2>/dev/null | grep -qx intrusion_monitor=running; then
              ids=1
            fi
            echo "ids=${'$'}ids"
            echo "slot=$(getprop ro.boot.slot_suffix 2>/dev/null | tr -d '_')"
            boot_ok=0
            if [ -x /system/bin/bootctl ] || [ -x /data/local/kaeru/bootctl ] || [ -x /data/local/tmp/bootctl ]; then
              boot_ok=1
            elif /system/bin/service check android.hardware.boot.IBootControl/default 2>/dev/null | grep -qi "found" && ! /system/bin/service check android.hardware.boot.IBootControl/default 2>/dev/null | grep -qi "not found"; then
              boot_ok=1
            fi
            echo "bootctl=${'$'}boot_ok"
            ota_kind=unknown
            for g in /system_ext/bin/kaeru-ota-guard /system/bin/kaeru-ota-guard /data/local/kaeru/kaeru-ota-guard; do
              if [ -x "${'$'}g" ]; then
                ota_kind=$("${'$'}g" status 2>/dev/null | sed -n 's/^other_slot_kind=//p' | head -n 1)
                break
              fi
            done
            echo "other_slot_kind=${'$'}ota_kind"
            """.trimIndent(),
            15,
        )
        if (!r.ok) return@withContext RootTakeoverStatus(rootAvailable = true)
        val kv = r.out.lines().mapNotNull { l ->
            l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() }
        }.toMap()
        RootTakeoverStatus(
            rootAvailable = true,
            isKaeruRom = kv["kaeru_rom"] == "1",
            rootManager = kv["mgr"].orEmpty().ifBlank { "su" },
            takeoverEnabled = kv["enabled"] == "1",
            scriptsDeployed = kv["scripts"] == "1",
            bootModuleSupported = kv["mod_sup"] == "1",
            bootModuleInstalled = kv["mod_inst"] == "1",
            idsRunning = kv["ids"] == "1",
            activeSlot = kv["slot"].orEmpty(),
            bootctlAvailable = kv["bootctl"] == "1",
            otherSlotIsLinux = kv["other_slot_kind"] == "linux",
        )
    }

    /** Switch active A/B boot slot (e.g. to bare-metal Ryu Linux on the inactive slot) and reboot. */
    suspend fun switchSlotAndReboot(currentSlot: String): Root.Result = withContext(Dispatchers.IO) {
        val norm = currentSlot.trim().lowercase().removePrefix("_")
        val targetIdx = when (norm) {
            "a" -> "1"
            "b" -> "0"
            else -> return@withContext Root.Result(2, "", "Unknown active A/B slot '$currentSlot'")
        }
        Root.run(
            """
            # Vaults first: closing one can be slow, and nothing may stall between the slot change and the reboot.
            for v in /system_ext/bin/kaeru-vault /data/local/kaeru/kaeru-vault; do
                if [ -x "${'$'}v" ]; then
                    "${'$'}v" close-all >/dev/null 2>&1 || true
                    break
                fi
            done
            BC=""
            for c in /system/bin/bootctl /data/local/kaeru/bootctl /data/local/tmp/bootctl; do
                [ -x "${'$'}c" ] && BC="${'$'}c" && break
            done
            if [ -n "${'$'}BC" ]; then
                "${'$'}BC" set-active-boot-slot $targetIdx || exit 1
                got=$("${'$'}BC" get-active-boot-slot 2>/dev/null | tr -d '\r\n ')
                [ "${'$'}got" = "$targetIdx" ] || { echo "bootctl verify failed (active=${'$'}got, wanted=$targetIdx)"; exit 1; }
            else
                out=$(/system/bin/service call android.hardware.boot.IBootControl/default 9 i32 $targetIdx 2>&1)
                echo "${'$'}out"
                echo "${'$'}out" | grep -Eq "Result: Parcel\((00000000|NULL)" || exit 1
            fi
            sync
            svc power reboot
            """.trimIndent(),
            60,
        )
    }

    /** Deploy the Kaeru scripts, start the security monitor, and optionally install the boot module. */
    suspend fun enable(ctx: Context, installBootModule: Boolean): Root.Result = withContext(Dispatchers.IO) {
        val extracted = StandaloneBootstrap.ensureScriptsInstalled(ctx)
        if (!extracted) return@withContext Root.Result(1, "", "Failed to extract bundled Kaeru scripts into /data/local/kaeru")
        Root.run(enableScript(installBootModule), 60).also { if (it.ok) ChrootTools.invalidateCache() }
    }

    /** Return to Ops, stop the monitor, and remove the module and marker. */
    suspend fun disable(): Root.Result = withContext(Dispatchers.IO) {
        Root.run(disableScript(), 60).also { if (it.ok) ChrootTools.invalidateCache() }
    }

    /** Start or stop the security monitor. On our ROM init starts it again at the next restart. */
    suspend fun setMonitor(on: Boolean): Root.Result = withContext(Dispatchers.IO) { Root.run(monitorScript(on), 40) }

    /** Install or remove the module that starts the monitor and restores the security mode at boot. */
    suspend fun setBootModule(on: Boolean): Root.Result = withContext(Dispatchers.IO) {
        Root.run(if (on) MODULE_SCRIPT else "rm -rf $MOD_DIR", 30)
    }

    internal fun monitorScript(on: Boolean): String {
        val action = if (on) "start" else "stop"
        val want = if (on) "running" else "stopped"
        return """
if [ -z "$(getprop init.svc.kaeru_selinux_guard)" ]; then
    sh $TOOL intrusion $action
    exit
fi
setprop ctl.$action kaeru_selinux_guard
n=0
while [ "$(getprop init.svc.kaeru_selinux_guard)" != $want ]; do
    n=$((n + 1))
    [ "${'$'}n" -le 20 ] || { echo "The security monitor did not $action." >&2; exit 1; }
    sleep 0.5
done
"""
    }

    internal fun enableScript(installBootModule: Boolean): String = """
mkdir -p /data/local/kaeru /data/local/chroots && chmod 0700 /data/local/kaeru /data/local/chroots || exit 1
date -u '+enabled=%Y-%m-%dT%H:%M:%SZ' > $MARKER && chmod 0600 $MARKER || exit 1
${if (installBootModule) MODULE_SCRIPT else ""}
# Stopped first, so an update runs the new version.
sh $TOOL intrusion stop && sh $TOOL intrusion start ||
    { echo "The security tools are installed, but the monitor did not start." >&2; exit 1; }
echo "Takeover is on and the security monitor is running."
"""

    internal fun disableScript(): String = """
if [ -f $TOOL ]; then
    sh $TOOL set ops >/dev/null || { echo "Could not go back to Ops mode, so nothing was removed." >&2; exit 1; }
    sh $TOOL intrusion stop || { echo "The security monitor did not stop, so nothing was removed." >&2; exit 1; }
fi
rm -rf $MOD_DIR $MARKER
echo "Takeover is off. Linux environments and vaults are kept."
"""

    // Heredoc ends must start the line, so this text stays unindented.
    private val MODULE_SCRIPT = """
[ -d /data/adb/modules ] || { echo "This root app has no modules folder." >&2; exit 1; }
mkdir -p $MOD_DIR/system/bin && chmod 0755 $MOD_DIR $MOD_DIR/system $MOD_DIR/system/bin || exit 1
cat > $MOD_DIR/module.prop <<'EOF'
id=kaeru_takeover
name=RyuHeart Takeover
version=1.1
versionCode=2
author=ReapinOnline
description=Starts the security monitor and restores the security mode when the phone starts.
EOF
cat > $MOD_DIR/service.sh <<'EOF'
#!/system/bin/sh
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
sleep 5
[ -f $TOOL ] || exit 0
sh $TOOL intrusion start
saved="$(cat /data/local/kaeru/mode 2>/dev/null)"
case "${'$'}saved" in
    ops|dark|hardened|lab|rf) sh $TOOL set "${'$'}saved" >/dev/null 2>&1 ;;
esac
EOF
chmod 0755 $MOD_DIR/service.sh
for t in kaeru-mode kaeru-vault kaeru-compartment; do
    ln -sf /data/local/kaeru/${'$'}t $MOD_DIR/system/bin/${'$'}t || exit 1
done
"""
}

@Composable
private fun TakeoverCheckRow(label: String, detail: String, active: Boolean, activeAccent: Color = KaeruTokens.Emerald) {
    val accent = if (active) activeAccent else KaeruTokens.SlateMuted
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, if (active) activeAccent.copy(alpha = 0.25f) else KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (active) Icons.Default.CheckCircle else Icons.Default.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusPill(if (active) "ON" else "OFF", accent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RootTakeoverCard(
    status: RootTakeoverStatus,
    busy: Boolean,
    onEnable: (installBootModule: Boolean) -> Unit,
    onDisable: () -> Unit,
    onSwitchSlot: (() -> Unit)? = null,
) {
    if (!status.rootAvailable) return
    var installModule by remember(status.bootModuleSupported, status.bootModuleInstalled) {
        mutableStateOf(status.bootModuleInstalled || status.bootModuleSupported)
    }
    var confirmEnable by remember { mutableStateOf(false) }
    var confirmDisable by remember { mutableStateOf(false) }
    var confirmSlotSwitch by remember { mutableStateOf(false) }
    val otherSlot = when (status.activeSlot.lowercase()) {
        "a" -> "B"
        "b" -> "A"
        else -> null
    }

    if (confirmSlotSwitch && otherSlot != null && onSwitchSlot != null) {
        KaeruAlertDialog(
            onDismissRequest = { confirmSlotSwitch = false },
            title = { Text("Reboot to Slot $otherSlot (Ryu Linux)?") },
            text = {
                Text(
                    "Switches the active A/B boot slot from ${status.activeSlot.uppercase()} to $otherSlot via bootctl, closes open LUKS2 vaults and reboots immediately.\n\n" +
                        "Only use this when bare-metal Ryu Linux (or another bootable OS) is flashed to Slot $otherSlot. " +
                        "You can switch back anytime via `sudo qbootctl -s ${status.activeSlot.lowercase()} && sudo reboot` or `fastboot set_active ${status.activeSlot.lowercase()}`."
                )
            },
            confirmButton = {
                Button(onClick = { confirmSlotSwitch = false; onSwitchSlot() }) {
                    Text("Switch to Slot $otherSlot & Reboot")
                }
            },
            dismissButton = { TextButton(onClick = { confirmSlotSwitch = false }) { Text("Cancel") } },
        )
    }

    if (confirmEnable) {
        KaeruAlertDialog(
            onDismissRequest = { confirmEnable = false },
            title = { Text("Enable Root Takeover Mode?") },
            text = {
                Text(
                    "RyuHeart will deploy Kaeru security postures (Ops / Dark+Tor / Hardened / Lab / RF), " +
                        "the 23-signal Intrusion Detection monitor, LUKS2 vaults, NetHunter Arsenal & chroot helpers " +
                        "into /data/local/kaeru/" +
                        (if (installModule && status.bootModuleSupported) " and install a reversible ${status.rootManager} boot module at /data/adb/modules/kaeru_takeover." else ".") +
                        "\n\nYou can revert cleanly at any time with 1 tap.",
                )
            },
            confirmButton = {
                Button(onClick = { confirmEnable = false; onEnable(installModule && status.bootModuleSupported) }) {
                    Text("Enable Takeover")
                }
            },
            dismissButton = { TextButton(onClick = { confirmEnable = false }) { Text("Cancel") } },
        )
    }
    if (confirmDisable) {
        KaeruAlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text("Revert Root Takeover?") },
            text = {
                Text("Resets posture firewall rules to Ops, stops the IDS monitor, and removes /data/adb/modules/kaeru_takeover. Your chroot images and LUKS2 vaults are kept intact.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson),
                    onClick = { confirmDisable = false; onDisable() },
                ) { Text("Revert Takeover") }
            },
            dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text("Cancel") } },
        )
    }

    val accent = when {
        status.isKaeruRom -> KaeruTokens.Emerald
        status.takeoverEnabled -> KaeruTokens.Violet
        else -> KaeruTokens.Amber
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Root Takeover Mode", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
                    Text(
                        when {
                            status.isKaeruRom -> "Native Ryū KaeruOS ROM · full security stack built in"
                            status.takeoverEnabled -> "Active on rooted ${status.rootManager} device"
                            else -> "Stage Kaeru security postures & IDS on ${status.rootManager}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(
                    when {
                        status.isKaeruRom -> "NATIVE ROM"
                        status.takeoverEnabled -> "TAKEOVER ON"
                        else -> "READY"
                    },
                    accent,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TakeoverCheckRow("Root Manager", status.rootManager, status.rootAvailable, KaeruTokens.Cyan)
                TakeoverCheckRow("Kaeru Security CLI", if (status.scriptsDeployed || status.isKaeruRom) "kaeru-mode / vault / compartment ready" else "Scripts not staged yet", status.scriptsDeployed || status.isKaeruRom, KaeruTokens.Emerald)
                TakeoverCheckRow("23-Signal IDS Monitor", if (status.idsRunning) "Background integrity daemon active" else "Daemon idle", status.idsRunning, KaeruTokens.Emerald)
                if (!status.isKaeruRom && status.bootModuleSupported) {
                    TakeoverCheckRow(
                        "Boot Persistence Module",
                        if (status.bootModuleInstalled) "/data/adb/modules/kaeru_takeover installed" else "Available for ${status.rootManager}",
                        status.bootModuleInstalled,
                        KaeruTokens.Violet,
                    )
                }
            }

            if (!status.isKaeruRom) {
                if (status.bootModuleSupported && !status.takeoverEnabled) {
                    SettingSwitchRow(
                        "Install ${status.rootManager} boot persistence module",
                        "Auto-starts 23-signal IDS & restores posture on reboot (/data/adb/modules/kaeru_takeover)",
                        installModule,
                    ) { installModule = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!status.takeoverEnabled) {
                        Button(enabled = !busy, onClick = { confirmEnable = true }) {
                            Text("Enable Root Takeover")
                        }
                    } else {
                        OutlinedButton(enabled = !busy, onClick = { onEnable(installModule && status.bootModuleSupported) }) {
                            Text("Re-sync Scripts")
                        }
                        OutlinedButton(
                            enabled = !busy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = KaeruTokens.Crimson),
                            onClick = { confirmDisable = true },
                        ) {
                            Text("Revert Takeover")
                        }
                    }
                }
            }
            if (otherSlot != null && status.bootctlAvailable && status.otherSlotIsLinux && onSwitchSlot != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Dual-Boot A/B Slot Switcher (Ryu Linux)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                        Text("Active: Slot ${status.activeSlot.uppercase()} · Inactive: Slot $otherSlot", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        border = BorderStroke(1.dp, KaeruTokens.Cyan.copy(alpha = 0.45f)),
                        onClick = { confirmSlotSwitch = true },
                    ) {
                        Text("Boot Slot $otherSlot", style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Cyan)
                    }
                }
            }
        }
    }
}
