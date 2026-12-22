// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.ryuheart.Root.q

/**
 * The "basics" every bootstrap installs, so the tools and buttons RyuHeart shows work right after
 * a chroot is created instead of each one stopping to ask for its package:
 *  - every command-line tool in [Blue.TOOLS] and the [Role] boards (GUI-only tools such as Burp,
 *    ZAP or Ghidra stay on demand: they are large and the Desktop page installs them when tapped),
 *  - the display: XFCE desktop, openbox, xterm, a font and XKB data ([Gui.setupPackages]),
 *  - what the wrappers rely on: Tor + proxychains (Dark/OSINT), unshare (Lab airgap), pipx.
 *
 * Specs come from [Blue.pkgSpec] (Alpine has its own map there). apt/pacman/apk abort a whole
 * transaction on one unknown name, so [installScript] keeps only the names this repo has and
 * installs the rest in one go (recipe dependencies included); pipx tools and [Pkg.RECIPES]
 * follow, each allowed to fail on its own.
 */
object Basics {
    private fun base(c: Chroot): List<String> = when {
        c.usesPacman -> listOf("curl", "git", "python", "python-pipx", "tor", "proxychains-ng", "util-linux", "ca-certificates")
        c.usesApk -> ChrootTools.ALPINE_BUNDLES.getValue("alpine-core").split(' ') +
            ChrootTools.ALPINE_BUNDLES.getValue("alpine-net").split(' ') +
            listOf("python3", "python3-dev", "build-base", "pipx", "tor", "proxychains-ng", "util-linux", "openssh-client-default")
        else -> listOf("curl", "git", "python3", "pipx", "tor", "proxychains4", "util-linux", "ca-certificates")
    }

    private fun tools() = (Blue.TOOLS + Role.values().flatMap { it.tools }).filter { !it.gui }

    private fun toolSpecs(c: Chroot): List<String> =
        tools().map { Blue.pkgSpec(c, it) }.filter { it.isNotBlank() }

    /** The [Pkg.RECIPES] the tools of [c] need. */
    private fun recipes(c: Chroot): List<Pkg.Recipe> =
        toolSpecs(c).filter { it.startsWith("recipe:") }.distinct()
            .mapNotNull { Pkg.RECIPES[it.removePrefix("recipe:")] }

    /** Distro package names for [c] (recipe dependencies included), deduplicated, every one a valid package token. */
    fun packages(c: Chroot): List<String> =
        (base(c) + Gui.setupPackages(c, GuiBackend.X11).split(' ') +
            toolSpecs(c).filterNot { it.startsWith("pipx:") || it.startsWith("recipe:") }.flatMap { it.split(' ') } +
            recipes(c).flatMap { it.deps(c).split(' ') })
            .map { it.trim() }.filter { it.isNotEmpty() && Pkg.validToken(it) }.distinct()

    /** Python tools installed with pipx because the distro does not package them. */
    fun pipxPackages(c: Chroot): List<String> =
        toolSpecs(c).filter { it.startsWith("pipx:") }.map { it.removePrefix("pipx:") }
            .filter { Pkg.validToken(it) }.distinct()

    /** For a chroot that already exists: refresh the package index, then [installScript]. */
    fun installCmd(c: Chroot): String {
        val refresh = when {
            c.usesPacman -> "pacman -Sy --noconfirm"
            c.usesApk -> "apk update"
            else -> "DEBIAN_FRONTEND=noninteractive apt-get update"
        }
        return "$refresh\n" + installScript(c)
    }

    /**
     * Shell run inside the chroot (as root) at the end of a bootstrap. Never fails the bootstrap:
     * a package that will not install is reported and skipped.
     */
    fun installScript(c: Chroot): String {
        val pkgs = packages(c).joinToString(" ") { q(it) }
        val have = when {
            c.usesPacman -> "pacman -Si -- \"\$p\" >/dev/null 2>&1 || pacman -Sg -- \"\$p\" >/dev/null 2>&1"
            c.usesApk -> "apk search -x -q \"\$p\" 2>/dev/null | grep -qx -- \"\$p\""
            else -> "apt-cache show -- \"\$p\" >/dev/null 2>&1"
        }
        val install = when {
            c.usesPacman -> "yes \"\" | pacman -S --needed --noconfirm -- \$ok"
            c.usesApk -> "apk add -- \$ok"
            else -> "DEBIAN_FRONTEND=noninteractive apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold --no-install-recommends -- \$ok"
        }
        val installOne = when {
            c.usesPacman -> "yes \"\" | pacman -S --needed --noconfirm -- \"\$p\""
            c.usesApk -> "apk add -- \"\$p\""
            else -> "DEBIAN_FRONTEND=noninteractive apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold --no-install-recommends -- \"\$p\""
        }
        val pipx = pipxPackages(c).joinToString(" ") { q(it) }
        val pipxBlock = if (pipx.isEmpty()) "" else """
            if command -v pipx >/dev/null 2>&1; then
                for p in $pipx; do
                    PIPX_HOME=/opt/pipx PIPX_BIN_DIR=/usr/local/bin pipx install -- "${'$'}p" >/dev/null 2>&1 \
                        && echo "[basics] pipx: ${'$'}p" || echo "[basics] pipx: ${'$'}p failed (retry from its button)"
                done
            fi
        """.trimIndent()
        val recipeBlock = recipes(c).joinToString("\n") {
            "( ${it.body} ) || echo '[basics] a release download failed (retry from its button)'"
        }
        val aliasBlock = tools().map { Pkg.linkAlias(it.exe) }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        return """
            echo "[basics] Installing the tools RyuHeart's buttons use..."
            ok=''; skip=''
            for p in $pkgs; do if $have; then ok="${'$'}ok ${'$'}p"; else skip="${'$'}skip ${'$'}p"; fi; done
            [ -n "${'$'}skip" ] && echo "[basics] not in this repo, skipped:${'$'}skip"
            if [ -n "${'$'}ok" ] && ! ($install); then
                echo "[basics] bulk install hit a conflict; retrying packages one by one..."
                for p in ${'$'}ok; do
                    $installOne || echo "[basics] failed: ${'$'}p"
                done
            fi
        """.trimIndent() + "\n" + pipxBlock + "\n" + recipeBlock + "\n" + aliasBlock + "\necho '[basics] done.'"
    }
}
