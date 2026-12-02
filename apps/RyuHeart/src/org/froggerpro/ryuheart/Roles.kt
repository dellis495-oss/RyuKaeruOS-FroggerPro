// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Quick tab organised by role, like Athena OS's "Choose your Role". Each role is a curated set
// of quick settings and actions for authorised testing on this device/network: Red Teamer keeps
// the favorites/GUI/recent/variables workspace, Blue Teamer (Blue.kt) has device hardening toggles
// and defensive monitors/tools, OSINT Specialist has Recon shortcuts + Tor/output-save quick
// settings, Mobile Analyst has proxy/ADB/app-pull quick settings, and the rest launch standard
// tools in a chroot pointed at the user's own variables ($TARGET, $URL, $DOMAIN, $APK, $PKG,
// $USERNAME, $EMAIL, $PHONE, $HASHFILE, $FILE). Missing tools offer to install themselves.
package org.froggerpro.ryuheart

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import kotlinx.coroutines.launch

/** A role: a label (with an emoji tag like Athena's menu), its relevant variables, and tools. */
enum class Role(
    val tag: String,
    val label: String,
    val blurb: String,
    val tools: List<Blue.Tool> = emptyList(),
    val roleVars: List<String> = emptyList(),
) {
    RED("🗡️", "Red Teamer", "Your favorites, graphical tools, recent commands and variables."),
    BLUE("🛡️", "Blue Teamer", "Device hardening toggles, phone check, live monitors and defensive tools."),

    DARK("🕶️", "Dark / Anonymity", "Deep web analysis, Tor kill-switch, RAM overlays and metadata hygiene.", listOf(
        Blue.Tool("Onion HTTP/TLS probe", "Fetch headers and redirects of \$ONION / \$URL via Tor SOCKS5h", "curl", "curl", "curl",
            "t=\"\${ONION:-\${URL:?set ONION or URL}}\"; case \"\$t\" in http://*|https://*) u=\"\$t\" ;; *) u=\"http://\$t\" ;; esac; curl -sSI --max-time 30 --socks5-hostname 127.0.0.1:9050 \"\$u\""),
        Blue.Tool("Onion endpoints check", "Inspect robots.txt and status codes on \$ONION over Tor SOCKS5h", "curl", "curl", "curl",
            "t=\"\${ONION:-\${URL:?set ONION or URL}}\"; case \"\$t\" in http://*|https://*) u=\"\${t%/}\" ;; *) u=\"http://\${t%/}\" ;; esac; for p in '' '/robots.txt' '/sitemap.xml'; do echo \"=== \$u\$p ===\"; curl -sS --max-time 25 --socks5-hostname 127.0.0.1:9050 -o /dev/null -w 'HTTP %{http_code} (size %{size_download}B, %{time_total}s)\\n' \"\$u\$p\"; done"),
        Blue.Tool("OnionScan", "Audit hidden service \$ONION for misconfigurations and leak indicators", "onionscan", "onionscan", "onionscan",
            "onionscan --torProxyAddress=127.0.0.1:9050 \"\${ONION:?set ONION}\""),
        Blue.Tool("TorBot", "Analyze and map links on \$ONION over Tor", "torbot", "torbot", "torbot",
            "torbot -u \"\${ONION:?set ONION}\" --info"),
        Blue.Tool("Strip metadata (mat2)", "Remove identifying metadata from \$FILE before sharing", "mat2", "mat2", "mat2",
            "mat2 --show \"\${FILE:?set FILE}\" && mat2 \"\${FILE}\""),
        Blue.Tool("Strip EXIF (exiftool)", "Wipe all EXIF/XMP/IPTC tags in-place from \$FILE", "exiftool", "libimage-exiftool-perl", "perl-image-exiftool",
            "exiftool -all= -overwrite_original \"\${FILE:?set FILE}\" && exiftool \"\${FILE}\""),
        Blue.Tool("Tor-routed Firefox (RAM)", "Ephemeral Firefox inside RAM overlay routed via SOCKS5h 127.0.0.1:9050 (zero disk writes)", "firefox-esr", "firefox-esr", "firefox",
            "if [ \"\${KAERU_DARK_OVERLAY:-0}\" != 1 ] && ! awk '\$2 == \"/mnt/dark-tmp\" && \$3 == \"tmpfs\" { ok=1 } END { exit !ok }' /proc/mounts 2>/dev/null; then " +
                "echo '[dark] ERROR: RAM overlay /mnt/dark-tmp not mounted; refusing to write Firefox profile to disk' >&2; exit 1; fi; " +
                "p=/mnt/dark-tmp/dark-ff; rm -rf \"\$p\" && mkdir -p \"\$p\" && chmod 700 \"\$p\"; " +
                "printf 'user_pref(\"network.proxy.type\",1);\\nuser_pref(\"network.proxy.socks\",\"127.0.0.1\");\\nuser_pref(\"network.proxy.socks_port\",9050);\\nuser_pref(\"network.proxy.socks_remote_dns\",true);\\nuser_pref(\"browser.privatebrowsing.autostart\",true);\\nuser_pref(\"browser.cache.disk.enable\",false);\\nuser_pref(\"media.peerconnection.enabled\",false);\\n' > \"\$p/user.js\"; " +
                "ff=\$(command -v firefox-esr || command -v firefox); [ -n \"\$ff\" ] && exec \"\$ff\" --no-remote -profile \"\$p\"",
            gui = true),
        Blue.Tool("Tor exit & logs", "Inspect Tor daemon status, exit IP and recent circuit events", "curl", "curl", "curl",
            "curl -s --max-time 15 --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip; echo; tail -n 15 /tmp/tor.log 2>/dev/null || true"),
    ), listOf("ONION", "URL", "FILE")),

    WIRELESS("📡", "Wireless / RF", "External Wi-Fi adapters, monitor mode, BLE and SDR diagnostics.", listOf(
        Blue.Tool("List adapters & bands", "Show USB adapters, PHY capabilities and active wireless interfaces", "iw", "iw", "iw",
            "iw dev; echo; iw list | grep -E 'Wiphy|Supported interface modes' -A 8 | head -n 45"),
        Blue.Tool("Channel survey (airodump)", "Passive 802.11 survey on \$IFACE (Ctrl-C stops)", "airodump-ng", "aircrack-ng", "aircrack-ng",
            "airodump-ng \"\${IFACE:-wlan1}\""),
        Blue.Tool("Passive capture (tcpdump)", "Capture 802.11 management frames on \$IFACE to Download", "tcpdump", "tcpdump", "tcpdump",
            "d=/mnt/sdcard/Download; [ -d \"\$d\" ] || d=/root; f=\"\$d/rf-\$(date +%H%M%S).pcap\"; echo \"Writing \$f\"; tcpdump -i \"\${IFACE:-wlan1}\" -w \"\$f\""),
        Blue.Tool("Kismet (RF survey)", "Start Kismet wireless/BT/SDR passive survey on \$IFACE", "kismet", "kismet", "kismet",
            "kismet -c \"\${IFACE:-wlan1}\""),
        Blue.Tool("Bluetooth / BLE scan", "Discover nearby Bluetooth & BLE beacons", "hcitool", "bluez", "bluez-utils",
            "hciconfig -a 2>/dev/null; timeout 15 hcitool lescan 2>/dev/null || bluetoothctl --timeout 15 scan on"),
        Blue.Tool("SDR 433/915 MHz (rtl_433)", "Decode ISM-band telemetry with a USB RTL-SDR dongle", "rtl_433", "rtl-433", "rtl-433",
            "rtl_433"),
        Blue.Tool("Wireshark (RF)", "Open Wireshark on the display for 802.11/BLE packet inspection", "wireshark", "wireshark", "wireshark-qt",
            "wireshark", gui = true),
    ), listOf("IFACE", "TARGET", "HASHFILE")),

    HARDWARE("🔌", "Hardware & USB", "USB ConfigFS gadgets, OTG serial consoles and embedded device diagnostics.", listOf(
        Blue.Tool("USB bus inventory", "Inspect attached USB OTG devices and kernel drivers", "lsusb", "usbutils", "usbutils",
            "lsusb -v 2>/dev/null | grep -E '^Bus|idVendor|idProduct|iProduct|bInterfaceClass' | head -n 80"),
        Blue.Tool("Serial console (picocom)", "Open 115200-baud UART console on /dev/ttyUSB0 or /dev/ttyACM0", "picocom", "picocom", "picocom",
            "dev=\$(ls /dev/ttyUSB* /dev/ttyACM* 2>/dev/null | head -n 1); [ -n \"\$dev\" ] || { echo 'No USB serial adapter found'; exit 1; }; echo \"Connecting to \$dev (Ctrl-A Ctrl-X to exit)\"; picocom -b 115200 \"\$dev\""),
        Blue.Tool("USB Ethernet status", "Inspect rndis0 / usb0 link, IP and neighbors", "ip", "iproute2", "iproute2",
            "ip -br addr show; echo; ip neigh show"),
        Blue.Tool("ESP flasher info (esptool)", "Read chip ID and MAC of an attached ESP32/ESP8266 over OTG", "esptool", "esptool", "esptool",
            "esptool chip_id"),
        Blue.Tool("Firmware extract (binwalk)", "Analyze and extract firmware image in \$FILE", "binwalk", "binwalk", "binwalk",
            "binwalk -Me \"\${FILE:?set FILE}\""),
        Blue.Tool("Proxmark3 client", "Connect to an attached Proxmark3 over USB OTG", "pm3", "proxmark3", "proxmark3",
            "pm3"),
    ), listOf("IFACE", "TARGET", "FILE")),

    CLOUD_API("☁️", "Cloud & API", "REST/GraphQL inspection, JWT verification, secret and config auditing.", listOf(
        Blue.Tool("API headers & CORS", "Inspect HTTP methods, CORS and security headers on \$URL", "curl", "curl", "curl",
            "curl -sSI -X OPTIONS -H 'Origin: https://example.com' -H \"Authorization: \${TOKEN:-}\" \"\${URL:?set URL}\""),
        Blue.Tool("JWT inspect (jwt_tool)", "Decode and audit structure/claims of \$TOKEN", "jwt_tool", "jwt-tool", "jwt-tool",
            "t=\"\${TOKEN:?set TOKEN}\"; jwt_tool \"\${t#Bearer }\""),
        Blue.Tool("Parameter discovery (arjun)", "Discover undocumented HTTP query/JSON parameters on \$URL", "arjun", "arjun", "arjun",
            "arjun -u \"\${URL:?set URL}\""),
        Blue.Tool("Secret scan (gitleaks)", "Scan local repo/path in \$FILE for exposed credentials", "gitleaks", "gitleaks", "gitleaks",
            "gitleaks detect --source \"\${FILE:?set FILE}\" --no-git"),
        Blue.Tool("Container/IaC audit (trivy)", "Scan filesystem or config in \$FILE for CVEs & misconfigs", "trivy", "trivy", "trivy",
            "trivy fs \"\${FILE:?set FILE}\""),
        Blue.Tool("Nuclei API templates", "Run exposure and misconfiguration templates on \$URL", "nuclei", "nuclei", "nuclei",
            "nuclei -u \"\${URL:?set URL}\" -tags misconfig,exposure,token"),
    ), listOf("URL", "DOMAIN", "TOKEN", "FILE", "WORKSPACE")),

    OSINT("🕵️", "OSINT Specialist", "Passive recon, Tor routing, output capture and Recon shortcuts.", listOf(
        Blue.Tool("theHarvester", "Emails, hosts and subdomains for \$DOMAIN", "theHarvester", "theharvester", "theharvester",
            "theHarvester -d \"\${DOMAIN:?set DOMAIN}\" -b duckduckgo,crtsh,bing"),
        Blue.Tool("Subdomains (subfinder)", "Passive subdomain discovery for \$DOMAIN", "subfinder", "subfinder", "subfinder",
            "subfinder -d \"\${DOMAIN:?set DOMAIN}\" -silent"),
        Blue.Tool("Amass (passive)", "Deep passive subdomain and ASN discovery for \$DOMAIN", "amass", "amass", "amass",
            "amass enum -passive -d \"\${DOMAIN:?set DOMAIN}\""),
        Blue.Tool("DNS recon", "Records, zone transfer attempt and brute force for \$DOMAIN", "dnsrecon", "dnsrecon", "dnsrecon",
            "dnsrecon -d \"\${DOMAIN:?set DOMAIN}\""),
        Blue.Tool("DNS records (dig)", "A, AAAA, MX, TXT, NS, SOA and DMARC for \$DOMAIN", "dig", "bind9-dnsutils", "bind",
            "d=\"\${DOMAIN:?set DOMAIN}\"; for t in A AAAA MX NS TXT SOA; do echo \"=== \$t ===\"; dig +short \"\$d\" \$t; done; echo '=== DMARC ==='; dig +short \"_dmarc.\$d\" TXT"),
        Blue.Tool("whois", "Registration and ASN details for \$DOMAIN / \$TARGET", "whois", "whois", "whois",
            "whois \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
        Blue.Tool("Cert transparency (crt.sh)", "Query crt.sh certificate logs for subdomains of \$DOMAIN", "curl", "curl", "curl",
            "curl -s \"https://crt.sh/?q=%25.\${DOMAIN:?set DOMAIN}&output=json\" | grep -oE '\"name_value\":\"[^\"]+\"' | cut -d'\"' -f4 | tr '\\\\n' '\\n' | sed 's/^\\*\\.//' | sort -u"),
        Blue.Tool("Username (sherlock)", "Check social accounts for \$USERNAME", "sherlock", "sherlock", "sherlock",
            "sherlock \"\${USERNAME:?set USERNAME}\""),
        Blue.Tool("Username deep (maigret)", "Extended profile OSINT for \$USERNAME", "maigret", "maigret", "maigret",
            "maigret \"\${USERNAME:?set USERNAME}\""),
        Blue.Tool("Email OSINT (holehe)", "Find services registered to \$EMAIL", "holehe", "holehe", "holehe",
            "holehe \"\${EMAIL:?set EMAIL}\""),
        Blue.Tool("Phone OSINT (PhoneInfoga)", "Carrier and footprint scan for \$PHONE", "phoneinfoga", "phoneinfoga", "phoneinfoga",
            "phoneinfoga scan -n \"\${PHONE:?set PHONE}\""),
        Blue.Tool("Metadata (exiftool)", "All EXIF and document metadata of \$FILE", "exiftool", "libimage-exiftool-perl", "perl-image-exiftool",
            "exiftool \"\${FILE:?set FILE}\""),
        Blue.Tool("Web fingerprint", "whatweb: server, headers and tech stack for \$DOMAIN / \$TARGET", "whatweb", "whatweb", "whatweb",
            "whatweb -a 3 \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
        Blue.Tool("TLS cert & SANs", "sslscan certificate chain, SANs and ciphers for \$DOMAIN / \$TARGET", "sslscan", "sslscan", "sslscan",
            "sslscan \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
    ), listOf("DOMAIN", "TARGET", "USERNAME", "EMAIL", "PHONE", "FILE")),

    MOBILE("📱", "Mobile Analyst", "Proxy/ADB toggles, pull installed APKs, decompile and inspect.", listOf(
        Blue.Tool("Decode APK", "apktool: manifest, resources and smali of \$APK into \$APK.out", "apktool", "apktool", "apktool",
            "apktool d -f \"\${APK:?set APK to an .apk path}\" -o \"\${APK}.out\" && echo \"Decoded to \${APK}.out\""),
        Blue.Tool("Manifest + components", "aapt: permissions, package info and launchable activity of \$APK", "aapt", "aapt", "android-tools",
            "aapt dump badging \"\${APK:?set APK}\" | grep -E 'package|permission|launchable|application-label|sdkVersion'"),
        Blue.Tool("Decompile Java (jadx CLI)", "Decompile \$APK into Java source at \$APK.java", "jadx", "jadx", "jadx",
            "jadx -d \"\${APK:?set APK}.java\" \"\${APK}\" && echo \"Decompiled to \${APK}.java\""),
        Blue.Tool("jadx (GUI decompiler)", "Open \$APK in the jadx GUI decompiler", "jadx-gui", "jadx", "jadx",
            "jadx-gui \"\${APK:?set APK}\"", gui = true),
        Blue.Tool("Secrets in APK", "Grep decoded \$APK.out for URLs, API keys, JWTs and tokens", "grep", "grep", "grep",
            "d=\"\${APK:?set APK}.out\"; [ -d \"\$d\" ] || { echo 'Run Decode APK first'; exit 1; }; " +
                "grep -rnoE 'https?://[^\"<> ]+|AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}|BEGIN (RSA |EC )?PRIVATE KEY' \"\$d\" | head -n 200"),
        Blue.Tool("APK signing cert", "Print signing certificate subject, issuer and validity of \$APK", "openssl", "openssl", "openssl",
            "unzip -p \"\${APK:?set APK}\" 'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' 2>/dev/null | openssl pkcs7 -inform DER -print_certs -text | grep -E 'Subject:|Issuer:|Not Before|Not After|Public-Key|Signature Algorithm'"),
        Blue.Tool("Network security & flags", "Check debuggable, allowBackup, cleartext and network_security_config", "grep", "grep", "grep",
            "d=\"\${APK:?set APK}.out\"; [ -d \"\$d\" ] || { echo 'Run Decode APK first'; exit 1; }; " +
                "echo '=== Manifest flags ==='; grep -inE 'debuggable|allowBackup|usesCleartextTraffic|networkSecurityConfig|exported=\"true\"' \"\$d/AndroidManifest.xml\"; " +
                "f=\"\$d/res/xml/network_security_config.xml\"; [ -f \"\$f\" ] && { echo; echo '=== network_security_config.xml ==='; cat \"\$f\"; } || true"),
        Blue.Tool("Native libs (.so)", "List bundled native libraries and ELF architectures in \$APK", "unzip", "unzip", "unzip",
            "unzip -l \"\${APK:?set APK}\" 'lib/*/*.so'"),
        Blue.Tool("mitmproxy (intercept)", "Intercept proxy on \$PROXY port (pair with HTTP proxy toggle above)", "mitmproxy", "mitmproxy", "mitmproxy",
            "p=\"\${PROXY:-127.0.0.1:8080}\"; port=\"\${p##*:}\"; echo \"Listening on port \$port (Ctrl-C to stop)\"; mitmproxy -p \"\$port\""),
        Blue.Tool("ADB connect local", "Connect chroot adb to 127.0.0.1:5555 (enable ADB TCP toggle first)", "adb", "adb", "android-tools",
            "adb connect 127.0.0.1:5555 && adb devices -l"),
        Blue.Tool("Frida processes", "List installed apps and PIDs via Frida (requires frida-server on device)", "frida-ps", "python3-frida-tools", "python-frida-tools",
            "frida-ps -Uai"),
        Blue.Tool("Burp Suite", "Open Burp Suite on the display for mobile traffic interception", "burpsuite", "burpsuite", "burpsuite",
            "burpsuite", gui = true),
    ), listOf("APK", "PKG", "PROXY")),

    CRACKER("🔓", "Cracker Specialist", "Recover passwords from a hash file in \$HASHFILE with \$WORDLIST.", listOf(
        Blue.Tool("Identify hash", "Guess the hash type of the first line of \$HASHFILE", "hashid", "hashid", "hashid",
            "head -n1 \"\${HASHFILE:?set HASHFILE}\" | hashid -m"),
        Blue.Tool("John the Ripper", "Crack \$HASHFILE with \$WORDLIST", "john", "john", "john",
            "john --wordlist=\"\${WORDLIST:?set WORDLIST}\" \"\${HASHFILE:?set HASHFILE}\"; john --show \"\${HASHFILE}\""),
        Blue.Tool("hashcat", "GPU/CPU crack of \$HASHFILE (set the mode when prompted)", "hashcat", "hashcat", "hashcat",
            "echo 'Modes: hashcat --help | grep -i <type>'; hashcat -w1 \"\${HASHFILE:?set HASHFILE}\" \"\${WORDLIST:?set WORDLIST}\""),
    ), listOf("HASHFILE", "WORDLIST")),

    NETWORK("🌐", "Network Analyst", "Map and inspect hosts on \$TARGET (IP, host or your own CIDR).", listOf(
        Blue.Tool("Service scan", "nmap version + default scripts on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sV -sC -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Discover hosts", "Who is up on this Wi-Fi (netdiscover on \$IFACE)", "netdiscover", "netdiscover", "netdiscover",
            "netdiscover -i \"\${IFACE:-wlan0}\" -P"),
        Blue.Tool("Capture", "tcpdump on \$IFACE to a pcap in Download", "tcpdump", "tcpdump", "tcpdump",
            "d=/mnt/sdcard/Download; [ -d \"\$d\" ] || d=/root; tcpdump -i \"\${IFACE:-wlan0}\" -n -w \"\$d/cap-\$(date +%H%M%S).pcap\""),
        Blue.Tool("Wireshark", "Open Wireshark on the display", "wireshark", "wireshark", "wireshark-qt", "wireshark", gui = true),
    ), listOf("TARGET", "IFACE")),

    WEB("🕸️", "Web Pentester", "Test a web app at \$URL.", listOf(
        Blue.Tool("Fingerprint", "whatweb: server, CMS and tech at \$URL", "whatweb", "whatweb", "whatweb",
            "whatweb -a 3 \"\${URL:?set URL}\""),
        Blue.Tool("Server scan", "nikto: common web server issues at \$URL", "nikto", "nikto", "nikto",
            "nikto -h \"\${URL:?set URL}\""),
        Blue.Tool("Content discovery", "Directories and files under \$URL with \$WORDLIST", "ffuf", "ffuf", "ffuf",
            "ffuf -u \"\${URL:?set URL}/FUZZ\" -w \"\${WORDLIST:?set WORDLIST}\" -mc 200,204,301,302,307,401,403"),
        Blue.Tool("Burp Suite", "Open Burp Suite on the display", "burpsuite", "burpsuite", "burpsuite", "burpsuite", gui = true),
        Blue.Tool("ZAP", "Open OWASP ZAP on the display", "zaproxy", "zaproxy", "zaproxy", "zaproxy", gui = true),
    ), listOf("URL", "WORDLIST")),

    BUGBOUNTY("🐞", "Bug Bounty Hunter", "Recon-to-findings pipeline for \$DOMAIN / \$URL.", listOf(
        Blue.Tool("Subdomains", "Passive subdomains for \$DOMAIN into subs.txt", "subfinder", "subfinder", "subfinder",
            "subfinder -d \"\${DOMAIN:?set DOMAIN}\" -silent | tee \"\${WORKSPACE:-/root}/subs.txt\" | wc -l"),
        Blue.Tool("Live hosts", "Which of subs.txt answer HTTP (httpx)", "httpx", "httpx-toolkit", "httpx",
            "[ -s \"\${WORKSPACE:-/root}/subs.txt\" ] || { echo 'Run Subdomains first'; exit 1; }; httpx -l \"\${WORKSPACE:-/root}/subs.txt\" -silent | tee \"\${WORKSPACE:-/root}/live.txt\" | wc -l"),
        Blue.Tool("Nuclei", "Run nuclei templates against the live hosts", "nuclei", "nuclei", "nuclei",
            "[ -s \"\${WORKSPACE:-/root}/live.txt\" ] || { echo 'Run Live hosts first'; exit 1; }; nuclei -l \"\${WORKSPACE:-/root}/live.txt\" -severity low,medium,high,critical"),
    ), listOf("DOMAIN", "URL")),

    FORENSIC("🔍", "Forensic Analyst", "Examine a file or image set in \$FILE.", listOf(
        Blue.Tool("Identify + strings", "file type and readable strings of \$FILE", "strings", "binutils", "binutils",
            "file \"\${FILE:?set FILE}\"; echo '--- strings ---'; strings -n 8 \"\${FILE}\" | head -n 200"),
        Blue.Tool("Metadata", "exiftool: all metadata of \$FILE", "exiftool", "libimage-exiftool-perl", "perl-image-exiftool",
            "exiftool \"\${FILE:?set FILE}\""),
        Blue.Tool("Embedded data", "binwalk: signatures and extraction of \$FILE", "binwalk", "binwalk", "binwalk",
            "binwalk \"\${FILE:?set FILE}\"; echo '--- extract? ---'; binwalk -e \"\${FILE}\""),
        Blue.Tool("Carve files", "foremost: recover files from \$FILE into carved/", "foremost", "foremost", "foremost",
            "foremost -i \"\${FILE:?set FILE}\" -o /root/carved-\$(date +%H%M%S) && echo 'Done (see /root/carved-*)'"),
    ), listOf("FILE")),

    MALWARE("🧬", "Malware Analyst", "Triage a sample in \$FILE (static only).", listOf(
        Blue.Tool("ClamAV", "Scan \$FILE with ClamAV", "clamscan", "clamav", "clamav",
            "freshclam --stdout || true; clamscan \"\${FILE:?set FILE}\""),
        Blue.Tool("YARA", "Match \$YARA_RULES against \$FILE", "yara", "yara", "yara",
            "yara -r -w \"\${YARA_RULES:?set YARA_RULES}\" \"\${FILE:?set FILE}\""),
        Blue.Tool("capa", "Capabilities of \$FILE (capa)", "capa", "capa", "capa", "capa \"\${FILE:?set FILE}\""),
        Blue.Tool("radare2", "Open \$FILE in radare2 (static analysis)", "r2", "radare2", "radare2", "r2 -A \"\${FILE:?set FILE}\""),
    ), listOf("FILE", "YARA_RULES")),

    LAB("🧪", "Lab / Detonation", "Isolated container (kaeru-compartment) to run and trace a sample in \$FILE — pair with the Lab OS airgap.", listOf(
        Blue.Tool("Isolation check", "Confirm the chroot has no network route (airgap on)", "ip", "iproute2", "iproute2",
            "echo 'Routes (should be empty under Lab airgap):'; ip route 2>/dev/null; echo -n 'Default gateway: '; ip route show default 2>/dev/null | grep -q . && echo 'PRESENT - airgap OFF' || echo 'none'"),
        Blue.Tool("Hash & identify", "file type and md5/sha1/sha256 of \$FILE", "sha256sum", "coreutils", "coreutils",
            "file \"\${FILE:?set FILE}\"; for a in md5sum sha1sum sha256sum; do printf '%s: ' \"\$a\"; \"\$a\" \"\${FILE}\"; done"),
        Blue.Tool("Static strings", "readable strings of \$FILE", "strings", "binutils", "binutils",
            "strings -n 8 \"\${FILE:?set FILE}\" | head -n 200"),
        Blue.Tool("Syscall trace (strace)", "Run \$FILE under strace (file/network/process)", "strace", "strace", "strace",
            "strace -f -e trace=file,network,process \"\${FILE:?set FILE}\" 2>&1 | head -n 200"),
        Blue.Tool("Library trace (ltrace)", "Run \$FILE under ltrace", "ltrace", "ltrace", "ltrace",
            "ltrace -f \"\${FILE:?set FILE}\" 2>&1 | head -n 120"),
        Blue.Tool("Debug (radare2)", "Open \$FILE in the radare2 debugger", "r2", "radare2", "radare2",
            "r2 -d \"\${FILE:?set FILE}\""),
        Blue.Tool("Ghidra (GUI)", "Open Ghidra on the display for decompilation", "ghidra", "ghidra", "ghidra",
            "ghidra", gui = true),
    ), listOf("FILE")),
}

// ---------------------------------------------------------------- shared quick-role building blocks

@Composable
fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
fun RoleVarsCard(model: AppModel, names: List<String>) {
    if (names.isEmpty()) return
    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.target_variables), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            for (name in names) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "\$$name",
                        Modifier.width(96.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = model.vars[name].orEmpty(),
                        onValueChange = { model.setVar(name, it) },
                        singleLine = true,
                        placeholder = { Text(Vars.DEFAULTS[name].orEmpty()) },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
fun RoleChrootRow(chroot: Chroot, onSelect: (Chroot) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.run_in), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 8.dp))
        for (c in Chroot.values()) FilterChip(
            selected = c == chroot,
            onClick = { onSelect(c) },
            label = { Text(c.label) },
            modifier = Modifier.padding(end = 6.dp),
        )
    }
}

@Composable
fun RoleToolCard(t: Blue.Tool, onRun: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onRun() }.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (t.gui) Icon(Icons.Default.DesktopWindows, "GUI", Modifier.padding(end = 6.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text(t.title, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(2.dp))
                Text(t.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { onRun() }) {
                Icon(Icons.Default.PlayArrow, "Run ${t.title}", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// ---------------------------------------------------------------- OSINT quick settings + tools

internal fun installCheck(c: Chroot, t: Blue.Tool): String {
    val pkg = if (c.usesPacman) t.archPkg else t.kaliPkg
    return "command -v ${t.exe} >/dev/null || { printf '%s is not installed. Install %s now? [y/N] ' ${Root.q(t.exe)} ${Root.q(pkg)}; " +
        "read a; case \"\$a\" in y|Y) ${Pkg.install(c, pkg)} || exit 1 ;; *) exit 127 ;; esac; }; "
}

private fun osintWrapped(c: Chroot, t: Blue.Tool, useTor: Boolean, saveOutput: Boolean): String {
    val toolCheck = installCheck(c, t)
    val pcPkg = if (c.usesPacman || c.usesApk) "proxychains-ng" else "proxychains4"
    val torCheck = if (!useTor) "" else
        "command -v proxychains4 >/dev/null || { printf 'proxychains4 is not installed. Install %s now? [y/N] ' ${Root.q(pcPkg)}; " +
            "read a; case \"\$a\" in y|Y) ${Pkg.install(c, pcPkg)} || exit 1 ;; *) exit 127 ;; esac; }; " +
            "pgrep -x tor >/dev/null || echo '[warn] tor is not running (use Start Tor in Quick settings)'; "
    val inner = if (useTor) {
        "shbin=/bin/sh; [ -x /bin/bash ] && shbin=/bin/bash; proxychains4 -q \"\$shbin\" -c ${Root.q(t.cmd)}"
    } else t.cmd
    val runCmd = if (!saveOutput) inner else {
        val slug = t.exe.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "osint" }
        "d=\"\${WORKSPACE:-/mnt/sdcard/Download}\"; mkdir -p \"\$d\" 2>/dev/null; " +
            "[ -d \"\$d\" ] || { d=/mnt/sdcard/Download; [ -d \"\$d\" ] || d=/root; }; " +
            "f=\"\$d/osint-$slug-\$(date +%Y%m%d-%H%M%S).txt\"; echo \"Saving output to \$f\"; " +
            "( $inner ) 2>&1 | tee \"\$f\""
    }
    return toolCheck + torCheck + runCmd
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OsintQuick(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val useTor = model.osintTor.value
    val saveOut = model.osintSaveOutput.value

    fun jumpRecon(tabIndex: Int) {
        val target = model.vars["DOMAIN"].orEmpty().ifBlank { model.vars["TARGET"].orEmpty() }.trim()
        if (target.isNotEmpty()) model.reconTarget.value = target
        model.reconTab.value = tabIndex
        model.tab.value = Tab.RECON
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.quick_settings), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.native_on_phone_recon_no_chroot_mount_ne), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { jumpRecon(0) }, label = { Text(stringResource(R.string.domain_ip_tls)) })
                AssistChip(onClick = { jumpRecon(1) }, label = { Text(stringResource(R.string.exif_gps)) })
                AssistChip(onClick = { jumpRecon(2) }, label = { Text(stringResource(R.string.phone_lookup)) })
                AssistChip(onClick = { jumpRecon(4) }, label = { Text(stringResource(R.string.port_scan)) })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingSwitchRow(
                title = "Route via Tor (proxychains4)",
                subtitle = if (useTor) "OSINT chroot commands run through proxychains4 -q" else "Direct network connection",
                checked = useTor,
                onCheckedChange = { model.setOsintTor(it) },
            )
            SettingSwitchRow(
                title = "Save output to \$WORKSPACE / Download",
                subtitle = if (saveOut) "Tee output to \$WORKSPACE (or /mnt/sdcard/Download)/osint-*.txt" else "Terminal display only",
                checked = saveOut,
                onCheckedChange = { model.setOsintSaveOutput(it) },
            )
            val torPkg = if (chroot.usesPacman) "tor" else "tor"
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {
                        model.run(
                            chroot, "Start Tor",
                            "command -v tor >/dev/null || { printf 'tor is not installed. Install %s now? [y/N] ' ${Root.q(torPkg)}; " +
                                "read a; case \"\$a\" in y|Y) ${Pkg.install(chroot, torPkg)} || exit 1 ;; *) exit 127 ;; esac; }; " +
                                "if pgrep -x tor >/dev/null; then echo 'Tor is already running.'; else setsid tor --RunAsDaemon 1 >/tmp/tor.log 2>&1 || setsid tor </dev/null >/tmp/tor.log 2>&1 & sleep 2; pgrep -ax tor || tail -n 10 /tmp/tor.log; fi",
                        )
                    },
                    label = { Text(stringResource(R.string.start_tor_1_s, chroot.label)) },
                )
                AssistChip(
                    onClick = {
                        model.run(chroot, "Stop Tor", "pkill -x tor 2>/dev/null && echo 'Tor stopped.' || echo 'Tor was not running.'")
                    },
                    label = { Text(stringResource(R.string.stop_tor)) },
                )
                AssistChip(
                    onClick = {
                        model.run(chroot, "Tor check", "pgrep -ax tor || echo 'Tor not running'; command -v curl >/dev/null && curl -s --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip || true")
                    },
                    label = { Text(stringResource(R.string.check_tor_ip)) },
                )
            }
        }
    }

    RoleVarsCard(model, Role.OSINT.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    for (t in Role.OSINT.tools) {
        RoleToolCard(t) {
            if (t.gui) model.launchGui(chroot, t.title, t.cmd)
            else model.run(chroot, t.title, osintWrapped(chroot, t, useTor, saveOut))
        }
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------- Mobile quick settings + tools

private val PKG_RE = Regex("^[A-Za-z0-9._]+$")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MobileQuick(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizukuRev = ShizukuBridge.revision.value
    var state by remember { mutableStateOf<Blue.DeviceState?>(null) }
    var busySetting by remember { mutableStateOf(false) }
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    var pickingPkg by remember { mutableStateOf(false) }
    var installedPkgs by remember { mutableStateOf<List<String>>(emptyList()) }
    var pkgQuery by remember { mutableStateOf("") }
    var inspectOutput by remember { mutableStateOf<Pair<String, String>?>(null) }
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

    val pkg = model.vars["PKG"].orEmpty().trim()
    val proxyTarget = model.vars["PROXY"].orEmpty().trim().ifBlank { "127.0.0.1:8080" }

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
                SettingSwitchRow(
                    title = "Global HTTP proxy",
                    subtitle = if (st.proxyActive) "Active: ${st.httpProxy}" else "Off (enabling sets $proxyTarget)",
                    checked = st.proxyActive,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setHttpProxy(if (on) proxyTarget else null) }) },
                )
                SettingSwitchRow(
                    title = "USB debugging (ADB)",
                    subtitle = if (st.adbUsb) "On" else "Off",
                    checked = st.adbUsb,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setAdbUsb(on) }) },
                )
                if (isRoot) {
                    SettingSwitchRow(
                        title = "ADB over TCP (:5555)",
                        subtitle = if (st.adbTcpActive) "Listening on port ${st.adbTcpPort} (127.0.0.1:${st.adbTcpPort})" else "Off (enable for chroot adb connect)",
                        checked = st.adbTcpActive,
                        enabled = !busySetting,
                        onCheckedChange = { on -> applySetting({ Blue.setAdbTcp(if (on) 5555 else -1) }) },
                    )
                }
                SettingSwitchRow(
                    title = "Stay awake (charging)",
                    subtitle = if (st.stayAwake) "Screen stays on while plugged in" else "Normal sleep",
                    checked = st.stayAwake,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setStayAwake(on) }) },
                )
                SettingSwitchRow(
                    title = "Verify ADB installs",
                    subtitle = if (st.verifyAdb) "On — Android verifies APKs installed over ADB" else "Off — skips ADB install verification",
                    checked = st.verifyAdb,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setVerifyAdb(on) }) },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.on_device_app_helpers), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {
                        scope.launch {
                            busySetting = true
                            installedPkgs = withContext(Dispatchers.IO) {
                                if (isRoot || shizukuReady) {
                                    val r = Root.runHost("pm list packages -3 2>/dev/null | sed 's/^package://' | sort", 20)
                                    val out = r.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                    if (out.isNotEmpty()) return@withContext out
                                }
                                runCatching {
                                    ctx.packageManager.getInstalledApplications(0)
                                        .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                                        .map { it.packageName }
                                        .sorted()
                                }.getOrDefault(emptyList())
                            }
                            busySetting = false
                            pkgQuery = ""
                            pickingPkg = true
                        }
                    },
                    label = { Text(stringResource(R.string.pick_installed_app)) },
                )
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        scope.launch {
                            busySetting = true
                            if (isRoot) {
                                val r = Root.run(
                                    "p=\$(pm path ${Root.q(pkg)} 2>/dev/null | head -n 1 | sed 's/^package://'); " +
                                        "[ -f \"\$p\" ] || { echo 'APK path not found for $pkg'; exit 1; }; " +
                                        "mkdir -p /storage/emulated/0/Download && cp -f \"\$p\" \"/storage/emulated/0/Download/$pkg.apk\" && " +
                                        "chmod 644 \"/storage/emulated/0/Download/$pkg.apk\" && echo \"OK:/mnt/sdcard/Download/$pkg.apk\"",
                                    30,
                                )
                                busySetting = false
                                val okLine = r.out.lines().firstOrNull { it.startsWith("OK:") }
                                if (r.ok && okLine != null) {
                                    val chrootPath = okLine.removePrefix("OK:")
                                    model.setVar("APK", chrootPath)
                                    model.message.value = "Pulled $pkg APK to $chrootPath and set \$APK."
                                } else {
                                    model.message.value = (r.err + "\n" + r.out).trim().ifBlank { "Pull APK failed (${r.code})" }
                                }
                            } else {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
                                        val src = File(ai.sourceDir)
                                        val dstDir = File(ProotRuntime.sharedDir(ctx), "apks").apply { mkdirs() }
                                        val dst = File(dstDir, "$pkg.apk")
                                        src.inputStream().use { inp -> dst.outputStream().use { out -> inp.copyTo(out) } }
                                        "/mnt/shared/apks/$pkg.apk"
                                    }
                                }
                                busySetting = false
                                res.onSuccess { prootPath ->
                                    model.setVar("APK", prootPath)
                                    model.message.value = "Pulled $pkg APK to $prootPath (accessible in PRoot) and set \$APK."
                                }.onFailure { err ->
                                    model.message.value = "Pull APK failed: ${err.message}"
                                }
                            }
                        }
                    },
                    label = { Text("Pull \$PKG APK") },
                )
                AssistChip(
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        if (isRoot) {
                            val cmd = "echo '=== Paths ==='; pm path ${Root.q(pkg)}; " +
                                "echo; echo '=== Permissions & Exported Components ==='; " +
                                "dumpsys package ${Root.q(pkg)} | grep -E 'userId=|versionName=|codePath=|dataDir=|requested permissions:|granted=true|Activity|Service|Receiver|Provider|exported=true' | head -n 160"
                            Sessions.open("dumpsys $pkg", cmd)
                            model.tab.value = Tab.TERMINAL
                        } else {
                            scope.launch {
                                busySetting = true
                                val txt = withContext(Dispatchers.IO) {
                                    if (shizukuReady) {
                                        val cmd = "echo '=== Paths ==='; pm path ${Root.q(pkg)}; " +
                                            "echo; echo '=== Permissions & Exported Components ==='; " +
                                            "dumpsys package ${Root.q(pkg)} | grep -E 'userId=|versionName=|codePath=|dataDir=|requested permissions:|granted=true|Activity|Service|Receiver|Provider|exported=true' | head -n 160"
                                        val r = ShizukuBridge.run(cmd, 25)
                                        if (r.out.isNotBlank()) return@withContext r.out.trim()
                                    }
                                    runCatching {
                                        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
                                            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
                                        @Suppress("DEPRECATION")
                                        val pi = ctx.packageManager.getPackageInfo(pkg, flags)
                                        val ai = pi.applicationInfo
                                        buildString {
                                            appendLine("Package: ${pi.packageName}")
                                            appendLine("Version: ${pi.versionName ?: "?"} (code ${pi.longVersionCode})")
                                            if (ai != null) {
                                                appendLine("APK: ${ai.sourceDir}")
                                                appendLine("Data: ${ai.dataDir}")
                                                appendLine("Debuggable: ${(ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0}")
                                                appendLine("AllowBackup: ${(ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0}")
                                            }
                                            val expAct = pi.activities?.filter { it.exported }.orEmpty()
                                            val expSrv = pi.services?.filter { it.exported }.orEmpty()
                                            val expRcv = pi.receivers?.filter { it.exported }.orEmpty()
                                            val expPrv = pi.providers?.filter { it.exported }.orEmpty()
                                            appendLine("\n=== Exported Activities (${expAct.size}) ===")
                                            expAct.forEach { appendLine("  ${it.name}") }
                                            appendLine("\n=== Exported Services (${expSrv.size}) ===")
                                            expSrv.forEach { appendLine("  ${it.name}") }
                                            appendLine("\n=== Exported Receivers (${expRcv.size}) ===")
                                            expRcv.forEach { appendLine("  ${it.name}") }
                                            appendLine("\n=== Exported Providers (${expPrv.size}) ===")
                                            expPrv.forEach { appendLine("  ${it.name} (${it.authority ?: ""})") }
                                            val perms = pi.requestedPermissions?.toList().orEmpty()
                                            appendLine("\n=== Requested Permissions (${perms.size}) ===")
                                            perms.take(60).forEach { appendLine("  $it") }
                                        }.trim()
                                    }.getOrElse { "Inspect failed: ${it.message}" }
                                }
                                busySetting = false
                                inspectOutput = "Inspect $pkg" to txt
                            }
                        }
                    },
                    label = { Text("Inspect \$PKG") },
                )
                AssistChip(
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        if (isRoot) {
                            val cmd = "p=\$(pidof ${Root.q(pkg)}); " +
                                "if [ -n \"\$p\" ]; then echo \"Logcat for $pkg (pid \$p, Ctrl-C stops)\"; logcat -v time --pid=\"\$p\"; " +
                                "else echo '$pkg is not running. Tap Launch \$PKG first, or filtering logcat by package name:'; logcat -v time | grep --line-buffered -F ${Root.q(pkg)}; fi"
                            Sessions.open("logcat $pkg", cmd)
                            model.tab.value = Tab.TERMINAL
                        } else if (shizukuReady) {
                            scope.launch {
                                busySetting = true
                                val cmd = "p=\$(pidof ${Root.q(pkg)}); " +
                                    "if [ -n \"\$p\" ]; then logcat -d -v time --pid=\"\$p\" | tail -n 150; " +
                                    "else logcat -d -v time -t 500 | grep -F ${Root.q(pkg)} | tail -n 150; fi"
                                val r = ShizukuBridge.run(cmd, 25)
                                busySetting = false
                                inspectOutput = "Logcat $pkg" to (r.out.ifBlank { r.err }.trim().ifBlank { "(no matching logcat lines)" })
                            }
                        } else {
                            model.message.value = "Authorize Shizuku on the Chroots tab to read other apps' logcat without root."
                        }
                    },
                    label = { Text("Logcat \$PKG") },
                )
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { ctx.startActivity(launch); model.message.value = "Launched $pkg." }
                                .onFailure { model.message.value = "Could not launch $pkg: ${it.message}" }
                        } else if (isRoot || shizukuReady) {
                            applySetting(
                                { Root.runHost("monkey -p ${Root.q(pkg)} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1", 15) },
                                "Launched $pkg.",
                            )
                        } else {
                            model.message.value = "$pkg has no launchable activity."
                        }
                    },
                    label = { Text("Launch \$PKG") },
                )
            }
        }
    }

    RoleVarsCard(model, Role.MOBILE.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    for (t in Role.MOBILE.tools) {
        RoleToolCard(t) {
            if (t.gui) model.launchGui(chroot, t.title, t.cmd)
            else model.run(chroot, t.title, Blue.wrapped(chroot, t))
        }
    }
    Spacer(Modifier.height(20.dp))

    if (pickingPkg) {
        val filtered = remember(installedPkgs, pkgQuery) {
            val q = pkgQuery.trim().lowercase()
            if (q.isEmpty()) installedPkgs else installedPkgs.filter { it.lowercase().contains(q) }
        }
        AlertDialog(
            onDismissRequest = { pickingPkg = false },
            title = { Text(stringResource(R.string.pick_installed_app_1_s, installedPkgs.size)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = pkgQuery,
                        onValueChange = { pkgQuery = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.filter_package_name)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(filtered) { p ->
                            Text(
                                p,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    model.setVar("PKG", p)
                                    pickingPkg = false
                                }.padding(vertical = 8.dp),
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingPkg = false }) { Text(stringResource(R.string.close)) } },
        )
    }

    inspectOutput?.let { (title, txt) ->
        AlertDialog(
            onDismissRequest = { inspectOutput = null },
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
            confirmButton = { TextButton(onClick = { inspectOutput = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

// ---------------------------------------------------------------- generic role view + role picker

@Composable
fun RoleQuick(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    val role = model.role.value
    when (role) {
        Role.LAB -> { LabContainerCard(model); AirgapQuickCard(model, chroot) }
        Role.FORENSIC, Role.MALWARE -> AirgapQuickCard(model, chroot)
        Role.NETWORK -> NetworkQuickCard(model)
        Role.CRACKER -> CrackerQuickCard(model)
        Role.WEB, Role.BUGBOUNTY, Role.CLOUD_API -> WebRoutingQuickCard(model)
        else -> {}
    }
    RoleVarsCard(model, role.roleVars)
    RoleChrootRow(chroot) { chroot = it }
    val useAirgap = (role == Role.FORENSIC || role == Role.MALWARE) && model.labAirgap.value
    val useWebWrap = role == Role.WEB || role == Role.BUGBOUNTY || role == Role.CLOUD_API
    for (t in role.tools) {
        RoleToolCard(t) {
            if (t.gui) {
                model.launchGui(chroot, t.title, t.cmd)
            } else if (useAirgap) {
                val pkg = if (chroot.usesPacman) t.archPkg else t.kaliPkg
                val toolCheck = "command -v ${t.exe} >/dev/null || { printf '%s is not installed. Install %s now? [y/N] ' ${Root.q(t.exe)} ${Root.q(pkg)}; " +
                    "read a; case \"\$a\" in y|Y) ${Pkg.install(chroot, pkg)} || exit 1 ;; *) exit 127 ;; esac; }; "
                val isolated = "if command -v unshare >/dev/null 2>&1; then " +
                    "echo '[airgap] isolated network namespace (unshare -n)'; " +
                    "shbin=/bin/sh; [ -x /bin/bash ] && shbin=/bin/bash; " +
                    "unshare -n \"\$shbin\" -c ${Root.q(t.cmd)}; " +
                    "else echo '[airgap] ERROR: unshare not found; refusing to run online'; exit 127; fi"
                model.run(chroot, t.title, toolCheck + isolated)
            } else if (useWebWrap && (model.webTor.value || model.webSaveOutput.value)) {
                model.run(chroot, t.title, osintWrapped(chroot, t, model.webTor.value, model.webSaveOutput.value))
            } else {
                model.run(chroot, t.title, Blue.wrapped(chroot, t))
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}

/** The "Choose your Role" dropdown card shown at the top of the Quick tab. */
@Composable
fun RolePicker(model: AppModel) {
    var open by remember { mutableStateOf(false) }
    val role = model.role.value
    Box(Modifier.fillMaxWidth()) {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${role.tag}  ${role.label}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(role.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Default.ArrowDropDown, "Choose role", tint = MaterialTheme.colorScheme.primary)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.fillMaxWidth(0.9f)) {
            for (r in Role.values()) DropdownMenuItem(
                text = {
                    Column {
                        Text("${r.tag}  ${r.label}", fontWeight = if (r == role) FontWeight.Bold else FontWeight.Normal)
                        Text(r.blurb, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                onClick = { model.setRole(r); open = false },
            )
        }
    }
}
