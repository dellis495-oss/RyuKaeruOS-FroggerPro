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

import org.froggerpro.common.ConsoleChoices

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
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
    RED("🗡️", "Red Teamer", "Your favorites, graphical tools, recent commands and variables.", listOf(
        Blue.Tool("New workspace dir", "Create \$WORKSPACE and drop in subs/live/urls files for the board", "mkdir", "coreutils", "coreutils",
            "w=\"\${WORKSPACE:-/root/kaeru}\"; mkdir -p -- \"\$w\" && cd \"\$w\" || exit 1; " +
                "for f in subs.txt live.txt urls.txt; do [ -e \"\$f\" ] || [ -L \"\$f\" ] || touch -- \"\$f\" || exit 1; done; " +
                "echo \"Workspace ready: \$w\"; ls -la"),
        Blue.Tool("Resolve \$TARGET", "Forward and reverse DNS for \$TARGET / \$DOMAIN", "dig", "bind9-dnsutils", "bind",
            "t=\"\${TARGET:-\${DOMAIN:?set TARGET or DOMAIN}}\"; echo '=== A/AAAA ==='; dig +short \"\$t\" A; dig +short \"\$t\" AAAA; echo '=== PTR ==='; dig -x \"\$t\" +short 2>/dev/null"),
        Blue.Tool("My egress IP", "Show this chroot's public egress IP and geo (clearnet)", "curl", "curl", "curl",
            "curl -s --max-time 15 https://ifconfig.co/json 2>/dev/null || curl -s --max-time 15 https://api.ipify.org; echo"),
        Blue.Tool("Listener (nc)", "Start a netcat listener on \$LPORT for a quick callback test", "nc", "netcat-openbsd", "openbsd-netcat",
            "p=\"\${LPORT:-4444}\"; echo \"Listening on 0.0.0.0:\$p (Ctrl-C stops)\"; nc -lvnp \"\$p\""),
        Blue.Tool("Serve \$WORKSPACE (HTTP)", "Static HTTP server over \$WORKSPACE on \$LPORT for file transfer", "python3", "python3", "python",
            "cd \"\${WORKSPACE:-/root}\" && echo \"Serving \$PWD on :\${LPORT:-8000}\" && python3 -m http.server \"\${LPORT:-8000}\""),
    ), listOf("TARGET", "DOMAIN", "URL", "WORKSPACE", "LHOST", "LPORT")),
    BLUE("🛡️", "Blue Teamer", "Device hardening toggles, phone check, live monitors and defensive tools."),

    DARK("🕶️", "Dark / Anonymity", "Deep web analysis, Tor kill-switch, RAM overlays and metadata hygiene.", listOf(
        Blue.Tool("Onion HTTP/TLS probe", "Fetch headers and redirects of \$ONION / \$URL via Tor SOCKS5h", "curl", "curl", "curl",
            "t=\"\${ONION:-\${URL:?set ONION or URL}}\"; case \"\$t\" in http://*|https://*) u=\"\$t\" ;; *) u=\"http://\$t\" ;; esac; curl -sSI --max-time 30 --socks5-hostname 127.0.0.1:9050 \"\$u\""),
        Blue.Tool("Onion endpoints check", "Inspect robots.txt and status codes on \$ONION over Tor SOCKS5h", "curl", "curl", "curl",
            "t=\"\${ONION:-\${URL:?set ONION or URL}}\"; case \"\$t\" in http://*|https://*) u=\"\${t%/}\" ;; *) u=\"http://\${t%/}\" ;; esac; for p in '' '/robots.txt' '/sitemap.xml'; do echo \"=== \$u\$p ===\"; curl -sS --max-time 25 --socks5-hostname 127.0.0.1:9050 -o /dev/null -w 'HTTP %{http_code} (size %{size_download}B, %{time_total}s)\\n' \"\$u\$p\"; done"),
        Blue.Tool("OnionScan", "Audit hidden service \$ONION for misconfigurations and leak indicators", "onionscan", "", "onionscan",
            "onionscan --torProxyAddress=127.0.0.1:9050 \"\${ONION:?set ONION}\""),
        Blue.Tool("TorBot", "Analyze and map links on \$ONION over Tor", "torbot", "", "",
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
        Blue.Tool("DNS leak test (Tor)", "Resolve \$DOMAIN only through Tor and show the resolver path", "curl", "curl", "curl",
            "d=\"\${DOMAIN:?set DOMAIN}\"; echo '[*] via Tor SOCKS5h (remote DNS):'; curl -s --max-time 25 --socks5-hostname 127.0.0.1:9050 \"https://dns.google/resolve?name=\$d&type=A\" || echo 'SOCKS5 9050 unreachable'; echo; echo '[!] If a local resolver answers faster you are leaking DNS.'"),
        Blue.Tool("Tor circuits & guards", "List current Tor circuits and entry guards (needs ControlPort 9051)", "nc", "netcat-openbsd", "openbsd-netcat",
            "c=\$(od -An -tx1 /tmp/tor-data/control_auth_cookie 2>/dev/null | tr -d ' \\n'); [ -n \"\$c\" ] && auth=\"AUTHENTICATE \$c\" || auth='AUTHENTICATE \"\"'; printf '%s\\r\\nGETINFO circuit-status\\r\\nGETINFO entry-guards\\r\\nQUIT\\r\\n' \"\$auth\" | nc -w 5 127.0.0.1 9051 || echo 'ControlPort 9051 not open (start Tor above first)'"),
        Blue.Tool("Shred file (RAM overlay)", "Overwrite and remove \$FILE in place — only inside the amnesic overlay", "shred", "coreutils", "coreutils",
            "f=\"\${FILE:?set FILE}\"; case \"\$f\" in /mnt/dark-tmp/*) ;; *) echo '[!] Refusing: \$FILE is not under the RAM overlay /mnt/dark-tmp'; exit 1 ;; esac; shred -vfzu -n 3 \"\$f\" && echo 'Shredded.'"),
        Blue.Tool("GPG encrypt file", "Symmetric AES-256 encrypt \$FILE to \$FILE.gpg (passphrase prompted)", "gpg", "gnupg", "gnupg",
            "f=\"\${FILE:?set FILE}\"; gpg --symmetric --cipher-algo AES256 --no-symkey-cache -o \"\$f.gpg\" \"\$f\" && echo \"Encrypted to \$f.gpg\""),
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
        Blue.Tool("Bluetooth / BLE scan", "Discover nearby Bluetooth & BLE beacons", "hcitool", "bluez", "bluez-utils bluez-deprecated-tools",
            "hciconfig -a 2>/dev/null; timeout 15 hcitool lescan 2>/dev/null || bluetoothctl --timeout 15 scan on"),
        Blue.Tool("SDR 433/915 MHz (rtl_433)", "Decode ISM-band telemetry with a USB RTL-SDR dongle", "rtl_433", "rtl-433", "rtl_433",
            "rtl_433"),
        Blue.Tool("Wireshark (RF)", "Open Wireshark on the display for 802.11/BLE packet inspection", "wireshark", "wireshark", "wireshark-qt",
            "wireshark", gui = true),
        Blue.Tool("Adapter link and counters", "Read link state, channel and packet counters on \$IFACE (default wlan1)", "iw", "iw", "iw",
            "i=\"\${IFACE:-wlan1}\"; iw dev \"\$i\" info && iw dev \"\$i\" link && ip -s link show dev \"\$i\""),
        Blue.Tool("Regulatory & channels", "Show the regulatory domain and permitted channels/power", "iw", "iw", "iw",
            "iw reg get; echo; iw phy 2>/dev/null | grep -E 'MHz|Band|disabled|radar' | head -n 60"),
        Blue.Tool("Wi-Fi scan (iw)", "Active scan of visible APs on \$IFACE (SSID, signal, channel)", "iw", "iw", "iw",
            "iw dev \"\${IFACE:-wlan1}\" scan 2>/dev/null | grep -E 'SSID|signal|freq|WPA|RSN' | head -n 120 || echo 'Scan failed (interface down or in monitor mode)'"),
        Blue.Tool("RTL-SDR self-test", "Confirm the RTL-SDR dongle is detected and read its tuner", "rtl_test", "rtl-sdr", "rtl-sdr",
            "timeout 6 rtl_test -t 2>&1 | head -n 25 || echo 'No RTL-SDR dongle found on USB'"),
        Blue.Tool("wavemon (signal)", "Live link quality and signal level on \$IFACE", "wavemon", "wavemon", "wavemon",
            "wavemon -i \"\${IFACE:-wlan1}\""),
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
        Blue.Tool("Proxmark3 client", "Connect to an attached Proxmark3 over USB OTG", "proxmark3", "proxmark3", "",
            "proxmark3 /dev/ttyACM0"),
        Blue.Tool("USB kernel events", "Recent dmesg lines for USB attach/detach and driver binding", "dmesg", "util-linux", "util-linux",
            "dmesg 2>/dev/null | grep -iE 'usb|tty|cdc|rndis|hid' | tail -n 60 || echo 'dmesg unreadable (needs root/CAP_SYSLOG)'"),
        Blue.Tool("Serial console (screen)", "Open a 115200-baud console on the first USB serial device with screen", "screen", "screen", "screen",
            "dev=\$(ls /dev/ttyUSB* /dev/ttyACM* 2>/dev/null | head -n 1); [ -n \"\$dev\" ] || { echo 'No USB serial adapter found'; exit 1; }; echo \"Connecting to \$dev (Ctrl-A then k to quit)\"; screen \"\$dev\" 115200"),
        Blue.Tool("I2C bus scan", "Probe addresses on I2C bus 1 (needs an I2C adapter)", "i2cdetect", "i2c-tools", "i2c-tools",
            "i2cdetect -y 1 2>/dev/null || echo 'No I2C bus 1 (attach a USB-I2C adapter, or try another bus)'"),
        Blue.Tool("AVR signature (avrdude)", "Read-only chip signature of an attached Arduino/AVR over USB", "avrdude", "avrdude", "avrdude",
            "dev=\$(ls /dev/ttyUSB* /dev/ttyACM* 2>/dev/null | head -n 1); [ -n \"\$dev\" ] || { echo 'No USB serial adapter found'; exit 1; }; avrdude -c arduino -P \"\$dev\" -p m328p -v 2>&1 | grep -iE 'signature|Device|version' | head -n 20"),
        Blue.Tool("Flash chip probe (read-only)", "Identify an attached SPI flash with flashrom — no write", "flashrom", "flashrom", "flashrom",
            "flashrom -p \"\${FLASH_PROG:-ch341a_spi}\" 2>&1 | head -n 30 || echo 'Set \$FLASH_PROG to your programmer (e.g. ch341a_spi, ft2232_spi)'"),
    ), listOf("IFACE", "TARGET", "FILE")),

    CLOUD_API("☁️", "Cloud & API", "REST/GraphQL inspection, JWT verification, secret and config auditing.", listOf(
        Blue.Tool("API headers & CORS", "Inspect HTTP methods, CORS and security headers on \$URL", "curl", "curl", "curl",
            "curl -sSI -X OPTIONS -H 'Origin: https://example.com' -H \"Authorization: \${TOKEN:-}\" \"\${URL:?set URL}\""),
        // jwt_tool is not packaged by Kali, Parrot or Arch; decoding needs nothing but python3.
        Blue.Tool("JWT inspect", "Decode the header and claims of \$TOKEN (no signature check)", "python3", "python3", "python",
            "t=\"\${TOKEN:?set TOKEN}\"; python3 -c 'import sys,json,base64\n" +
                "for n,p in zip((\"header\",\"claims\"),sys.argv[1].split(\".\")[:2]):\n" +
                "    print(n+\":\",json.dumps(json.loads(base64.urlsafe_b64decode(p+\"=\"*(-len(p)%4))),indent=2))' \"\${t#Bearer }\""),
        Blue.Tool("Parameter discovery (arjun)", "Discover undocumented HTTP query/JSON parameters on \$URL", "arjun", "arjun", "arjun",
            "arjun -u \"\${URL:?set URL}\""),
        Blue.Tool("Secret scan (gitleaks)", "Scan local repo/path in \$FILE for exposed credentials", "gitleaks", "gitleaks", "gitleaks",
            "gitleaks detect --source \"\${FILE:?set FILE}\" --no-git"),
        Blue.Tool("Container/IaC audit (trivy)", "Scan filesystem or config in \$FILE for CVEs & misconfigs", "trivy", "trivy", "trivy",
            "trivy fs \"\${FILE:?set FILE}\""),
        Blue.Tool("Nuclei API templates", "Run exposure and misconfiguration templates on \$URL", "nuclei", "nuclei", "nuclei",
            "nuclei -u \"\${URL:?set URL}\" -tags misconfig,exposure,token"),
        Blue.Tool("GraphQL introspection", "Check whether \$URL exposes GraphQL schema introspection", "curl", "curl", "curl",
            "curl -s --max-time 20 -X POST -H 'Content-Type: application/json' -H \"Authorization: \${TOKEN:-}\" -d '{\"query\":\"{__schema{queryType{name}}}\"}' \"\${URL:?set URL}\" | head -c 2000; echo"),
        Blue.Tool("TLS & cert (\$URL)", "sslscan the host in \$URL: protocols, ciphers and certificate", "sslscan", "sslscan", "sslscan",
            "h=\"\${URL:?set URL}\"; h=\"\${h#*://}\"; h=\"\${h%%/*}\"; sslscan \"\$h\""),
        Blue.Tool("Git history secrets", "Scan the full git history of repo \$FILE for leaked credentials", "gitleaks", "gitleaks", "gitleaks",
            "gitleaks detect --source \"\${FILE:?set FILE to a git repo}\" -v"),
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
        Blue.Tool("Username deep (maigret)", "Extended profile OSINT for \$USERNAME", "maigret", "pipx:maigret", "maigret",
            "maigret \"\${USERNAME:?set USERNAME}\""),
        Blue.Tool("Email OSINT (holehe)", "Find services registered to \$EMAIL", "holehe", "pipx:holehe", "holehe",
            "holehe \"\${EMAIL:?set EMAIL}\""),
        Blue.Tool("Phone OSINT (PhoneInfoga)", "Carrier and footprint scan for \$PHONE", "phoneinfoga", "recipe:phoneinfoga", "phoneinfoga",
            "phoneinfoga scan -n \"\${PHONE:?set PHONE}\""),
        Blue.Tool("Metadata (exiftool)", "All EXIF and document metadata of \$FILE", "exiftool", "libimage-exiftool-perl", "perl-image-exiftool",
            "exiftool \"\${FILE:?set FILE}\""),
        Blue.Tool("Web fingerprint", "whatweb: server, headers and tech stack for \$DOMAIN / \$TARGET", "whatweb", "whatweb", "whatweb",
            "whatweb -a 3 \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
        Blue.Tool("TLS cert & SANs", "sslscan certificate chain, SANs and ciphers for \$DOMAIN / \$TARGET", "sslscan", "sslscan", "sslscan",
            "sslscan \"\${DOMAIN:-\${TARGET:?set DOMAIN or TARGET}}\""),
        Blue.Tool("Wayback URLs", "Historical URLs for \$DOMAIN from the Wayback Machine CDX API", "curl", "curl", "curl",
            "curl -s --max-time 40 \"https://web.archive.org/cdx/search/cdx?url=*.\${DOMAIN:?set DOMAIN}/*&output=text&fl=original&collapse=urlkey&limit=5000\" | sort -u"),
        Blue.Tool("ASN / route (Team Cymru)", "Look up ASN, owner and prefix for \$TARGET via Team Cymru whois", "whois", "whois", "whois",
            "whois -h whois.cymru.com \" -v \${TARGET:?set TARGET to an IP}\""),
        Blue.Tool("recon-ng", "Open the recon-ng OSINT framework console", "recon-ng", "recon-ng", "recon-ng",
            "recon-ng"),
    ), listOf("DOMAIN", "TARGET", "USERNAME", "EMAIL", "PHONE", "FILE")),

    MOBILE("📱", "Mobile Analyst", "ADB target control (USB-OTG & Wi-Fi), Fastboot, APK pull/decompile & proxy.", listOf(
        Blue.Tool("ADB devices & USB info", "List connected USB-OTG & TCP ADB targets with transport details", "adb", "adb", "android-tools",
            "adb devices -l"),
        Blue.Tool("ADB connect (\$ADB_TARGET)", "Connect chroot adb to \$ADB_TARGET (default 127.0.0.1:5555)", "adb", "adb", "android-tools",
            "t=\"\${ADB_TARGET:-127.0.0.1:5555}\"; adb connect \"\$t\" && adb devices -l"),
        Blue.Tool("ADB interactive shell", "Open interactive shell on \$ADB_TARGET (or sole USB-OTG device)", "adb", "adb", "android-tools",
            "if [ -n \"\${ADB_TARGET:-}\" ]; then adb -s \"\$ADB_TARGET\" shell; else adb shell; fi"),
        Blue.Tool("ADB connectivity report", "Read the selected Android device's Wi-Fi, Private DNS and default network state", "adb", "adb", "android-tools",
            "set --; if [ -n \"\${ADB_TARGET:-}\" ]; then set -- -s \"\$ADB_TARGET\"; fi; " +
                "adb \"\$@\" shell 'cmd wifi status; printf \"Private DNS mode: \"; settings get global private_dns_mode; " +
                "printf \"Private DNS host: \"; settings get global private_dns_specifier; dumpsys connectivity | grep -m1 \"^Active default network:\"'"),
        Blue.Tool("ADB device fingerprint", "Inspect model, Android/patch, SELinux, verified boot, battery & IPs on target", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "adb \$s shell 'echo \"=== Device ===\"; " +
                "echo \"Model: \$(getprop ro.product.manufacturer) \$(getprop ro.product.model) (\$(getprop ro.product.device))\"; " +
                "echo \"Android: \$(getprop ro.build.version.release) (API \$(getprop ro.build.version.sdk)) Patch: \$(getprop ro.build.version.security_patch)\"; " +
                "echo \"Build: \$(getprop ro.build.display.id) ABI: \$(getprop ro.product.cpu.abi)\"; " +
                "echo \"SELinux: \$(getenforce 2>/dev/null) VerifiedBoot: \$(getprop ro.boot.verifiedbootstate) Slot: \$(getprop ro.boot.slot_suffix)\"; " +
                "echo \"FRP: \$(getprop ro.frp.pst) OEMUnlockSupported: \$(getprop ro.oem_unlock_supported)\"; " +
                "echo; echo \"=== Battery ===\"; dumpsys battery | grep -E \"level:|status:|temperature:|AC|USB\"; " +
                "echo; echo \"=== Network ===\"; ip -brief addr 2>/dev/null || ifconfig 2>/dev/null | head -n 30'"),
        Blue.Tool("ADB install APK (\$APK)", "Install the selected APK after review", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; adb \$s install \"\${APK:?set APK to an .apk path}\""),
        Blue.Tool("ADB pull APK + splits (\$PKG)", "Pull base and split APKs for \$PKG from target into Download/\$PKG-apks", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "p=\"\${PKG:?set PKG}\"; out=\"/mnt/sdcard/Download/\$p-apks\"; mkdir -p \"\$out\"; " +
                "adb \$s shell pm path \"\$p\" | tr -d '\\r' | sed 's/^package://' | while read -r f; do " +
                "[ -n \"\$f\" ] && echo \"Pulling \$f\" && adb \$s pull \"\$f\" \"\$out/\"; done && ls -lh \"\$out\""),
        Blue.Tool("ADB permissions & appops", "Inspect granted permissions, runtime ops and exported components of \$PKG on target", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; p=\"\${PKG:?set PKG}\"; " +
                "echo '=== AppOps ==='; adb \$s shell cmd appops get \"\$p\" 2>/dev/null | head -n 60; " +
                "echo; echo '=== Package ==='; adb \$s shell dumpsys package \"\$p\" | grep -E 'versionName=|userId=|granted=true|exported=true' | head -n 100"),
        Blue.Tool("ADB live logcat (\$PKG)", "Stream live logcat from target filtered to \$PKG (Ctrl-C to stop)", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; p=\"\${PKG:?set PKG}\"; " +
                "pid=\$(adb \$s shell pidof \"\$p\" 2>/dev/null | tr -d '\\r'); " +
                "if [ -n \"\$pid\" ]; then adb \$s logcat -v time --pid=\"\$pid\"; else adb \$s logcat -v time | grep --line-buffered -F \"\$p\"; fi"),
        Blue.Tool("ADB crash & ANR dump", "Dump crash buffer and recent FATAL/ANR entries from target", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "echo '=== Crash buffer ==='; adb \$s logcat -d -b crash -v time | tail -n 120; " +
                "echo; echo '=== Recent FATAL / ANR ==='; adb \$s logcat -d -v time | grep -E 'FATAL EXCEPTION|ANR in|avc: denied' | tail -n 60"),
        Blue.Tool("ADB reverse proxy (:8080)", "Forward target TCP \$PROXY port back to this device's mitmproxy/Burp", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "p=\"\${PROXY:-127.0.0.1:8080}\"; port=\"\${p##*:}\"; " +
                "adb \$s reverse \"tcp:\$port\" \"tcp:\$port\" && adb \$s reverse --list"),
        Blue.Tool("ADB screenshot -> Download", "Capture PNG screenshot from target into /mnt/sdcard/Download", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "f=\"/mnt/sdcard/Download/adb-shot-\$(date +%Y%m%d-%H%M%S).png\"; " +
                "adb \$s exec-out screencap -p > \"\$f\" && ls -lh \"\$f\""),
        Blue.Tool("ADB screenrecord (30s)", "Record 30s MP4 video on target and pull to /mnt/sdcard/Download", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "f=\"/mnt/sdcard/Download/adb-rec-\$(date +%Y%m%d-%H%M%S).mp4\"; " +
                "echo 'Recording 30s (Ctrl-C stops early)...'; adb \$s shell screenrecord --time-limit 30 /data/local/tmp/kaeru-rec.mp4 || true; " +
                "adb \$s pull /data/local/tmp/kaeru-rec.mp4 \"\$f\" && adb \$s shell rm -f /data/local/tmp/kaeru-rec.mp4 && ls -lh \"\$f\""),
        Blue.Tool("ADB triage bundle (lite)", "Save compact props, packages, net & crash log from target to Download", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; " +
                "out=\"/mnt/sdcard/Download/adb-triage-\$(date +%Y%m%d-%H%M%S).txt\"; " +
                "{ echo '=== PROPS ==='; adb \$s shell getprop | grep -E 'ro\\.product|ro\\.build|ro\\.boot|selinux|frp|oem'; " +
                "echo; echo '=== 3RD-PARTY APPS ==='; adb \$s shell pm list packages -3 -f; " +
                "echo; echo '=== SOCKETS ==='; adb \$s shell ss -tulpan 2>/dev/null || adb \$s shell netstat -tulpan 2>/dev/null; " +
                "echo; echo '=== CRASHES ==='; adb \$s logcat -d -b crash -v time | tail -n 120; } > \"\$out\" && ls -lh \"\$out\""),
        Blue.Tool("ADB freeze / debloat (\$PKG)", "Disable \$PKG for user 0 on target without uninstalling system files", "adb", "adb", "android-tools",
            "s=\"\"; [ -n \"\${ADB_TARGET:-}\" ] && s=\"-s \$ADB_TARGET\"; p=\"\${PKG:?set PKG}\"; " +
                "adb \$s shell pm disable-user --user 0 \"\$p\" && echo \"Re-enable later with: adb shell pm enable \$p\""),
        Blue.Tool("Fastboot devices & vars", "Inspect USB-OTG fastboot target and dump getvar all", "fastboot", "fastboot", "android-tools",
            "fastboot devices -l && fastboot getvar all 2>&1 | head -n 90"),
        Blue.Tool("Fastboot unlock & slots", "Check active slot, get_unlock_ability and bootloader lock state via OTG", "fastboot", "fastboot", "android-tools",
            "fastboot getvar current-slot 2>&1; fastboot getvar unlocked 2>&1; fastboot flashing get_unlock_ability 2>&1; fastboot oem device-info 2>&1 || true"),
        Blue.Tool("Decode APK", "apktool: manifest, resources and smali of \$APK into \$APK.out", "apktool", "apktool", "android-apktool",
            "apktool d -f \"\${APK:?set APK to an .apk path}\" -o \"\${APK}.out\" && echo \"Decoded to \${APK}.out\""),
        Blue.Tool("Manifest + components", "aapt: permissions, package info and launchable activity of \$APK", "aapt", "aapt", "android-sdk-build-tools",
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
        Blue.Tool("Frida processes", "List installed apps and PIDs via Frida (requires frida-server on device)", "frida-ps", "pipx:frida-tools", "python-frida-tools",
            "frida-ps -Uai"),
        Blue.Tool("Burp Suite", "Open Burp Suite on the display for mobile traffic interception", "burpsuite", "burpsuite", "burpsuite",
            "burpsuite", gui = true),
        Blue.Tool("Verify APK signature", "apksigner: verification status and signer certificate of \$APK", "apksigner", "apksigner", "android-sdk-build-tools",
            "apksigner verify --print-certs -v \"\${APK:?set APK}\" 2>&1 | head -n 40"),
        Blue.Tool("DEX string search", "Grep decoded \$APK.out smali for URLs, IPs and secrets", "grep", "grep", "grep",
            "d=\"\${APK:?set APK}.out\"; [ -d \"\$d\" ] || { echo 'Run Decode APK first'; exit 1; }; grep -rhoE 'https?://[^\"<> ]+|[0-9]{1,3}(\\.[0-9]{1,3}){3}' \"\$d/smali\"* 2>/dev/null | sort -u | head -n 200"),
        Blue.Tool("Objection (patch/explore)", "Explore \$PKG at runtime with objection (needs Frida on device)", "objection", "pipx:objection", "python-objection",
            "objection -g \"\${PKG:?set PKG}\" explore"),
    ), listOf("APK", "PKG", "PROXY", "ADB_TARGET")),

    CRACKER("🔓", "Cracker Specialist", "Recover passwords from a hash file in \$HASHFILE with \$WORDLIST.", listOf(
        Blue.Tool("Identify hash", "Guess the hash type of the first line of \$HASHFILE", "hashid", "hashid", "hashid",
            "head -n1 \"\${HASHFILE:?set HASHFILE}\" | hashid -m"),
        Blue.Tool("John the Ripper", "Crack \$HASHFILE with \$WORDLIST", "john", "john", "",
            "john --wordlist=\"\${WORDLIST:?set WORDLIST}\" \"\${HASHFILE:?set HASHFILE}\"; john --show \"\${HASHFILE}\""),
        Blue.Tool("hashcat", "GPU/CPU crack of \$HASHFILE (set the mode when prompted)", "hashcat", "hashcat", "hashcat",
            "echo 'Modes: hashcat --help | grep -i <type>'; hashcat -w1 \"\${HASHFILE:?set HASHFILE}\" \"\${WORDLIST:?set WORDLIST}\""),
        Blue.Tool("Name-that-hash", "Identify the hash type of the first line of \$HASHFILE (nth)", "nth", "pipx:name-that-hash", "python-name-that-hash",
            "head -n1 \"\${HASHFILE:?set HASHFILE}\" | nth -g 2>/dev/null || head -n1 \"\${HASHFILE}\" | nth"),
        Blue.Tool("hashcat benchmark", "Benchmark the GPU/CPU against common hash modes", "hashcat", "hashcat", "hashcat",
            "hashcat -b -w1 2>&1 | head -n 60"),
        Blue.Tool("List hashcat modes", "Search hashcat's mode table for \$HASHTYPE (e.g. ntlm, bcrypt)", "hashcat", "hashcat", "hashcat",
            "hashcat --help | grep -iE \"\${HASHTYPE:-md5|sha|ntlm|bcrypt}\" | head -n 40"),
        Blue.Tool("Wordlist stats", "Line count, unique lines and length spread of \$WORDLIST", "awk", "gawk", "gawk",
            "w=\"\${WORDLIST:?set WORDLIST}\"; echo -n 'lines: '; wc -l < \"\$w\"; echo -n 'unique: '; sort -u \"\$w\" | wc -l; echo 'length histogram (top 15):'; awk '{print length}' \"\$w\" | sort -n | uniq -c | sort -rn | head -n 15"),
    ), listOf("HASHFILE", "WORDLIST")),

    NETWORK("🌐", "Network Analyst", "Map and inspect hosts on \$TARGET (IP, host or your own CIDR).", listOf(
        Blue.Tool("Service scan", "nmap version + default scripts on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sV -sC -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Discover hosts", "Who is up on this Wi-Fi (netdiscover on \$IFACE)", "netdiscover", "netdiscover", "netdiscover",
            "netdiscover -i \"\${IFACE:-wlan0}\" -P"),
        Blue.Tool("Capture", "tcpdump on \$IFACE to a pcap in Download", "tcpdump", "tcpdump", "tcpdump",
            "d=/mnt/sdcard/Download; [ -d \"\$d\" ] || d=/root; tcpdump -i \"\${IFACE:-wlan0}\" -n -w \"\$d/cap-\$(date +%H%M%S).pcap\""),
        Blue.Tool("Wireshark", "Open Wireshark on the display", "wireshark", "wireshark", "wireshark-qt", "wireshark", gui = true),
        Blue.Tool("Ping sweep", "fping a CIDR or host in \$TARGET for live hosts", "fping", "fping", "fping",
            "fping -aq -g \"\${TARGET:?set TARGET to a host or CIDR}\" 2>/dev/null"),
        Blue.Tool("Path (mtr)", "Continuous traceroute + loss/latency report to \$TARGET", "mtr", "mtr-tiny", "mtr",
            "mtr -rwzbc 10 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Sockets (ss)", "Listening and established TCP/UDP sockets with owning process", "ss", "iproute2", "iproute2",
            "ss -tulpan 2>/dev/null | head -n 120"),
        Blue.Tool("Protocol stats (tshark)", "60 s capture on \$IFACE then a protocol hierarchy", "tshark", "tshark", "wireshark-cli",
            "tshark -i \"\${IFACE:-wlan0}\" -a duration:60 -q -z io,phs"),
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
        Blue.Tool("Robots & security.txt", "Fetch robots.txt, sitemap.xml and security.txt from \$URL", "curl", "curl", "curl",
            "u=\"\${URL:?set URL}\"; u=\"\${u%/}\"; for p in /robots.txt /sitemap.xml /.well-known/security.txt; do echo \"=== \$u\$p ===\"; curl -skL --max-time 15 \"\$u\$p\" | head -n 40; done"),
        Blue.Tool("Header & cookie audit", "Security headers, redirects and cookie flags for \$URL", "curl", "curl", "curl",
            "curl -skIL --max-time 20 \"\${URL:?set URL}\" | grep -iE 'HTTP/|location:|strict-transport|content-security|x-frame|x-content-type|referrer-policy|permissions-policy|set-cookie'"),
        Blue.Tool("WAF detect (wafw00f)", "Identify a web application firewall in front of \$URL", "wafw00f", "wafw00f", "wafw00f",
            "wafw00f \"\${URL:?set URL}\""),
        Blue.Tool("Recursive dirs (feroxbuster)", "Recursive content discovery under \$URL with \$WORDLIST", "feroxbuster", "feroxbuster", "feroxbuster",
            "w=\"\${WORDLIST:-/usr/share/wordlists/dirb/common.txt}\"; feroxbuster -u \"\${URL:?set URL}\" -w \"\$w\" --no-state"),
        Blue.Tool("Nuclei web vulns", "Low-to-critical nuclei templates against \$URL", "nuclei", "nuclei", "nuclei",
            "nuclei -u \"\${URL:?set URL}\" -severity low,medium,high,critical"),
    ), listOf("URL", "WORDLIST")),

    BUGBOUNTY("🐞", "Bug Bounty Hunter", "Recon-to-findings pipeline for \$DOMAIN / \$URL.", listOf(
        Blue.Tool("Subdomains", "Passive subdomains for \$DOMAIN into subs.txt", "subfinder", "subfinder", "subfinder",
            "subfinder -d \"\${DOMAIN:?set DOMAIN}\" -silent | tee \"\${WORKSPACE:-/root}/subs.txt\" | wc -l"),
        Blue.Tool("Live hosts", "Which of subs.txt answer HTTP (httpx)", "httpx-toolkit", "httpx-toolkit", "httpx",
            "[ -s \"\${WORKSPACE:-/root}/subs.txt\" ] || { echo 'Run Subdomains first'; exit 1; }; httpx-toolkit -l \"\${WORKSPACE:-/root}/subs.txt\" -silent | tee \"\${WORKSPACE:-/root}/live.txt\" | wc -l"),
        Blue.Tool("Nuclei", "Run nuclei templates against the live hosts", "nuclei", "nuclei", "nuclei",
            "[ -s \"\${WORKSPACE:-/root}/live.txt\" ] || { echo 'Run Live hosts first'; exit 1; }; nuclei -l \"\${WORKSPACE:-/root}/live.txt\" -severity low,medium,high,critical"),
        Blue.Tool("URL harvest (gau)", "Collect known URLs for \$DOMAIN from web archives into urls.txt", "gau", "recipe:gau", "gau",
            "gau --subs \"\${DOMAIN:?set DOMAIN}\" | tee \"\${WORKSPACE:-/root}/urls.txt\" | wc -l"),
        Blue.Tool("JS endpoints", "Pull endpoint-looking strings out of harvested urls.txt", "grep", "grep", "grep",
            "f=\"\${WORKSPACE:-/root}/urls.txt\"; [ -s \"\$f\" ] || { echo 'Run URL harvest first'; exit 1; }; grep -oiE '\"?(/[a-z0-9_./-]+\\.(js|json|php|aspx?|jsp)|/api/[a-z0-9_./-]+)' \"\$f\" | sort -u | head -n 300"),
        Blue.Tool("Screenshots (httpx)", "Screenshot the hosts in live.txt with httpx into ./output", "httpx-toolkit", "httpx-toolkit", "httpx",
            "[ -s \"\${WORKSPACE:-/root}/live.txt\" ] || { echo 'Run Live hosts first'; exit 1; }; cd \"\${WORKSPACE:-/root}\" && httpx-toolkit -l live.txt -ss -silent && echo 'Screenshots in ./output/screenshot'"),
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
        Blue.Tool("Hash set", "md5, sha1 and sha256 of \$FILE for lookups", "sha256sum", "coreutils", "coreutils",
            "f=\"\${FILE:?set FILE}\"; for a in md5sum sha1sum sha256sum; do printf '%s: ' \"\$a\"; \"\$a\" \"\$f\"; done"),
        Blue.Tool("Partition/FS layout (TSK)", "mmls + fsstat of a disk image \$FILE", "mmls", "sleuthkit", "sleuthkit",
            "echo '=== mmls ==='; mmls \"\${FILE:?set FILE}\" 2>/dev/null || echo '(not a partitioned image)'; echo; echo '=== fsstat ==='; fsstat \"\${FILE}\" 2>/dev/null | head -n 40"),
        Blue.Tool("List files (TSK fls)", "Recursive file listing (deleted included) of image \$FILE", "fls", "sleuthkit", "sleuthkit",
            "fls -r -p \"\${FILE:?set FILE}\" 2>/dev/null | head -n 200"),
        Blue.Tool("PhotoRec recover", "Carve files from \$FILE into a recovered/ folder (interactive)", "photorec", "testdisk", "testdisk",
            "photorec \"\${FILE:?set FILE}\""),
        Blue.Tool("bulk_extractor", "Extract emails, URLs and PII from \$FILE", "bulk_extractor", "bulk-extractor", "bulk_extractor",
            "o=/root/bulk-\$(date +%H%M%S); bulk_extractor -o \"\$o\" \"\${FILE:?set FILE}\" && echo \"Results in \$o\""),
    ), listOf("FILE")),

    MALWARE("🧬", "Malware Analyst", "Triage a sample in \$FILE (static only).", listOf(
        Blue.Tool("ClamAV", "Scan \$FILE with ClamAV", "clamscan", "clamav", "clamav",
            "freshclam --stdout || true; clamscan \"\${FILE:?set FILE}\""),
        Blue.Tool("YARA", "Match \$YARA_RULES against \$FILE", "yara", "yara", "yara",
            "yara -r -w \"\${YARA_RULES:?set YARA_RULES}\" \"\${FILE:?set FILE}\""),
        Blue.Tool("capa", "Capabilities of \$FILE (capa)", "capa", "pipx:flare-capa", "capa", "capa \"\${FILE:?set FILE}\""),
        Blue.Tool("radare2", "Open \$FILE in radare2 (static analysis)", "r2", "radare2", "radare2", "r2 -A \"\${FILE:?set FILE}\""),
        Blue.Tool("File entropy", "Byte entropy of \$FILE (8.0 = packed/encrypted)", "python3", "python3", "python",
            "python3 - \"\${FILE:?set FILE}\" <<'PY'\n" +
                "import sys,math,collections\n" +
                "d=open(sys.argv[1],'rb').read()\n" +
                "n=len(d)\n" +
                "if not n: sys.exit('empty file')\n" +
                "e=-sum(v/n*math.log2(v/n) for v in collections.Counter(d).values())\n" +
                "tag='  (likely packed/encrypted)' if e>7.2 else ''\n" +
                "print('size=%d bytes  entropy=%.3f/8%s' % (n,e,tag))\n" +
                "PY"),
        Blue.Tool("Binary info (rabin2)", "Headers, imports and sections of \$FILE (PE/ELF/Mach-O)", "rabin2", "radare2", "radare2",
            "f=\"\${FILE:?set FILE}\"; echo '=== info ==='; rabin2 -I \"\$f\"; echo; echo '=== imports ==='; rabin2 -i \"\$f\" 2>/dev/null | head -n 40; echo; echo '=== sections ==='; rabin2 -S \"\$f\" 2>/dev/null | head -n 30"),
        Blue.Tool("Document triage (pdfid)", "Flag JavaScript/launch/embedded objects in a PDF \$FILE", "pdfid", "pdfid", "pdfid",
            "pdfid \"\${FILE:?set FILE}\" 2>/dev/null || echo 'pdfid is for PDFs; for Office macros use oledump'"),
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
        Blue.Tool("Ghidra (GUI)", "Open Ghidra on the display for decompilation", "ghidra", "ghidra", "",
            "ghidra", gui = true),
        Blue.Tool("Shared libraries (readelf)", "Dynamic libraries \$FILE needs (static ELF header parse, never executes it)", "readelf", "binutils", "binutils",
            "f=\"\${FILE:?set FILE}\"; file \"\$f\"; echo '--- ELF interpreter & NEEDED ---'; readelf -l -d \"\$f\" 2>&1 | grep -E 'Requesting program interpreter|NEEDED|RPATH|RUNPATH' | head -n 60"),
        Blue.Tool("Watch filesystem", "inotifywait on /root and /tmp while a sample runs (Ctrl-C stops)", "inotifywait", "inotify-tools", "inotify-tools",
            "inotifywait -mr -e create -e modify -e delete -e move /root /tmp 2>/dev/null"),
        Blue.Tool(AIRGAP_CHECK, "Confirm an airgapped run has no route out (its own network namespace)", "ip", "iproute2", "iproute2",
            "echo '[airgap] interfaces up:'; ip -o link show up 2>/dev/null | cut -d: -f2; echo '[airgap] routes:'; ip route 2>/dev/null; echo '[airgap] external ping (should fail):'; ping -c1 -W2 1.1.1.1 >/dev/null 2>&1 && echo REACHABLE-BAD || echo blocked-good"),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoleVarsCard(model: AppModel, names: List<String>) {
    if (names.isEmpty()) return
    var saveDialogOpen by remember { mutableStateOf(false) }
    val profiles = model.targetProfiles
    val activeId = model.activeProfileId.value
    val activeProfile = profiles.firstOrNull { it.id == activeId }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.target_variables),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(
                    onClick = { saveDialogOpen = true },
                    leadingIcon = { Icon(Icons.Default.BookmarkAdd, null, Modifier.size(16.dp)) },
                    label = { Text("Save Profile", fontSize = 11.sp) },
                )
            }
            if (profiles.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (p in profiles) {
                        val selected = p.id == activeId
                        FilterChip(
                            selected = selected,
                            onClick = { model.applyTargetProfile(p) },
                            label = { Text("${p.name} (${p.vars.size})", maxLines = 1) },
                            trailingIcon = if (selected) {
                                {
                                    IconButton(
                                        onClick = { model.deleteTargetProfile(p) },
                                        modifier = Modifier.size(20.dp),
                                    ) {
                                        Icon(Icons.Default.Delete, "Delete ${p.name}", Modifier.size(14.dp))
                                    }
                                }
                            } else null,
                        )
                    }
                }
            } else {
                Text(
                    "Save named target profiles (e.g. Lab Router, Client Web, Pixel Test) to switch all variables in one tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (activeProfile != null) {
                Text(
                    "Active profile: ${activeProfile.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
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

    if (saveDialogOpen) {
        SaveTargetProfileDialog(
            initialName = activeProfile?.name.orEmpty(),
            onDismiss = { saveDialogOpen = false },
            onSave = { profileName ->
                saveDialogOpen = false
                model.saveTargetProfile(profileName, names)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveTargetProfileDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Target Profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Stores current non-empty variables (\$TARGET, \$DOMAIN, \$URL, \$ADB_TARGET, etc.) for one-tap switching.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(36) },
                    singleLine = true,
                    label = { Text("Profile name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (preset in TargetProfileStore.SUGGESTED_NAMES) {
                        AssistChip(onClick = { name = preset }, label = { Text(preset) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onSave(name) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
fun RoleChrootRow(
    chroot: Chroot,
    status: Map<Chroot, ChrootStatus> = emptyMap(),
    onSelect: (Chroot) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.run_in), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 8.dp))
        for (c in Chroot.values()) {
            val st = status[c]
            val badge = when {
                st == null -> ""
                st.mounted -> " ●"
                st.exists -> " ○"
                else -> ""
            }
            FilterChip(
                selected = c == chroot,
                onClick = { onSelect(c) },
                label = { Text(c.label + badge) },
                modifier = Modifier.padding(end = 6.dp),
            )
        }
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

/**
 * Ordered dropdown groups for each quick-tool scope: scope -> list of (group title, tool titles).
 * A scope with no entry falls back to one "Tools" group. Any tool a plan misses is still shown
 * under "More", so nothing can silently disappear when a tool is renamed.
 */
val QUICK_GROUPS: Map<String, List<Pair<String, List<String>>>> = mapOf(
    "blue" to listOf(
        "Network capture" to listOf("Capture traffic", "Live conversations", "DNS traffic watch", "Wireshark"),
        "Capture analysis" to listOf("IDS on last capture (suricata)", "Zeek connection summary (zeek)"),
        "Threat scan" to listOf("Malware scan Downloads", "YARA scan Downloads", "Rootkit check", "Rootkit scan (chkrootkit)"),
        "LAN & exposure" to listOf("IPv4 and IPv6 routes", "LAN inventory", "My exposure", "Open network files", "Firewall rules"),
        "System integrity" to listOf("SUID / SGID audit", "Package integrity", "Recent logins & auth"),
        "Audit" to listOf("SSL/TLS audit", "Harden this chroot"),
    ),
    "dark" to listOf(
        "Tor" to listOf("Tor exit & logs", "Tor circuits & guards", "DNS leak test (Tor)"),
        "Hidden services" to listOf("Onion HTTP/TLS probe", "Onion endpoints check", "OnionScan", "TorBot"),
        "Metadata & hygiene" to listOf("Strip metadata (mat2)", "Strip EXIF (exiftool)", "Shred file (RAM overlay)", "GPG encrypt file"),
        "Browse" to listOf("Tor-routed Firefox (RAM)"),
    ),
    "rf" to listOf(
        "Survey" to listOf("List adapters & bands", "Adapter link and counters", "Regulatory & channels", "Wi-Fi scan (iw)", "Channel survey (airodump)", "wavemon (signal)"),
        "Capture" to listOf("Passive capture (tcpdump)", "Kismet (RF survey)", "Wireshark (RF)"),
        "Bluetooth & SDR" to listOf("Bluetooth / BLE scan", "SDR 433/915 MHz (rtl_433)", "RTL-SDR self-test"),
    ),
    "hw" to listOf(
        "USB & bus" to listOf("USB bus inventory", "USB kernel events", "USB Ethernet status", "I2C bus scan"),
        "Serial consoles" to listOf("Serial console (picocom)", "Serial console (screen)"),
        "Chips & firmware" to listOf("ESP flasher info (esptool)", "AVR signature (avrdude)", "Flash chip probe (read-only)", "Firmware extract (binwalk)", "Proxmark3 client"),
    ),
    "osint" to listOf(
        "Domain & DNS" to listOf("theHarvester", "Subdomains (subfinder)", "Amass (passive)", "DNS recon", "DNS records (dig)", "whois", "Cert transparency (crt.sh)", "ASN / route (Team Cymru)", "Wayback URLs"),
        "People & accounts" to listOf("Username (sherlock)", "Username deep (maigret)", "Email OSINT (holehe)", "Phone OSINT (PhoneInfoga)"),
        "Web & files" to listOf("Web fingerprint", "TLS cert & SANs", "Metadata (exiftool)"),
        "Frameworks" to listOf("recon-ng"),
    ),
    "mobile" to listOf(
        "ADB Target" to listOf("ADB devices & USB info", "ADB connect (\$ADB_TARGET)", "ADB interactive shell", "ADB reverse proxy (:8080)"),
        "Device & Shell" to listOf("ADB connectivity report", "ADB device fingerprint", "ADB live logcat (\$PKG)", "ADB crash & ANR dump", "ADB screenshot -> Download", "ADB screenrecord (30s)", "ADB triage bundle (lite)"),
        "Packages & Pull" to listOf("ADB install APK (\$APK)", "ADB pull APK + splits (\$PKG)", "ADB permissions & appops", "ADB freeze / debloat (\$PKG)"),
        "Fastboot & Recovery" to listOf("Fastboot devices & vars", "Fastboot unlock & slots"),
        "Static & Dynamic" to listOf("Decode APK", "Manifest + components", "Decompile Java (jadx CLI)", "jadx (GUI decompiler)", "Native libs (.so)", "Secrets in APK", "APK signing cert", "Verify APK signature", "DEX string search", "Network security & flags", "mitmproxy (intercept)", "Frida processes", "Objection (patch/explore)", "Burp Suite"),
    ),
    "red" to listOf(
        "Prep" to listOf("New workspace dir", "Resolve \$TARGET", "My egress IP"),
        "Transfer & callbacks" to listOf("Listener (nc)", "Serve \$WORKSPACE (HTTP)"),
    ),
    "CLOUD_API" to listOf(
        "Surface" to listOf("API headers & CORS", "GraphQL introspection", "TLS & cert (\$URL)"),
        "Auth & secrets" to listOf("JWT inspect", "Secret scan (gitleaks)", "Git history secrets"),
        "Scan" to listOf("Parameter discovery (arjun)", "Container/IaC audit (trivy)", "Nuclei API templates"),
    ),
    "CRACKER" to listOf(
        "Identify" to listOf("Identify hash", "Name-that-hash", "List hashcat modes", "Wordlist stats"),
        "Crack" to listOf("John the Ripper", "hashcat", "hashcat benchmark"),
    ),
    "NETWORK" to listOf(
        "Discover" to listOf("Discover hosts", "Ping sweep", "Path (mtr)"),
        "Scan" to listOf("Service scan"),
        "Traffic" to listOf("Capture", "Wireshark", "Protocol stats (tshark)", "Sockets (ss)"),
    ),
    "WEB" to listOf(
        "Recon" to listOf("Fingerprint", "Robots & security.txt", "Header & cookie audit", "WAF detect (wafw00f)"),
        "Discovery" to listOf("Content discovery", "Recursive dirs (feroxbuster)"),
        "Scan" to listOf("Server scan", "Nuclei web vulns"),
        "Proxies" to listOf("Burp Suite", "ZAP"),
    ),
    "BUGBOUNTY" to listOf(
        "Recon" to listOf("Subdomains", "Live hosts", "URL harvest (gau)", "JS endpoints"),
        "Triage" to listOf("Screenshots (httpx)"),
        "Scan" to listOf("Nuclei"),
    ),
    "FORENSIC" to listOf(
        "Identify" to listOf("Identify + strings", "Metadata", "Hash set"),
        "Carve & recover" to listOf("Embedded data", "Carve files", "PhotoRec recover", "bulk_extractor"),
        "Disk images" to listOf("Partition/FS layout (TSK)", "List files (TSK fls)"),
    ),
    "MALWARE" to listOf(
        "Scan" to listOf("ClamAV", "YARA"),
        "Static" to listOf("capa", "radare2", "File entropy", "Binary info (rabin2)", "Document triage (pdfid)"),
    ),
    "LAB" to listOf(
        "Isolation" to listOf("Isolation check", AIRGAP_CHECK),
        "Identify" to listOf("Hash & identify", "Static strings", "Shared libraries (readelf)"),
        "Trace" to listOf("Syscall trace (strace)", "Library trace (ltrace)", "Watch filesystem"),
        "Reverse" to listOf("Debug (radare2)", "Ghidra (GUI)"),
    ),
)

/** Orders [tools] into the dropdown groups planned for [scope]; unplanned tools go under "More". */
internal fun groupTools(scope: String, tools: List<Blue.Tool>): List<Pair<String, List<Blue.Tool>>> {
    val plan = QUICK_GROUPS[scope] ?: return listOf("Tools" to tools)
    val byTitle = tools.associateBy { it.title }
    val used = LinkedHashSet<String>()
    val groups = plan.mapNotNull { (name, titles) ->
        val list = titles.mapNotNull { byTitle[it] }
        list.forEach { used.add(it.title) }
        if (list.isEmpty()) null else name to list
    }
    val leftover = tools.filter { it.title !in used }
    return if (leftover.isEmpty()) groups else groups + ("More" to leftover)
}

/** Filters [tools] by title, description or executable name (case-insensitive). */
internal fun filterRoleTools(tools: List<Blue.Tool>, query: String): List<Blue.Tool> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return tools
    return tools.filter { t ->
        t.title.lowercase().contains(q) ||
            t.desc.lowercase().contains(q) ||
            t.exe.lowercase().contains(q)
    }
}

/**
 * A role's tools as collapsible dropdown groups ([QUICK_GROUPS] gives the order). The first group
 * starts open, the rest closed; the choice survives rotation and tab switches. [scope] keeps each
 * role's open/closed state apart.
 */
@Composable
fun RoleToolList(scope: String, tools: List<Blue.Tool>, onRun: (Blue.Tool) -> Unit) {
    var filterQuery by rememberSaveable(scope) { mutableStateOf("") }
    if (tools.size >= 5) {
        OutlinedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
            trailingIcon = if (filterQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { filterQuery = "" }) {
                        Icon(Icons.Default.Close, "Clear filter", Modifier.size(18.dp))
                    }
                }
            } else null,
            placeholder = { Text("Filter ${tools.size} tools by name, binary or purpose…") },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        )
    }
    val visibleTools = remember(tools, filterQuery) { filterRoleTools(tools, filterQuery) }
    val filtering = filterQuery.isNotBlank()
    if (filtering && visibleTools.isEmpty()) {
        Text(
            "No tools match \"$filterQuery\".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 10.dp),
        )
        return
    }
    val groups = groupTools(scope, visibleTools)
    for ((index, group) in groups.withIndex()) {
        val (name, list) = group
        key(scope, name) {
            var expandedGroup by rememberSaveable { mutableStateOf(index == 0) }
            val isOpen = filtering || expandedGroup
            Row(
                Modifier.fillMaxWidth().clickable { expandedGroup = !expandedGroup }.padding(top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${list.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Icon(
                    if (isOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (isOpen) "Collapse $name" else "Expand $name",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            if (isOpen) for (t in list) RoleToolCard(t) { onRun(t) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}


// ---------------------------------------------------------------- OSINT quick settings + tools

internal fun installCheck(c: Chroot, t: Blue.Tool): String = Blue.installCheck(c, t)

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
    RoleChrootRow(chroot, model.status) { chroot = it }
    RoleToolList("osint", Role.OSINT.tools) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd)
        else model.run(chroot, t.title, osintWrapped(chroot, t, useTor, saveOut))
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
    var usbDevices by remember { mutableStateOf<List<UsbOtgInfo>>(emptyList()) }
    var pairOpen by rememberSaveable { mutableStateOf(false) }
    var pairAddr by rememberSaveable { mutableStateOf("") }
    var pairCode by rememberSaveable { mutableStateOf("") }
    var adbInput by rememberSaveable { mutableStateOf("") }
    val isRoot = model.rootOk.value == true
    val shizukuReady = !isRoot && ShizukuBridge.cachedStatus(ctx).state == ShizukuState.READY

    fun refreshState() {
        scope.launch {
            busySetting = true
            state = Blue.readDeviceState(ctx)
            usbDevices = UsbOtgBridge.scan(ctx)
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
    val adbTarget = model.vars["ADB_TARGET"].orEmpty().trim()
    val adbSerialArg = if (adbTarget.isNotBlank()) "-s ${Root.q(adbTarget)} " else ""
    val usbAdbCount = usbDevices.count { it.isAdbTarget }

    fun runAdbTool(title: String, adbCmd: String) {
        val tool = Blue.Tool(title, title, "adb", "adb", "android-tools", adbCmd)
        model.run(chroot, title, Blue.wrapped(chroot, tool))
    }

    var rebootChoice by remember(adbTarget) { mutableStateOf<String?>(null) }
    rebootChoice?.let { choice ->
        val cmd = "adb " + adbSerialArg.ifBlank { "-d " } + choice
        AlertDialog(
            onDismissRequest = { rebootChoice = null },
            title = { Text("Restart the target device?") },
            text = {
                Text("Save open work first. The connection will drop. No package will be transferred.\n\n$cmd")
            },
            confirmButton = { TextButton(onClick = {
                rebootChoice = null
                runAdbTool("ADB · $choice", cmd)
            }) { Text("Restart target") } },
            dismissButton = { TextButton(onClick = { rebootChoice = null }) { Text("Cancel") } },
        )
    }
    var packageMode by remember { mutableStateOf<Transfer?>(null) }
    LaunchedEffect(model.transferRequested.value) {
        if (model.transferRequested.value) {
            model.transferRequested.value = false
            packageMode = Transfer.OTA
        }
    }
    packageMode?.let { mode ->
        PackageTransfer(adbTarget, if (mode == Transfer.OTA) "" else model.vars["APK"].orEmpty(),
            mode, close = { packageMode = null }, execute = { title, cmd -> runAdbTool(title, cmd) })
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("MOBILE ADB · QUICK SETTINGS", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        val ok = Launch.pinMobileAdbShortcut(ctx)
                        model.message.value = if (ok) "Pin Mobile ADB shortcut requested." else "Launcher does not support pinned shortcuts (use Mobile ADB icon in KAERU SUITE)."
                    },
                ) { Text("Pin Shortcut") }
                TextButton(enabled = !busySetting, onClick = { refreshState() }) { Text(stringResource(R.string.refresh)) }
            }
            val st = state
            if (st != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(
                        text = if (st.adbUsb) "USB ADB: ON" else "USB ADB: OFF",
                        color = if (st.adbUsb) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                    )
                    StatusPill(
                        text = if (st.adbWifi) "WI-FI ADB: ON" else "WI-FI ADB: OFF",
                        color = if (st.adbWifi) KaeruTokens.Cyan else KaeruTokens.SlateMuted,
                    )
                    if (st.adbTcpActive) {
                        StatusPill(text = "TCP :${st.adbTcpPort}", color = KaeruTokens.Amber)
                    }
                    StatusPill(
                        text = if (st.proxyActive) "PROXY: ${st.httpProxy}" else "PROXY: OFF",
                        color = if (st.proxyActive) KaeruTokens.Violet else KaeruTokens.SlateMuted,
                    )
                    StatusPill(
                        text = if (usbAdbCount > 0) "OTG ADB: $usbAdbCount" else "OTG: ${usbDevices.size}",
                        color = if (usbAdbCount > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                    )
                }
            }
            if (busySetting && state == null) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                SettingSwitchRow(
                    title = "Wireless debugging (Wi-Fi ADB)",
                    subtitle = if (st.adbWifi) "On — pair/connect over Wi-Fi" else "Off",
                    checked = st.adbWifi,
                    enabled = !busySetting,
                    onCheckedChange = { on -> applySetting({ Blue.setAdbWifi(on) }) },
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
        }
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ADB TARGET WORKBENCH (USB-OTG & WI-FI)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        usbDevices = UsbOtgBridge.scan(ctx)
                        model.message.value = if (usbDevices.isEmpty()) "No USB-OTG devices attached." else "Found ${usbDevices.size} USB-OTG device(s)."
                    },
                ) { Text("Scan OTG") }
            }
            if (usbDevices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    usbDevices.forEach { dev ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(dev.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                Text("${dev.category} · ${dev.vidPid} · ${if (dev.hasPermission) "granted" else "needs USB perm"}", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = if (dev.isAdbTarget) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!dev.hasPermission) {
                                TextButton(onClick = {
                                    UsbOtgBridge.requestPermission(ctx, dev.device) { granted ->
                                        usbDevices = UsbOtgBridge.scan(ctx)
                                        model.message.value = if (granted) "USB permission granted for ${dev.title}." else "USB permission denied."
                                    }
                                }) { Text("Grant") }
                            }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = adbTarget,
                onValueChange = { model.setVar("ADB_TARGET", it) },
                singleLine = true,
                label = { Text("ADB Target (\$ADB_TARGET — ip:port or serial, empty = USB/default)") },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { rebootChoice = "reboot sideload" }, label = { Text("Reboot to sideload") })
                OutlinedButton(onClick = { packageMode = Transfer.OTA }) { Text("Sideload ZIP") }
                OutlinedButton(onClick = { packageMode = Transfer.INSTALL }) { Text("Install APK") }
                AssistChip(onClick = { runAdbTool("ADB devices", "adb devices -l") }, label = { Text("List devices") })
            }
            val preset = model.diagnosticChoice.value
            Text("Target · " + adbTarget.ifBlank { "Single connected device" })
            org.froggerpro.common.AdbPicker(preset.first, preset.second, "Run diagnostic") { name, seconds ->
                val suffix = ConsoleChoices.diagnostics.getValue(name)
                val command = "adb $adbSerialArg$suffix"
                val script = if (seconds == 0) command else
                    "$command && sleep $seconds && $command && sleep $seconds && $command"
                model.diagnosticChoice.value = name to seconds
                runAdbTool("ADB · $name", script)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(onClick = { model.setVar("ADB_TARGET", "127.0.0.1:5555") }, label = { Text("127.0.0.1:5555") })
                AssistChip(onClick = { pairOpen = !pairOpen }, label = { Text(if (pairOpen) "Hide Pair" else "Pair Wi-Fi ADB") })
                AssistChip(
                    onClick = {
                        val t = adbTarget.ifBlank { "127.0.0.1:5555" }
                        runAdbTool("ADB connect $t", "adb connect ${Root.q(t)} && adb devices -l")
                    },
                    label = { Text("Connect") },
                )
                AssistChip(onClick = { runAdbTool("ADB disconnect", "adb disconnect && adb devices -l") }, label = { Text("Disconnect") })
                AssistChip(onClick = { runAdbTool("ADB shell", "adb ${adbSerialArg}shell") }, label = { Text("ADB Shell") })
                AssistChip(
                    onClick = {
                        runAdbTool(
                            "ADB screenshot",
                            "f=\"/mnt/sdcard/Download/adb-shot-\$(date +%Y%m%d-%H%M%S).png\"; adb ${adbSerialArg}exec-out screencap -p > \"\$f\" && ls -lh \"\$f\"",
                        )
                    },
                    label = { Text("Screenshot") },
                )
                AssistChip(
                    onClick = {
                        runAdbTool(
                            "ADB crash log",
                            "echo '=== Crash buffer ==='; adb ${adbSerialArg}logcat -d -b crash -v time | tail -n 120; echo; echo '=== FATAL / ANR ==='; adb ${adbSerialArg}logcat -d -v time | grep -E 'FATAL EXCEPTION|ANR in' | tail -n 50",
                        )
                    },
                    label = { Text("Crash Log") },
                )
                AssistChip(
                    onClick = {
                        val port = proxyTarget.substringAfterLast(':').ifBlank { "8080" }
                        runAdbTool("ADB reverse :$port", "adb ${adbSerialArg}reverse tcp:$port tcp:$port && adb ${adbSerialArg}reverse --list")
                    },
                    label = { Text("Reverse Proxy") },
                )
            }
            if (pairOpen) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pairAddr,
                        onValueChange = { pairAddr = it },
                        singleLine = true,
                        label = { Text("Pair ip:port") },
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = pairCode,
                        onValueChange = { pairCode = it },
                        singleLine = true,
                        label = { Text("6-digit code") },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = {
                            val a = pairAddr.trim()
                            val c = pairCode.trim()
                            if (a.isBlank() || c.isBlank()) {
                                model.message.value = "Enter both wireless pairing ip:port and 6-digit pairing code."
                            } else {
                                runAdbTool("ADB pair $a", "adb pair ${Root.q(a)} ${Root.q(c)} && adb devices -l")
                            }
                        },
                    ) { Text("Run adb pair") }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = adbInput,
                    onValueChange = { adbInput = it },
                    singleLine = true,
                    label = { Text("Send text to target (adb shell input text)") },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val txt = adbInput.trim()
                        if (txt.isBlank()) {
                            model.message.value = "Type text to inject via ADB."
                        } else {
                            val escaped = txt.replace(" ", "%s")
                            runAdbTool("ADB input text", "adb ${adbSerialArg}shell input text ${Root.q(escaped)}")
                        }
                    },
                ) { Text("Type") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Target reboot & Fastboot OTG", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(onClick = { rebootChoice = "reboot" }, label = { Text("Reboot") })
                AssistChip(onClick = { rebootChoice = "reboot recovery" }, label = { Text("Recovery") })
                AssistChip(onClick = { rebootChoice = "reboot bootloader" }, label = { Text("Bootloader") })
                AssistChip(onClick = { rebootChoice = "reboot fastboot" }, label = { Text("Fastbootd") })
                AssistChip(
                    onClick = {
                        val tool = Blue.Tool("Fastboot info", "Fastboot devices & slots", "fastboot", "fastboot", "android-tools",
                            "fastboot devices -l && fastboot getvar current-slot 2>&1; fastboot flashing get_unlock_ability 2>&1")
                        model.run(chroot, "Fastboot info", Blue.wrapped(chroot, tool))
                    },
                    label = { Text("Fastboot Info") },
                )
            }
        }
    }

    Card(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.on_device_app_helpers), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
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
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        if (isRoot || shizukuReady) {
                            applySetting({ Root.runHost("am force-stop ${Root.q(pkg)}", 15) }, "Force-stopped $pkg.")
                        } else {
                            model.message.value = "Force-stop requires root or Shizuku."
                        }
                    },
                    label = { Text("Force-Stop") },
                )
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        if (isRoot || shizukuReady) {
                            applySetting({ Root.runHost("pm clear ${Root.q(pkg)}", 20) }, "Cleared data & cache for $pkg.")
                        } else {
                            model.message.value = "Clear data requires root or Shizuku."
                        }
                    },
                    label = { Text("Clear Data") },
                )
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!PKG_RE.matches(pkg)) {
                            model.message.value = "Set \$PKG first (or tap Pick installed app)."
                            return@AssistChip
                        }
                        if (!KaeruIntents.openInPrivacyAudit(ctx, pkg)) {
                            model.message.value = "Kaeru Privacy Audit is not installed."
                        }
                    },
                    label = { Text("Privacy Audit") },
                )
                AssistChip(
                    enabled = !busySetting,
                    onClick = {
                        if (!KaeruIntents.openInFiles(ctx, "/storage/emulated/0/Download")) {
                            model.message.value = "Kaeru Files is not installed."
                        }
                    },
                    label = { Text("Open Downloads") },
                )
            }
        }
    }

    RoleVarsCard(model, Role.MOBILE.roleVars)
    RoleChrootRow(chroot, model.status) { chroot = it }
    RoleToolList("mobile", Role.MOBILE.tools) { t ->
        if (t.title.startsWith("ADB install APK")) packageMode = Transfer.INSTALL
        else if (t.gui) model.launchGui(chroot, t.title, t.cmd)
        else model.run(chroot, t.title, Blue.wrapped(chroot, t))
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

// ---------------------------------------------------------------- Red Teamer quick tools

/** Red Teamer's prep and workspace helpers, in a dropdown under the engagement board. */
@Composable
fun RedQuickTools(model: AppModel) {
    var chroot by rememberSaveable { mutableStateOf(Chroot.KALI) }
    var quickExpanded by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { quickExpanded = !quickExpanded }.padding(top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Quick tools", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(
            "${Role.RED.tools.size}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Icon(
            if (quickExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            if (quickExpanded) "Hide quick tools" else "Show quick tools",
            tint = MaterialTheme.colorScheme.primary,
        )
    }
    if (!quickExpanded) return
    RoleVarsCard(model, Role.RED.roleVars)
    RoleChrootRow(chroot, model.status) { chroot = it }
    RoleToolList("red", Role.RED.tools) { t ->
        if (t.gui) model.launchGui(chroot, t.title, t.cmd)
        else model.run(chroot, t.title, Blue.wrapped(chroot, t))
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
    RoleChrootRow(chroot, model.status) { chroot = it }
    val useAirgap = model.labAirgap.value && (role == Role.LAB || role == Role.FORENSIC || role == Role.MALWARE)
    val useWebWrap = role == Role.WEB || role == Role.BUGBOUNTY || role == Role.CLOUD_API
    val tools = if (useAirgap) role.tools.filterNot { it.gui } else role.tools
    if (tools.size != role.tools.size) {
        Text("Graphical tools are unavailable when per-command airgap is enabled.", style = MaterialTheme.typography.bodySmall)
    }
    RoleToolList(role.name, tools) { t ->
        if (t.gui) {
            model.launchGui(chroot, t.title, t.cmd)
        } else if (useAirgap || t.title == AIRGAP_CHECK) {
            model.run(chroot, t.title, Blue.installCheck(chroot, t) + t.cmd, airgap = true)
        } else if (useWebWrap && (model.webTor.value || model.webSaveOutput.value)) {
            model.run(chroot, t.title, osintWrapped(chroot, t, model.webTor.value, model.webSaveOutput.value))
        } else {
            model.run(chroot, t.title, Blue.wrapped(chroot, t))
        }
    }
    Spacer(Modifier.height(20.dp))
}

/** Lab tool that always runs airgapped: it checks what an airgapped run can reach. */
private const val AIRGAP_CHECK = "Namespace airgap check"

/** Headers of the role picker dropdown, in order. Every role maps to one in [section]. */
val ROLE_SECTIONS = listOf("Offense", "Defense & privacy", "Recon & apps", "Analysis", "Hardware & RF")

val Role.section: String
    get() = when (this) {
        Role.RED, Role.WEB, Role.BUGBOUNTY, Role.NETWORK, Role.CRACKER -> "Offense"
        Role.BLUE, Role.DARK -> "Defense & privacy"
        Role.OSINT, Role.CLOUD_API, Role.MOBILE -> "Recon & apps"
        Role.FORENSIC, Role.MALWARE, Role.LAB -> "Analysis"
        Role.WIRELESS, Role.HARDWARE -> "Hardware & RF"
    }

/** Quick tools a role shows (Blue Teamer's live in [Blue.TOOLS]). */
val Role.toolCount: Int
    get() = if (this == Role.BLUE) Blue.TOOLS.size else tools.size

/** The "Choose your Role" dropdown card shown at the top of the Quick tab. */
@Composable
fun RolePicker(model: AppModel) {
    var pickerExpanded by remember { mutableStateOf(false) }
    val role = model.role.value
    Box(Modifier.fillMaxWidth()) {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { pickerExpanded = true }.padding(horizontal = 14.dp, vertical = 12.dp),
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
        DropdownMenu(expanded = pickerExpanded, onDismissRequest = { pickerExpanded = false }, modifier = Modifier.fillMaxWidth(0.9f)) {
            for ((i, section) in ROLE_SECTIONS.withIndex()) {
                val members = Role.values().filter { it.section == section }
                if (members.isEmpty()) continue
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    section.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                )
                for (r in members) DropdownMenuItem(
                    text = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${r.tag}  ${r.label}",
                                    fontWeight = if (r == role) FontWeight.Bold else FontWeight.Normal,
                                    color = if (r == role) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${r.toolCount} tools",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(r.blurb, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    onClick = { model.setRole(r); pickerExpanded = false },
                )
            }
        }
    }
}
