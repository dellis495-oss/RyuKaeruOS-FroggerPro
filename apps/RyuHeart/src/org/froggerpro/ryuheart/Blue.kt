// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Blue team side of the Workspace page: live device hardening quick settings (SELinux, ADB USB/Wi-Fi/
// TCP, Private DNS, HTTP proxy, ARP flush), a one-tap check of the phone itself, live monitors on
// Android, inline variables, and defensive chroot tools that offer to install themselves.
package org.froggerpro.ryuheart

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

object Blue {
    /** A defensive or role tool run inside a chroot terminal. [exe] is checked first; [pkg] per chroot. */
    data class Tool(val title: String, val desc: String, val exe: String, val kaliPkg: String,
                    val archPkg: String, val cmd: String, val gui: Boolean = false,
                    /** Set for a tool the user added; its package name is used as typed on every distro. */
                    val customId: String? = null)

    private const val DL = "d=/mnt/sdcard/Download; [ -d \"\$d\" ] || d=/root; "

    val ROLE_VARS = listOf("IFACE", "YARA_RULES", "DOMAIN", "TARGET")

    val TOOLS = listOf(
        Tool("Capture traffic", "tcpdump on all interfaces to a pcap in Download (Ctrl-C stops)",
            "tcpdump", "tcpdump", "tcpdump",
            DL + "f=\"\$d/capture-\$(date +%Y%m%d-%H%M%S).pcap\"; echo \"Writing \$f (Ctrl-C to stop)\"; tcpdump -i any -n -w \"\$f\""),
        Tool("Live conversations", "60 s of who talks to whom (tshark IP conversations on \$IFACE)",
            "tshark", "tshark", "wireshark-cli",
            "tshark -i \"\${IFACE:-wlan0}\" -n -q -z conv,ip -a duration:60"),
        Tool("DNS traffic watch", "Live DNS queries on \$IFACE (tshark, Ctrl-C stops)",
            "tshark", "tshark", "wireshark-cli",
            "tshark -i \"\${IFACE:-wlan0}\" -l -f 'port 53' -Y dns -T fields -e ip.src -e dns.qry.name"),
        Tool("Wireshark", "Open Wireshark on the display (captures in Download)",
            "wireshark", "wireshark", "wireshark-qt", "wireshark", gui = true),
        Tool("Malware scan Downloads", "ClamAV: update signatures, then scan Download, list infected files",
            "clamscan", "clamav", "clamav",
            DL + "freshclam --stdout || echo '(signature update failed; scanning with what is there)'; clamscan -r -i \"\$d\""),
        Tool("YARA scan Downloads", "Run the rules in \$YARA_RULES over Download",
            "yara", "yara", "yara",
            DL + "yara -r -w \"\${YARA_RULES:?set YARA_RULES to a .yar rules file}\" \"\$d\""),
        Tool("LAN inventory", "Every device on this Wi-Fi network (arp-scan on \$IFACE)",
            "arp-scan", "arp-scan", "arp-scan",
            "arp-scan -I \"\${IFACE:-wlan0}\" --localnet"),
        Tool("My exposure", "What this phone exposes on the LAN: nmap of its own Wi-Fi address",
            "nmap", "nmap", "nmap",
            "ip=\$(ip -4 -o addr show \"\${IFACE:-wlan0}\" | awk '{print \$4}' | cut -d/ -f1); " +
                "[ -n \"\$ip\" ] || { echo \"No IPv4 address on \${IFACE:-wlan0}\"; exit 1; }; nmap -sV -T4 --top-ports 1000 \"\$ip\""),
        Tool("IPv4 and IPv6 routes", "Read the routing tables and policy rules for this session", "ip", "iproute2", "iproute2",
            "ip -brief address; ip -4 rule; ip -4 route show table all; ip -6 rule; ip -6 route show table all"),
        Tool("Open network files", "lsof: processes with open TCP/UDP sockets",
            "lsof", "lsof", "lsof", "lsof -i -P -n"),
        Tool("Firewall rules", "Inspect active iptables and nftables rules on this device",
            "iptables", "iptables", "iptables",
            "echo '=== iptables ==='; iptables -L -n -v; echo; echo '=== ip6tables ==='; ip6tables -L -n -v 2>/dev/null; " +
                "command -v nft >/dev/null && { echo; echo '=== nftables ==='; nft list ruleset 2>/dev/null; }"),
        Tool("SSL/TLS audit", "Check ciphers, protocols and cert for \$DOMAIN / \$TARGET",
            "sslscan", "sslscan", "sslscan",
            "sslscan \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
        Tool("Rootkit check", "rkhunter scan of the chroot filesystem (warnings only)",
            "rkhunter", "rkhunter", "rkhunter", "rkhunter --check --sk --rwo"),
        Tool("Harden this chroot", "Lynis security audit of the chroot's own Linux",
            "lynis", "lynis", "lynis", "lynis audit system --quick"),
        Tool("IDS on last capture (suricata)", "Run Suricata over the newest pcap in Download and summarise alerts",
            "suricata", "suricata", "suricata",
            DL + "f=$(ls -t \"\$d\"/*.pcap \"\$d\"/*.pcapng 2>/dev/null | head -n 1); [ -n \"\$f\" ] || { echo 'No .pcap in Download (run Capture traffic first)'; exit 1; }; " +
                "o=\"\$d/suricata-$(date +%H%M%S)\"; mkdir -p \"\$o\"; echo \"Scanning \$f\"; suricata -r \"\$f\" -l \"\$o\" >/dev/null 2>&1; " +
                "echo '=== alerts ==='; [ -f \"\$o/fast.log\" ] && { sort \"\$o/fast.log\" | uniq -c | sort -rn | head -n 40; echo; echo \"Full logs in \$o\"; } || echo '(no alerts / eve.json only)'"),
        Tool("Zeek connection summary (zeek)", "Parse the newest pcap in Download with Zeek and summarise conn.log",
            "zeek", "zeek", "zeek",
            DL + "f=$(ls -t \"\$d\"/*.pcap \"\$d\"/*.pcapng 2>/dev/null | head -n 1); [ -n \"\$f\" ] || { echo 'No .pcap in Download'; exit 1; }; " +
                "o=\"\$d/zeek-$(date +%H%M%S)\"; mkdir -p \"\$o\"; ( cd \"\$o\" && zeek -C -r \"\$f\" >/dev/null 2>&1 ); " +
                "[ -f \"\$o/conn.log\" ] && { echo '=== top talkers (by bytes) ==='; grep -v '^#' \"\$o/conn.log\" | awk '{print $3\" -> \"$5\":\"$6\" \"$10}' | sort -k4 -rn | head -n 30; echo; echo \"Logs in \$o\"; } || echo '(zeek produced no conn.log)'"),
        Tool("Rootkit scan (chkrootkit)", "Second-opinion rootkit scan of the chroot (complements rkhunter)",
            "chkrootkit", "chkrootkit", "chkrootkit", "chkrootkit -q 2>/dev/null | grep -vE 'nothing (found|deleted)' || echo 'chkrootkit: nothing suspicious'"),
        Tool("SUID / SGID audit", "List every setuid and setgid binary in the chroot (privilege-escalation surface)",
            "find", "findutils", "findutils",
            "echo '=== setuid/setgid files ==='; find / -xdev -type f -perm /6000 -exec ls -l {} + 2>/dev/null | awk '{print $1, $3, \$NF}' | sort -k3"),
        Tool("Package integrity", "Verify installed packages against the distro database (changed files flagged)",
            "sh", "sh", "sh",
            "if command -v dpkg >/dev/null; then echo '=== dpkg -V (changed files) ==='; dpkg -V 2>/dev/null | head -n 80 || echo 'all tracked files intact'; " +
                "elif command -v pacman >/dev/null; then echo '=== pacman -Qkk (mismatches) ==='; pacman -Qkk 2>/dev/null | grep -v ' 0 altered files' | head -n 80 || echo 'all tracked files intact'; " +
                "elif command -v apk >/dev/null; then echo '=== apk audit ==='; apk audit --system 2>/dev/null | head -n 80 || echo 'no changes reported'; " +
                "else echo 'No supported package database found'; fi"),
        Tool("Recent logins & auth", "Show recent logins and failed authentications on the device/chroot",
            "last", "util-linux", "util-linux",
            "echo '=== last logins ==='; last -n 20 2>/dev/null || echo '(no wtmp)'; echo; echo '=== recent auth failures ==='; " +
                "{ grep -hiE 'authentication failure|failed password|invalid user' /var/log/auth.log /var/log/secure 2>/dev/null | tail -n 25; } || echo '(no auth log in this chroot)'"),
    )

    /**
     * Alpine (3.21 main + community) package specs, keyed by the tool's executable, for every tool
     * whose Kali name is wrong on Alpine. Tools not listed use [Tool.kaliPkg], which Alpine shares
     * (tcpdump, nmap, sslscan, aircrack-ng, dnsrecon, john, nikto, ffuf, radare2, ...).
     * "" marks tools Alpine cannot run (glibc-only wheels, no package and no arm64 release).
     */
    private val ALPINE = mapOf(
        "exiftool" to "exiftool",
        "hcitool" to "bluez bluez-deprecated",
        "rtl_433" to "rtl_433",
        "dig" to "bind-tools",
        "fping" to "fping",
        "suricata" to "suricata",
        "zeek" to "",
        "chkrootkit" to "",
        "last" to "",
        "mtr" to "mtr",
        "wavemon" to "wavemon",
        "i2cdetect" to "i2c-tools",
        "avrdude" to "avrdude",
        "flashrom" to "flashrom",
        "screen" to "screen",
        "nc" to "netcat-openbsd",
        "gpg" to "gnupg",
        "ss" to "iproute2-ss",
        "inotifywait" to "inotify-tools",
        "unshare" to "util-linux-misc",
        "rabin2" to "radare2",
        "photorec" to "testdisk",
        "nth" to "pipx:name-that-hash",
        "mmls" to "",
        "fls" to "",
        "bulk_extractor" to "",
        "pdfid" to "",
        "objection" to "",
        "recon-ng" to "",
        "apksigner" to "",
        "rtl_test" to "",
        "wafw00f" to "",
        "feroxbuster" to "",
        "adb" to "android-tools",
        "clamscan" to "clamav clamav-scanner freshclam",
        "esptool" to "pipx:esptool",
        "arjun" to "pipx:arjun",
        "sherlock" to "pipx:sherlock-project",
        "hashid" to "pipx:hashid",
        "mat2" to "recipe:mat2",
        "theHarvester" to "recipe:theharvester",
        "binwalk" to "recipe:binwalk",
        "subfinder" to "recipe:subfinder",
        "amass" to "recipe:amass",
        "nuclei" to "recipe:nuclei",
        "httpx-toolkit" to "recipe:httpx",
        "gitleaks" to "recipe:gitleaks",
        "trivy" to "recipe:trivy",
        "whatweb" to "recipe:whatweb",
        "lynis" to "recipe:lynis",
        "apktool" to "recipe:apktool",
        "jadx" to "recipe:jadx",
        "jadx-gui" to "recipe:jadx",
        "frida-ps" to "",
        "aapt" to "",
        "kismet" to "",
        "proxmark3" to "",
        "hashcat" to "",
        "netdiscover" to "",
        "foremost" to "",
        "rkhunter" to "",
        "burpsuite" to "",
        "zaproxy" to "",
        "ghidra" to "",
    )

    /**
     * Package spec for [t] in [c]: distro names, `pipx:<name>`, `recipe:<name>`, or "" when the
     * tool is not available there (see [Pkg.installSpec]).
     */
    fun pkgSpec(c: Chroot, t: Tool) = when {
        t.customId != null -> t.kaliPkg
        c.usesPacman -> t.archPkg
        c.usesApk -> ALPINE[t.exe] ?: t.kaliPkg
        else -> t.kaliPkg
    }

    /** Shell prefix that offers to install [t] when its executable is missing (exits 127 if declined). */
    fun installCheck(c: Chroot, t: Tool): String {
        val spec = pkgSpec(c, t)
        if (t.customId != null && spec.isBlank()) return ""
        val alias = Pkg.linkAlias(t.exe).let { if (it.isEmpty()) "" else "$it; " }
        if (spec.isBlank()) return alias + "command -v ${t.exe} >/dev/null || { ${Pkg.installSpec(c, spec, t.exe)}; }; "
        val shown = spec.removePrefix("pipx:").removePrefix("recipe:")
        return alias + "command -v ${t.exe} >/dev/null || { printf '%s is not installed. Install %s now? [y/N] ' ${Root.q(t.exe)} ${Root.q(shown)}; " +
            "read a; case \"\$a\" in y|Y) ${Pkg.installSpec(c, spec, t.exe)} || exit 1 ;; *) exit 127 ;; esac; }; "
    }

    /** Shell that offers to install the tool when it is missing, then runs [Tool.cmd]. */
    fun wrapped(c: Chroot, t: Tool): String = installCheck(c, t) + t.cmd

    /** Live monitors that run on Android itself (root, init namespace), in a terminal tab. */
    val MONITORS = listOf(
        "Security log" to ("echo 'SELinux denials, root use, installs, admin/accessibility changes (Ctrl-C stops)'; " +
            "logcat -v time -T 1 -b main,system,events,crash | grep -iE 'avc: *denied|sucompat|ksud|PackageInstaller|" +
            "install_package|pm_package|DevicePolicyManager|AccessibilityManager|enabled_accessibility'"),
        "Live connections" to "watch -n 2 'netstat -tunap 2>/dev/null | grep -v -e LISTEN -e \"^udp.*0.0.0.0:\\*\"'",
        "Listening sockets" to "watch -n 3 'netstat -tunlp 2>/dev/null'",
        "AVC denials (dmesg)" to "echo 'Live SELinux kernel denials (Ctrl-C stops)'; dmesg -w 2>/dev/null | grep --line-buffered -i 'avc: *denied'",
        "Root (KSU) log" to ("f=\$(ls -t /data/adb/ksu/log/sulog-*.log 2>/dev/null | head -n 1); " +
            "[ -n \"\$f\" ] && { echo \"Tailing \$f (Ctrl-C stops)\"; tail -n 40 -f \"\$f\"; } || echo 'No KernelSU sulog found'"),
        "Top processes" to "top -d 2",
    )

    /** Non-root / Shizuku (uid=2000) snapshots corresponding to [MONITORS]. */
    val SHIZUKU_MONITORS = listOf(
        "Security log" to ("logcat -d -v time -t 300 -b main,system,events,crash 2>/dev/null | grep -iE 'avc: *denied|PackageInstaller|" +
            "install_package|pm_package|DevicePolicyManager|AccessibilityManager|enabled_accessibility' | tail -n 80"),
        "Live connections" to "netstat -tuna 2>/dev/null | grep -v -e LISTEN -e '^udp.*0.0.0.0:\\*' | head -n 100",
        "Listening sockets" to "netstat -tuna 2>/dev/null | grep -E '^(Proto|tcp.*LISTEN|udp)' | head -n 100",
        "Top processes" to "top -n 1 -b -m 25 2>/dev/null || ps -A -o PID,USER,S,NAME | head -n 40",
    )

    // ---------------------------------------------------------------- live device quick settings

    data class DeviceState(
        val selinux: String = "?",
        val osMode: String = "",
        val adbUsb: Boolean = false,
        val adbWifi: Boolean = false,
        val adbListener: AdbCore.Listener? = null,
        /** Port of the encrypted wireless debugging service, when it is running. */
        val adbWifiPort: Int? = null,
        val adbTimeoutMs: Long = AdbCore.DEFAULT_TIMEOUT_MS,
        val privateDnsMode: String = "",
        val privateDnsHost: String = "",
        val httpProxy: String = "",
        val stayAwake: Boolean = false,
        val verifyAdb: Boolean = true,
        val vpnApp: String = "",
    ) {
        val selinuxEnforcing get() = selinux.equals("Enforcing", true)
        val adbAnyOn get() = adbUsb || adbWifi || adbListener != null
        val proxyActive get() = httpProxy.isNotBlank() && httpProxy != ":0" && httpProxy != "null"
    }

    private val STATE_SCRIPT = """
        echo "selinux=${'$'}(getenforce 2>/dev/null)"
        echo "osmode=${'$'}(cat /data/local/kaeru/mode 2>/dev/null)"
        echo "adb_usb=${'$'}(settings get global adb_enabled 2>/dev/null)"
        echo "adb_wifi=${'$'}(settings get global adb_wifi_enabled 2>/dev/null)"
        echo "adb_tcp=${'$'}(getprop service.adb.tcp.port 2>/dev/null)"
        echo "adb_listen=${'$'}(getprop service.adb.listen_addrs 2>/dev/null)"
        echo "adb_tls=${'$'}(getprop service.adb.tls.port 2>/dev/null)"
        echo "adb_timeout=${'$'}(settings get global adb_allowed_connection_time 2>/dev/null)"
        echo "dns_mode=${'$'}(settings get global private_dns_mode 2>/dev/null)"
        echo "dns_host=${'$'}(settings get global private_dns_specifier 2>/dev/null)"
        echo "proxy=${'$'}(settings get global http_proxy 2>/dev/null)"
        echo "awake=${'$'}(settings get global stay_on_while_plugged_in 2>/dev/null)"
        echo "verify_adb=${'$'}(settings get global verifier_verify_adb_installs 2>/dev/null)"
        echo "vpn=${'$'}(settings get secure always_on_vpn_app 2>/dev/null)"
    """.trimIndent()

    suspend fun readDeviceState(ctx: Context? = null): DeviceState {
        val r = Root.runReadOnly(STATE_SCRIPT, 20)
        val kv = r.out.lines().mapNotNull { l ->
            l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1).trim() }
        }.toMap()
        fun clean(k: String) = kv[k].orEmpty().let { if (it == "null") "" else it }
        fun gStr(key: String) = ctx?.let { runCatching { Settings.Global.getString(it.contentResolver, key) }.getOrNull() }.orEmpty()
        fun sStr(key: String) = ctx?.let { runCatching { Settings.Secure.getString(it.contentResolver, key) }.getOrNull() }.orEmpty()
        val adbUsbStr = clean("adb_usb").ifBlank { gStr(Settings.Global.ADB_ENABLED) }
        val adbWifiStr = clean("adb_wifi").ifBlank { gStr("adb_wifi_enabled") }
        val dnsMode = clean("dns_mode").ifBlank { gStr("private_dns_mode") }
        val dnsHost = clean("dns_host").ifBlank { gStr("private_dns_specifier") }
        val proxy = clean("proxy").ifBlank { gStr(Settings.Global.HTTP_PROXY) }.let { if (it == ":0") "" else it }
        val awakeStr = clean("awake").ifBlank { gStr(Settings.Global.STAY_ON_WHILE_PLUGGED_IN) }
        val verifyAdbStr = clean("verify_adb").ifBlank { gStr("verifier_verify_adb_installs") }
        val vpn = clean("vpn").ifBlank { sStr("always_on_vpn_app") }
        val awake = awakeStr.toIntOrNull() ?: 0
        return DeviceState(
            selinux = clean("selinux").ifBlank { "?" },
            osMode = clean("osmode"),
            adbUsb = adbUsbStr == "1",
            adbWifi = adbWifiStr == "1",
            adbListener = AdbCore.listener(clean("adb_listen"), clean("adb_tcp")),
            adbWifiPort = clean("adb_tls").toIntOrNull()?.takeIf { it in 1..65535 },
            adbTimeoutMs = clean("adb_timeout").ifBlank { gStr("adb_allowed_connection_time") }.toLongOrNull()
                ?: AdbCore.DEFAULT_TIMEOUT_MS,
            privateDnsMode = dnsMode,
            privateDnsHost = dnsHost,
            httpProxy = proxy,
            stayAwake = awake != 0,
            verifyAdb = verifyAdbStr != "0",
            vpnApp = vpn,
        )
    }

    suspend fun setSelinuxEnforcing() = Root.run("setenforce 1", 15)
    suspend fun setAdbUsb(on: Boolean) = Root.runHost("settings put global adb_enabled ${if (on) 1 else 0}", 15)
    suspend fun setAdbWifi(on: Boolean) = Root.runHost("settings put global adb_wifi_enabled ${if (on) 1 else 0}", 15)
    /** Opens the unencrypted network listener, or closes it when null. */
    suspend fun setAdbListener(listener: AdbCore.Listener?): Root.Result =
        Root.run(AdbCore.listenerScript(listener), 20)

    suspend fun setAdbTimeout(ms: Long): Root.Result =
        Root.runHost("settings put global adb_allowed_connection_time ${ms.coerceAtLeast(0)}", 15)

    suspend fun setPrivateDns(mode: String, host: String? = null): Root.Result {
        val cmd = buildString {
            append("settings put global private_dns_mode ").append(Root.q(mode))
            if (host != null) append(" && settings put global private_dns_specifier ").append(Root.q(host))
        }
        return Root.runHost(cmd, 15)
    }

    private val PROXY_RE = Regex("^[A-Za-z0-9._:\\[\\]-]+:[0-9]{1,5}$")

    suspend fun setHttpProxy(proxy: String?): Root.Result {
        if (proxy.isNullOrBlank()) {
            return Root.runHost("settings put global http_proxy :0 && settings delete global http_proxy", 15)
        }
        val p = proxy.trim()
        if (!PROXY_RE.matches(p)) return Root.Result(2, "", "Invalid proxy '$p' (expected host:port, e.g. 127.0.0.1:8080)")
        return Root.runHost("settings put global http_proxy ${Root.q(p)}", 15)
    }

    suspend fun setStayAwake(on: Boolean) =
        Root.runHost("settings put global stay_on_while_plugged_in ${if (on) 3 else 0}", 15)

    suspend fun setVerifyAdb(on: Boolean) =
        Root.runHost("settings put global verifier_verify_adb_installs ${if (on) 1 else 0}", 15)

    suspend fun flushArp() = Root.runHost("ip neigh flush all", 15)

    // ---------------------------------------------------------------- phone check

    data class Finding(val title: String, val lines: List<String>, val warn: Boolean = false, val note: String = "")

    /** One root script; each section starts with "##<key>". */
    private val CHECK = """
        pk=${'$'}(pm list packages -U 2>/dev/null | sed 's/^package://; s/ uid:/ /')
        echo '##root'
        f=${'$'}(ls -t /data/adb/ksu/log/sulog-*.log 2>/dev/null | head -n 1)
        [ -n "${'$'}f" ] && grep -h 'type=sucompat' "${'$'}f" | sed -n 's/.* uid=\([0-9]*\) .*/\1/p' | sort | uniq -c | sort -rn |
          while read n u; do p=${'$'}(echo "${'$'}pk" | awk -v u="${'$'}u" '${'$'}2==u{print ${'$'}1; exit}'); echo "${'$'}{p:-uid ${'$'}u}  (${'$'}n×)"; done
        echo '##a11y'; settings get secure enabled_accessibility_services | tr ':' '\n'
        echo '##notif'; settings get secure enabled_notification_listeners | tr ':' '\n'
        echo '##admin'; dumpsys device_policy 2>/dev/null | sed -n '/Enabled Device Admins/,/^ *$/p' | grep -E '^ +[a-zA-Z0-9_.]+/[^ ]*:$' | sed 's/^ *//; s/:$//'
        echo '##sideload'; pm list packages -3 -i 2>/dev/null | sed 's/^package://' |
          grep -E 'installer=(null|com\.android\.shell|com\.android\.packageinstaller|com\.google\.android\.packageinstaller)$'
        echo '##selinux'; getenforce; echo "AVC denials in kernel log: ${'$'}(dmesg 2>/dev/null | grep -c 'avc: *denied')"
        echo '##listen'; netstat -tunlp 2>/dev/null | grep -E '^(tcp|udp)' | awk '{print ${'$'}1, ${'$'}4, ${'$'}NF}'
        echo '##adb'; echo "USB debugging: ${'$'}(settings get global adb_enabled)"; echo "Wireless debugging: ${'$'}(settings get global adb_wifi_enabled)"
          echo "adb TCP port: ${'$'}(getprop service.adb.tcp.port)"
          echo "adb listen address: ${'$'}(getprop service.adb.listen_addrs)"
        echo '##net'; echo "Always-on VPN: ${'$'}(settings get secure always_on_vpn_app)"
          echo "Private DNS: ${'$'}(settings get global private_dns_mode) ${'$'}(settings get global private_dns_specifier)"
          echo "HTTP proxy: ${'$'}(settings get global http_proxy)"
    """.trimIndent()

    /** Non-root Shizuku (uid=2000) check: uses netstat -tuna (no -p /proc scan) and skips root-only sulog/dmesg. */
    private val CHECK_SHIZUKU = """
        echo '##a11y'; settings get secure enabled_accessibility_services 2>/dev/null | tr ':' '\n'
        echo '##notif'; settings get secure enabled_notification_listeners 2>/dev/null | tr ':' '\n'
        echo '##admin'; dumpsys device_policy 2>/dev/null | sed -n '/Enabled Device Admins/,/^ *$/p' | grep -E '^ +[a-zA-Z0-9_.]+/[^ ]*:$' | sed 's/^ *//; s/:$//'
        echo '##sideload'; pm list packages -3 -i 2>/dev/null | sed 's/^package://' |
          grep -E 'installer=(null|com\.android\.shell|com\.android\.packageinstaller|com\.google\.android\.packageinstaller)$'
        echo '##selinux'; getenforce 2>/dev/null
        echo '##listen'; netstat -tuna 2>/dev/null | awk '/^tcp.*LISTEN/ { print ${'$'}1, ${'$'}4 } /^udp/ { print ${'$'}1, ${'$'}4 }'
        echo '##adb'; echo "USB debugging: ${'$'}(settings get global adb_enabled 2>/dev/null)"; echo "Wireless debugging: ${'$'}(settings get global adb_wifi_enabled 2>/dev/null)"
          echo "adb TCP port: ${'$'}(getprop service.adb.tcp.port 2>/dev/null)"
          echo "adb listen address: ${'$'}(getprop service.adb.listen_addrs 2>/dev/null)"
        echo '##net'; echo "Always-on VPN: ${'$'}(settings get secure always_on_vpn_app 2>/dev/null)"
          echo "Private DNS: ${'$'}(settings get global private_dns_mode 2>/dev/null) ${'$'}(settings get global private_dns_specifier 2>/dev/null)"
          echo "HTTP proxy: ${'$'}(settings get global http_proxy 2>/dev/null)"
    """.trimIndent()

    suspend fun phoneCheck(ctx: Context? = null): List<Finding> {
        val isRoot = Root.isRootCached()
        val hasShizuku = !isRoot && ShizukuBridge.currentBinder() != null
        val r = when {
            isRoot -> Root.run(CHECK, 60)
            hasShizuku -> ShizukuBridge.run(CHECK_SHIZUKU, 60)
            else -> null
        }
        if (r == null || r.out.isBlank()) {
            // Pure zero-root, zero-Shizuku native Android audit via PackageManager + Settings.
            val st = readDeviceState(ctx)
            val a11y = ctx?.let { runCatching { Settings.Secure.getString(it.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull() }
                ?.split(':')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val sideloaded = ctx?.let {
                runCatching {
                    val pm = it.packageManager
                    pm.getInstalledApplications(0)
                        .filter { ai -> (ai.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                        .mapNotNull { ai ->
                            val installer = if (Build.VERSION.SDK_INT >= 30) {
                                runCatching { pm.getInstallSourceInfo(ai.packageName).installingPackageName }.getOrNull()
                            } else {
                                @Suppress("DEPRECATION") runCatching { pm.getInstallerPackageName(ai.packageName) }.getOrNull()
                            }
                            if (installer == null || installer in setOf("com.android.shell", "com.android.packageinstaller", "com.google.android.packageinstaller")) {
                                "${ai.packageName}  installer=${installer ?: "null"}"
                            } else null
                        }.sorted()
                }.getOrDefault(emptyList())
            }.orEmpty()
            val adbLines = listOf(
                "USB debugging: ${if (st.adbUsb) 1 else 0}",
                "Wireless debugging: ${if (st.adbWifi) 1 else 0}",
            )
            val netLines = listOf(
                "Always-on VPN: ${st.vpnApp.ifBlank { "none" }}",
                "Private DNS: ${st.privateDnsMode.ifBlank { "auto" }} ${st.privateDnsHost}".trim(),
                "HTTP proxy: ${st.httpProxy.ifBlank { "none" }}",
            )
            return listOf(
                Finding("Accessibility services", a11y, warn = a11y.isNotEmpty(),
                    note = "Can read the screen and act for you. Keep only ones you trust."),
                Finding("Sideloaded apps (not from a store)", sideloaded,
                    note = "Installed via adb or APK file (checked natively via PackageManager)."),
                Finding("SELinux", listOf(st.selinux), warn = !st.selinuxEnforcing && st.selinux != "?",
                    note = "Authorize Shizuku under Linux to also inspect listening sockets, device admins and notification listeners."),
                Finding("ADB", adbLines, warn = st.adbUsb || st.adbWifi),
                Finding("VPN, DNS and proxy", netLines),
            )
        }
        val sec = linkedMapOf<String, MutableList<String>>()
        var cur = ""
        for (l in r.out.lines()) {
            if (l.startsWith("##")) { cur = l.drop(2); sec[cur] = mutableListOf() }
            else if (l.isNotBlank() && l.trim() != "null") sec.getOrPut(cur) { mutableListOf() } += l.trim()
        }
        fun s(k: String) = sec[k].orEmpty()
        val selinux = s("selinux")
        val adb = s("adb")
        return buildList {
            if (isRoot) {
                add(Finding("Apps that used root today", s("root"), note = "From KernelSU's su log. Revoke in KernelSU-Next → Superuser."))
            }
            add(Finding("Accessibility services", s("a11y"), warn = s("a11y").isNotEmpty(),
                note = "Can read the screen and act for you. Keep only ones you trust."))
            add(Finding("Device admins", s("admin"), warn = s("admin").isNotEmpty(), note = "Can lock or wipe the phone."))
            add(Finding("Notification listeners", s("notif"), note = "Read every notification (2FA codes, messages)."))
            add(Finding("Sideloaded apps (not from a store)", s("sideload"),
                note = "Installed by adb or an APK file; installer=null also covers ROM-preinstalled updates."))
            add(Finding("SELinux", selinux, warn = selinux.firstOrNull()?.equals("Enforcing", true) != true,
                note = if (isRoot) "Permissive usually means an app ran setenforce 0 (NetHunter does)." else "Checked via Shizuku (uid=2000)."))
            add(Finding("Listening sockets", s("listen"), note = "Protocol, address:port. Details: Recon → Sockets."))
            add(Finding("ADB", adb, warn = adb.any { it.endsWith(": 1") || (it.startsWith("adb TCP port") && it.substringAfter(": ").isNotBlank() && it.substringAfter(": ") != "-1") ||
                (it.startsWith("adb listen address") && it.substringAfter(": ").isNotBlank()) }))
            add(Finding("VPN, DNS and proxy", s("net")))
        }
    }
}

private fun computeDefenseScore(st: Blue.DeviceState?, report: List<Blue.Finding>?): Int {
    if (st == null) return 0
    var score = 40
    if (st.selinuxEnforcing) score += 25 else if (st.selinux != "?") score -= 15
    if (!st.adbAnyOn) score += 15 else score -= 10
    if (st.privateDnsMode == "hostname") score += 10 else if (st.privateDnsMode == "opportunistic") score += 5
    if (!st.proxyActive) score += 5
    if (st.vpnApp.isNotBlank()) score += 5
    if (report != null) {
        val warns = report.count { it.warn }
        score = (score - warns * 8).coerceIn(10, 100)
    }
    return score.coerceIn(0, 100)
}

private fun monitorIcon(title: String): ImageVector = when {
    title.contains("Security", true) -> Icons.Default.Security
    title.contains("connection", true) -> Icons.Default.Lan
    title.contains("socket", true) -> Icons.Default.Radar
    title.contains("AVC", true) -> Icons.Default.BugReport
    title.contains("KSU", true) || title.contains("Root", true) -> Icons.Default.AdminPanelSettings
    else -> Icons.Default.Speed
}

private fun monitorAccent(title: String): Color = when {
    title.contains("Security", true) -> KaeruTokens.Emerald
    title.contains("connection", true) -> KaeruTokens.Cyan
    title.contains("socket", true) -> KaeruTokens.Violet
    title.contains("AVC", true) -> KaeruTokens.Crimson
    title.contains("KSU", true) || title.contains("Root", true) -> KaeruTokens.Amber
    else -> KaeruTokens.Emerald
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlueQuick(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizukuRev = ShizukuBridge.revision.value
    var state by remember { mutableStateOf<Blue.DeviceState?>(null) }
    var busySetting by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<List<Blue.Finding>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    var monitorOutput by remember { mutableStateOf<Pair<String, String>?>(null) }
    val isRoot = model.rootOk.value == true
    val shizukuReady = !isRoot && ShizukuBridge.cachedStatus(ctx).state == ShizukuState.READY

    fun refreshState() {
        scope.launch {
            busySetting = true
            state = Blue.readDeviceState(ctx)
            busySetting = false
        }
    }

    fun applySetting(action: suspend () -> Root.Result, okMsg: String? = null) {
        scope.launch {
            busySetting = true
            val r = action()
            state = Blue.readDeviceState(ctx)
            busySetting = false
            if (!r.ok) model.message.value = (r.err + "\n" + r.out).trim().ifBlank { "Setting change failed (${r.code})" }
            else if (okMsg != null) model.message.value = okMsg
        }
    }

    LaunchedEffect(model.rootOk.value, shizukuRev) {
        refreshState()
    }

    val st = state
    val defenseScore = computeDefenseScore(st, report)
    val scoreColor = when {
        defenseScore >= 80 -> KaeruTokens.Emerald
        defenseScore >= 55 -> KaeruTokens.Amber
        else -> KaeruTokens.Crimson
    }
    val warnCount = report?.count { it.warn } ?: 0

    // ---------------------------------------------------------------- Defense Dashboard Hero
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        KaeruCard(accent = scoreColor) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ScoreRing(
                    score = defenseScore,
                    label = "DEFENSE",
                    subtitle = if (st == null) "Loading" else if (warnCount > 0) "$warnCount warn" else "Hardened",
                    color = scoreColor,
                    size = 98.dp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("BLUE TEAM DEFENSE", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp, color = KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                        TextButton(enabled = !busySetting, onClick = { refreshState() }) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(stringResource(R.string.refresh), fontSize = 11.sp)
                        }
                    }
                    Text(
                        when {
                            st == null -> "Reading live posture…"
                            defenseScore >= 80 -> "Strong host hardening posture."
                            defenseScore >= 55 -> "Moderate posture — review warnings below."
                            else -> "Weakened controls detected — enforce hardening."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(
                            if (isRoot) "ROOT" else if (shizukuReady) "SHIZUKU" else "READ-ONLY",
                            if (isRoot) KaeruTokens.Emerald else if (shizukuReady) KaeruTokens.Cyan else KaeruTokens.SlateMuted,
                        )
                        if (st?.vpnApp?.isNotBlank() == true) StatusPill("VPN LOCK", KaeruTokens.Violet)
                        if (report != null) StatusPill(if (warnCount == 0) "AUDIT CLEAN" else "$warnCount WARN", if (warnCount == 0) KaeruTokens.Emerald else KaeruTokens.Amber)
                    }
                }
            }
        }

        // KPI Row
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile(
                "SELinux",
                when {
                    st == null -> "…"
                    st.selinuxEnforcing -> "ENF"
                    else -> "PERM"
                },
                if (st?.selinuxEnforcing == true) KaeruTokens.Emerald else KaeruTokens.Crimson,
                Icons.Default.Shield,
                Modifier.weight(1f),
            )
            MetricTile(
                "ADB",
                if (st == null) "…" else if (st.adbAnyOn) "ON" else "OFF",
                if (st?.adbAnyOn == true) KaeruTokens.Amber else KaeruTokens.Emerald,
                Icons.Default.Usb,
                Modifier.weight(1f),
            )
            MetricTile(
                "DNS",
                when (st?.privateDnsMode) {
                    "hostname" -> "DoT"
                    "opportunistic", "" -> "AUTO"
                    "off" -> "OFF"
                    else -> "—"
                },
                when (st?.privateDnsMode) {
                    "hostname" -> KaeruTokens.Emerald
                    "opportunistic", "" -> KaeruTokens.Cyan
                    else -> KaeruTokens.Amber
                },
                Icons.Default.Dns,
                Modifier.weight(1f),
            )
            MetricTile(
                "Proxy",
                if (st == null) "…" else if (st.proxyActive) "SET" else "CLR",
                if (st?.proxyActive == true) KaeruTokens.Amber else KaeruTokens.Emerald,
                Icons.Default.VpnLock,
                Modifier.weight(1f),
            )
        }

        // ---------------------------------------------------------------- quick settings
        Panel(
            stringResource(R.string.quick_settings),
            icon = Icons.Default.Tune,
            tone = Tone.INFO,
            action = {
                st?.let {
                    StatusPill(
                        if (it.selinuxEnforcing && !it.adbAnyOn) "LOCKED" else "REVIEW",
                        if (it.selinuxEnforcing && !it.adbAnyOn) KaeruTokens.Emerald else KaeruTokens.Amber,
                    )
                }
            },
        ) {
            if (busySetting && st == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (st != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(
                            1.dp,
                            (if (st.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson).copy(alpha = 0.30f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background((if (st.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (st.selinuxEnforcing) Icons.Default.Lock else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (st.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.selinux), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            st.selinux + if (!st.selinuxEnforcing) " (weakened — tap Enforce)" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (st.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson,
                        )
                    }
                    if (!st.selinuxEnforcing && isRoot) {
                        Button(enabled = !busySetting, onClick = { applySetting({ Blue.setSelinuxEnforcing() }) }) {
                            Text(stringResource(R.string.enforce))
                        }
                    } else {
                        StatusPill(if (st.selinuxEnforcing) "ENFORCING" else st.selinux.uppercase(), if (st.selinuxEnforcing) KaeruTokens.Emerald else KaeruTokens.Crimson)
                    }
                }
                if (!isRoot) {
                    Text(
                        if (shizukuReady) "Shizuku active (uid=2000): settings toggles, phone check and snapshots enabled."
                        else "Read-only without root. Authorize Shizuku under Linux to toggle settings & inspect sockets.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (shizukuReady) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                ActionRow(
                    title = "Debugging (ADB)",
                    subtitle = when {
                        !st.adbAnyOn -> "Off"
                        st.osMode == "hardened" -> "On, although Hardened mode turns it off"
                        else -> "On. Turn it off when you are not using it"
                    },
                    leads = true,
                ) { model.go(Page.PHONE) }
                ThinDivider()
                val dnsSummary = when (st.privateDnsMode) {
                    "off" -> "Off"
                    "hostname" -> st.privateDnsHost.ifBlank { "Custom hostname" }
                    "opportunistic", "" -> "Auto (opportunistic)"
                    else -> st.privateDnsMode
                }
                Text(stringResource(R.string.private_dns_1_s, dnsSummary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = st.privateDnsMode == "off",
                        onClick = { applySetting({ Blue.setPrivateDns("off") }) },
                        label = { Text(stringResource(R.string.off)) },
                    )
                    FilterChip(
                        selected = st.privateDnsMode == "opportunistic" || st.privateDnsMode.isBlank(),
                        onClick = { applySetting({ Blue.setPrivateDns("opportunistic") }) },
                        label = { Text(stringResource(R.string.auto)) },
                    )
                    FilterChip(
                        selected = st.privateDnsMode == "hostname" && st.privateDnsHost == "dns.quad9.net",
                        onClick = { applySetting({ Blue.setPrivateDns("hostname", "dns.quad9.net") }) },
                        label = { Text(stringResource(R.string.quad9)) },
                    )
                    FilterChip(
                        selected = st.privateDnsMode == "hostname" && st.privateDnsHost == "1dot1dot1dot1.cloudflare-dns.com",
                        onClick = { applySetting({ Blue.setPrivateDns("hostname", "1dot1dot1dot1.cloudflare-dns.com") }) },
                        label = { Text(stringResource(R.string.cloudflare)) },
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AssistChip(
                        onClick = { applySetting({ Blue.setHttpProxy(null) }, "HTTP proxy cleared.") },
                        label = { Text(if (st.proxyActive) "Clear proxy (${st.httpProxy})" else "Clear HTTP proxy") },
                    )
                    AssistChip(
                        onClick = { applySetting({ Blue.flushArp() }, "ARP / neighbor cache flushed.") },
                        label = { Text(stringResource(R.string.flush_arp)) },
                    )
                    AssistChip(
                        onClick = { model.reconTab.value = 5; model.go(Page.RECON) },
                        label = { Text(stringResource(R.string.device_audit)) },
                    )
                    AssistChip(
                        onClick = { model.reconTab.value = 3; model.go(Page.RECON) },
                        label = { Text(stringResource(R.string.sockets)) },
                    )
                }
            }
        }

        // ---------------------------------------------------------------- phone check
        SectionHeader(stringResource(R.string.phone_check), count = report?.size, accent = KaeruTokens.Cyan)
        KaeruCard(accent = if (report != null && warnCount > 0) KaeruTokens.Amber else null) {
            Text(
                stringResource(R.string.who_has_root_accessibility_or_admin_acce),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(enabled = !checking, modifier = Modifier.fillMaxWidth(), onClick = {
                checking = true
                scope.launch { report = Blue.phoneCheck(ctx); checking = false }
            }) {
                Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (checking) "Checking…" else if (report == null) "Run phone check" else "Run again")
            }
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        report?.let { list ->
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in list) {
                        val accent = when {
                            f.warn -> KaeruTokens.Amber
                            f.lines.isEmpty() -> KaeruTokens.Emerald
                            else -> KaeruTokens.Cyan
                        }
                        KaeruCard(accent = accent) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(accent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (f.warn) Icons.Default.Warning else Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Text(f.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                                StatusPill(if (f.lines.isEmpty()) "CLEAN" else "${f.lines.size}", accent)
                            }
                            if (f.lines.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF070B0F))
                                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    for (l in f.lines.take(40)) {
                                        Text(l, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                    if (f.lines.size > 40) {
                                        Text(stringResource(R.string.s_1_s_more, f.lines.size - 40), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (f.note.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(f.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- live monitors
        val monitors = if (isRoot) Blue.MONITORS else Blue.SHIZUKU_MONITORS
        SectionHeader(stringResource(R.string.live_monitors), count = monitors.size, accent = KaeruTokens.Emerald)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            monitors.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (title, cmd) ->
                        val mAccent = monitorAccent(title)
                        Card(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = isRoot || !busySetting) {
                                    if (isRoot) {
                                        Sessions.open(title, cmd); model.go(Page.TERMINAL)
                                    } else if (!shizukuReady) {
                                        model.message.value = "Authorize Shizuku under Linux to run $title without root."
                                    } else {
                                        scope.launch {
                                            busySetting = true
                                            val r = ShizukuBridge.run(cmd, 30)
                                            busySetting = false
                                            val txt = (r.out.ifBlank { r.err }).trim().ifBlank { "(no output)" }
                                            monitorOutput = title to txt
                                        }
                                    }
                                },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            border = BorderStroke(1.dp, mAccent.copy(alpha = 0.28f)),
                        ) {
                            Row(
                                Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(mAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(monitorIcon(title), contentDescription = null, tint = mAccent, modifier = Modifier.size(16.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                    Text(if (isRoot) "Live stream" else "Snapshot", fontSize = 10.sp, color = mAccent)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        // ---------------------------------------------------------------- inline variables + defensive tools
        RoleVarsCard(model, Blue.ROLE_VARS)

        SectionHeader(stringResource(R.string.defensive_tools), count = Blue.TOOLS.size, accent = KaeruTokens.Cyan)
        RoleChrootRow(chroot) { chroot = it }
        RoleToolList(model, "blue", Blue.TOOLS) { t ->
            if (t.gui) model.launchGui(chroot, t.title, t.cmd) else model.run(chroot, t.title, Blue.wrapped(chroot, t))
        }
    }

    monitorOutput?.let { (title, txt) ->
        AlertDialog(
            onDismissRequest = { monitorOutput = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(monitorIcon(title), contentDescription = null, tint = monitorAccent(title), modifier = Modifier.size(20.dp))
                    Text(title)
                }
            },
            text = {
                SelectionContainer {
                    Text(
                        txt,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 420.dp)
                            .background(Color(0xFF070B0F), RoundedCornerShape(10.dp))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { org.froggerpro.common.copyText(ctx, title, txt) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }
            },
            confirmButton = { TextButton(onClick = { monitorOutput = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}
