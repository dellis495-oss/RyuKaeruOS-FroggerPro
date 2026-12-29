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
    val usesApt get() = this == KALI || this == PARROT

    /** APT tool-metapackage prefixes: Kali uses kali-tools-*, Parrot uses parrot-tools-* plus crypto/privacy metas. */
    val aptToolPrefixes: List<String> get() = when (this) {
        KALI -> listOf("kali-tools-")
        PARROT -> listOf("parrot-tools-", "parrot-meta-crypto", "parrot-meta-privacy")
        else -> emptyList()
    }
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
    val desktopState: String? = null, // "iso" | "base" | "none" when mounted
    val error: String? = null,
)

/** Status of the Slot A <-> Slot B encrypted shared partition (nested GPT p3: ryu_shared). */
data class SharedVaultStatus(
    val state: String, // "absent" | "uninitialized" | "locked" | "unlocked"
    val mountPoint: String = "/data/local/ryu-shared",
    val sizeBytes: Long = 0,
    val usedBytes: Long = 0,
    val freeBytes: Long = 0,
    val chroots: Set<String> = emptySet(),
    val reason: String? = null,
    val error: String? = null,
) {
    val unlocked get() = state == "unlocked"
    val locked get() = state == "locked"
    val uninitialized get() = state == "uninitialized"
    val absent get() = state == "absent"
}

data class Tool(
    val pkg: String,
    val description: String,
    val commands: List<String>,
    val categories: Set<String>,
)

/** Where the chroot scripts live: the ROM copy once it knows CHROOT=, else /data/local/chroots. */
object ChrootTools {
    @Volatile private var cached: String? = null

    /** RyuHeart's own copy of the shared vault scripts, for ROMs whose copy cannot open the vault. */
    const val SHARED_LOCAL_DIR = "/data/local/kaeru/shared"

    /** Only a ryu-shared.sh that maps the partition without a loop device contains this (SELinux blocks the loop). */
    const val SHARED_MARKER = "ryu-shared-p3"
    @Volatile private var cachedShared: String? = null

    fun invalidateCache() {
        cached = null
        cachedShared = null
    }

    suspend fun dir(): String? {
        cached?.let { return it }
        val r = Root.run(
            "for d in /system_ext/bin /data/local/chroots; do " +
                "grep -qs 'CHROOT=' \"\$d/ba-common.sh\" && { echo \"\$d\"; exit 0; }; done; exit 1", 20
        )
        return if (r.ok) r.out.trim().also { cached = it } else null
    }

    /** Where a ryu-shared.sh that works lives: the ROM first, else RyuHeart's copy, else whatever the ROM has. */
    suspend fun sharedDir(): String? {
        cachedShared?.let { return it }
        val r = Root.run(
            "for d in /system_ext/bin $SHARED_LOCAL_DIR; do " +
                "grep -qs $SHARED_MARKER \"\$d/ryu-shared.sh\" && { echo \"\$d\"; exit 0; }; done; exit 1", 20
        )
        return if (r.ok) r.out.trim().also { cachedShared = it } else dir()
    }

    /**
     * Command line that enters [c] (through kaeru-chroot-exec: no escape capabilities) and runs
     * [inner], or a login shell. [airgap] runs it in a private network namespace with only
     * loopback, made outside the chroot, since root inside can no longer unshare.
     */
    fun enter(dir: String, c: Chroot, inner: String? = null, airgap: Boolean = false): String {
        val sh = if (c.usesApk) "/bin/sh -lc " else "/bin/bash -lc "
        return (if (airgap) "BA_NETNS=1 " else "") +
            "CHROOT=${c.id} sh $dir/ba-enter.sh" + (inner?.let { " $sh" + q(it) } ?: "")
    }

    fun mount(dir: String, c: Chroot) = "CHROOT=${c.id} sh $dir/ba-mount.sh"
    fun unmount(dir: String, c: Chroot, force: Boolean) =
        "CHROOT=${c.id} sh $dir/ba-umount.sh" + if (force) " --force" else ""

    /** Shell command for an interactive terminal: run [inner] in the chroot, then stay in a shell. */
    fun interactive(dir: String, c: Chroot, inner: String?, airgap: Boolean = false): String =
        if (inner.isNullOrBlank()) enter(dir, c, airgap = airgap)
        else enter(
            dir,
            c,
            "$inner\nrc=\$?; echo; echo \"[exit \$rc] Shell continues below.\"; " +
                if (c.usesApk) "if [ -x /bin/bash ]; then exec /bin/bash -l; else exec /bin/sh -l; fi"
                else "exec bash -l",
            airgap,
        )

    suspend fun status(c: Chroot): ChrootStatus {
        val dir = dir() ?: return ChrootStatus(error = "Chroot tools not found (ba-common.sh with CHROOT= support)")
        val script = """
            CHROOT=${c.id}; . $dir/ba-common.sh || exit 1
            [ -n "${'$'}BA_IMG" ] && [ -n "${'$'}BA_MNT" ] || exit 1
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
                    echo pkgs=${'$'}(ba_run_in "${'$'}BA_MNT" /usr/bin/pacman -Qq 2>/dev/null | wc -l)
                elif [ -x "${'$'}BA_MNT/sbin/apk" ]; then
                    echo pkgs=${'$'}(ba_run_in "${'$'}BA_MNT" /sbin/apk info 2>/dev/null | wc -l)
                else
                    echo pkgs=${'$'}(ba_run_in "${'$'}BA_MNT" /usr/bin/dpkg-query -W -f=. 2>/dev/null | wc -c)
                fi
                if [ -x "${'$'}BA_MNT/usr/bin/startxfce4" ] || [ -L "${'$'}BA_MNT/usr/bin/startxfce4" ]; then
                    if [ -f "${'$'}BA_MNT/root/.config/ryuheart-iso-profile" ] || [ -d "${'$'}BA_MNT/usr/share/themes/Kali-Dark" ] || [ -d "${'$'}BA_MNT/usr/share/themes/blackarch-xfce" ] || [ -d "${'$'}BA_MNT/usr/share/themes/ARK-Dark" ] || [ -d "${'$'}BA_MNT/usr/share/themes/Ara-Dark" ]; then
                        echo desktop=iso
                    else
                        echo desktop=base
                    fi
                else
                    echo desktop=none
                fi
            else
                echo mounted=0
            fi
        """.trimIndent()
        val r = Root.run(script, 120)
        return parseStatus(r)
    }

    /**
     * Fast single-shell existence and mount check for all chroots (used by StatusProvider).
     * Avoids du, df, and entering mounted chroots to count packages.
     */
    suspend fun sharedStatus(): SharedVaultStatus {
        val dir = sharedDir() ?: return SharedVaultStatus(state = "absent", reason = "Chroot tools not found")
        val r = Root.run("sh $dir/ryu-shared.sh status", 30)
        if (!r.ok) {
            return SharedVaultStatus(
                state = "absent",
                error = r.err.ifBlank { r.out }.trim().take(300).ifBlank { "Shared vault status failed (${r.code})" },
            )
        }
        val kv = r.out.lines().mapNotNull { l ->
            l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() }
        }.toMap()
        val state = kv["state"]?.takeIf { it in setOf("absent", "uninitialized", "locked", "unlocked") }
            ?: return SharedVaultStatus(state = "absent", error = "Shared vault status response was incomplete")
        val chroots = kv["chroots"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return SharedVaultStatus(
            state = state,
            mountPoint = kv["mount"].orEmpty().ifBlank { "/data/local/ryu-shared" },
            sizeBytes = kv["size_bytes"]?.toLongOrNull() ?: 0L,
            usedBytes = (kv["used_kib"]?.toLongOrNull() ?: 0L) * 1024L,
            freeBytes = (kv["free_kib"]?.toLongOrNull() ?: 0L) * 1024L,
            chroots = chroots,
            reason = kv["reason"]?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun sharedInit(passphrase: String): Root.Result {
        val dir = sharedDir() ?: return Root.Result(127, "", "Chroot tools not found")
        return Root.run("sh $dir/ryu-shared.sh --stdin init", 180, stdin = passphrase + "\n")
    }

    suspend fun sharedUnlock(passphrase: String): Root.Result {
        val dir = sharedDir() ?: return Root.Result(127, "", "Chroot tools not found")
        return Root.run("sh $dir/ryu-shared.sh --stdin unlock", 60, stdin = passphrase + "\n")
    }

    suspend fun sharedLock(force: Boolean = false): Root.Result {
        val dir = sharedDir() ?: return Root.Result(127, "", "Chroot tools not found")
        val arg = if (force) " --force" else ""
        return Root.run("sh $dir/ryu-shared.sh lock$arg", 60)
    }

    suspend fun sharedMigrate(c: Chroot, keepLocal: Boolean = false): Root.Result {
        val dir = sharedDir() ?: return Root.Result(127, "", "Chroot tools not found")
        val arg = if (keepLocal) " --keep-local" else ""
        return Root.run("sh $dir/ryu-shared.sh migrate ${c.id}$arg", 1200)
    }

    suspend fun quickStatusAll(): Map<Chroot, ChrootStatus> {
        val dir = dir() ?: return emptyMap()
        val ids = Chroot.values().joinToString(" ") { it.id }
        val script = """
            for _id in $ids; do
                CHROOT=${'$'}_id
                BA_IMG=""; BA_MNT=""
                . $dir/ba-common.sh 2>/dev/null || continue
                [ -n "${'$'}BA_IMG" ] && [ -n "${'$'}BA_MNT" ] || continue
                if [ ! -f "${'$'}BA_IMG" ]; then
                    echo "${'$'}_id=missing"
                elif awk -v m="${'$'}BA_MNT" '${'$'}2 == m { f = 1 } END { exit !f }' /proc/mounts; then
                    echo "${'$'}_id=up"
                else
                    echo "${'$'}_id=idle"
                fi
            done
        """.trimIndent()
        val r = Root.run(script, 15)
        if (!r.ok) return emptyMap()
        val byId = Chroot.values().associateBy { it.id }
        val out = LinkedHashMap<Chroot, ChrootStatus>()
        for (line in r.out.lines()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val c = byId[line.substring(0, eq).trim()] ?: continue
            when (line.substring(eq + 1).trim()) {
                "missing" -> out[c] = ChrootStatus(exists = false, mounted = false)
                "up" -> out[c] = ChrootStatus(exists = true, mounted = true)
                "idle" -> out[c] = ChrootStatus(exists = true, mounted = false)
            }
        }
        return out
    }

    internal fun parseStatus(r: Root.Result): ChrootStatus {
        if (!r.ok) {
            val detail = r.err.ifBlank { r.out }.trim().take(300)
            return ChrootStatus(error = detail.ifBlank { "Chroot status check failed (${r.code})" })
        }
        val kv = r.out.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
        if (kv["exists"] !in setOf("0", "1") || kv["img"].isNullOrBlank() || kv["mnt"].isNullOrBlank() ||
            (kv["exists"] == "1" && kv["mounted"] !in setOf("0", "1"))
        ) {
            return ChrootStatus(error = "Chroot status response was incomplete")
        }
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
            desktopState = kv["desktop"]?.takeIf { it in setOf("iso", "base", "none") },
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

    /**
     * Curated Alpine Linux security/network/dev tool bundles. Every name must exist in Alpine's
     * main/community repos: apk add aborts the whole transaction on one unknown name, which is
     * what broke Alpine's Everything (openbsd-netcat, openssh-client, binwalk, whatweb, sqlmap).
     * sqlmap has no Alpine package; [Pkg.everything] adds it through pipx.
     */
    val ALPINE_BUNDLES: Map<String, String> = linkedMapOf(
        "alpine-core" to "bash curl wget git tmux vim jq htop ca-certificates coreutils",
        "alpine-net" to "nmap tcpdump socat bind-tools iproute2 mtr whois netcat-openbsd iperf3 ngrep",
        "alpine-recon" to "nmap masscan sslscan nikto arp-scan dnsmasq wireshark-common tshark",
        "alpine-privacy" to "tor proxychains-ng wireguard-tools openvpn openssh-client-default gnupg age",
        "alpine-dev" to "build-base cmake pkgconf python3 py3-pip go rust cargo gdb strace ltrace",
        "alpine-audit" to "radare2 yara openssl-dev libpcap-dev pipx",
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

    /**
     * Keys allowed to sign the blackarch-keyring package: KEYRING_SIGNERS in the official
     * https://blackarch.org/strap.sh ("keep in sync with blackarch-trusted"). The repo copy is
     * signed by whichever of them built it; 20251011-2 is signed by F9A6E68A…, not 4345771…,
     * so pinning a single key broke the bootstrap ("Can't check signature: No public key").
     */
    private val BLACKARCH_KEYRING_SIGNERS = listOf(
        "8F9A9793CB8591147C2EC70566E0CDBD1E01F333",
        "A0917C4147A37007CB54C1CFD295AA940EFDDF62",
        "4345771566D76038C7FEB43863EC0ADBEA87E4E3",
        "F9A6E68A711354D84A9B91637533BAFE69A25079",
    )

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

    /** The distro package that provides pipx. */
    fun pipxPkg(c: Chroot) = when {
        c.usesPacman -> "python-pipx"
        else -> "pipx"
    }

    /**
     * A tool installed by a fixed script instead of a distro package: a verified upstream release,
     * a git checkout or a build. [deps] are installed first: `curl jq unzip tar` (same name on
     * every distro) plus [extra] (Alpine names) or [pacman] (Arch names) for the recipes that are
     * only offered there. [body] runs as root inside the chroot.
     */
    class Recipe(private val extra: String = "", val body: String, private val pacman: String = "") {
        fun deps(c: Chroot) = ("curl jq unzip tar " + when {
            c.usesApk -> extra
            c.usesPacman -> pacman
            else -> ""
        }).trim()
    }

    /**
     * Installs the binary [3] from the latest GitHub release of [1] as /usr/local/bin/[4]. The
     * asset is the first whose name matches the jq regex [2]; it is checked against the sha256
     * GitHub publishes for it, or the release's checksums.txt, and refused when neither exists.
     */
    private const val GH_FETCH = "gh_fetch() { t=\$(mktemp -d) || return 1; rc=1; " +
        "if curl -fsSL \"https://api.github.com/repos/\$1/releases/latest\" -o \"\$t/r.json\" " +
        "&& n=\$(jq -r --arg re \"\$2\" '[.assets[]|select(.name|test(\$re))][0].name // empty' \"\$t/r.json\") && [ -n \"\$n\" ] " +
        "&& u=\$(jq -r --arg n \"\$n\" '.assets[]|select(.name==\$n)|.browser_download_url' \"\$t/r.json\") " +
        "&& s=\$(jq -r --arg n \"\$n\" '.assets[]|select(.name==\$n)|.digest // empty' \"\$t/r.json\" | sed 's/^sha256://') " +
        "&& { [ -n \"\$s\" ] || { c=\$(jq -r '[.assets[]|select(.name|test(\"checksums.txt\$\"))][0].browser_download_url // empty' \"\$t/r.json\") " +
        "&& [ -n \"\$c\" ] && s=\$(curl -fsSL \"\$c\" | awk -v n=\"\$n\" '\$2==n||\$2==\"*\"n{print \$1;exit}') && [ -n \"\$s\" ]; }; } " +
        "&& curl -fsSL \"\$u\" -o \"\$t/a\" && echo \"\$s  \$t/a\" | sha256sum -c - >/dev/null " +
        "&& mkdir \"\$t/x\" && case \"\$n\" in *.zip) unzip -q \"\$t/a\" -d \"\$t/x\" ;; *) tar -xzf \"\$t/a\" -C \"\$t/x\" ;; esac " +
        "&& f=\$(find \"\$t/x\" -type f -name \"\$3\" | head -n 1) && [ -n \"\$f\" ] " +
        "&& mkdir -p /usr/local/bin && install -m 0755 \"\$f\" \"/usr/local/bin/\$4\"; then rc=0; echo \"Installed \$4 (\$n)\"; " +
        "else echo \"\$4: download or checksum check failed\" >&2; fi; rm -rf \"\$t\"; return \$rc; }; "

    /** Downloads [1] to [3] only if its sha256 is [2] (pinned releases of jar tools). */
    private const val PIN_FETCH = "pin_fetch() { mkdir -p \"\$(dirname \"\$3\")\" && curl -fsSL \"\$1\" -o \"\$3.part\" " +
        "&& echo \"\$2  \$3.part\" | sha256sum -c - >/dev/null && mv \"\$3.part\" \"\$3\" " +
        "|| { rm -f \"\$3.part\"; echo \"\$1: download or checksum check failed\" >&2; return 1; }; }; "

    private const val PIPX_ENV = "PIPX_HOME=/opt/pipx PIPX_BIN_DIR=/usr/local/bin"

    private fun ghRecipe(repo: String, asset: String, bin: String, dest: String = bin) =
        Recipe(body = GH_FETCH + "gh_fetch ${q(repo)} ${q(asset)} ${q(bin)} ${q(dest)}")

    private fun wrapper(name: String, line: String) =
        "mkdir -p /usr/local/bin && printf '#!/bin/sh\\n%s\\n' ${q(line)} > /usr/local/bin/$name && chmod 0755 /usr/local/bin/$name"

    /** Tools no distro repo carries for some chroot (mostly Alpine), keyed by `recipe:<name>`. */
    val RECIPES: Map<String, Recipe> = mapOf(
        "nuclei" to ghRecipe("projectdiscovery/nuclei", "_linux_arm64\\.zip$", "nuclei"),
        "subfinder" to ghRecipe("projectdiscovery/subfinder", "_linux_arm64\\.zip$", "subfinder"),
        "httpx" to ghRecipe("projectdiscovery/httpx", "_linux_arm64\\.zip$", "httpx", "httpx-toolkit"),
        "gitleaks" to ghRecipe("gitleaks/gitleaks", "_linux_arm64\\.tar\\.gz$", "gitleaks"),
        "trivy" to ghRecipe("aquasecurity/trivy", "_Linux-ARM64\\.tar\\.gz$", "trivy"),
        "amass" to ghRecipe("owasp-amass/amass", "^amass_linux_arm64\\.tar\\.gz$", "amass"),
        "phoneinfoga" to ghRecipe("sundowndev/phoneinfoga", "_Linux_arm64\\.tar\\.gz$", "phoneinfoga"),
        "gau" to ghRecipe("lc/gau", "_linux_arm64\\.tar\\.gz$", "gau"),
        "apktool" to Recipe("openjdk17-jre", PIN_FETCH +
            "pin_fetch https://github.com/iBotPeaches/Apktool/releases/download/v3.0.3/apktool_3.0.3.jar " +
            "dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423 /usr/local/lib/apktool/apktool.jar && " +
            wrapper("apktool", "exec java -jar /usr/local/lib/apktool/apktool.jar \"\$@\"")),
        "jadx" to Recipe("openjdk17-jre", PIN_FETCH +
            "pin_fetch https://github.com/skylot/jadx/releases/download/v1.5.7/jadx-1.5.7.zip " +
            "1755e4242ade71a077438723689f404079592ec7764a3a0572f98fef94ebcbf3 /tmp/jadx-1.5.7.zip && " +
            "rm -rf /usr/local/lib/jadx && unzip -q /tmp/jadx-1.5.7.zip -d /usr/local/lib/jadx && rm -f /tmp/jadx-1.5.7.zip && " +
            "chmod 0755 /usr/local/lib/jadx/bin/* && mkdir -p /usr/local/bin && " +
            "ln -sf /usr/local/lib/jadx/bin/jadx /usr/local/bin/jadx && ln -sf /usr/local/lib/jadx/bin/jadx-gui /usr/local/bin/jadx-gui"),
        // Lynis looks for its include/ and db/ under /usr/local/lynis, so it runs from the checkout.
        "lynis" to Recipe("git", "rm -rf /usr/local/lynis && git clone -q --depth 1 https://github.com/CISOfy/lynis /usr/local/lynis && " +
            wrapper("lynis", "cd /usr/local/lynis && exec ./lynis \"\$@\"")),
        "whatweb" to Recipe("git ruby", "rm -rf /usr/local/whatweb && git clone -q --depth 1 https://github.com/urbanadventurer/WhatWeb /usr/local/whatweb && " +
            "gem install --no-document addressable && " + wrapper("whatweb", "exec ruby /usr/local/whatweb/whatweb \"\$@\"")),
        // mat2 needs the distro's GObject/Poppler/GdkPixbuf bindings, which pip cannot build.
        "mat2" to Recipe("pipx py3-gobject3 poppler-glib gdk-pixbuf librsvg py3-cairo py3-mutagen",
            "$PIPX_ENV pipx install --system-site-packages -- mat2"),
        "theharvester" to Recipe("git pipx build-base python3-dev libffi-dev libxml2-dev libxslt-dev",
            "$PIPX_ENV pipx install -- 'git+https://github.com/laramies/theHarvester'"),
        // binwalk v3 is Rust and ships no arm64 binary: built from crates.io (slow on a phone).
        "binwalk" to Recipe("cargo build-base fontconfig-dev freetype-dev xz-dev bzip2-dev zlib-dev",
            "cargo install --locked --root /usr/local binwalk && rm -rf \"\${CARGO_HOME:-\$HOME/.cargo}/registry\""),
        // Shelly (BlackArch package manager GUI) is in the AUR only, with x86_64 binaries. Its
        // PKGBUILD supports aarch64 but needs Zig >= 0.17.1, newer than Arch ARM's, so the official
        // Zig build is fetched (pinned) and makepkg runs as an unprivileged user (it refuses root).
        // The AUR commit is pinned; the PKGBUILD checks its own sources by sha256.
        // Zig picks the host CPU model from MIDR_EL1 (Cortex-A720/A520 here), whose feature set
        // includes SVE/SME, but this kernel has SVE off: every `zig build` helper it compiles for
        // the host dies with SIGILL (addvl). The one `mrs xN, MIDR_EL1` in the zig binary is
        // turned into `mov xN, xzr`, so Zig sees an unknown CPU and uses the kernel's ID registers
        // (correct features, no SVE). Only this build-only copy of Zig is patched; Shelly itself
        // is built with -Dcpu=baseline.
        "shelly" to Recipe(pacman = "base-devel git pkgconf gtk4 glib2 libarchive sqlite gnupg gettext flatpak " +
            "go-md2man polkit dconf dbus hicolor-icon-theme sudo zstd xz python", body = PIN_FETCH +
            "pin_fetch https://ziglang.org/download/0.17.1/zig-aarch64-linux-0.17.1.tar.xz " +
            "a1546d5646eb184437918d6635ca6b762a0e889eac09cef720ee7a1ed3fe7795 /tmp/zig-0.17.1.tar.xz && " +
            "rm -rf /opt/zig-0.17.1 && mkdir -p /opt/zig-0.17.1 && " +
            "tar -xJf /tmp/zig-0.17.1.tar.xz -C /opt/zig-0.17.1 --strip-components=1 && rm -f /tmp/zig-0.17.1.tar.xz && " +
            "python3 -I -c \"import re,sys;p=sys.argv[1];b=bytearray(open(p,'rb').read());" +
            "h=[m.start() for m in re.finditer(rb'[\\x00-\\x1f]\\x00\\x38\\xd5',b) if m.start()%4==0];" +
            "[b.__setitem__(slice(i,i+4),(0xAA1F03E0|b[i]).to_bytes(4,'little')) for i in h];" +
            "open(p,'wb').write(b);print('zig: patched',len(h),'MIDR read(s)')\" /opt/zig-0.17.1/zig && " +
            "{ id ryubuild >/dev/null 2>&1 || useradd -m -s /bin/bash ryubuild; } && " +
            "rm -rf /tmp/shelly-aur && git clone -q https://aur.archlinux.org/shelly.git /tmp/shelly-aur && " +
            "git -C /tmp/shelly-aur checkout -q ce1e4c509d2d03d58f3f5071364c98104cb9d7e2 && chown -R ryubuild /tmp/shelly-aur && " +
            "su ryubuild -s /bin/bash -c 'cd /tmp/shelly-aur && PATH=/opt/zig-0.17.1:\$PATH makepkg -d --nocheck --noconfirm' && " +
            "pacman -U --noconfirm /tmp/shelly-aur/shelly-[0-9]*.pkg.tar.* && rm -rf /tmp/shelly-aur && echo 'Shelly installed: shelly-ui'"),
        // GNOME Software + apk plugin (Alpine's package manager GUI). apk-polkit-rs is a D-Bus
        // system service, and a chroot has no system bus until one is started.
        "gnome-software" to Recipe("gnome-software gnome-software-plugin-apk apk-polkit-rs polkit dbus",
            wrapper("ryu-software", "[ -S /run/dbus/system_bus_socket ] || { mkdir -p /run/dbus; " +
                "dbus-daemon --system --fork; }; exec gnome-software \"\$@\"")),
    )

    /**
     * Executables a distro installs under another name or off PATH, linked into /usr/local/bin
     * under the name RyuHeart runs. An entry is a command name or an absolute path glob (newest last).
     */
    private val ALIASES = mapOf(
        "httpx-toolkit" to listOf("httpx-pd"),
        "theHarvester" to listOf("theharvester"),
        "nikto" to listOf("nikto.pl"),
        "aapt" to listOf("/opt/android-sdk/build-tools/*/aapt"),
    )

    /** Shell that links [exe] to its distro name if only that is installed; always succeeds. "" if [exe] has none. */
    fun linkAlias(exe: String): String {
        val alts = ALIASES[exe] ?: return ""
        return "{ command -v ${q(exe)} >/dev/null 2>&1 || for a in ${alts.joinToString(" ") { q(it) }}; do " +
            "case \"\$a\" in /*) p=\$(ls -d \$a 2>/dev/null | tail -n 1) ;; *) p=\$(command -v \"\$a\" 2>/dev/null) ;; esac; " +
            "[ -n \"\$p\" ] && [ -x \"\$p\" ] && { mkdir -p /usr/local/bin; ln -sf \"\$p\" /usr/local/bin/${q(exe)}; break; }; done; true; }"
    }

    /**
     * Install command for a tool's package spec: plain distro package names, `pipx:<name>` for
     * Python tools no distro packages (installed into /usr/local/bin, which is on the chroot PATH),
     * `recipe:<name>` for one of [RECIPES], or "" when the tool is not available for this distro.
     */
    fun installSpec(c: Chroot, spec: String, exe: String): String {
        val s = spec.trim()
        if (s.isEmpty())
            return "echo ${q("$exe is not packaged for ${c.label}. Use a chroot that has it (see Linux > Environments).")}; exit 127"
        if (s.startsWith("pipx:")) {
            val name = s.removePrefix("pipx:")
            if (!validToken(name)) return INVALID_PKG_CMD
            return "{ command -v pipx >/dev/null || ${install(c, pipxPkg(c))}; } && " +
                "$PIPX_ENV pipx install -- ${q(name)}"
        }
        if (s.startsWith("recipe:")) {
            val r = RECIPES[s.removePrefix("recipe:")] ?: return INVALID_PKG_CMD
            return "${install(c, r.deps(c))} && ( ${r.body} )"
        }
        val alias = linkAlias(exe)
        return install(c, s) + if (alias.isEmpty()) "" else " && $alias"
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

    /** "Everything" bundle: install the chroot's full tool set noninteractively with fallbacks. */
    fun everything(c: Chroot): String = when (c) {
        Chroot.KALI -> """
            export DEBIAN_FRONTEND=noninteractive
            APT_OPTS="-y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
            apt-get update
            if ! apt-get ${'$'}APT_OPTS install -- kali-linux-everything; then
                echo "[everything] kali-linux-everything had broken deps; installing kali-linux-default, kali-linux-large, and each kali-tools-* individually..."
                for mp in kali-linux-default kali-linux-large ${'$'}(apt-cache pkgnames kali-tools- 2>/dev/null | sort -u); do
                    echo "== installing ${'$'}mp =="
                    apt-get ${'$'}APT_OPTS install -- "${'$'}mp" || echo "!! skipped ${'$'}mp"
                    apt-get clean
                done
            fi
            apt-get clean
        """.trimIndent() + "\n" + Basics.installScript(Chroot.KALI)
        Chroot.PARROT -> """
            export DEBIAN_FRONTEND=noninteractive
            APT_OPTS="-y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
            apt-get update
            if ! apt-get ${'$'}APT_OPTS install -- parrot-tools-full parrot-meta-privacy parrot-meta-crypto; then
                echo "[everything] combined Parrot install had broken deps; installing each parrot-tools-* plus privacy/crypto metas individually..."
                for mp in ${'$'}(apt-cache pkgnames parrot-tools- 2>/dev/null | grep -vx parrot-tools-full | sort -u) parrot-meta-privacy parrot-meta-crypto; do
                    echo "== installing ${'$'}mp =="
                    apt-get ${'$'}APT_OPTS install -- "${'$'}mp" || echo "!! skipped ${'$'}mp"
                    apt-get clean
                done
            fi
            apt-get clean
        """.trimIndent() + "\n" + Basics.installScript(Chroot.PARROT)
        Chroot.BLACKARCH -> """
            yes "" | pacman -Syu --noconfirm || echo "[everything] warning: base pacman -Syu reported errors; continuing..."
            if command -v ba-resolve >/dev/null 2>&1; then
                ba-resolve blackarch && ba-install
            else
                yes "" | pacman -S --needed --noconfirm -- blackarch
            fi
        """.trimIndent() + "\n" + Basics.installScript(Chroot.BLACKARCH)
        Chroot.ALPINE -> {
            val all = ChrootTools.ALPINE_BUNDLES.values.joinToString(" ").split(' ').filter { it.isNotBlank() }.distinct().joinToString(" ")
            """
                apk update && apk upgrade
                if ! apk add -- $all; then
                    echo "[everything] bulk apk add failed; retrying packages individually..."
                    for p in $all; do
                        apk add -- "${'$'}p" || echo "!! skipped ${'$'}p"
                    done
                fi
            """.trimIndent() + "\n" + Basics.installScript(Chroot.ALPINE) +
                "\nPIPX_HOME=/opt/pipx PIPX_BIN_DIR=/usr/local/bin pipx install -- sqlmap || echo '!! pipx sqlmap failed'"
        }
    }

    /**
     * Configure the [blackarch] repository without executing an unverified remote strap.sh,
     * following strap.sh's own verification: downloads blackarch-keyring + detached .sig over
     * HTTPS-only, verifies the signature in a throwaway GnuPG home, accepts it only if the
     * primary-key fingerprint (VALIDSIG) is one of [BLACKARCH_KEYRING_SIGNERS], populates the
     * new keys before pacman -U (which checks the same .sig), and writes an HTTPS-only
     * blackarch-mirrorlist.
     */
    fun setupBlackArchRepoScript(): String = """
(
set -e
BA_SIGNERS='${BLACKARCH_KEYRING_SIGNERS.joinToString(" ")}'
WORK=${'$'}(mktemp -d)
# Stop the throwaway home's dirmngr/gpg-agent too, or they keep the chroot busy at umount.
trap 'GNUPGHOME="${'$'}WORK/gnupg" gpgconf --kill all >/dev/null 2>&1; rm -rf "${'$'}WORK"' EXIT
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
export GNUPGHOME="${'$'}WORK/gnupg"
mkdir -m 700 "${'$'}GNUPGHOME"
for fpr in ${'$'}BA_SIGNERS; do
    for ks in hkps://keyserver.ubuntu.com hkps://pgp.mit.edu hkps://keys.openpgp.org; do
        gpg --batch --keyserver "${'$'}ks" --recv-keys "${'$'}fpr" >/dev/null 2>&1 && break
    done
done
STATUS=${'$'}(gpg --batch --status-fd 1 --verify "${'$'}KEYRING_PKG.sig" "${'$'}KEYRING_PKG" 2>/dev/null || true)
gpgconf --kill all >/dev/null 2>&1 || true
unset GNUPGHOME
# Last field of VALIDSIG is the primary key fingerprint (also right for subkey signatures).
SIGNER=${'$'}(printf '%s\n' "${'$'}STATUS" | awk '${'$'}2 == "VALIDSIG" { print ${'$'}NF; exit }')
if [ -z "${'$'}SIGNER" ]; then
    case "${'$'}STATUS" in
        *NO_PUBKEY*)
            KEYID=${'$'}(printf '%s\n' "${'$'}STATUS" | awk '${'$'}2 == "NO_PUBKEY" { print ${'$'}3; exit }')
            echo "ERROR: blackarch-keyring is signed by key ${'$'}KEYID: not one of the BlackArch signers RyuHeart trusts (see KEYRING_SIGNERS in https://blackarch.org/strap.sh), or no keyserver was reachable." ;;
        *) echo 'ERROR: Invalid blackarch-keyring signature.' ;;
    esac
    exit 1
fi
case " ${'$'}BA_SIGNERS " in
    *" ${'$'}SIGNER "*) echo "[blackarch] Keyring signed by trusted BlackArch key ${'$'}SIGNER" ;;
    *) echo "ERROR: blackarch-keyring signed by untrusted key ${'$'}SIGNER"; exit 1 ;;
esac
# pacman -U verifies the .sig next to the package with pacman's own keyring, so the signer
# must be populated first (same order as strap.sh).
mkdir pkg
bsdtar -xf "${'$'}KEYRING_PKG" -C pkg usr/share/pacman/keyrings
cp pkg/usr/share/pacman/keyrings/* /usr/share/pacman/keyrings/
pacman-key --populate blackarch
pacman -U --noconfirm --overwrite '/usr/share/pacman/keyrings/blackarch*' "${'$'}KEYRING_PKG"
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
