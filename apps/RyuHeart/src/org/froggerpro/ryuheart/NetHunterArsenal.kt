// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native NetHunter Interior inside RyuHeart:
// 1. Chroot Services Manager (SSH, PostgreSQL/MSF, Tor, Apache2, Nginx, DNSMasq, HostAPD, BeEF)
// 2. USB Arsenal (ConfigFS gadget profiles) + DuckHunter DuckyScript -> /dev/hidg0 compiler
// 3. MAC Changer (Random / Vendor OUI / Custom / Restore) + Monitor Mode deck
// 4. Offline SearchSploit explorer + NetHunter MITM/Wifite/MSF launchers + Chroot backup
package org.froggerpro.ryuheart

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import java.security.SecureRandom
import java.util.Locale

data class ChrootServiceSpec(
    val id: String,
    val label: String,
    val description: String,
    /** Program name as a regular expression, matched only at the start of a command line. */
    val program: String,
    val serviceName: String,
    /** Starts the program itself where the environment has no service manager (BlackArch). */
    val direct: String,
) {
    /**
     * Anchored on purpose: `pgrep -f sshd` also matches the shell that runs the check, because its
     * own command line contains the word, so every service looked "Live".
     */
    val pgrepPattern: String get() = "^([^ ]*/)?($program)([: ]|$)"
}

data class NetIfaceInfo(
    val name: String,
    val mac: String,
    val state: String,
    val isWireless: Boolean,
)

data class SearchSploitHit(
    val title: String,
    val path: String,
)

data class DuckyAction(
    val modifier: Int = 0,
    val keycode: Int = 0,
    val delayMs: Int = 0,
)

/** Pure helpers for NetHunter Arsenal: DuckyScript HID compiler, MAC OUI generator, SearchSploit parser. */
object NetHunterCore {
    val SERVICES: List<ChrootServiceSpec> = listOf(
        ChrootServiceSpec("ssh", "OpenSSH Server", "Remote shell into chroot (:22)", "sshd", "ssh", "mkdir -p /run/sshd && ssh-keygen -A >/dev/null && \"\$(command -v sshd)\""),
        ChrootServiceSpec("postgresql", "PostgreSQL (MSF DB)", "Database backend for Metasploit", "postgres", "postgresql", "mkdir -p /run/postgresql && chown postgres: /run/postgresql && su postgres -s /bin/sh -c 'pg_ctl -D /var/lib/postgres/data -l /tmp/postgres.log start'"),
        ChrootServiceSpec("tor", "Tor Daemon", "Local SOCKS5 proxy (:9050)", "tor", "tor", "tor --RunAsDaemon 1"),
        ChrootServiceSpec("apache2", "Apache2 Web Server", "HTTP payload / staging host", "apache2|httpd", "apache2", "apachectl start"),
        ChrootServiceSpec("nginx", "Nginx Web Server", "Lightweight reverse proxy / web host", "nginx", "nginx", "nginx"),
        ChrootServiceSpec("dnsmasq", "DNSMasq", "DHCP / DNS server for Evil-AP / USB-NIC", "dnsmasq", "dnsmasq", "dnsmasq"),
        ChrootServiceSpec("hostapd", "HostAPD", "Software Wi-Fi access point daemon", "hostapd", "hostapd", "hostapd -B /etc/hostapd/hostapd.conf"),
        ChrootServiceSpec("beef-xss", "BeEF-XSS", "Browser Exploitation Framework (:3000)", "ruby[0-9.]* ([^ ]*/)?beef", "beef-xss", "echo 'BeEF needs the Kali environment' >&2; false"),
    )

    /** Prints `id=1` or `id=0` for every service. */
    fun serviceCheckScript(): String = SERVICES.joinToString("\n") { svc ->
        "pgrep -f '${svc.pgrepPattern}' >/dev/null 2>&1 && echo '${svc.id}=1' || echo '${svc.id}=0'"
    }

    /** Starts or stops [svc] with whatever the environment has: service, OpenRC, or the program itself. */
    fun serviceCommand(svc: ChrootServiceSpec, start: Boolean): String {
        val act = if (start) "start" else "stop"
        // Alpine calls the SSH service sshd.
        val rc = if (svc.id == "ssh") "sshd" else svc.serviceName
        return "if command -v service >/dev/null 2>&1; then service ${svc.serviceName} $act; " +
            "elif command -v rc-service >/dev/null 2>&1; then rc-service $rc $act; " +
            "else " + (if (start) svc.direct else "pkill -f '${svc.pgrepPattern}'") + "; fi"
    }

    val VENDOR_OUIS: List<Pair<String, String>> = listOf(
        "Apple" to "F0:18:98",
        "Intel" to "3C:F0:11",
        "Samsung" to "A0:CC:2B",
        "Dell" to "D4:BE:D9",
        "Raspberry Pi" to "B8:27:EB",
        "Cisco" to "00:1B:54",
    )

    val SAMPLE_DUCKY_SCRIPTS: List<Pair<String, String>> = listOf(
        "Linux Host Info" to """
            REM Gather basic Linux host identity in an open terminal
            DELAY 500
            STRINGLN uname -a && id && ip -br a
            DELAY 200
        """.trimIndent(),
        "Win Run -> Cmd Info" to """
            REM Open Windows Run dialog and print system summary
            DELAY 500
            GUI r
            DELAY 400
            STRINGLN cmd /k whoami & ipconfig
        """.trimIndent(),
        "Hello HID Test" to """
            REM Safe keystroke test for /dev/hidg0
            DELAY 300
            STRINGLN Kaeru USB HID ready
        """.trimIndent(),
    )

    private val MAC_RE = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
    private val IFACE_RE = Regex("^[A-Za-z0-9_.-]{1,20}$")
    private val rng = SecureRandom()

    fun isValidMac(mac: String): Boolean = MAC_RE.matches(mac.trim())
    fun isValidIface(iface: String): Boolean = IFACE_RE.matches(iface.trim())

    /** Builds a locally-valid unicast MAC address from a 3-octet vendor OUI prefix (e.g. "F0:18:98"). */
    fun generateMacWithOui(ouiPrefix: String): String {
        val bytes = ByteArray(3).also { rng.nextBytes(it) }
        val tail = bytes.joinToString(":") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
        return "${ouiPrefix.trim().uppercase()}:$tail"
    }

    /** Parses standard `searchsploit --colour=never` table output into (title, path) pairs. */
    fun parseSearchSploitOutput(output: String): List<SearchSploitHit> {
        val out = mutableListOf<SearchSploitHit>()
        for (raw in output.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("-") || line.startsWith("Exploit Title")) continue
            val sep = line.indexOf('|')
            if (sep <= 0) continue
            val title = line.substring(0, sep).trim()
            val path = line.substring(sep + 1).trim()
            if (title.isNotEmpty() && path.isNotEmpty() && path.contains('/')) {
                out += SearchSploitHit(title, path)
            }
        }
        return out
    }

    // USB HID Usage Page 0x07 (US QWERTY)
    private const val MOD_LCTRL = 0x01
    private const val MOD_LSHIFT = 0x02
    private const val MOD_LALT = 0x04
    private const val MOD_LGUI = 0x08

    private fun asciiToHid(ch: Char): Pair<Int, Int>? = when (ch) {
        in 'a'..'z' -> 0 to (0x04 + (ch - 'a'))
        in 'A'..'Z' -> MOD_LSHIFT to (0x04 + (ch - 'A'))
        in '1'..'9' -> 0 to (0x1E + (ch - '1'))
        '0' -> 0 to 0x27
        '\n' -> 0 to 0x28
        '\t' -> 0 to 0x2B
        ' ' -> 0 to 0x2C
        '-' -> 0 to 0x2D
        '_' -> MOD_LSHIFT to 0x2D
        '=' -> 0 to 0x2E
        '+' -> MOD_LSHIFT to 0x2E
        '[' -> 0 to 0x2F
        '{' -> MOD_LSHIFT to 0x2F
        ']' -> 0 to 0x30
        '}' -> MOD_LSHIFT to 0x30
        '\\' -> 0 to 0x31
        '|' -> MOD_LSHIFT to 0x31
        ';' -> 0 to 0x33
        ':' -> MOD_LSHIFT to 0x33
        '\'' -> 0 to 0x34
        '"' -> MOD_LSHIFT to 0x34
        '`' -> 0 to 0x35
        '~' -> MOD_LSHIFT to 0x35
        ',' -> 0 to 0x36
        '<' -> MOD_LSHIFT to 0x36
        '.' -> 0 to 0x37
        '>' -> MOD_LSHIFT to 0x37
        '/' -> 0 to 0x38
        '?' -> MOD_LSHIFT to 0x38
        '!' -> MOD_LSHIFT to 0x1E
        '@' -> MOD_LSHIFT to 0x1F
        '#' -> MOD_LSHIFT to 0x20
        '$' -> MOD_LSHIFT to 0x21
        '%' -> MOD_LSHIFT to 0x22
        '^' -> MOD_LSHIFT to 0x23
        '&' -> MOD_LSHIFT to 0x24
        '*' -> MOD_LSHIFT to 0x25
        '(' -> MOD_LSHIFT to 0x26
        ')' -> MOD_LSHIFT to 0x27
        else -> null
    }

    private fun namedKeycode(token: String): Int? = when (token.uppercase()) {
        "ENTER", "RETURN" -> 0x28
        "ESC", "ESCAPE" -> 0x29
        "BACKSPACE", "BKSP" -> 0x2A
        "TAB" -> 0x2B
        "SPACE" -> 0x2C
        "UP", "UPARROW" -> 0x52
        "DOWN", "DOWNARROW" -> 0x51
        "LEFT", "LEFTARROW" -> 0x50
        "RIGHT", "RIGHTARROW" -> 0x4F
        "DELETE", "DEL" -> 0x4C
        else -> if (token.length == 1) asciiToHid(token[0].lowercaseChar())?.second else null
    }

    /** Compiles DuckyScript lines into deterministic USB HID keyboard actions (8-byte report frames). */
    fun compileDuckyScript(script: String): List<DuckyAction> {
        val out = mutableListOf<DuckyAction>()
        for (rawLine in script.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("REM ", ignoreCase = true) || line.equals("REM", ignoreCase = true)) continue
            val cmd = line.substringBefore(' ').uppercase()
            val arg = if (line.contains(' ')) line.substringAfter(' ') else ""
            when (cmd) {
                "DELAY" -> {
                    val ms = arg.trim().toIntOrNull()?.coerceIn(10, 15_000) ?: 100
                    out += DuckyAction(delayMs = ms)
                }
                "STRING", "STRINGLN" -> {
                    for (ch in arg) {
                        val hid = asciiToHid(ch) ?: continue
                        out += DuckyAction(modifier = hid.first, keycode = hid.second)
                    }
                    if (cmd == "STRINGLN") out += DuckyAction(keycode = 0x28)
                }
                "ENTER", "RETURN", "TAB", "ESC", "ESCAPE", "SPACE", "BACKSPACE", "UP", "DOWN", "LEFT", "RIGHT" -> {
                    namedKeycode(cmd)?.let { out += DuckyAction(keycode = it) }
                }
                "GUI", "WINDOWS", "CTRL", "CONTROL", "ALT", "SHIFT" -> {
                    val mod = when (cmd) {
                        "GUI", "WINDOWS" -> MOD_LGUI
                        "CTRL", "CONTROL" -> MOD_LCTRL
                        "ALT" -> MOD_LALT
                        else -> MOD_LSHIFT
                    }
                    val kc = if (arg.isBlank()) 0 else (namedKeycode(arg.trim()) ?: 0)
                    out += DuckyAction(modifier = mod, keycode = kc)
                }
            }
        }
        return out
    }

    /** Generates a self-contained root sh command that streams compiled HID frames to /dev/hidg0. */
    fun buildHidg0ShellCommand(actions: List<DuckyAction>): String = buildString {
        appendLine("[ -w /dev/hidg0 ] || { echo 'NO_HIDG0'; exit 2; }")
        for (a in actions) {
            if (a.delayMs > 0) {
                val sec = String.format(Locale.US, "%.3f", a.delayMs / 1000.0)
                appendLine("sleep $sec")
            } else {
                val m = String.format(Locale.US, "\\x%02x", a.modifier and 0xFF)
                val k = String.format(Locale.US, "\\x%02x", a.keycode and 0xFF)
                appendLine("printf '${m}\\x00${k}\\x00\\x00\\x00\\x00\\x00' > /dev/hidg0")
                appendLine("printf '\\x00\\x00\\x00\\x00\\x00\\x00\\x00\\x00' > /dev/hidg0")
            }
        }
        appendLine("echo 'HID_OK'")
    }
}

private enum class ArsenalTab(val label: String, val icon: ImageVector, val accent: Color) {
    SERVICES("Services", Icons.Filled.Dns, KaeruTokens.Emerald),
    USB_DUCK("USB & Duck", Icons.Filled.Usb, KaeruTokens.Cyan),
    MAC_RF("MAC & RF", Icons.Filled.Wifi, KaeruTokens.Violet),
    EXPLOIT_MITM("Exploit & MITM", Icons.Filled.Security, KaeruTokens.Amber),
}

private fun serviceIcon(id: String): ImageVector = when (id) {
    "ssh" -> Icons.Filled.Terminal
    "postgresql" -> Icons.Filled.Storage
    "tor" -> Icons.Filled.Security
    "apache2", "nginx" -> Icons.Filled.Dns
    "dnsmasq" -> Icons.Filled.SettingsEthernet
    "hostapd" -> Icons.Filled.Wifi
    else -> Icons.Filled.Build
}

@Composable
fun ArsenalScreen(model: AppModel) = PageColumn {
    var tab by rememberSaveable { mutableStateOf(ArsenalTab.SERVICES) }
    var chroot by rememberSaveable {
        mutableStateOf(Chroot.values().firstOrNull { model.status[it]?.mounted == true } ?: Chroot.KALI)
    }
    if (model.rootOk.value == false) Notice(
        "Needs root", "Services, USB modes and network adapters can only be controlled with root.", Tone.WARN,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (t in ArsenalTab.entries) {
            val sel = t == tab
            val shape = RoundedCornerShape(999.dp)
            Row(
                Modifier
                    .clip(shape)
                    .background(if (sel) t.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, if (sel) t.accent.copy(alpha = 0.50f) else MaterialTheme.colorScheme.outlineVariant, shape)
                    .clickable(role = SemanticsRole.Tab) { tab = t }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(t.icon, null, tint = if (sel) t.accent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(
                    t.label,
                    fontSize = 12.sp,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    color = if (sel) t.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
    when (tab) {
        ArsenalTab.SERVICES -> ArsenalServicesPane(model, chroot) { chroot = it }
        ArsenalTab.USB_DUCK -> ArsenalUsbDuckPane(model)
        ArsenalTab.MAC_RF -> ArsenalMacRfPane(model)
        ArsenalTab.EXPLOIT_MITM -> ArsenalExploitMitmPane(model, chroot, onSelectChroot = { chroot = it })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArsenalServicesPane(model: AppModel, chroot: Chroot, onSelectChroot: (Chroot) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var runningMap by remember(chroot) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf("") }

    fun refreshServices() {
        val dir = model.toolsDir.value ?: return
        scope.launch {
            busy = true
            statusNote = ""
            val checkScript = NetHunterCore.serviceCheckScript()
            val r = withContext(Dispatchers.IO) {
                if (model.status[chroot]?.mounted != true) Root.Result(1, "", "${chroot.label} is not mounted")
                else Root.run(ChrootTools.enter(dir, chroot, checkScript), 15)
            }
            if (r.ok) {
                runningMap = r.out.lines().mapNotNull { l ->
                    val i = l.indexOf('=')
                    if (i > 0) l.substring(0, i).trim() to (l.substring(i + 1).trim() == "1") else null
                }.toMap()
            } else {
                statusNote = r.err.ifBlank { r.out }.ifBlank { "Mount ${chroot.label} first to manage chroot services." }
            }
            busy = false
        }
    }

    LaunchedEffect(chroot) { refreshServices() }

    val runningCount = runningMap.values.count { it }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChrootChips(chroot, Modifier.weight(1f), onSelectChroot)
        IconButton(
            onClick = { refreshServices() },
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        ) { Icon(Icons.Filled.Refresh, "Refresh services", tint = KaeruTokens.Emerald) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricTile(
            label = "Running",
            value = "$runningCount/${NetHunterCore.SERVICES.size}",
            accent = if (runningCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
            icon = Icons.Filled.Dns,
            modifier = Modifier.weight(1f),
        )
        MetricTile(
            label = "Environment",
            value = chroot.label,
            accent = KaeruTokens.Cyan,
            icon = Icons.Filled.Terminal,
            modifier = Modifier.weight(1f),
        )
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (statusNote.isNotEmpty()) Notice("Service status", statusNote, Tone.WARN)

    NetHunterCore.SERVICES.forEach { svc ->
        val up = runningMap[svc.id] == true
        val tint = if (up) KaeruTokens.Emerald else KaeruTokens.SlateMuted
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, if (up) KaeruTokens.Emerald.copy(alpha = 0.48f) else MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(tint.copy(alpha = if (up) 0.16f else 0.10f))
                        .border(1.dp, tint.copy(alpha = if (up) 0.38f else 0.18f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(serviceIcon(svc.id), null, tint = tint, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(svc.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        StatusPill(if (up) "Live" else "Off", tint)
                    }
                    Text(svc.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Switch(
                    modifier = Modifier.semantics { contentDescription = svc.label },
                    checked = up,
                    enabled = !busy && model.rootOk.value == true,
                    onCheckedChange = { start ->
                        val dir = model.toolsDir.value ?: return@Switch
                        scope.launch {
                            busy = true
                            val cmd = NetHunterCore.serviceCommand(svc, start)
                            val r = withContext(Dispatchers.IO) { Root.run(ChrootTools.enter(dir, chroot, cmd), 20) }
                            Toast.makeText(ctx, if (r.ok) "${svc.label} ${if (start) "started" else "stopped"}" else (r.err.ifBlank { r.out }.take(120)), Toast.LENGTH_SHORT).show()
                            refreshServices()
                        }
                    },
                )
            }
        }
    }

    OutlinedButton(
        enabled = !busy && model.rootOk.value == true,
        onClick = { model.run(chroot, "Init Metasploit DB", "service postgresql start && msfdb init") },
    ) { Text("Initialize Metasploit DB (msfdb init)") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArsenalUsbDuckPane(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var usbStatus by remember { mutableStateOf("Checking USB ConfigFS…") }
    var hidReady by remember { mutableStateOf(false) }
    var isoPath by remember { mutableStateOf("/sdcard/Download/") }
    var duckScript by remember { mutableStateOf(NetHunterCore.SAMPLE_DUCKY_SCRIPTS.first().second) }
    var busy by remember { mutableStateOf(false) }

    fun refreshUsb() {
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                Root.run("kaeru-mode usb-status 2>/dev/null || ls /config/usb_gadget/g1/configs/b.1 2>/dev/null; echo '---'; [ -w /dev/hidg0 ] && echo HID_UP || echo HID_DOWN", 10)
            }
            hidReady = r.out.contains("HID_UP")
            usbStatus = r.out.substringBefore("---").trim().ifBlank { "Default Android USB" }
        }
    }

    LaunchedEffect(Unit) { refreshUsb() }

    Panel() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Usb, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("USB Arsenal (ConfigFS Gadget)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading().weight(1f))
            StatusPill(if (hidReady) "/dev/hidg0 UP" else "HID OFF", if (hidReady) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
        }
        Text(
            usbStatus,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                "Default / ADB" to "default",
                "HID Keyboard" to "hid",
                "RNDIS USB-NIC" to "rndis",
                "ECM USB-NIC" to "ecm",
            ).forEach { (label, profile) ->
                AssistChip(
                    enabled = !busy && model.rootOk.value == true,
                    onClick = {
                        scope.launch {
                            busy = true
                            val r = KaeruMode.usbGadget(profile)
                            Toast.makeText(ctx, (r.out + " " + r.err).trim().ifBlank { "Switched USB gadget: $profile" }, Toast.LENGTH_SHORT).show()
                            refreshUsb()
                            busy = false
                        }
                    },
                    label = { Text(label) },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = isoPath,
                onValueChange = { isoPath = it },
                label = { Text("Bootable ISO / IMG path") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                enabled = !busy && (isoPath.endsWith(".iso", true) || isoPath.endsWith(".img", true)),
                onClick = {
                    scope.launch {
                        busy = true
                        val r = KaeruMode.usbGadget("mass_storage", isoPath.trim())
                        Toast.makeText(ctx, (r.out + " " + r.err).trim().ifBlank { "Mounted USB Mass Storage ISO" }, Toast.LENGTH_SHORT).show()
                        refreshUsb()
                        busy = false
                    }
                },
            ) { Text("Mount") }
        }
    }

    Panel() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Keyboard, null, tint = KaeruTokens.Amber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("DuckHunter (USB HID DuckyScript)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading().weight(1f))
            val compiledCount = remember(duckScript) { NetHunterCore.compileDuckyScript(duckScript).size }
            StatusPill("$compiledCount frames", KaeruTokens.Cyan)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NetHunterCore.SAMPLE_DUCKY_SCRIPTS.forEach { (title, body) ->
                AssistChip(onClick = { duckScript = body }, label = { Text(title) })
            }
        }
        OutlinedTextField(
            value = duckScript,
            onValueChange = { duckScript = it },
            label = { Text("DuckyScript (STRING / STRINGLN / DELAY / GUI / CTRL / ALT / ENTER)") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy && hidReady,
                onClick = {
                    val actions = NetHunterCore.compileDuckyScript(duckScript)
                    if (actions.isEmpty()) return@Button
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.IO) { Root.run(NetHunterCore.buildHidg0ShellCommand(actions), 45) }
                        val ok = r.ok && r.out.contains("HID_OK")
                        if (ok) KaeruSuite.sendGlyphCue(ctx, "frog")
                        Toast.makeText(ctx, if (ok) "Injected ${actions.size} HID actions" else "HID failed: ${r.err.ifBlank { r.out }}", Toast.LENGTH_SHORT).show()
                        busy = false
                    }
                },
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Run on /dev/hidg0", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = {
                val launch = ctx.packageManager.getLaunchIntentForPackage(KaeruSuite.PKG_DOLPHY)
                if (launch != null) runCatching { ctx.startActivity(launch) }
                else Toast.makeText(ctx, "KaeruDolphy not installed", Toast.LENGTH_SHORT).show()
            }) { Text("BT HID (Dolphy)") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArsenalMacRfPane(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ifaces by remember { mutableStateOf<List<NetIfaceInfo>>(emptyList()) }
    var selectedIface by remember { mutableStateOf("wlan0") }
    var customMac by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun refreshIfaces() {
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) {
                Root.run(
                    "for d in /sys/class/net/*; do n=\$(basename \"\$d\"); " +
                        "case \"\$n\" in lo|dummy*|rmnet*|r_rmnet*|sit*|ip6*|p2p*) continue ;; esac; " +
                        "mac=\$(cat \"\$d/address\" 2>/dev/null); st=\$(cat \"\$d/operstate\" 2>/dev/null); " +
                        "w=0; [ -d \"\$d/wireless\" ] && w=1; echo \"\$n|\$mac|\$st|\$w\"; done",
                    10,
                )
            }
            val parsed = r.out.lines().mapNotNull { l ->
                val p = l.split('|')
                if (p.size == 4 && p[0].isNotBlank()) NetIfaceInfo(p[0], p[1], p[2], p[3] == "1") else null
            }
            ifaces = parsed
            if (parsed.isNotEmpty() && parsed.none { it.name == selectedIface }) {
                selectedIface = parsed.first().name
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refreshIfaces() }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Wifi, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("MAC Changer & RF Monitor Mode", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading().weight(1f))
        IconButton(onClick = { refreshIfaces() }) { Icon(Icons.Filled.Refresh, "Refresh interfaces") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ifaces.forEach { iface ->
            FilterChip(
                selected = iface.name == selectedIface,
                onClick = { selectedIface = iface.name },
                label = { Text("${iface.name} (${iface.state})") },
            )
        }
    }

    ifaces.firstOrNull { it.name == selectedIface }?.let { cur ->
        Panel() {
            Text("${cur.name} · MAC: ${cur.mac}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    enabled = !busy && NetHunterCore.isValidIface(cur.name),
                    onClick = {
                        scope.launch {
                            busy = true
                            val r = KaeruMode.rfMac(cur.name)
                            Toast.makeText(ctx, (r.out + " " + r.err).trim().ifBlank { "Randomized MAC on ${cur.name}" }, Toast.LENGTH_SHORT).show()
                            refreshIfaces()
                        }
                    },
                ) { Text("Randomize MAC") }
                if (cur.isWireless) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                val r = KaeruMode.rfMonitor(cur.name, true)
                                Toast.makeText(ctx, (r.out + " " + r.err).trim().ifBlank { "Monitor ON (${cur.name})" }, Toast.LENGTH_SHORT).show()
                                refreshIfaces()
                            }
                        },
                    ) { Text("Monitor ON") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                val r = KaeruMode.rfMonitor(cur.name, false)
                                Toast.makeText(ctx, (r.out + " " + r.err).trim().ifBlank { "Managed mode (${cur.name})" }, Toast.LENGTH_SHORT).show()
                                refreshIfaces()
                            }
                        },
                    ) { Text("Managed") }
                }
            }
            Text("Spoof Vendor OUI Preset:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NetHunterCore.VENDOR_OUIS.forEach { (vendor, oui) ->
                    AssistChip(
                        onClick = { customMac = NetHunterCore.generateMacWithOui(oui) },
                        label = { Text("$vendor ($oui)") },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = customMac,
                    onValueChange = { customMac = it },
                    label = { Text("Custom MAC (XX:XX:XX:XX:XX:XX)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = !busy && NetHunterCore.isValidMac(customMac) && NetHunterCore.isValidIface(cur.name),
                    onClick = {
                        val targetMac = customMac.trim().uppercase()
                        scope.launch {
                            busy = true
                            val r = withContext(Dispatchers.IO) {
                                Root.run("ip link set ${cur.name} down && ip link set ${cur.name} address $targetMac && ip link set ${cur.name} up", 15)
                            }
                            Toast.makeText(ctx, if (r.ok) "Set ${cur.name} -> $targetMac" else (r.err.ifBlank { "MAC change failed" }), Toast.LENGTH_SHORT).show()
                            refreshIfaces()
                        }
                    },
                ) { Text("Apply") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArsenalExploitMitmPane(
    model: AppModel,
    chroot: Chroot,
    onSelectChroot: (Chroot) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<SearchSploitHit>>(emptyList()) }
    var searchNote by remember { mutableStateOf("") }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chroot.values().forEach { c ->
            FilterChip(selected = c == chroot, onClick = { onSelectChroot(c) }, label = { Text(c.label) })
        }
    }

    // SearchSploit offline Exploit-DB explorer
    Panel() {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Search, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(18.dp))
            Text("SearchSploit (Offline Exploit-DB)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Service / CVE / Product (e.g. openssh 8.2)") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = !searching && query.trim().length >= 2 && model.rootOk.value == true,
                onClick = {
                    val dir = model.toolsDir.value ?: return@Button
                    val cleanQ = query.trim().replace(Regex("[^A-Za-z0-9._ -]"), "")
                    if (cleanQ.isBlank()) return@Button
                    scope.launch {
                        searching = true
                        searchNote = ""
                        val r = withContext(Dispatchers.IO) {
                            Root.run(ChrootTools.enter(dir, chroot, "command -v searchsploit >/dev/null 2>&1 || { echo NO_SEARCHSPLOIT; exit 3; }; searchsploit --colour=never $cleanQ | head -n 45"), 20)
                        }
                        if (r.out.contains("NO_SEARCHSPLOIT")) {
                            hits = emptyList()
                            searchNote = "Install exploitdb in ${chroot.label} first (apt install exploitdb / pacman -S exploitdb)."
                        } else {
                            hits = NetHunterCore.parseSearchSploitOutput(r.out)
                            if (hits.isEmpty()) searchNote = "No matching exploits for '$cleanQ'."
                        }
                        searching = false
                    }
                },
            ) { Text("Find") }
        }
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (searchNote.isNotEmpty()) Notice("SearchSploit", searchNote, Tone.WARN)
        hits.take(20).forEach { hit ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable(role = SemanticsRole.Button, onClickLabel = "Open") {
                        model.run(chroot, "Exploit: ${hit.title.take(28)}", "searchsploit -x ${Root.q(hit.path)}")
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Security, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(hit.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hit.path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = KaeruTokens.Cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Filled.PlayArrow, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
            }
        }
    }

    // NetHunter Classic One-Tap Launchers + Chroot Backup
    val launchers = listOf(
        Triple("Wifite2", "wifite", Icons.Filled.Wifi),
        Triple("Bettercap", "bettercap -iface \${IFACE:-wlan0}", Icons.Filled.SettingsEthernet),
        Triple("Metasploit", "service postgresql start 2>/dev/null; msfconsole", Icons.Filled.Security),
        Triple("MITMproxy", "mitmproxy", Icons.Filled.Dns),
        Triple("Airodump-ng", "airodump-ng \${IFACE:-wlan1}", Icons.Filled.Wifi),
        Triple("Kismet", "kismet", Icons.Filled.Search),
        Triple("Responder", "responder -I \${IFACE:-wlan0}", Icons.Filled.Terminal),
        Triple("Nmap Quick", "nmap -sV -T4 \${TARGET:-127.0.0.1}", Icons.Filled.Build),
    )
    SectionHeader("Classic launchers (${chroot.label})", count = launchers.size, accent = KaeruTokens.Emerald)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        launchers.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, cmd, icon) in pair) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(role = SemanticsRole.Button) { model.run(chroot, label, cmd) },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(icon, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(16.dp))
                            }
                            Text(label, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
    OutlinedButton(
        modifier = Modifier.fillMaxWidth(),
        enabled = model.rootOk.value == true && model.status[chroot]?.exists == true,
        onClick = {
            val img = model.status[chroot]?.imagePath?.takeIf { it.isNotBlank() } ?: return@OutlinedButton
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(java.util.Date())
            val dst = "/sdcard/Download/kaeru-${chroot.id}-$stamp.img.gz"
            Sessions.open("Backup ${chroot.label}", "echo 'Compressing $img -> $dst…' && gzip -c ${Root.q(img)} > ${Root.q(dst)} && ls -lh ${Root.q(dst)}")
            model.go(Page.TERMINAL)
        },
    ) {
        Icon(Icons.Filled.Save, null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Backup ${chroot.label} Image (.img.gz)")
    }
}
