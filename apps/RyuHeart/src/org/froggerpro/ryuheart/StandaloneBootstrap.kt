// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Self-provisioning & 1-tap minimal chroot bootstrap for Ryū KaeruOS and standalone
// rooted Android devices: extracts bundled scripts when /system_ext/bin copies are
// absent and downloads + verifies official minimal arm64 rootfs tarballs for Alpine,
// Kali NetHunter, and BlackArch (Arch Linux ARM + PGP-verified blackarch-keyring) with zero PC.
package org.froggerpro.ryuheart

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A non-2xx HTTP answer. The query string (which may hold a signed CDN token) is dropped. */
class HttpStatusException(val code: Int, url: String) :
    IllegalStateException("HTTP $code fetching ${url.substringBefore('?')}")

object StandaloneBootstrap {
    val CHROOT_ASSETS = listOf(
        "ba-common.sh",
        "ba-mount.sh",
        "ba-enter.sh",
        "ba-umount.sh",
        "ba-create.sh",
        "alpine-create.sh",
        "kali-create.sh",
        "parrot-create.sh",
        "oci-apply-layers.sh",
        "ba-expand.sh",
        "ba-resolve.sh",
        "ba-install.sh",
    )

    /** Where the pulled Parrot layers are staged (root-owned) for parrot-create.sh. */
    const val PARROT_OCI_DIR = "/data/local/chroots/parrot-oci"

    /** Text only a parrot-create.sh that accepts a layer directory contains. */
    const val PARROT_CREATE_MARKER = "oci-apply-layers.sh"
    private const val LOCAL_PARROT_CREATE = "/data/local/chroots/parrot-create.sh"

    private val KAERU_ASSETS = listOf(
        "kaeru-mode",
        "kaeru-burn",
        "kaeru-vault",
        "kaeru-compartment",
        "kaeru-exif-scrub",
        "kaeru-doctor",
        "kaeru-yubikey",
        "kaeru-usb-gadget",
        "kaeru-usb-linux",
        "kaeru-usb-backup",
        "kaeru-shell-lib.sh", // both kaeru-usb scripts read it from their own folder
    )

    const val ALPINE_VER = "3.21.3"
    const val ALPINE_URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-$ALPINE_VER-aarch64.tar.gz"

    const val KALI_MINIMAL_NAME = "kali-nethunter-rootfs-minimal-arm64.tar.xz"
    const val KALI_ROOTFS_BASE = "https://kali.download/nethunter-images/current/rootfs"
    const val KALI_MINIMAL_URL = "$KALI_ROOTFS_BASE/$KALI_MINIMAL_NAME"
    const val KALI_SHA256_URL = "$KALI_ROOTFS_BASE/SHA256SUMS"

    const val ARCH_TARBALL_NAME = "ArchLinuxARM-aarch64-latest.tar.gz"
    const val ARCH_URL_HTTPS = "https://fl.us.mirror.archlinuxarm.org/os/$ARCH_TARBALL_NAME"
    const val ARCH_URL_FALLBACK = "https://ca.us.mirror.archlinuxarm.org/os/$ARCH_TARBALL_NAME"

    private val SHARED_ASSETS = listOf("ryu-shared.sh", "ba-common.sh", "ba-umount.sh")

    /** Puts RyuHeart's own shared vault scripts in place when the ROM's copy cannot open the vault. */
    private suspend fun installSharedVaultScripts(ctx: Context) {
        if (Root.run("grep -qs ${ChrootTools.SHARED_MARKER} /system_ext/bin/ryu-shared.sh", 10).ok) return
        val stage = File(ctx.cacheDir, "kaeru-shared").apply { mkdirs() }
        val copied = runCatching {
            for (name in SHARED_ASSETS) {
                ctx.assets.open("scripts/$name").use { inp -> File(stage, name).outputStream().use { inp.copyTo(it) } }
            }
        }
        if (copied.isFailure) return
        val dst = ChrootTools.SHARED_LOCAL_DIR
        // Each file is moved into place, so a script that is running keeps its old copy.
        val copies = SHARED_ASSETS.joinToString(" && ") { f ->
            "cp ${Root.q("${stage.absolutePath}/$f")} $dst/.$f.new && chmod 0700 $dst/.$f.new && mv $dst/.$f.new $dst/$f"
        }
        if (Root.run("mkdir -p $dst && chmod 0700 /data/local/kaeru $dst && $copies", 30).ok) ChrootTools.invalidateCache()
    }

    /**
     * Extract bundled shell scripts from APK assets/scripts/ into /data/local/chroots/
     * and /data/local/kaeru/ when /system_ext/bin copies are missing (standalone APK or
     * newly added helpers like kali-create.sh on an older ROM).
     */
    suspend fun ensureScriptsInstalled(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        installSharedVaultScripts(ctx)
        val hasAllRomScripts = Root.run(
            "[ -f /system_ext/bin/ba-common.sh ] && [ -f /system_ext/bin/kali-create.sh ] && " +
                "[ -f /system_ext/bin/alpine-create.sh ] && [ -f /system_ext/bin/ba-expand.sh ] && " +
                "[ -f /system_ext/bin/oci-apply-layers.sh ] && " +
                "[ -f /system_ext/bin/kaeru-mode ] && [ -f /system_ext/bin/kaeru-usb-backup ] && grep -qs 'tx11-' /system_ext/bin/ba-umount.sh",
            10,
        ).ok
        if (hasAllRomScripts) return@withContext true

        val assetList = runCatching { ctx.assets.list("scripts")?.toSet().orEmpty() }.getOrDefault(emptySet())
        if (assetList.isEmpty()) return@withContext false

        val stage = File(ctx.cacheDir, "kaeru-scripts").apply { mkdirs() }
        val copied = mutableListOf<String>()
        for (name in (CHROOT_ASSETS + KAERU_ASSETS)) {
            if (name !in assetList) continue
            val out = File(stage, name)
            runCatching {
                ctx.assets.open("scripts/$name").use { inp ->
                    out.outputStream().use { o -> inp.copyTo(o) }
                }
                copied += name
            }
        }
        if (copied.isEmpty()) return@withContext false

        val stagePath = stage.absolutePath
        val chrootCopies = CHROOT_ASSETS.filter { it in copied }.joinToString(" && ") { f ->
            "cp ${Root.q("$stagePath/$f")} /data/local/chroots/$f && chmod 0755 /data/local/chroots/$f"
        }
        val kaeruCopies = KAERU_ASSETS.filter { it in copied }.joinToString(" && ") { f ->
            "cp ${Root.q("$stagePath/$f")} /data/local/kaeru/$f && chmod 0755 /data/local/kaeru/$f"
        }
        val cmd = buildString {
            append("mkdir -p /data/local/chroots /data/local/kaeru && chmod 0700 /data/local/chroots /data/local/kaeru")
            if (chrootCopies.isNotEmpty()) append(" && ").append(chrootCopies)
            if (kaeruCopies.isNotEmpty()) append(" && ").append(kaeruCopies)
        }
        val ok = Root.run(cmd, 30).ok
        if (ok) ChrootTools.invalidateCache()
        ok
    }

    /** Resolve script path: prefer ROM's /system_ext/bin, fall back to /data/local/chroots. */
    private suspend fun scriptPath(dir: String, name: String): String {
        val primary = "$dir/$name"
        if (Root.run("[ -f ${Root.q(primary)} ]", 5).ok) return primary
        return "/data/local/chroots/$name"
    }

    suspend fun downloadAndPrepareCmd(
        ctx: Context,
        chroot: Chroot,
        dir: String,
        onProgress: (String) -> Unit,
    ): Result<String> = when (chroot) {
        Chroot.ALPINE -> downloadAlpineAndPrepareCmd(ctx, dir, onProgress)
        Chroot.KALI -> downloadKaliAndPrepareCmd(ctx, dir, onProgress)
        Chroot.BLACKARCH -> downloadBlackArchAndPrepareCmd(ctx, dir, onProgress)
        Chroot.PARROT -> downloadParrotAndPrepareCmd(ctx, dir, onProgress)
    }

    /**
     * The create script to use: [romPath] if it supports layer dirs, else the copy RyuHeart
     * installed in /data/local/chroots if that one does, else null (too old everywhere).
     */
    fun chooseParrotCreate(romPath: String, romHasMarker: Boolean, localHasMarker: Boolean): String? = when {
        romHasMarker -> romPath
        localHasMarker -> LOCAL_PARROT_CREATE
        else -> null
    }

    /**
     * Root command: build parrot.img (32G sparse) from the staged layers, always drop the
     * staged layers (~190 MB), then on success install the same starter set as Kali.
     */
    fun parrotCreateCmd(createScript: String, dir: String): String = buildString {
        append("sh ${Root.q(createScript)} ${Root.q(PARROT_OCI_DIR)} 32G; rc=\$?; ")
        append("rm -rf ${Root.q(PARROT_OCI_DIR)}; [ \$rc -eq 0 ] && ")
        append("CHROOT=parrot sh $dir/ba-enter.sh /bin/bash -lc ")
        append(
            Root.q(
                "export DEBIAN_FRONTEND=noninteractive; apt-get update && " +
                    "apt-get install -y --no-install-recommends curl git nmap tcpdump netcat-openbsd python3 ca-certificates openbox xterm fonts-dejavu-core xkb-data && " +
                    "{\n" + Basics.installScript(Chroot.PARROT) + "\n} && " +
                    "echo && echo 'Parrot core (32G sparse, with GUI display support) ready!' && exec /bin/bash -l"
            )
        )
    }

    /** Pull the pinned Parrot core arm64 image from Docker Hub (~190 MB, every layer SHA-256 verified). */
    suspend fun downloadParrotAndPrepareCmd(
        ctx: Context,
        dir: String,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        val cache = File(ctx.cacheDir, "parrot-oci")
        try {
            // Pick the create script first, so nothing is downloaded when it would fail anyway.
            val romPath = scriptPath(dir, "parrot-create.sh")
            suspend fun hasMarker(p: String) = Root.run("grep -qs ${Root.q(PARROT_CREATE_MARKER)} ${Root.q(p)}", 5).ok
            val script = chooseParrotCreate(romPath, hasMarker(romPath), hasMarker(LOCAL_PARROT_CREATE))
                ?: return@withContext Result.failure(
                    IllegalStateException(
                        "parrot-create.sh on this device is too old for one-tap Parrot. " +
                            "Reopen RyuHeart with root so it can install its own copy."
                    )
                )
            OciPull.pullLayers(OciPull.PARROT_REPO, OciPull.PARROT_MANIFEST_DIGEST, cache, "Downloading Parrot core", onProgress)
            onProgress("Staging Parrot layers into /data/local/chroots/…")
            val src = Root.q(cache.absolutePath)
            val dst = Root.q(PARROT_OCI_DIR)
            val res = Root.run(
                "mkdir -p /data/local/chroots && chmod 0700 /data/local/chroots && rm -rf $dst && " +
                    "(mv $src $dst || (cp -r $src $dst && rm -rf $src)) && chown -R 0:0 $dst && chmod -R go-rwx $dst",
                180,
            )
            if (!res.ok) throw IllegalStateException(res.err.ifBlank { "Staging to $PARROT_OCI_DIR failed" })
            Result.success(parrotCreateCmd(script, dir))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            cache.deleteRecursively()
        }
    }

    /** Download & SHA-256 verify official Alpine Linux 3.21.3 aarch64 minirootfs (~4 MB). */
    suspend fun downloadAlpineAndPrepareCmd(
        ctx: Context,
        dir: String,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val fname = "alpine-minirootfs-$ALPINE_VER-aarch64.tar.gz"
            val tgzFile = File(ctx.cacheDir, fname)
            val shaFile = File(ctx.cacheDir, "$fname.sha256")

            onProgress("Downloading Alpine $ALPINE_VER checksum…")
            downloadUrl("$ALPINE_URL.sha256", shaFile)
            val expectedSha = shaFile.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                ?: return@withContext Result.failure(IllegalStateException("Invalid SHA-256 file"))

            downloadUrl(ALPINE_URL, tgzFile) { got, total ->
                onProgress(formatDl("Downloading Alpine $ALPINE_VER", got, total))
            }

            onProgress("Verifying SHA-256…")
            val actualSha = digestFile(tgzFile, "SHA-256")
            if (actualSha != expectedSha) {
                tgzFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("SHA-256 mismatch (expected $expectedSha, got $actualSha)")
                )
            }

            val dst = "/data/local/chroots/$fname"
            stageFile(tgzFile, dst, shaFile, "$dst.sha256", onProgress)

            val createScript = scriptPath(dir, "alpine-create.sh")
            val cmd = buildString {
                append("sh ${Root.q(createScript)} ${Root.q(dst)} 8G && ")
                append("rm -f ${Root.q(dst)} ${Root.q("$dst.sha256")} && ")
                append("CHROOT=alpine sh $dir/ba-enter.sh /bin/sh -lc ")
                append(
                    Root.q(
                        "apk update && apk add bash curl git openssh-client python3 nmap tcpdump tmux jq socat " +
                            "bind-tools iproute2 ca-certificates proxychains-ng openbox xterm font-dejavu xkeyboard-config && " +
                            "{\n" + Basics.installScript(Chroot.ALPINE) + "\n} && echo && " +
                            "echo 'Alpine Linux ready (with GUI display support)! Starting shell…' && exec /bin/bash -l"
                    )
                )
            }
            Result.success(cmd)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** Download & SHA-256 verify official Kali NetHunter Minimal arm64 rootfs (~120 MB). */
    suspend fun downloadKaliAndPrepareCmd(
        ctx: Context,
        dir: String,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val tarFile = File(ctx.cacheDir, KALI_MINIMAL_NAME)
            val sumsFile = File(ctx.cacheDir, "kali-SHA256SUMS")

            onProgress("Downloading Kali NetHunter SHA256SUMS…")
            downloadUrl(KALI_SHA256_URL, sumsFile)
            val expectedSha = sumsFile.readLines()
                .map { it.trim() }
                .firstOrNull { it.endsWith(" $KALI_MINIMAL_NAME") || it.endsWith("*$KALI_MINIMAL_NAME") }
                ?.split(Regex("\\s+"))
                ?.firstOrNull()
                ?.lowercase()
                ?: return@withContext Result.failure(IllegalStateException("Could not find $KALI_MINIMAL_NAME in SHA256SUMS"))
            sumsFile.delete()

            downloadUrl(KALI_MINIMAL_URL, tarFile) { got, total ->
                onProgress(formatDl("Downloading Kali Minimal", got, total))
            }

            onProgress("Verifying SHA-256 (~120 MB)…")
            val actualSha = digestFile(tarFile, "SHA-256")
            if (actualSha != expectedSha) {
                tarFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("SHA-256 mismatch (expected $expectedSha, got $actualSha)")
                )
            }

            val dst = "/data/local/chroots/$KALI_MINIMAL_NAME"
            stageFile(tarFile, dst, null, null, onProgress)

            val createScript = scriptPath(dir, "kali-create.sh")
            val cmd = buildString {
                append("sh ${Root.q(createScript)} ${Root.q(dst)} 16G && ")
                append("rm -f ${Root.q(dst)} && ")
                append("CHROOT=kali sh $dir/ba-enter.sh /bin/bash -lc ")
                append(
                    Root.q(
                        "export DEBIAN_FRONTEND=noninteractive; apt-get update && " +
                            "apt-get install -y --no-install-recommends curl git nmap tcpdump netcat-openbsd python3 ca-certificates openbox xterm fonts-dejavu-core xkb-data && " +
                            "{\n" + Basics.installScript(Chroot.KALI) + "\n} && " +
                            "echo && echo 'Kali Linux minimal (16G sparse, with GUI display support) ready! Use Expand -> 64G under Linux before installing full metapackages.' && " +
                            "exec /bin/bash -l"
                    )
                )
            }
            Result.success(cmd)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** Download & MD5 verify Arch Linux ARM aarch64 rootfs (~790 MB) + configure PGP-verified BlackArch repo. */
    suspend fun downloadBlackArchAndPrepareCmd(
        ctx: Context,
        dir: String,
        onProgress: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val tarFile = File(ctx.cacheDir, ARCH_TARBALL_NAME)
            val md5File = File(ctx.cacheDir, "$ARCH_TARBALL_NAME.md5")

            onProgress("Downloading Arch Linux ARM MD5…")
            val baseUrl = try {
                downloadUrl("$ARCH_URL_HTTPS.md5", md5File)
                ARCH_URL_HTTPS
            } catch (_: Throwable) {
                downloadUrl("$ARCH_URL_FALLBACK.md5", md5File)
                ARCH_URL_FALLBACK
            }
            val expectedMd5 = md5File.readText().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
                ?: return@withContext Result.failure(IllegalStateException("Invalid MD5 file"))

            downloadUrl(baseUrl, tarFile) { got, total ->
                onProgress(formatDl("Downloading Arch ARM base", got, total))
            }

            onProgress("Verifying MD5 (~790 MB)…")
            val actualMd5 = digestFile(tarFile, "MD5")
            if (actualMd5 != expectedMd5) {
                tarFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("MD5 mismatch (expected $expectedMd5, got $actualMd5)")
                )
            }

            val dst = "/data/local/chroots/$ARCH_TARBALL_NAME"
            stageFile(tarFile, dst, md5File, "$dst.md5", onProgress)

            val createScript = scriptPath(dir, "ba-create.sh")
            val innerSetup =
                "set -e; " +
                    "echo '[blackarch] Initializing pacman keyring…'; " +
                    "pacman-key --init && pacman-key --populate archlinuxarm; " +
                    "sed -i 's/^#ParallelDownloads.*/ParallelDownloads = 5/' /etc/pacman.conf 2>/dev/null || true; " +
                    "echo '[blackarch] Updating base system…'; " +
                    "pacman -Syu --noconfirm curl openbox xterm ttf-dejavu xkeyboard-config; " +
                    "echo '[blackarch] Adding BlackArch repository (PGP-verified keyring)…';\n" +
                    Pkg.setupBlackArchRepoScript() + "\n" +
                    "pacman -Sy --noconfirm; " +
                    "set +e\n" + Basics.installScript(Chroot.BLACKARCH) + "\n" +
                    "echo && echo 'BlackArch Linux ready! Install categories from the Packages tab or run pacman -S <tool>.' && " +
                    "exec /bin/bash -l"

            val cmd = buildString {
                append("sh ${Root.q(createScript)} ${Root.q(dst)} 16G && ")
                append("rm -f ${Root.q(dst)} ${Root.q("$dst.md5")} && ")
                append("CHROOT=blackarch sh $dir/ba-enter.sh /bin/bash -lc ")
                append(Root.q(innerSetup))
            }
            Result.success(cmd)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** Build shell command to safely expand [chroot]'s sparse ext4 image to [sizeGb] GB. */
    suspend fun expandCmd(ctx: Context, chroot: Chroot, dir: String, sizeGb: Int): String {
        var expandScript = scriptPath(dir, "ba-expand.sh")
        // Older ROM copies of /system_ext/bin/ba-expand.sh had a 32-bit mksh overflow (`target_bytes=$((`).
        // If present, stage the APK's fixed ba-expand.sh into /data/local/chroots/ba-expand.sh and use it.
        val needsHotfix = Root.run("grep -qs 'target_bytes=\\$((' ${Root.q(expandScript)}", 5).ok
        if (needsHotfix) {
            val stage = File(ctx.cacheDir, "ba-expand.sh")
            val staged = runCatching {
                ctx.assets.open("scripts/ba-expand.sh").use { inp ->
                    stage.outputStream().use { out -> inp.copyTo(out) }
                }
                Root.run(
                    "mkdir -p /data/local/chroots && cp ${Root.q(stage.absolutePath)} /data/local/chroots/ba-expand.sh && chmod 0755 /data/local/chroots/ba-expand.sh",
                    15,
                ).ok
            }.getOrDefault(false)
            if (staged) expandScript = "/data/local/chroots/ba-expand.sh"
        }
        return "CHROOT=${chroot.id} sh ${Root.q(expandScript)} ${sizeGb}G && " +
            "echo && echo '${chroot.label} expanded to ${sizeGb}G! Press Enter to close or keep working.' && exec /system/bin/sh"
    }

    private suspend fun stageFile(
        src: File,
        dst: String,
        sidecarSrc: File?,
        sidecarDst: String?,
        onProgress: (String) -> Unit,
    ) {
        onProgress("Staging rootfs into /data/local/chroots/…")
        val cmd = buildString {
            append("mkdir -p /data/local/chroots && chmod 0700 /data/local/chroots && ")
            // mv within /data is instant O(1) (no extra disk space needed); fall back to cp+rm if cross-fs.
            append("(mv ${Root.q(src.absolutePath)} ${Root.q(dst)} || (cp ${Root.q(src.absolutePath)} ${Root.q(dst)} && rm -f ${Root.q(src.absolutePath)})) && ")
            append("chmod 0600 ${Root.q(dst)}")
            if (sidecarSrc != null && sidecarDst != null) {
                append(" && (mv ${Root.q(sidecarSrc.absolutePath)} ${Root.q(sidecarDst)} || cp ${Root.q(sidecarSrc.absolutePath)} ${Root.q(sidecarDst)})")
                append(" && chmod 0600 ${Root.q(sidecarDst)}")
            }
        }
        val res = Root.run(cmd, 120)
        src.delete()
        sidecarSrc?.delete()
        if (!res.ok) throw IllegalStateException(res.err.ifBlank { "Staging to $dst failed" })
    }

    internal fun formatProgress(label: String, got: Long, total: Long): String = formatDl(label, got, total)

    internal fun downloadPublic(
        urlStr: String,
        dest: File,
        headers: Map<String, String> = emptyMap(),
        onBytes: ((Long, Long) -> Unit)? = null,
    ) = downloadUrl(urlStr, dest, headers = headers, onBytes = onBytes)

    internal fun digestPublic(file: File, algo: String): String = digestFile(file, algo)

    private fun formatDl(label: String, got: Long, total: Long): String {
        val gotMb = got / (1024 * 1024)
        return if (total > 0) {
            val totMb = (total / (1024 * 1024)).coerceAtLeast(1)
            val pct = ((got * 100) / total).coerceIn(0, 100)
            "$label ($gotMb / $totMb MB · $pct%)…"
        } else {
            "$label ($gotMb MB)…"
        }
    }

    private fun downloadUrl(
        urlStr: String,
        dest: File,
        headers: Map<String, String> = emptyMap(),
        onBytes: ((Long, Long) -> Unit)? = null,
    ) {
        val initial = URL(urlStr)
        if (!initial.protocol.equals("https", ignoreCase = true)) {
            throw IllegalStateException("Refusing non-HTTPS download URL: $urlStr")
        }
        var currentUrl = initial.toString()
        var redirects = 0
        while (true) {
            val hop = URL(currentUrl)
            val conn = (hop.openConnection() as HttpURLConnection).apply {
                connectTimeout = 25_000
                readTimeout = 90_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "RyuHeart/1.0")
                // Custom headers (e.g. a registry token) only go to the host we were asked for,
                // never to a CDN a redirect points at.
                for ((k, v) in OciPull.headersForHop(initial.host, hop, headers)) setRequestProperty(k, v)
            }
            try {
                val code = conn.responseCode
                if (code in 301..308 && redirects < 6) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect without Location for $currentUrl")
                    val next = URL(URL(currentUrl), loc)
                    if (!next.protocol.equals("https", ignoreCase = true)) {
                        throw IllegalStateException("Refusing non-HTTPS redirect to $next")
                    }
                    currentUrl = next.toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw HttpStatusException(code, currentUrl)
                }
                val total = conn.contentLengthLong
                var downloaded = 0L
                var lastReport = 0L
                conn.inputStream.use { inp ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (onBytes != null && (now - lastReport >= 350 || downloaded == total)) {
                                lastReport = now
                                onBytes(downloaded, total)
                            }
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun digestFile(file: File, algo: String): String {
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
