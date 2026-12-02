// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.ryuheart.Root.q

enum class Chroot(val id: String, val label: String) {
    BLACKARCH("blackarch", "BlackArch"),
    KALI("kali", "Kali"),
    ALPINE("alpine", "Alpine"),
    PARROT("parrot", "Parrot");

    val usesPacman get() = this == BLACKARCH
    val usesApk get() = this == ALPINE

    /** APT tool-metapackage prefixes: Kali uses kali-tools-*, Parrot uses parrot-tools-* plus crypto/privacy metas. */
    val aptToolPrefixes: List<String> get() = when (this) {
        KALI -> listOf("kali-tools-")
        PARROT -> listOf("parrot-tools-", "parrot-meta-crypto", "parrot-meta-privacy")
        else -> emptyList()
    }

    /** Parrot is root-only (no PRoot/standalone rootless path). */
    val rootOnly get() = this == PARROT
}

data class ChrootStatus(
    val exists: Boolean = false,
    val imagePath: String = "",
    val mountPoint: String = "",
    val imageBytes: Long = 0,
    val diskBytes: Long = 0,
    val mounted: Boolean = false,
    val binds: Int = 0,
    val fsUsedBytes: Long = 0,
    val fsFreeBytes: Long = 0,
    val packages: Int = -1,
    val error: String? = null,
)

data class Tool(
    val pkg: String,
    val description: String,
    val commands: List<String>,
    val categories: Set<String>,
)

/** Where the chroot scripts live: the ROM copy once it knows CHROOT=, else /data/local/chroots. */
object ChrootTools {
    @Volatile private var cached: String? = null

    fun invalidateCache() {
        cached = null
    }

    suspend fun dir(): String? {
        cached?.let { return it }
        val r = Root.run(
            "for d in /system_ext/bin /data/local/chroots; do " +
                "grep -qs 'CHROOT=' \"\$d/ba-common.sh\" && { echo \"\$d\"; exit 0; }; done; exit 1", 20
        )
        return if (r.ok) r.out.trim().also { cached = it } else null
    }

    fun enter(dir: String, c: Chroot, inner: String? = null): String {
        val sh = if (c.usesApk) "/bin/sh -lc " else "/bin/bash -lc "
        return "CHROOT=${c.id} sh $dir/ba-enter.sh" + (inner?.let { " $sh" + q(it) } ?: "")
    }

    fun mount(dir: String, c: Chroot) = "CHROOT=${c.id} sh $dir/ba-mount.sh"
    fun unmount(dir: String, c: Chroot, force: Boolean) =
        "CHROOT=${c.id} sh $dir/ba-umount.sh" + if (force) " --force" else ""

    /** Shell command for an interactive terminal: run [inner] in the chroot, then stay in a shell. */
    fun interactive(dir: String, c: Chroot, inner: String?): String =
        if (inner.isNullOrBlank()) enter(dir, c)
        else enter(
            dir,
            c,
            "$inner\nrc=\$?; echo; echo \"[exit \$rc] Shell continues below.\"; " +
                if (c.usesApk) "if [ -x /bin/bash ]; then exec /bin/bash -l; else exec /bin/sh -l; fi"
                else "exec bash -l",
        )

    suspend fun status(c: Chroot): ChrootStatus {
        val dir = dir() ?: return ChrootStatus(error = "Chroot tools not found (ba-common.sh with CHROOT= support)")
        val script = """
            CHROOT=${c.id}; . $dir/ba-common.sh
            echo "img=${'$'}BA_IMG"; echo "mnt=${'$'}BA_MNT"
            [ -f "${'$'}BA_IMG" ] || { echo exists=0; exit 0; }
            echo exists=1
            # Sizes in KiB, multiplied in Kotlin: Android's sh (mksh) arithmetic is 32-bit.
            echo size=${'$'}(stat -c %s "${'$'}BA_IMG")
            echo diskk=${'$'}(du -k "${'$'}BA_IMG" | cut -f1)
            if awk -v m="${'$'}BA_MNT" '${'$'}2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                echo mounted=1
                echo binds=${'$'}(awk -v m="${'$'}BA_MNT/" 'index(${'$'}2, m) == 1' /proc/mounts | wc -l)
                set -- ${'$'}(df -k "${'$'}BA_MNT" | tail -1)
                echo usedk=${'$'}3; echo freek=${'$'}4
                if [ -x "${'$'}BA_MNT/usr/bin/pacman" ]; then
                    echo pkgs=${'$'}(chroot "${'$'}BA_MNT" /usr/bin/pacman -Qq 2>/dev/null | wc -l)
                elif [ -x "${'$'}BA_MNT/sbin/apk" ]; then
                    echo pkgs=${'$'}(chroot "${'$'}BA_MNT" /sbin/apk info 2>/dev/null | wc -l)
                else
                    echo pkgs=${'$'}(chroot "${'$'}BA_MNT" /usr/bin/dpkg-query -W -f=. 2>/dev/null | wc -c)
                fi
            else
                echo mounted=0
            fi
        """.trimIndent()
        val r = Root.run(script, 120)
        if (!r.ok) return ChrootStatus(error = (r.err.ifBlank { r.out }).trim().take(300))
        val kv = r.out.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
        return ChrootStatus(
            exists = kv["exists"] == "1",
            imagePath = kv["img"].orEmpty(),
            mountPoint = kv["mnt"].orEmpty(),
            imageBytes = kv["size"]?.toLongOrNull() ?: 0,
            diskBytes = (kv["diskk"]?.toLongOrNull() ?: 0) * 1024,
            mounted = kv["mounted"] == "1",
            binds = kv["binds"]?.toIntOrNull() ?: 0,
            fsUsedBytes = (kv["usedk"]?.toLongOrNull() ?: 0) * 1024,
            fsFreeBytes = (kv["freek"]?.toLongOrNull() ?: 0) * 1024,
            packages = kv["pkgs"]?.toIntOrNull() ?: -1,
        )
    }

    const val STANDARD = "standard"

    /** Security tools packaged by Arch Linux ARM / Debian themselves rather than in tool groups. */
    private val STANDARD_TOOLS = setOf(
        "aircrack-ng", "amass", "arp-scan", "bettercap", "bind", "bind9-dnsutils", "binwalk", "create_ap",
        "dnsenum", "dnsmasq", "dnsrecon", "dnsutils", "dsniff", "enum4linux", "ettercap", "ffuf", "fierce",
        "freerdp", "gdb", "gnu-netcat", "gobuster", "hashcat", "hcxdumptool", "hcxtools", "hostapd", "hping",
        "hping3", "httpx", "hydra", "ike-scan", "impacket", "iw", "john", "kismet", "ltrace", "macchanger",
        "masscan", "mdk4", "medusa", "metasploit", "metasploit-framework", "mitmproxy", "mtr", "nbtscan",
        "ncat", "ncrack", "net-snmp", "netcat-openbsd", "netexec", "nftables", "nikto", "nmap",
        "nuclei", "onesixtyone", "openbsd-netcat", "openvpn", "proxychains-ng", "proxychains4",
        "python-impacket", "radare2", "rdesktop", "reaver", "responder", "ropgadget", "ropper", "smbclient",
        "snmp", "socat", "sqlmap", "sslscan", "strace", "subfinder", "tcpdump", "testssl.sh", "thc-ipv6",
        "tor", "whatweb", "whois", "wifite", "wireguard-tools", "wireshark-cli", "tshark", "wpa_supplicant",
        "wpasupplicant", "wpscan", "yara", "zmap",
    )

    /** Explicitly installed base-system packages that are not tools. */
    private val BASE_PACKAGES = setOf(
        "archlinuxarm-keyring", "base", "blackarch-keyring", "blackarch-mirrorlist", "dconf-cli",
        "dhcpcd", "ex-vi-compat", "logsave", "nano", "net-tools", "netctl", "openssh",
        "pinentry-curses", "sqv", "which", "whiptail",
    )

    // Tool index, printed inside the chroot as tab-separated records:
    //   G <category> <package>   D <package> <description>   B <package> <command>
    private val BLACKARCH_INDEX = """
        pacman -Qg | awk '${'$'}1 ~ /^blackarch-/ { c = ${'$'}1; sub(/^blackarch-/, "", c); print "G\t" c "\t" ${'$'}2 }'
        pacman -Qi | awk -F' : ' '/^Name/ { n = ${'$'}2 } /^Description/ { print "D\t" n "\t" ${'$'}2 }'
        pacman -Ql | awk '${'$'}2 ~ /^\/usr\/bin\/[^\/]+${'$'}/ { c = ${'$'}2; sub(/.*\//, "", c); print "B\t" ${'$'}1 "\t" c }'
        pacman -Qeq | awk '{ print "E\t" ${'$'}1 "\t." }'
    """.trimIndent()

    // APT index for Kali / Parrot. Categories come from the distro's tool metapackages
    // (kali-tools-* on Kali; parrot-tools-* plus parrot-meta-crypto/privacy on Parrot).
    // Parrot metapackages declare tools via Recommends: rather than Depends:, so match both
    // (including `|` alternatives) and drop nested metapackages. `apt-mark showmanual` filtered
    // to non-essential, non-base-priority packages adds E records so hand-installed tools still
    // show under "standard" without flooding it with debootstrap OS utilities.
    private fun aptIndex(prefixes: List<String>): String {
        val queries = prefixes.joinToString("; ") { "apt-cache pkgnames $it 2>/dev/null" }
        return """
        for m in ${'$'}({ $queries; } | sort -u); do
            c=${'$'}{m#kali-tools-}
            c=${'$'}{c#parrot-tools-}
            c=${'$'}{c#parrot-meta-}
            apt-cache depends --installed --no-suggests "${'$'}m" 2>/dev/null \
                | awk -v c="${'$'}c" '${'$'}1 ~ /^\|?(Depends|Recommends):${'$'}/ && ${'$'}2 !~ /^<|^kali-tools-|^parrot-tools-|^parrot-meta-/ { print "G\t" c "\t" ${'$'}2 }'
        done
        dpkg-query -W -f='D\t${'$'}{Package}\t${'$'}{binary:Summary}\n' 2>/dev/null
        { apt-mark showmanual 2>/dev/null | awk '{ print "M\t" ${'$'}1 }'; \
          dpkg-query -W -f='P\t${'$'}{Package}\t${'$'}{Essential}\t${'$'}{Priority}\n' 2>/dev/null; } \
            | awk -F'\t' '${'$'}1 == "M" { m[${'$'}2] = 1; next } (${'$'}2 in m) && ${'$'}3 != "yes" && ${'$'}4 !~ /^(required|important|standard)${'$'}/ { print "E\t" ${'$'}2 "\t." }'
        grep -H -E '^(/usr)?/s?bin/[^/]+${'$'}' /var/lib/dpkg/info/*.list 2>/dev/null \
            | sed -E 's#^/var/lib/dpkg/info/([^:/]+)(:[^:]*)?\.list:.*/([^/]+)${'$'}#B\t\1\t\3#'
    """.trimIndent()
    }

    private val ALPINE_INDEX = """
        for p in ${'$'}(apk info 2>/dev/null | sort); do
            d=${'$'}(apk info -d "${'$'}p" 2>/dev/null | sed -n '2p')
            printf 'D\t%s\t%s\n' "${'$'}p" "${'$'}d"
            printf 'E\t%s\t.\n' "${'$'}p"
            apk info -L "${'$'}p" 2>/dev/null | awk -v p="${'$'}p" '/^(usr\/s?bin|s?bin)\/[^\/]+${'$'}/ { sub(/.*\//, ""); print "B\t" p "\t" ${'$'}0 }'
        done
    """.trimIndent()

    suspend fun indexTools(c: Chroot, customExec: (suspend (String) -> Root.Result)? = null): Result<List<Tool>> {
        val script = when {
            c.usesPacman -> BLACKARCH_INDEX
            c.usesApk -> ALPINE_INDEX
            else -> aptIndex(c.aptToolPrefixes.ifEmpty { listOf("kali-tools-") })
        }
        val r = if (customExec != null) {
            customExec(script)
        } else {
            val dir = dir() ?: return Result.failure(IllegalStateException("Chroot tools not found"))
            Root.run(enter(dir, c, script), 600)
        }
        if (r.out.isBlank()) return Result.failure(IllegalStateException(r.err.ifBlank { "no output" }.take(400)))
        val cats = HashMap<String, MutableSet<String>>()
        val desc = HashMap<String, String>()
        val bins = HashMap<String, MutableList<String>>()
        val explicit = HashSet<String>()
        for (line in r.out.lineSequence()) {
            val f = line.split('\t')
            if (f.size < 3) continue
            when (f[0]) {
                "G" -> cats.getOrPut(f[2]) { HashSet() }.add(f[1])
                "D" -> desc[f[1]] = f[2]
                "B" -> bins.getOrPut(f[1]) { ArrayList() }.add(f[2])
                "E" -> explicit += f[1]
            }
        }
        // Well-known tools from the distro's own repos (nmap, aircrack-ng, sqlmap, ...) are in no
        // tool group; so are packages installed by name. List them under "standard".
        for (pkg in desc.keys) {
            if (pkg in cats || bins[pkg].isNullOrEmpty()) continue
            if (pkg in STANDARD_TOOLS || (pkg in explicit && pkg !in BASE_PACKAGES)) {
                cats[pkg] = hashSetOf(STANDARD)
            }
        }
        val tools = cats.map { (pkg, cs) ->
            val cmds = bins[pkg].orEmpty().distinct().sortedWith(compareBy({ it != pkg }, { it.length }, { it }))
            Tool(pkg, desc[pkg].orEmpty(), cmds, cs)
        }.sortedBy { it.pkg }
        return Result.success(tools)
    }

    /** Curated Alpine Linux security/network/dev tool bundles. */
    val ALPINE_BUNDLES: Map<String, String> = linkedMapOf(
        "alpine-core" to "bash curl wget git tmux vim jq htop ca-certificates coreutils",
        "alpine-net" to "nmap tcpdump socat bind-tools iproute2 mtr whois openbsd-netcat iperf3 ngrep",
        "alpine-recon" to "nmap masscan sslscan nikto whatweb arp-scan dnsmasq wireshark-common tshark",
        "alpine-privacy" to "tor proxychains-ng wireguard-tools openvpn openssh-client gnupg age",
        "alpine-dev" to "build-base cmake pkgconf python3 py3-pip go rust cargo gdb strace ltrace",
        "alpine-audit" to "radare2 binwalk yara openssl-dev libpcap-dev sqlmap",
    )

    /** Category names for whole-category installs. */
    suspend fun installableCategories(c: Chroot, customExec: (suspend (String) -> Root.Result)? = null): List<String> {
        if (c.usesApk) return ALPINE_BUNDLES.keys.toList()
        val prefixes = c.aptToolPrefixes.ifEmpty { listOf("kali-tools-") }
        val cmd = if (c.usesPacman) "pacman -Sg | awk '{print ${'$'}1}' | grep '^blackarch-' | sort -u"
        else "{ ${prefixes.joinToString("; ") { "apt-cache pkgnames $it 2>/dev/null" }}; } | sort -u"
        val r = if (customExec != null) {
            customExec(cmd)
        } else {
            val dir = dir() ?: return emptyList()
            Root.run(enter(dir, c, cmd), 300)
        }
        return r.out.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("[") }
    }
}

/** Package-management command lines, run inside the chroot in a visible terminal. */
object Pkg {
    private val PKG_TOKEN = Regex("^[A-Za-z0-9][A-Za-z0-9.+_:@=-]{0,127}$")
    private const val INVALID_PKG_CMD = "echo 'ERROR: Invalid package or category name.'; exit 2"

    /** Official BlackArch signing master key fingerprint (noptrix@blackarch.org). */
    private const val BLACKARCH_PGP_FPR = "4345771566D76038C7FEB43863EC0ADBEA87E4E3"

    fun validToken(token: String): Boolean = PKG_TOKEN.matches(token.trim())

    /** Split whitespace-separated package names, validate every token, and shell-quote them. */
    fun quotePackages(names: String): String? {
        val tokens = names.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.any { !PKG_TOKEN.matches(it) }) return null
        return tokens.joinToString(" ") { q(it) }
    }

    fun update(c: Chroot) = when {
        c.usesPacman -> "pacman -Syu"
        c.usesApk -> "apk update && apk upgrade"
        else -> "apt update && apt full-upgrade"
    }

    fun install(c: Chroot, names: String): String {
        val quoted = quotePackages(names) ?: return INVALID_PKG_CMD
        return when {
            c.usesPacman -> "pacman -S --needed -- $quoted"
            c.usesApk -> "apk add -- $quoted"
            else -> "apt install -- $quoted"
        }
    }

    fun remove(c: Chroot, names: String): String {
        val quoted = quotePackages(names) ?: return INVALID_PKG_CMD
        return when {
            c.usesPacman -> "pacman -Rns -- $quoted"
            c.usesApk -> "apk del -- $quoted"
            else -> "apt remove -- $quoted"
        }
    }

    fun installCategory(c: Chroot, category: String): String {
        if (c.usesApk) {
            val raw = ChrootTools.ALPINE_BUNDLES[category] ?: category
            val quoted = quotePackages(raw) ?: return INVALID_PKG_CMD
            return "apk update && apk add -- $quoted"
        }
        val tok = category.trim()
        if (!validToken(tok)) return INVALID_PKG_CMD
        val qCat = q(tok)
        return when {
            c.usesPacman -> "if command -v ba-resolve >/dev/null 2>&1; then ba-resolve $qCat && ba-install; else pacman -S --needed -- $qCat; fi"
            else -> "apt install -- $qCat"
        }
    }

    /** "Everything" bundle: install the chroot's full tool set in one go. */
    fun everything(c: Chroot): String = when (c) {
        Chroot.KALI -> "apt update && apt install -y -- kali-linux-everything"
        Chroot.PARROT -> "apt update && apt install -y -- parrot-tools-full"
        Chroot.BLACKARCH -> "if command -v ba-resolve >/dev/null 2>&1; then ba-resolve blackarch && ba-install; else pacman -S --needed -- blackarch; fi"
        Chroot.ALPINE -> {
            val all = ChrootTools.ALPINE_BUNDLES.values.joinToString(" ").split(' ').filter { it.isNotBlank() }.distinct().joinToString(" ")
            "apk update && apk add -- $all"
        }
    }

    /**
     * Configure the [blackarch] repository without executing an unverified remote strap.sh:
     * pins BlackArch's official PGP key fingerprint, downloads blackarch-keyring + detached .sig
     * over HTTPS-only, verifies the PGP signature via pacman-key -v before installing, and writes
     * an HTTPS-only blackarch-mirrorlist.
     */
    fun setupBlackArchRepoScript(): String = """
(
set -e
BA_FPR=$BLACKARCH_PGP_FPR
echo '[blackarch] Importing and signing official BlackArch PGP key ('"${'$'}BA_FPR"')...'
pacman-key --recv-keys "${'$'}BA_FPR" 2>/dev/null \
    || pacman-key --keyserver hkps://keyserver.ubuntu.com --recv-keys "${'$'}BA_FPR" 2>/dev/null \
    || pacman-key --keyserver hkps://keys.openpgp.org --recv-keys "${'$'}BA_FPR"
pacman-key --lsign-key "${'$'}BA_FPR"
WORK=${'$'}(mktemp -d)
trap 'rm -rf "${'$'}WORK"' EXIT
cd "${'$'}WORK"
REPO=""
for base in \
    https://mirror.team-cymru.com/blackarch/blackarch/os/aarch64 \
    https://mirrors.ocf.berkeley.edu/blackarch/blackarch/os/aarch64 \
    https://distro.ibiblio.org/blackarch/blackarch/os/aarch64 \
    https://blackarch.org/blackarch/blackarch/os/aarch64; do
    if curl -fsSL --proto '=https' --tlsv1.2 --connect-timeout 10 --max-time 45 -o blackarch.db "${'$'}base/blackarch.db"; then
        REPO="${'$'}base"
        break
    fi
done
[ -n "${'$'}REPO" ] || { echo 'ERROR: Could not fetch BlackArch repo DB over HTTPS.'; exit 1; }
KEYRING_PKG=${'$'}(bsdtar -xOf blackarch.db 'blackarch-keyring-*/desc' 2>/dev/null | awk '/^%FILENAME%${'$'}/ { getline; print; exit }')
case "${'$'}KEYRING_PKG" in
    blackarch-keyring-*.pkg.tar.*)
        case "${'$'}KEYRING_PKG" in
            */*|*[!A-Za-z0-9._+-]*) echo "ERROR: Unexpected keyring filename: ${'$'}KEYRING_PKG"; exit 1 ;;
        esac
        ;;
    *) echo "ERROR: Could not locate blackarch-keyring in blackarch.db"; exit 1 ;;
esac
echo "[blackarch] Downloading & PGP-verifying ${'$'}KEYRING_PKG..."
curl -fsSL --proto '=https' --tlsv1.2 -o "${'$'}KEYRING_PKG" "${'$'}REPO/${'$'}KEYRING_PKG"
curl -fsSL --proto '=https' --tlsv1.2 -o "${'$'}KEYRING_PKG.sig" "${'$'}REPO/${'$'}KEYRING_PKG.sig"
pacman-key -v "${'$'}KEYRING_PKG.sig"
pacman -U --noconfirm "${'$'}KEYRING_PKG"
pacman-key --populate blackarch
cat > /etc/pacman.d/blackarch-mirrorlist <<'BA_MIRRORS'
# HTTPS-only BlackArch mirrors configured by RyuHeart
Server = https://mirror.team-cymru.com/blackarch/${'$'}repo/os/${'$'}arch
Server = https://mirrors.ocf.berkeley.edu/blackarch/${'$'}repo/os/${'$'}arch
Server = https://distro.ibiblio.org/blackarch/${'$'}repo/os/${'$'}arch
Server = https://mirror.rackspace.com/blackarch/${'$'}repo/os/${'$'}arch
Server = https://ftp.halifax.rwth-aachen.de/blackarch/${'$'}repo/os/${'$'}arch
Server = https://mirror.cyberbits.eu/blackarch/${'$'}repo/os/${'$'}arch
Server = https://www.mirrorservice.org/sites/blackarch.org/blackarch/${'$'}repo/os/${'$'}arch
Server = https://mirror.23m.com/blackarch/${'$'}repo/os/${'$'}arch
Server = https://blackarch.org/blackarch/${'$'}repo/os/${'$'}arch
BA_MIRRORS
if ! grep -q '^\[blackarch\]' /etc/pacman.conf 2>/dev/null; then
    printf '\n[blackarch]\nInclude = /etc/pacman.d/blackarch-mirrorlist\n' >> /etc/pacman.conf
fi
echo '[blackarch] Repository configured with PGP-verified keyring.'
)
""".trimIndent()

    /** Re-initialize and repopulate Arch Linux ARM + BlackArch pacman GPG keyrings. */
    fun fixPacmanKeys(): String = """
echo '== Repairing pacman GPG keyring (Arch Linux ARM + BlackArch) =='
if pgrep -x pacman >/dev/null; then
    echo 'ERROR: pacman is currently running; wait for it to finish first.'
    exit 1
fi
rm -f /var/lib/pacman/db.lck
pacman-key --init
pacman-key --populate archlinuxarm
if [ -f /usr/share/pacman/keyrings/blackarch.gpg ]; then
    pacman-key --populate blackarch
fi
pacman -Sy --noconfirm archlinuxarm-keyring
if grep -q '^\[blackarch\]' /etc/pacman.conf 2>/dev/null; then
    pacman -S --noconfirm --needed blackarch-keyring || true
    pacman-key --populate blackarch || true
fi
echo
echo 'pacman keyring repaired! You can now run pacman -Syu.'
""".trimIndent()

    /**
     * Benchmark global Arch Linux ARM + BlackArch mirrors in parallel using curl, write the
     * fastest reachable mirrors to /etc/pacman.d/mirrorlist and blackarch-mirrorlist, and sync.
     */
    fun rateMirrors(): String = """
set -u
echo '== Rating Arch Linux ARM & BlackArch mirrors =='
TMP=${'$'}(mktemp -d)
trap 'rm -rf "${'$'}TMP"' EXIT

probe_one() {
    url="${'$'}1"; test_path="${'$'}2"; out="${'$'}3"
    spd=${'$'}(curl -fsSL --proto '=https' --tlsv1.2 --connect-timeout 3 --max-time 6 -o /dev/null -w '%{speed_download}' "${'$'}{url}/${'$'}{test_path}" 2>/dev/null || echo 0)
    bps=${'$'}{spd%.*}
    [ -n "${'$'}bps" ] && [ "${'$'}bps" -gt 0 ] 2>/dev/null && printf '%012d %s\n' "${'$'}bps" "${'$'}url" >> "${'$'}out"
}

echo '[1/3] Benchmarking Arch Linux ARM mirrors (parallel)...'
for m in \
    https://fl.us.mirror.archlinuxarm.org \
    https://ca.us.mirror.archlinuxarm.org \
    https://nj.us.mirror.archlinuxarm.org \
    https://il.us.mirror.archlinuxarm.org \
    https://de.mirror.archlinuxarm.org \
    https://de3.mirror.archlinuxarm.org \
    https://eu.mirror.archlinuxarm.org \
    https://nl.mirror.archlinuxarm.org \
    https://dk.mirror.archlinuxarm.org \
    https://gr.mirror.archlinuxarm.org \
    https://jp.mirror.archlinuxarm.org \
    https://sg.mirror.archlinuxarm.org \
    https://tw.mirror.archlinuxarm.org; do
    probe_one "${'$'}m" "aarch64/core/core.db" "${'$'}TMP/alarm.raw" &
done
wait

if [ -s "${'$'}TMP/alarm.raw" ]; then
    sort -rn "${'$'}TMP/alarm.raw" > "${'$'}TMP/alarm.sorted"
    cp -f /etc/pacman.d/mirrorlist /etc/pacman.d/mirrorlist.bak 2>/dev/null || true
    {
        echo "# Rated by RyuHeart on ${'$'}(date)"
        while read -r bps url; do
            kb=${'$'}((10#${'$'}bps / 1024))
            printf '  %6d KiB/s  %s\n' "${'$'}kb" "${'$'}url" >&2
            printf 'Server = %s/${'$'}arch/${'$'}repo\n' "${'$'}url"
        done < "${'$'}TMP/alarm.sorted"
    } > /etc/pacman.d/mirrorlist
    echo "Updated /etc/pacman.d/mirrorlist (${'$'}(wc -l < "${'$'}TMP/alarm.sorted") reachable mirrors)."
else
    echo "WARN: No Arch Linux ARM mirrors responded; keeping existing /etc/pacman.d/mirrorlist."
fi

if ! grep -q '^\[blackarch\]' /etc/pacman.conf 2>/dev/null; then
    echo
    echo '[2/3] [blackarch] repo not configured yet — configuring PGP-verified keyring & HTTPS mirrors...'
${setupBlackArchRepoScript()} || echo 'WARN: BlackArch repo setup failed.'
fi

if [ -f /etc/pacman.d/blackarch-mirrorlist ]; then
    echo
    echo '[2/3] Benchmarking BlackArch mirrors (parallel)...'
    for m in \
        https://mirror.team-cymru.com/blackarch \
        https://mirrors.ocf.berkeley.edu/blackarch \
        https://distro.ibiblio.org/blackarch \
        https://mirror.rackspace.com/blackarch \
        https://ftp.halifax.rwth-aachen.de/blackarch \
        https://mirror.cyberbits.eu/blackarch \
        https://mirror.yandex.ru/mirrors/blackarch \
        https://www.mirrorservice.org/sites/blackarch.org/blackarch \
        https://mirror.23m.com/blackarch \
        https://blackarch.org/blackarch; do
        probe_one "${'$'}m" "blackarch/os/aarch64/blackarch.db" "${'$'}TMP/ba.raw" &
    done
    wait
    if [ -s "${'$'}TMP/ba.raw" ]; then
        sort -rn "${'$'}TMP/ba.raw" > "${'$'}TMP/ba.sorted"
        cp -f /etc/pacman.d/blackarch-mirrorlist /etc/pacman.d/blackarch-mirrorlist.bak 2>/dev/null || true
        {
            echo "# Rated by RyuHeart on ${'$'}(date)"
            while read -r bps url; do
                kb=${'$'}((10#${'$'}bps / 1024))
                printf '  %6d KiB/s  %s\n' "${'$'}kb" "${'$'}url" >&2
                printf 'Server = %s/${'$'}repo/os/${'$'}arch\n' "${'$'}url"
            done < "${'$'}TMP/ba.sorted"
        } > /etc/pacman.d/blackarch-mirrorlist
        echo "Updated /etc/pacman.d/blackarch-mirrorlist (${'$'}(wc -l < "${'$'}TMP/ba.sorted") reachable mirrors)."
    else
        echo "WARN: No BlackArch mirrors responded; keeping existing blackarch-mirrorlist."
    fi
fi

echo
echo '[3/3] Syncing package databases (pacman -Syy)...'
pacman -Syy
""".trimIndent()

    /**
     * Recover from an interrupted package run (terminal closed, phone rebooted mid-install).
     * pacman leaves db.lck behind, so it is removed; dpkg's locks are fcntl locks that die with
     * the process, so Kali only needs the interrupted packages configured. Both refuse while a
     * package manager is still running (the chroot sees every process through /proc).
     */
    fun repair(c: Chroot) = when {
        c.usesPacman -> "if pgrep -x pacman >/dev/null; then echo \"pacman is still running (pid \$(pgrep -x pacman | tr '\\n' ' ')); leaving the lock.\"; " +
            "elif [ -e /var/lib/pacman/db.lck ]; then rm -v /var/lib/pacman/db.lck && echo 'Lock removed; pacman is usable again.'; " +
            "else echo 'No pacman lock (/var/lib/pacman/db.lck); nothing to remove.'; fi"
        c.usesApk -> "apk fix && apk cache clean && echo 'Alpine apk database repaired.'"
        else -> "if pgrep -x 'apt|apt-get|dpkg|unattended-upgr' >/dev/null; then echo 'apt/dpkg is still running:'; pgrep -ax 'apt|apt-get|dpkg|unattended-upgr'; " +
            "else dpkg --configure -a && apt-get -f install && echo 'dpkg/apt repaired.'; fi"
    }

    fun showFailed(c: Chroot) = when {
        c.usesPacman -> "echo '== /root/ba-unresolvable.txt (no aarch64 build)'; cat /root/ba-unresolvable.txt 2>/dev/null; " +
            "echo; echo '== /root/ba-install-failed.txt'; cat /root/ba-install-failed.txt 2>/dev/null"
        c.usesApk -> "echo '== Alpine world & audit =='; apk info -vv | head -n 40; apk audit --system 2>/dev/null | head -n 30"
        else -> "echo 'Held/broken packages:'; apt-mark showhold; dpkg --audit"
    }

    /** Clean package/build caches inside [c] and fstrim freed blocks back to the sparse image. */
    fun trimStorage(c: Chroot): String {
        val trimTail = "rm -rf /root/.cache/pip /root/.cache/puccinialin /root/.cache/virtualenv /root/.cache/go-build; " +
            "sync; if command -v fstrim >/dev/null 2>&1; then fstrim -v / || true; fi; " +
            "echo 'Storage trim complete.'"
        return when {
            c.usesPacman -> "echo '== Cleaning pacman & build caches =='; pacman -Scc --noconfirm; $trimTail"
            c.usesApk -> "echo '== Cleaning apk & build caches =='; apk cache clean; $trimTail"
            else -> "echo '== Cleaning apt & build caches =='; apt-get clean && apt-get autoremove -y --purge; $trimTail"
        }
    }
}

fun bytes(n: Long): String {
    if (n <= 0) return "0 B"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = n.toDouble(); var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$n B" else String.format("%.1f %s", v, u[i])
}
