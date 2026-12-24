// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Root Takeover Mode for standalone RyuHeart on any rooted ARM64 Android device
// (KernelSU / KernelSU-Next / Magisk / APatch): opt-in deployment of Kaeru security postures,
// 23-signal Intrusion Detection, LUKS2 vaults, NetHunter Arsenal & root Linux chroot helpers,
// plus optional boot-persistent KSU/Magisk module and clean 1-tap revert.
package org.froggerpro.ryuheart

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
            echo "ids=$([ -f /data/local/kaeru/intrusion.pid ] && kill -0 "$(cat /data/local/kaeru/intrusion.pid 2>/dev/null)" 2>/dev/null && echo 1 || echo 0)"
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

    /** Deploy Kaeru scripts, initialize 23-signal IDS, and optionally install boot-persistent KSU/Magisk module. */
    suspend fun enable(ctx: Context, installBootModule: Boolean): Root.Result = withContext(Dispatchers.IO) {
        val extracted = StandaloneBootstrap.ensureScriptsInstalled(ctx)
        if (!extracted) return@withContext Root.Result(1, "", "Failed to extract bundled Kaeru scripts into /data/local/kaeru")

        val moduleCmd = if (installBootModule) {
            """
            if [ -d /data/adb/modules ]; then
                mkdir -p $MOD_DIR/system/bin && chmod 0755 $MOD_DIR $MOD_DIR/system $MOD_DIR/system/bin
                cat > $MOD_DIR/module.prop <<'EOF'
id=kaeru_takeover
name=RyuHeart Root Takeover (Kaeru Security)
version=1.0
versionCode=1
author=ReapinOnline
description=Persistent Kaeru security postures, 23-signal IDS monitor, LUKS2 vaults & chroot CLI helpers.
EOF
                cat > $MOD_DIR/service.sh <<'EOF'
#!/system/bin/sh
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
sleep 5
[ -x /data/local/kaeru/kaeru-mode ] || exit 0
sh /data/local/kaeru/kaeru-mode intrusion start >/dev/null 2>&1 || true
if [ -s /data/local/kaeru/mode ]; then
    saved="$(cat /data/local/kaeru/mode 2>/dev/null)"
    case "${'$'}saved" in
        ops|dark|hardened|lab|rf) sh /data/local/kaeru/kaeru-mode set "${'$'}saved" >/dev/null 2>&1 || true ;;
    esac
fi
EOF
                chmod 0755 $MOD_DIR/service.sh
                ln -sf /data/local/kaeru/kaeru-mode $MOD_DIR/system/bin/kaeru-mode
                ln -sf /data/local/kaeru/kaeru-vault $MOD_DIR/system/bin/kaeru-vault
                ln -sf /data/local/kaeru/kaeru-compartment $MOD_DIR/system/bin/kaeru-compartment
            fi
            """.trimIndent()
        } else {
            ""
        }

        val cmd = """
            mkdir -p /data/local/kaeru /data/local/chroots && chmod 0700 /data/local/kaeru /data/local/chroots
            date -u '+enabled=%Y-%m-%dT%H:%M:%SZ' > $MARKER
            chmod 0600 $MARKER
            sh /data/local/kaeru/kaeru-mode intrusion start >/dev/null 2>&1 || true
            $moduleCmd
            echo "Root Takeover Mode enabled (/data/local/kaeru + 23-signal IDS active)"
        """.trimIndent()
        val res = Root.run(cmd, 45)
        if (res.ok) ChrootTools.invalidateCache()
        res
    }

    /** Cleanly disable Takeover Mode: return firewall posture to ops, stop IDS, remove module & marker. */
    suspend fun disable(): Root.Result = withContext(Dispatchers.IO) {
        val cmd = """
            if [ -x /data/local/kaeru/kaeru-mode ]; then
                sh /data/local/kaeru/kaeru-mode set ops >/dev/null 2>&1 || true
                sh /data/local/kaeru/kaeru-mode intrusion stop >/dev/null 2>&1 || true
            fi
            rm -rf $MOD_DIR $MARKER
            echo "Root Takeover Mode reverted cleanly (chroots & vaults preserved)"
        """.trimIndent()
        val res = Root.run(cmd, 30)
        if (res.ok) ChrootTools.invalidateCache()
        res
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Root Takeover Mode", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
                    Text(
                        when {
                            status.isKaeruRom -> "Native Ryū KaeruOS ROM detected · full security stack built in"
                            status.takeoverEnabled -> "Active on rooted ${status.rootManager} device · full Kaeru security & chroot engine unlocked"
                            else -> "Bring Ryū KaeruOS security postures, 23-signal IDS, LUKS2 vaults & NetHunter Arsenal to this rooted ${status.rootManager} device"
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

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill("Root: ${status.rootManager}", KaeruTokens.Cyan)
                StatusPill(if (status.scriptsDeployed || status.isKaeruRom) "Kaeru CLI OK" else "CLI Not Staged", if (status.scriptsDeployed || status.isKaeruRom) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                StatusPill(if (status.idsRunning) "23-Signal IDS ON" else "IDS Idle", if (status.idsRunning) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                if (!status.isKaeruRom && status.bootModuleSupported) {
                    StatusPill(
                        if (status.bootModuleInstalled) "Boot Module Installed" else "Boot Module Available",
                        if (status.bootModuleInstalled) KaeruTokens.Violet else KaeruTokens.SlateMuted,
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
                        OutlinedButton(enabled = !busy, onClick = { confirmDisable = true }) {
                            Text("Revert Takeover", color = KaeruTokens.Crimson)
                        }
                    }
                }
            }
            if (otherSlot != null && status.bootctlAvailable && status.otherSlotIsLinux && onSwitchSlot != null) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Dual-Boot A/B Slot Switcher (Ryu Linux)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = KaeruTokens.Cyan)
                        Text("Active: Slot ${status.activeSlot.uppercase()} · Inactive: Slot $otherSlot", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(enabled = !busy, onClick = { confirmSlotSwitch = true }) {
                        Text("Boot Slot $otherSlot", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
