// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Blue team side of the Quick tab: live device hardening quick settings (SELinux, ADB USB/Wi-Fi/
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

object Blue {
    /** A defensive or role tool run inside a chroot terminal. [exe] is checked first; [pkg] per chroot. */
    data class Tool(val title: String, val desc: String, val exe: String, val kaliPkg: String,
                    val archPkg: String, val cmd: String, val gui: Boolean = false)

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
        c.usesPacman -> t.archPkg
        c.usesApk -> ALPINE[t.exe] ?: t.kaliPkg
        else -> t.kaliPkg
    }

    /** Shell prefix that offers to install [t] when its executable is missing (exits 127 if declined). */
    fun installCheck(c: Chroot, t: Tool): String {
        val spec = pkgSpec(c, t)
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
        val adbTcpPort: String = "",
        val privateDnsMode: String = "",
        val privateDnsHost: String = "",
        val httpProxy: String = "",
        val stayAwake: Boolean = false,
        val verifyAdb: Boolean = true,
        val vpnApp: String = "",
    ) {
        val selinuxEnforcing get() = selinux.equals("Enforcing", true)
        val adbTcpActive get() = adbTcpPort.isNotBlank() && adbTcpPort != "-1" && adbTcpPort != "0"
        val proxyActive get() = httpProxy.isNotBlank() && httpProxy != ":0" && httpProxy != "null"
    }

    private val STATE_SCRIPT = """
        echo "selinux=${'$'}(getenforce 2>/dev/null)"
        echo "osmode=${'$'}(cat /data/local/kaeru/mode 2>/dev/null)"
        echo "adb_usb=${'$'}(settings get global adb_enabled 2>/dev/null)"
        echo "adb_wifi=${'$'}(settings get global adb_wifi_enabled 2>/dev/null)"
        echo "adb_tcp=${'$'}(getprop service.adb.tcp.port 2>/dev/null)"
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
            adbTcpPort = clean("adb_tcp"),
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
    suspend fun setAdbTcp(port: Int): Root.Result =
        Root.run("setprop service.adb.tcp.port $port && stop adbd && start adbd", 20)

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
                    note = "Authorize Shizuku on the Chroots tab to also inspect listening sockets, device admins and notification listeners."),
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
            add(Finding("ADB", adb, warn = adb.any { it.endsWith(": 1") || (it.startsWith("adb TCP port") && it.substringAfter(": ").isNotBlank() && it.substringAfter(": ") != "-1") }))
            add(Finding("VPN, DNS and proxy", s("net")))
        }
    }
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

    // ---------------------------------------------------------------- quick settings
    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.quick_settings), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(enabled = !busySetting, onClick = { refreshState() }) { Text(stringResource(R.string.refresh)) }
            }
            if (busySetting && state == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            val st = state
            if (st != null) {
                // SELinux status + one-tap Enforce
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.selinux), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            st.selinux + if (!st.selinuxEnforcing) " (weakened — tap Enforce)" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (st.selinuxEnforcing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                    if (!st.selinuxEnforcing && isRoot) {
                        Button(enabled = !busySetting, onClick = { applySetting({ Blue.setSelinuxEnforcing() }) }) {
                            Text(stringResource(R.string.enforce))
                        }
                    }
                }
                if (!isRoot) {
                    Text(
                        if (shizukuReady) "Shizuku active (uid=2000): settings toggles, phone check and snapshots enabled."
                        else "Read-only without root. Authorize Shizuku on the Chroots tab to toggle settings & inspect sockets.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (shizukuReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitchRow(
                    title = "USB debugging (ADB)",
                    subtitle = when {
                        st.adbUsb && st.osMode == "hardened" -> "On — overrides HARDENED lockdown (ADB was meant to be off)"
                        st.adbUsb -> "On — turn off when untrusted USB hosts are nearby"
                        else -> "Off"
                    },
                    checked = st.adbUsb,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setAdbUsb(on) }) },
                )
                SettingSwitchRow(
                    title = "Wireless debugging",
                    subtitle = if (st.adbWifi) "On — listening on Wi-Fi" else "Off",
                    checked = st.adbWifi,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setAdbWifi(on) }) },
                )
                if (st.adbTcpActive) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.adb_over_tcp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.listening_on_port_1_s, st.adbTcpPort), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        OutlinedButton(enabled = !busySetting, onClick = { applySetting({ Blue.setAdbTcp(-1) }) }) {
                            Text(stringResource(R.string.close_port))
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val dnsSummary = when (st.privateDnsMode) {
                    "off" -> "Off"
                    "hostname" -> st.privateDnsHost.ifBlank { "Custom hostname" }
                    "opportunistic", "" -> "Auto (opportunistic)"
                    else -> st.privateDnsMode
                }
                Text(stringResource(R.string.private_dns_1_s, dnsSummary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { applySetting({ Blue.setHttpProxy(null) }, "HTTP proxy cleared.") },
                        label = { Text(if (st.proxyActive) "Clear proxy (${st.httpProxy})" else "Clear HTTP proxy") },
                    )
                    AssistChip(
                        onClick = { applySetting({ Blue.flushArp() }, "ARP / neighbor cache flushed.") },
                        label = { Text(stringResource(R.string.flush_arp)) },
                    )
                    AssistChip(
                        onClick = { model.reconTab.value = 5; model.tab.value = Tab.RECON },
                        label = { Text(stringResource(R.string.device_audit)) },
                    )
                    AssistChip(
                        onClick = { model.reconTab.value = 3; model.tab.value = Tab.RECON },
                        label = { Text(stringResource(R.string.sockets)) },
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- phone check
    Text(stringResource(R.string.phone_check), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    Text(stringResource(R.string.who_has_root_accessibility_or_admin_acce),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(enabled = !checking, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), onClick = {
        checking = true
        scope.launch { report = Blue.phoneCheck(ctx); checking = false }
    }) { Text(if (checking) "Checking…" else if (report == null) "Run phone check" else "Run again") }
    if (checking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
    report?.let { list ->
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                for (f in list) {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = if (f.warn) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                                 else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, if (f.warn) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(f.title + if (f.lines.isEmpty()) ": none" else " (${f.lines.size})", fontWeight = FontWeight.SemiBold)
                            for (l in f.lines.take(40)) Text(l, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            if (f.lines.size > 40) Text(stringResource(R.string.s_1_s_more, f.lines.size - 40), fontSize = 12.sp)
                            if (f.note.isNotEmpty()) Text(f.note, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- live monitors
    Text(stringResource(R.string.live_monitors), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    if (isRoot) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((title, cmd) in Blue.MONITORS) OutlinedButton(onClick = {
                Sessions.open(title, cmd); model.tab.value = Tab.TERMINAL
            }) { Text(title) }
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((title, cmd) in Blue.SHIZUKU_MONITORS) OutlinedButton(
                enabled = !busySetting,
                onClick = {
                    if (!shizukuReady) {
                        model.message.value = "Authorize Shizuku on the Chroots tab to run $title without root."
                        return@OutlinedButton
                    }
                    scope.launch {
                        busySetting = true
                        val r = ShizukuBridge.run(cmd, 30)
                        busySetting = false
                        val txt = (r.out.ifBlank { r.err }).trim().ifBlank { "(no output)" }
                        monitorOutput = title to txt
                    }
                },
            ) { Text(title) }
        }
    }

    // ---------------------------------------------------------------- inline variables + defensive tools
    RoleVarsCard(model, Blue.ROLE_VARS)

    Text(stringResource(R.string.defensive_tools), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
    RoleChrootRow(chroot) { chroot = it }
    RoleToolList("blue", Blue.TOOLS) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd) else model.run(chroot, t.title, Blue.wrapped(chroot, t))
    }
    Spacer(Modifier.height(20.dp))

    monitorOutput?.let { (title, txt) ->
        AlertDialog(
            onDismissRequest = { monitorOutput = null },
            title = { Text(title) },
            text = {
                SelectionContainer {
                    Text(
                        txt,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 420.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(8.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { monitorOutput = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}
