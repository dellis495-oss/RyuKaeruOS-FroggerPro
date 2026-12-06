// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Rootless userspace Linux runtime backed by bundled arm64 libproot.so + libkaeru_xz.so
// extracted into applicationInfo.nativeLibraryDir (executable on Android 10–17 with zero
// root and zero Shizuku required). Powers Alpine, Kali Minimal, and BlackArch right inside
// the app's embedded Termux PTY terminal on any unrooted arm64 Android device.
package org.froggerpro.ryuheart

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.froggerpro.ryuheart.Root.q
import java.io.File
import java.net.Inet4Address
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object ProotRuntime {
    fun rootfsDir(ctx: Context, c: Chroot): File = File(File(ctx.filesDir, "proot"), c.id)

    fun tmpDir(ctx: Context): File = File(ctx.cacheDir, "proot-tmp").apply { mkdirs() }

    /** App-private directory always bound at /mnt/shared inside every rootless PRoot (for pulled APKs, outputs). */
    fun sharedDir(ctx: Context): File = File(ctx.filesDir, "shared").apply { mkdirs() }

    private fun libDir(ctx: Context): String = ctx.applicationInfo.nativeLibraryDir

    fun hasBinary(ctx: Context): Boolean = File(libDir(ctx), "libkaeru_proot.so").canExecute()

    fun isInstalled(ctx: Context, c: Chroot): Boolean {
        val d = rootfsDir(ctx, c)
        return when (c) {
            Chroot.ALPINE -> File(d, "sbin/apk").exists() || File(d, "bin/busybox").exists()
            Chroot.BLACKARCH -> File(d, "usr/bin/pacman").exists()
            Chroot.KALI -> File(d, "usr/bin/apt").exists() || File(d, "usr/bin/dpkg").exists()
            Chroot.PARROT -> File(d, "usr/bin/apt").exists()
        }
    }

    /**
     * Read Android's active network DNS servers (VPN like ProtonVPN/Mullvad/WireGuard, Wi-Fi,
     * or cellular) via ConnectivityManager (zero root required), with public fallbacks.
     */
    fun activeDnsConf(ctx: Context): String {
        val servers = LinkedHashSet<String>()
        runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val lp = cm?.getLinkProperties(cm.activeNetwork)
            val dns = lp?.dnsServers.orEmpty()
            // Prefer IPv4 first (musl & glibc handle IPv4 fastest in PRoot), then IPv6.
            dns.filterIsInstance<Inet4Address>().forEach { it.hostAddress?.let(servers::add) }
            dns.filterNot { it is Inet4Address }.forEach { addr ->
                addr.hostAddress?.substringBefore('%')?.let(servers::add)
            }
        }
        if (servers.isEmpty()) {
            servers.add("1.1.1.1")
            servers.add("9.9.9.9")
        }
        return servers.joinToString("\n") { "nameserver $it" } + "\n"
    }

    /** Ensure live DNS (VPN/Wi-Fi aware), hosts, nsswitch, and PRoot package-manager config exist. */
    private fun prepareRootfs(ctx: Context, c: Chroot) {
        val d = rootfsDir(ctx, c)
        val etc = File(d, "etc").apply { mkdirs() }
        // Arch/Kali ship /etc/resolv.conf as a dangling symlink to /run/systemd/resolve/stub-resolv.conf.
        // Delete any symlink first so writing never fails silently, and refresh active VPN/Wi-Fi DNS every run!
        val resolv = File(etc, "resolv.conf")
        runCatching {
            Files.deleteIfExists(resolv.toPath())
            resolv.writeText(activeDnsConf(ctx))
        }
        val hosts = File(etc, "hosts")
        if (!hosts.exists() || hosts.length() == 0L) {
            runCatching {
                Files.deleteIfExists(hosts.toPath())
                hosts.writeText("127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
            }
        }
        // Ensure glibc resolves via files + dns (without hanging on missing systemd-resolved).
        if (!c.usesApk) {
            val nss = File(etc, "nsswitch.conf")
            if (nss.exists()) {
                runCatching {
                    val cur = nss.readText()
                    if ("resolve" in cur && "hosts:" in cur) {
                        val fixed = cur.lines().joinToString("\n") { line ->
                            if (line.trimStart().startsWith("hosts:")) "hosts: files dns" else line
                        } + "\n"
                        nss.writeText(fixed)
                    }
                }
            }
        }
        if (c.usesApt) {
            val aptConfDir = File(etc, "apt/apt.conf.d").apply { mkdirs() }
            val prootConf = File(aptConfDir, "99kaeru-proot")
            if (!prootConf.exists()) {
                runCatching { prootConf.writeText("APT::Sandbox::User \"root\";\n") }
            }
        }
        if (c == Chroot.BLACKARCH) {
            // Pacman 7+ Landlock/DownloadUser sandbox fails under userspace PRoot.
            val pacConf = File(etc, "pacman.conf")
            if (pacConf.exists()) {
                runCatching {
                    var txt = pacConf.readText()
                    var changed = false
                    if (!Regex("(?m)^DisableSandbox\\b").containsMatchIn(txt)) {
                        txt = if ("#DisableSandbox" in txt) {
                            txt.replace("#DisableSandbox", "DisableSandbox")
                        } else {
                            txt.replace("[options]", "[options]\nDisableSandbox")
                        }
                        changed = true
                    }
                    if (Regex("(?m)^DownloadUser\\b").containsMatchIn(txt)) {
                        txt = txt.replace(Regex("(?m)^DownloadUser\\b"), "#DownloadUser")
                        changed = true
                    }
                    if (changed) pacConf.writeText(txt)
                }
            }
            val mirrorlist = File(etc, "pacman.d/mirrorlist")
            if (mirrorlist.exists()) {
                runCatching {
                    val cur = mirrorlist.readText()
                    if ("fl.us.mirror.archlinuxarm.org" !in cur) {
                        mirrorlist.writeText(
                            "Server = https://fl.us.mirror.archlinuxarm.org/\$arch/\$repo\n" +
                                "Server = https://ca.us.mirror.archlinuxarm.org/\$arch/\$repo\n" +
                                cur,
                        )
                    }
                }
            }
        }
        File(d, "tmp").mkdirs()
        File(d, "root").mkdirs()
        File(d, "mnt/shared").mkdirs()
        File(d, "mnt/sdcard").mkdirs()
    }

    /** Build a /system/bin/sh command string that executes [inner] (or login shell) inside PRoot. */
    fun enterCmd(ctx: Context, c: Chroot, inner: String? = null, keepShellOpen: Boolean = false): String {
        prepareRootfs(ctx, c)
        val libs = libDir(ctx)
        val proot = "$libs/libkaeru_proot.so"
        val loader = "$libs/libkaeru_loader.so"
        val tmp = tmpDir(ctx).absolutePath
        val shared = sharedDir(ctx).absolutePath
        val sdcard = File("/storage/emulated/0")
        val rootfs = rootfsDir(ctx, c).absolutePath

        val shellBin = if (c.usesApk) "/bin/sh" else "/bin/bash"
        val execPart = when {
            inner.isNullOrBlank() ->
                if (c.usesApk) "/bin/sh -lc 'if [ -x /bin/bash ]; then exec /bin/bash -l; else exec /bin/sh -l; fi'"
                else "/bin/bash -l"
            keepShellOpen -> {
                val stay = if (c.usesApk) "if [ -x /bin/bash ]; then exec /bin/bash -l; else exec /bin/sh -l; fi" else "exec /bin/bash -l"
                "$shellBin -lc " + q("$inner\nrc=\$?; echo; echo \"[exit \$rc] PRoot shell continues below.\"; $stay")
            }
            else -> "$shellBin -lc " + q(inner)
        }

        // IMPORTANT: Android 11+ nativeLibraryDir contains "==" (/data/app/~~...==/...), which
        // toybox /system/bin/env treats as a VAR=VAL assignment instead of an executable path.
        // Hand off via `/system/bin/sh -c 'exec "$@"' _` so proot's path is never parsed by env!
        return buildString {
            append("unset LD_PRELOAD; ")
            append("exec /system/bin/env -i ")
            append("HOME=/root USER=root TERM=xterm-256color LANG=C.UTF-8 ")
            append("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin ")
            append("LD_LIBRARY_PATH=").append(q(libs)).append(' ')
            append("PROOT_TMP_DIR=").append(q(tmp)).append(' ')
            append("PROOT_LOADER=").append(q(loader)).append(' ')
            append("PROOT_NO_SECCOMP=1 ")
            append("/system/bin/sh -c 'exec \"\$@\"' _ ")
            append(q(proot)).append(" -0 --link2symlink ")
            append("-r ").append(q(rootfs)).append(' ')
            append("-b /dev -b /proc -b /sys ")
            append("-b ").append(q("$tmp:/dev/shm")).append(' ')
            append("-b ").append(q("$shared:/mnt/shared")).append(' ')
            if (sdcard.exists()) append("-b ").append(q("${sdcard.absolutePath}:/mnt/sdcard")).append(' ')
            append("-w /root ")
            append(execPart)
        }
    }

    /** Run a non-interactive local shell command (no su) with timeout. */
    suspend fun runLocal(cmd: String, timeoutSec: Long = 300): Root.Result = withContext(Dispatchers.IO) {
        try {
            val p = ProcessBuilder("/system/bin/sh", "-c", cmd).start()
            p.outputStream.close()
            coroutineScope {
                val out = async { p.inputStream.bufferedReader().readText() }
                val err = async { p.errorStream.bufferedReader().readText() }
                if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    Root.Result(124, out.await(), err.await() + "\n(timed out)")
                } else {
                    Root.Result(p.exitValue(), out.await(), err.await())
                }
            }
        } catch (e: Exception) {
            Root.Result(127, "", e.message ?: e.toString())
        }
    }

    suspend fun runInProot(ctx: Context, c: Chroot, inner: String, timeoutSec: Long = 300): Root.Result =
        runLocal(enterCmd(ctx, c, inner, keepShellOpen = false), timeoutSec)

    suspend fun status(ctx: Context, c: Chroot): ChrootStatus = withContext(Dispatchers.IO) {
        val dir = rootfsDir(ctx, c)
        if (!isInstalled(ctx, c)) {
            return@withContext ChrootStatus(
                exists = false,
                imagePath = dir.absolutePath,
                mountPoint = dir.absolutePath,
                mounted = false,
            )
        }
        val duRes = runLocal("du -sk ${q(dir.absolutePath)} 2>/dev/null | cut -f1", 30)
        val diskBytes = (duRes.out.trim().toLongOrNull() ?: 0L) * 1024L
        val pkgCmd = when {
            c.usesPacman -> "pacman -Qq 2>/dev/null | wc -l"
            c.usesApk -> "apk info 2>/dev/null | wc -l"
            else -> "dpkg-query -W -f=. 2>/dev/null | wc -c"
        }
        val pkgRes = if (hasBinary(ctx)) runInProot(ctx, c, pkgCmd, 45) else Root.Result(1, "", "")
        val pkgs = pkgRes.out.trim().lines().lastOrNull()?.toIntOrNull() ?: -1
        ChrootStatus(
            exists = true,
            imagePath = dir.absolutePath,
            mountPoint = "PRoot (rootless)",
            imageBytes = diskBytes,
            diskBytes = diskBytes,
            mounted = true,
            binds = 3,
            fsUsedBytes = diskBytes,
            fsFreeBytes = dir.usableSpace,
            packages = pkgs,
        )
    }

    suspend fun delete(ctx: Context, c: Chroot): Boolean = withContext(Dispatchers.IO) {
        val d = rootfsDir(ctx, c)
        runLocal("chmod -R u+rwx ${q(d.absolutePath)} 2>/dev/null; rm -rf ${q(d.absolutePath)}", 120).ok
    }

    /**
     * Download & verify minimal Alpine (4 MB), Kali Minimal (120 MB), or BlackArch (790 MB)
     * rootfs into app storage, then return a local terminal command that extracts it (using
     * bundled libkaeru_xz.so for .tar.xz!) and opens an interactive PRoot shell.
     */
    suspend fun bootstrapAndPrepareCmd(
        ctx: Context,
        c: Chroot,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!hasBinary(ctx)) {
                return@withContext Result.failure(IllegalStateException("Bundled libkaeru_proot.so not found in ${libDir(ctx)}"))
            }
            val stageDir = File(ctx.cacheDir, "proot-dl").apply { mkdirs() }
            val libs = libDir(ctx)
            val xzBin = "$libs/libkaeru_xz.so"
            val dstDir = rootfsDir(ctx, c)
            val prootParent = dstDir.parentFile!!.apply { mkdirs() }

            val tarFile: File
            val extractCmd: String
            val postInit: String

            when (c) {
                Chroot.PARROT -> {
                    val ociDir = File(stageDir, "parrot-oci")
                    tarFile = ociDir
                    val layers = OciPull.pullLayers(
                        OciPull.PARROT_REPO, OciPull.PARROT_MANIFEST_DIGEST, ociDir,
                        "Downloading Parrot core (rootless)", onProgress,
                    )
                    val helper = File(File(ctx.filesDir, "scripts").apply { mkdirs() }, "oci-apply-layers.sh")
                    ctx.assets.open("scripts/oci-apply-layers.sh").use { inp ->
                        helper.outputStream().use { inp.copyTo(it) }
                    }
                    extractCmd = parrotExtractCmd(helper.absolutePath, ociDir, layers, dstDir)
                    postInit = aptPostInit(Chroot.PARROT, "Rootless Parrot PRoot ready!")
                }
                Chroot.ALPINE -> {
                    val fname = "alpine-minirootfs-${StandaloneBootstrap.ALPINE_VER}-aarch64.tar.gz"
                    tarFile = File(stageDir, fname)
                    val shaFile = File(stageDir, "$fname.sha256")
                    onProgress("Downloading Alpine ${StandaloneBootstrap.ALPINE_VER} SHA-256…")
                    StandaloneBootstrap.downloadPublic("${StandaloneBootstrap.ALPINE_URL}.sha256", shaFile)
                    val want = shaFile.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Invalid SHA-256"))
                    shaFile.delete()
                    StandaloneBootstrap.downloadPublic(StandaloneBootstrap.ALPINE_URL, tarFile) { got, tot ->
                        onProgress(StandaloneBootstrap.formatProgress("Downloading Alpine (rootless)", got, tot))
                    }
                    onProgress("Verifying SHA-256…")
                    val gotSha = digest(tarFile, "SHA-256")
                    if (gotSha != want) {
                        tarFile.delete()
                        return@withContext Result.failure(IllegalStateException("SHA-256 mismatch"))
                    }
                    extractCmd =
                        "rm -rf ${q(dstDir.absolutePath)} && mkdir -p ${q(dstDir.absolutePath)} && " +
                            "echo '[rootless] Extracting Alpine rootfs…' && " +
                            "tar -xzf ${q(tarFile.absolutePath)} -C ${q(dstDir.absolutePath)} 2>/dev/null; " +
                            "rm -f ${q(tarFile.absolutePath)} && " +
                            "[ -x ${q(File(dstDir, "sbin/apk").absolutePath)} ]"
                    postInit =
                        "apk update && apk add bash curl git openssh-client python3 nmap tmux jq socat bind-tools ca-certificates && " +
                            "{\n" + Basics.installScript(Chroot.ALPINE) + "\n} && " +
                            "echo && echo 'Rootless Alpine PRoot ready!' && exec /bin/bash -l"
                }

                Chroot.KALI -> {
                    tarFile = File(stageDir, StandaloneBootstrap.KALI_MINIMAL_NAME)
                    val sumsFile = File(stageDir, "kali-SHA256SUMS")
                    onProgress("Downloading Kali NetHunter SHA256SUMS…")
                    StandaloneBootstrap.downloadPublic(StandaloneBootstrap.KALI_SHA256_URL, sumsFile)
                    val want = sumsFile.readLines().map { it.trim() }
                        .firstOrNull { it.endsWith(" ${StandaloneBootstrap.KALI_MINIMAL_NAME}") || it.endsWith("*${StandaloneBootstrap.KALI_MINIMAL_NAME}") }
                        ?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Kali SHA256SUMS entry not found"))
                    sumsFile.delete()
                    StandaloneBootstrap.downloadPublic(StandaloneBootstrap.KALI_MINIMAL_URL, tarFile) { got, tot ->
                        onProgress(StandaloneBootstrap.formatProgress("Downloading Kali Minimal (rootless)", got, tot))
                    }
                    onProgress("Verifying SHA-256 (~120 MB)…")
                    val gotSha = digest(tarFile, "SHA-256")
                    if (gotSha != want) {
                        tarFile.delete()
                        return@withContext Result.failure(IllegalStateException("SHA-256 mismatch"))
                    }
                    // Official NetHunter tarball has top-level kali-arm64/; rename it to filesDir/proot/kali.
                    val unpacked = File(prootParent, "kali-arm64").absolutePath
                    extractCmd =
                        "rm -rf ${q(dstDir.absolutePath)} ${q(unpacked)} && mkdir -p ${q(prootParent.absolutePath)} && " +
                            "echo '[rootless] Decompressing Kali Minimal .tar.xz with bundled xz (takes ~1-2 min)…' && " +
                            "LD_LIBRARY_PATH=${q(libs)} ${q(xzBin)} -dc ${q(tarFile.absolutePath)} | " +
                            "tar -xf - -C ${q(prootParent.absolutePath)} 2>/dev/null; " +
                            "if [ -d ${q(unpacked)} ]; then mv ${q(unpacked)} ${q(dstDir.absolutePath)}; fi && " +
                            "rm -f ${q(tarFile.absolutePath)} && " +
                            "[ -x ${q(File(dstDir, "usr/bin/apt").absolutePath)} ]"
                    postInit = aptPostInit(Chroot.KALI, "Rootless Kali Minimal PRoot ready!")
                }

                Chroot.BLACKARCH -> {
                    tarFile = File(stageDir, StandaloneBootstrap.ARCH_TARBALL_NAME)
                    val md5File = File(stageDir, "${StandaloneBootstrap.ARCH_TARBALL_NAME}.md5")
                    onProgress("Downloading Arch Linux ARM MD5…")
                    val baseUrl = try {
                        StandaloneBootstrap.downloadPublic("${StandaloneBootstrap.ARCH_URL_HTTPS}.md5", md5File)
                        StandaloneBootstrap.ARCH_URL_HTTPS
                    } catch (_: Throwable) {
                        StandaloneBootstrap.downloadPublic("${StandaloneBootstrap.ARCH_URL_FALLBACK}.md5", md5File)
                        StandaloneBootstrap.ARCH_URL_FALLBACK
                    }
                    val want = md5File.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                        ?: return@withContext Result.failure(IllegalStateException("Invalid MD5"))
                    md5File.delete()
                    StandaloneBootstrap.downloadPublic(baseUrl, tarFile) { got, tot ->
                        onProgress(StandaloneBootstrap.formatProgress("Downloading Arch ARM base (rootless)", got, tot))
                    }
                    onProgress("Verifying MD5 (~790 MB)…")
                    val gotMd5 = digest(tarFile, "MD5")
                    if (gotMd5 != want) {
                        tarFile.delete()
                        return@withContext Result.failure(IllegalStateException("MD5 mismatch"))
                    }
                    val pacConf = File(dstDir, "etc/pacman.conf").absolutePath
                    extractCmd =
                        "rm -rf ${q(dstDir.absolutePath)} && mkdir -p ${q(dstDir.absolutePath)} && " +
                            "echo '[rootless] Extracting Arch Linux ARM rootfs (takes ~2-3 min)…' && " +
                            "tar -xzf ${q(tarFile.absolutePath)} -C ${q(dstDir.absolutePath)} 2>/dev/null; " +
                            "rm -f ${q(tarFile.absolutePath)} && " +
                            "sed -i 's/^#DisableSandbox/DisableSandbox/; s/^#ParallelDownloads.*/ParallelDownloads = 5/' ${q(pacConf)} 2>/dev/null || true && " +
                            "[ -x ${q(File(dstDir, "usr/bin/pacman").absolutePath)} ]"
                    postInit =
                        "pacman-key --init && pacman-key --populate archlinuxarm && " +
                            "pacman -Syu --noconfirm curl && " +
                            Pkg.setupBlackArchRepoScript() + " && " +
                            "pacman -Sy --noconfirm && " +
                            "{\n" + Basics.installScript(Chroot.BLACKARCH) + "\n} && " +
                            "echo && echo 'Rootless BlackArch PRoot ready!' && exec /bin/bash -l"
                }
            }

            val dnsText = activeDnsConf(ctx)
            val resolvPath = File(dstDir, "etc/resolv.conf").absolutePath
            val hostsPath = File(dstDir, "etc/hosts").absolutePath
            val nssPath = File(dstDir, "etc/nsswitch.conf").absolutePath
            val resolvCmd =
                "mkdir -p ${q(File(dstDir, "etc").absolutePath)} ${q(File(dstDir, "tmp").absolutePath)} ${q(File(dstDir, "root").absolutePath)} && " +
                    "rm -f ${q(resolvPath)} && printf '%s' ${q(dnsText)} > ${q(resolvPath)} && " +
                    "[ -s ${q(hostsPath)} ] || printf '127.0.0.1 localhost\\n::1 localhost\\n' > ${q(hostsPath)}; " +
                    "if [ -f ${q(nssPath)} ]; then sed -i 's/^hosts:.*/hosts: files dns/' ${q(nssPath)} 2>/dev/null || true; fi"
            val enter = enterCmd(ctx, c, postInit, keepShellOpen = true)
            Result.success("$extractCmd && $resolvCmd && $enter")
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** First-boot script for an apt rootfs under PRoot (Kali, Parrot): apt sandbox off, base tools, then a shell. */
    private fun aptPostInit(c: Chroot, readyText: String): String =
        "mkdir -p /etc/apt/apt.conf.d && printf 'APT::Sandbox::User \"root\";\\n' > /etc/apt/apt.conf.d/99kaeru-proot; " +
            "export DEBIAN_FRONTEND=noninteractive; apt-get -o APT::Sandbox::User=root update && " +
            "apt-get -o APT::Sandbox::User=root install -y --no-install-recommends curl git nmap netcat-openbsd python3 ca-certificates && " +
            "{\n" + Basics.installScript(c) + "\n} && " +
            "echo && echo ${q(readyText)} && exec /bin/bash -l"

    /**
     * Apply the verified Parrot layers into <dst>.partial with the bundled OCI helper, always
     * drop the downloaded layers, and rename to <dst> only once apt is present: a failed run
     * never leaves a half-built rootfs that isInstalled() would accept.
     */
    fun parrotExtractCmd(helper: String, ociDir: File, layerFiles: List<File>, dstDir: File): String {
        val dst = dstDir.absolutePath
        val partial = "$dst.partial"
        val layerArgs = layerFiles.joinToString(" ") { q(it.absolutePath) }
        return "( rm -rf ${q(dst)} ${q(partial)} && mkdir -p ${q(partial)} && " +
            "echo '[rootless] Applying Parrot image layers…' && " +
            "sh ${q(helper)} ${q(partial)} $layerArgs; rc=\$?; " +
            "rm -rf ${q(ociDir.absolutePath)}; " +
            "[ \$rc -eq 0 ] && [ -x ${q("$partial/usr/bin/apt")} ] && mv ${q(partial)} ${q(dst)} )"
    }

    private fun digest(file: File, algo: String): String {
        val md = MessageDigest.getInstance(algo)
        file.inputStream().use { inp ->
            val buf = ByteArray(65536)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
