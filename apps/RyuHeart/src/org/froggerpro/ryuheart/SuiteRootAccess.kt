// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// One-tap KernelSU / KernelSU-Next superuser activation for RyuHeart and the root-capable
// Kaeru suite apps. Only apps in SUITE_ROOT_CATALOG whose signing certificate matches RyuHeart
// (PackageManager.SIGNATURE_MATCH) can ever be granted su here.
package org.froggerpro.ryuheart

import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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

data class SuiteRootApp(
    val label: String,
    val packageName: String,
    val reason: String,
)

data class SuiteRootEntry(
    val app: SuiteRootApp,
    val uid: Int,
    val allowed: Boolean,
    val signatureOk: Boolean,
    val isSelf: Boolean,
)

data class SuiteRootStatus(
    val ksudAvailable: Boolean = false,
    val entries: List<SuiteRootEntry> = emptyList(),
) {
    val eligible: List<SuiteRootEntry> get() = entries.filter { it.signatureOk }
    val activeCount: Int get() = eligible.count { it.allowed }
    val allActive: Boolean get() = eligible.isNotEmpty() && eligible.all { it.allowed }
    val hasRevocableSuite: Boolean get() = eligible.any { !it.isSelf && it.allowed }
}

object SuiteRootAccess {
    private val SAFE_PKG = Regex("^[a-zA-Z0-9._]+$")
    private val ALLOW_SU_TRUE = Regex("\"allow_su\"\\s*:\\s*true")

    /**
     * Exact allowlist of RyuHeart + Kaeru suite packages that invoke `su`.
     * Apps that do not need root (Camera, QR, Keyboard, OSINT, Launcher, Glyph, eSIM) are excluded.
     */
    val SUITE_ROOT_CATALOG: List<SuiteRootApp> = listOf(
        SuiteRootApp("RyuHeart", "org.froggerpro.ryuheart", "Security center, chroots, vaults, burn"),
        SuiteRootApp("RyuHeart (Standalone)", "org.froggerpro.ryuheart.standalone", "Security center, chroots, vaults"),
        SuiteRootApp("Files", "org.froggerpro.files", "LUKS2 vaults & root explorer"),
        SuiteRootApp("Files (Standalone)", "org.froggerpro.files.standalone", "LUKS2 vaults & root explorer"),
        SuiteRootApp("Dolphy", "org.froggerpro.dolphy", "USB HID & Python plugins"),
        SuiteRootApp("Dolphy (Standalone)", "org.froggerpro.dolphy.standalone", "USB HID & Python plugins"),
        SuiteRootApp("Privacy", "org.froggerpro.privacyaudit", "Firewall, App Ops & sensor blocks"),
        SuiteRootApp("Privacy (Standalone)", "org.froggerpro.privacyaudit.standalone", "Firewall, App Ops & sensor blocks"),
        SuiteRootApp("Assistant", "org.froggerpro.assistant", "Local diagnostics & BlackArch engine"),
        SuiteRootApp("Assistant (Standalone)", "org.froggerpro.assistant.standalone", "Local diagnostics & BlackArch engine"),
        SuiteRootApp("Recon", "org.froggerpro.recon", "ARP/LAN neighbor discovery"),
        SuiteRootApp("Recon (Standalone)", "org.froggerpro.recon.standalone", "ARP/LAN neighbor discovery"),
    )

    private val KNOWN_PACKAGES: Set<String> = SUITE_ROOT_CATALOG.map { it.packageName }.toSet()

    internal fun isKnownSuitePackage(pkg: String): Boolean =
        pkg in KNOWN_PACKAGES && SAFE_PKG.matches(pkg)

    internal fun parseAllowSu(profileJson: String): Boolean =
        ALLOW_SU_TRUE.containsMatchIn(profileJson)

    internal fun buildProfileJson(pkg: String, uid: Int, allow: Boolean): String {
        require(isKnownSuitePackage(pkg)) { "Package not in Kaeru root allowlist: $pkg" }
        require(uid > 0) { "Invalid UID: $uid" }
        return if (allow) {
            """
            {
              "key": "$pkg",
              "uid": $uid,
              "allow_su": true,
              "root": {
                "use_default": true,
                "uid": 0,
                "gid": 0,
                "groups": [0],
                "capabilities": [],
                "selinux_domain": "u:r:ksu:s0",
                "namespace": "inherited",
                "flags": []
              }
            }
            """.trimIndent()
        } else {
            """
            {
              "key": "$pkg",
              "uid": $uid,
              "allow_su": false,
              "non_root": {
                "use_default": true,
                "umount_modules": true
              }
            }
            """.trimIndent()
        }
    }

    private const val FIND_KSUD_SH =
        "find_ksud() {\n" +
            "  if [ -x /data/adb/ksud ]; then\n" +
            "    echo /data/adb/ksud\n" +
            "    return 0\n" +
            "  fi\n" +
            "  mgr=\$(pm path com.rifsxd.ksunext 2>/dev/null | sed -n 's/^package://p' | head -n 1)\n" +
            "  if [ -n \"\$mgr\" ] && [ -f \"\$mgr\" ] && [ ! -L \"\$mgr\" ]; then\n" +
            "    if [ -f /system_ext/etc/froggerpro/KernelSU_Next.apk ]; then\n" +
            "      want=\$(sha256sum /system_ext/etc/froggerpro/KernelSU_Next.apk 2>/dev/null | cut -d' ' -f1)\n" +
            "      have=\$(sha256sum \"\$mgr\" 2>/dev/null | cut -d' ' -f1)\n" +
            "      [ \"\$want\" = \"\$have\" ] || return 1\n" +
            "    fi\n" +
            "    cand=\"\$(dirname \"\$mgr\")/lib/arm64/libksud.so\"\n" +
            "    [ -x \"\$cand\" ] && { echo \"\$cand\"; return 0; }\n" +
            "  fi\n" +
            "  return 1\n" +
            "}\n"

    private data class InstalledCandidate(
        val app: SuiteRootApp,
        val uid: Int,
        val signatureOk: Boolean,
        val isSelf: Boolean,
    )

    @Suppress("DEPRECATION")
    private fun discoverInstalled(ctx: Context): List<InstalledCandidate> {
        val pm = ctx.packageManager
        val selfPkg = ctx.packageName
        return SUITE_ROOT_CATALOG.mapNotNull { app ->
            val info = runCatching { pm.getApplicationInfo(app.packageName, 0) }.getOrNull()
                ?: return@mapNotNull null
            val isSelf = app.packageName == selfPkg
            val sigOk = isSelf || pm.checkSignatures(selfPkg, app.packageName) == PackageManager.SIGNATURE_MATCH
            InstalledCandidate(app = app, uid = info.uid, signatureOk = sigOk, isSelf = isSelf)
        }
    }

    suspend fun probe(ctx: Context): SuiteRootStatus = withContext(Dispatchers.IO) {
        val installed = discoverInstalled(ctx)
        if (installed.isEmpty()) return@withContext SuiteRootStatus()

        val sb = StringBuilder(FIND_KSUD_SH)
        sb.append("KSUD=$(find_ksud) || { echo 'KSUD=0'; exit 0; }\n")
        sb.append("echo 'KSUD=1'\n")
        for (c in installed) {
            if (c.uid <= 0 || !isKnownSuitePackage(c.app.packageName)) continue
            sb.append("out=$(\"\$KSUD\" profile get ${Root.q(c.app.packageName)} --uid ${c.uid} 2>/dev/null)\n")
            sb.append("if printf '%s' \"\$out\" | grep -Eq '\"allow_su\"[[:space:]]*:[[:space:]]*true'; then\n")
            sb.append("  echo 'ALLOW:${c.app.packageName}=1'\n")
            sb.append("else\n")
            sb.append("  echo 'ALLOW:${c.app.packageName}=0'\n")
            sb.append("fi\n")
        }

        val res = Root.run(sb.toString(), timeoutSec = 20)
        if (!res.ok) return@withContext SuiteRootStatus()

        var ksudOk = false
        val allowMap = mutableMapOf<String, Boolean>()
        for (line in res.out.lines()) {
            when {
                line == "KSUD=1" -> ksudOk = true
                line.startsWith("ALLOW:") -> {
                    val rest = line.removePrefix("ALLOW:")
                    val eq = rest.indexOf('=')
                    if (eq > 0) allowMap[rest.substring(0, eq)] = rest.substring(eq + 1) == "1"
                }
            }
        }
        val entries = installed.map { c ->
            SuiteRootEntry(
                app = c.app,
                uid = c.uid,
                allowed = allowMap[c.app.packageName] == true,
                signatureOk = c.signatureOk,
                isSelf = c.isSelf,
            )
        }
        SuiteRootStatus(ksudAvailable = ksudOk, entries = entries)
    }

    private suspend fun applyBatch(targets: List<Triple<SuiteRootApp, Int, Boolean>>): Root.Result {
        if (targets.isEmpty()) return Root.Result(0, "No eligible Kaeru suite apps found.", "")
        val sb = StringBuilder(FIND_KSUD_SH)
        sb.append("KSUD=$(find_ksud) || { echo 'KernelSU ksud not found' >&2; exit 1; }\n")
        sb.append("ok=0; fail=0\n")
        for ((app, uid, allow) in targets) {
            val json = buildProfileJson(app.packageName, uid, allow)
            val tag = if (allow) "Granted" else "Revoked"
            sb.append("if \"\$KSUD\" profile set - <<'KAERU_KSU_EOF'\n")
            sb.append(json).append("\n")
            sb.append("KAERU_KSU_EOF\n")
            sb.append("then ok=$((ok + 1)); echo ${Root.q("$tag su: ${app.label}")}\n")
            sb.append("else fail=$((fail + 1)); echo ${Root.q("Failed: ${app.label}")} >&2\n")
            sb.append("fi\n")
        }
        sb.append("[ \"\$fail\" -eq 0 ]\n")
        return Root.run(sb.toString(), timeoutSec = 30)
    }

    suspend fun setAppRoot(ctx: Context, pkg: String, allow: Boolean): Root.Result = withContext(Dispatchers.IO) {
        if (!isKnownSuitePackage(pkg)) {
            return@withContext Root.Result(1, "", "Package is not in the Kaeru root allowlist: $pkg")
        }
        val target = discoverInstalled(ctx).firstOrNull { it.app.packageName == pkg }
            ?: return@withContext Root.Result(1, "", "Package is not installed: $pkg")
        if (!target.signatureOk) {
            return@withContext Root.Result(1, "", "Refused: ${target.app.label} signature does not match RyuHeart.")
        }
        if (target.isSelf && !allow) {
            return@withContext Root.Result(1, "", "Revoke RyuHeart from KernelSU-Next Manager so Security Center stays reachable.")
        }
        applyBatch(listOf(Triple(target.app, target.uid, allow)))
    }

    suspend fun activateAll(ctx: Context): Root.Result = withContext(Dispatchers.IO) {
        val eligible = discoverInstalled(ctx).filter { it.signatureOk }
        if (eligible.isEmpty()) {
            return@withContext Root.Result(1, "", "No signature-verified Kaeru suite apps installed.")
        }
        val r = applyBatch(eligible.map { Triple(it.app, it.uid, true) })
        if (r.ok) {
            val names = eligible.joinToString(", ") { it.app.label }
            Root.Result(0, "Activated su for all ${eligible.size} apps: $names", r.err)
        } else r
    }

    suspend fun revokeSuite(ctx: Context): Root.Result = withContext(Dispatchers.IO) {
        val revocable = discoverInstalled(ctx).filter { it.signatureOk && !it.isSelf }
        if (revocable.isEmpty()) {
            return@withContext Root.Result(0, "No non-core Kaeru suite apps to revoke.", "")
        }
        val r = applyBatch(revocable.map { Triple(it.app, it.uid, false) })
        if (r.ok) {
            Root.Result(0, "Revoked su for ${revocable.size} Kaeru suite apps (RyuHeart kept active).", r.err)
        } else r
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuiteRootAccessCard(
    status: SuiteRootStatus,
    busy: Boolean,
    onActivateAll: () -> Unit,
    onRevokeSuite: () -> Unit,
    onToggleApp: (String, Boolean) -> Unit,
) {
    if (status.entries.isEmpty()) return
    var confirmActivateAll by remember { mutableStateOf(false) }
    var confirmRevokeSuite by remember { mutableStateOf(false) }

    if (confirmActivateAll) {
        val pending = status.eligible.filter { !it.allowed }
        val listText = (if (pending.isNotEmpty()) pending else status.eligible)
            .joinToString("\n") { "• ${it.app.label} (${it.app.packageName})" }
        KaeruAlertDialog(
            onDismissRequest = { confirmActivateAll = false },
            title = { Text("Activate su for all Kaeru apps & RyuHeart?") },
            text = {
                Text(
                    "Grants KernelSU root access to every signature-verified root-capable Kaeru app and RyuHeart:\n\n" +
                        "$listText\n\n" +
                        "Non-root apps (Camera, QR, Keyboard, OSINT, Launcher, Glyph) are never granted root.",
                )
            },
            confirmButton = {
                Button(onClick = { confirmActivateAll = false; onActivateAll() }) {
                    Text("Activate All")
                }
            },
            dismissButton = { TextButton(onClick = { confirmActivateAll = false }) { Text("Cancel") } },
        )
    }

    if (confirmRevokeSuite) {
        KaeruAlertDialog(
            onDismissRequest = { confirmRevokeSuite = false },
            title = { Text("Revoke Kaeru suite su access?") },
            text = {
                Text(
                    "Revokes KernelSU root from Files, Dolphy, Privacy, Assistant and Recon. " +
                        "RyuHeart stays active so Security Center remains usable.",
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson),
                    onClick = { confirmRevokeSuite = false; onRevokeSuite() },
                ) { Text("Revoke Suite") }
            },
            dismissButton = { TextButton(onClick = { confirmRevokeSuite = false }) { Text("Cancel") } },
        )
    }

    val accent = when {
        !status.ksudAvailable -> KaeruTokens.SlateMuted
        status.allActive -> KaeruTokens.Emerald
        else -> KaeruTokens.Amber
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Kaeru Suite Root (su)",
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                    Text(
                        if (status.ksudAvailable) {
                            "KernelSU-Next superuser profiles for RyuHeart and root-capable Kaeru apps."
                        } else {
                            "KernelSU ksud not detected — manage per-app root in your root manager."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (status.ksudAvailable) {
                    StatusPill(
                        "${status.activeCount}/${status.eligible.size} ACTIVE",
                        if (status.allActive) KaeruTokens.Emerald else KaeruTokens.Amber,
                    )
                }
            }

            if (status.ksudAvailable) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        enabled = !busy && !status.allActive && status.eligible.isNotEmpty(),
                        onClick = { confirmActivateAll = true },
                    ) {
                        Text(if (status.allActive) "All Active" else "Activate All")
                    }
                    if (status.hasRevocableSuite) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { confirmRevokeSuite = true },
                        ) {
                            Text("Revoke Suite", color = KaeruTokens.Crimson)
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                for (entry in status.entries) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(entry.app.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                when {
                                    !entry.signatureOk -> StatusPill("SIG MISMATCH", KaeruTokens.Crimson)
                                    entry.isSelf && entry.allowed -> StatusPill("ACTIVE · SELF", KaeruTokens.Emerald)
                                    entry.allowed -> StatusPill("SU ACTIVE", KaeruTokens.Emerald)
                                    else -> StatusPill("OFF", KaeruTokens.SlateMuted)
                                }
                            }
                            Text(
                                entry.app.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                entry.app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = entry.allowed,
                            enabled = !busy && entry.signatureOk && !(entry.isSelf && entry.allowed),
                            onCheckedChange = { on -> onToggleApp(entry.app.packageName, on) },
                        )
                    }
                }
            }
        }
    }
}
