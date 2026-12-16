// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.froggerpro.ryuheart.Root.q
import java.security.MessageDigest

/** A graphical tool: command and package per chroot (null = not offered there). */
data class GuiApp(
    val label: String,
    val kali: Pair<String, String>?,
    val blackarch: Pair<String, String>?,
    val alpine: Pair<String, String>? = null,
) {
    fun command(c: Chroot) = when (c) {
        Chroot.KALI, Chroot.PARROT -> kali // Parrot is Debian-like; same apt package/binary names as Kali
        Chroot.BLACKARCH -> blackarch
        Chroot.ALPINE -> alpine
    }?.first
    fun pkg(c: Chroot) = when (c) {
        Chroot.KALI, Chroot.PARROT -> kali
        Chroot.BLACKARCH -> blackarch
        Chroot.ALPINE -> alpine
    }?.second
}

/**
 * Where graphical tools are shown.
 *
 * - [X11]: Termux:X11 (com.termux.x11, the ROM's own fork in /system_ext, prebuilts/termux-x11). Its X server runs as root in the phone's
 *   own context with TMPDIR = the chroot's /tmp, so the socket is /tmp/.X11-unix/X<n> inside
 *   the chroot, under /data/local where other apps cannot reach it. Native rendering and touch.
 *   SELinux stays enforcing (Termux's guide says setenforce 0; this ROM does not).
 * - Both X servers run with -nolisten local: an X server otherwise also listens on an abstract
 *   unix socket (@/tmp/.X11-unix/X<n>), which ignores file permissions and is reachable by every
 *   app in the phone's network namespace (no X auth) - screen/keyboard capture and input into a
 *   root xterm. Only the file socket inside the root-only chroot remains.
 * - [VNC]: TigerVNC Xvnc inside the chroot on 127.0.0.1, VNC password required, shown by any
 *   vnc:// viewer (AVNC). Fallback when Termux:X11 is not installed.
 */
enum class GuiBackend(val label: String) {
    EMBEDDED("Built-in Viewer"),
    X11("Termux:X11"),
    VNC("External VNC");

    val usesVncServer: Boolean get() = this == EMBEDDED || this == VNC
}

/** Touchscreen behavior sent to Termux:X11's LoriePreferences$Receiver. */
enum class GuiTouchMode(val label: String, val x11Value: String) {
    TRACKPAD("Trackpad", "1"),
    SIMULATED("Touchscreen", "2"),
    DIRECT("Direct touch", "3"),
}

/** Desktop DPI/panel scale factor; AUTO adapts proportionally to Android density. */
enum class GuiScalePreset(val label: String, val percent: Int?) {
    AUTO("Auto", null),
    S100("100%", 100),
    S125("125%", 125),
    S150("150%", 150),
    S175("175%", 175),
    S200("200%", 200),
}

/** Orientation preference passed to Termux:X11 on desktop launch. */
enum class GuiOrientation(val label: String, val x11Value: String) {
    AUTO("Auto", "auto"),
    LANDSCAPE("Landscape", "landscape"),
    PORTRAIT("Portrait", "portrait"),
}

/** User-configurable display ergonomics applied whenever a GUI desktop starts. */
data class GuiDisplayPrefs(
    val touchMode: GuiTouchMode = GuiTouchMode.TRACKPAD,
    val scale: GuiScalePreset = GuiScalePreset.AUTO,
    val orientation: GuiOrientation = GuiOrientation.AUTO,
    val showExtraKeys: Boolean = true,
    val clipboardSync: Boolean = true,
    val externalMonitor1080p: Boolean = false,
)

object Gui {
    const val X11_PKG = "com.termux.x11"
    private const val X11_ACTIVITY = "com.termux.x11.MainActivity"

    val APPS = listOf(
        GuiApp("Burp Suite", "burpsuite" to "burpsuite", "burpsuite" to "burpsuite"),
        GuiApp("Wireshark", "wireshark" to "wireshark", "wireshark" to "wireshark-qt", "wireshark" to "wireshark"),
        GuiApp("Zenmap", "zenmap" to "zenmap", "zenmap" to "zenmap"),
        GuiApp("ZAP", "zaproxy" to "zaproxy", "zaproxy" to "zaproxy"),
        GuiApp("Ghidra", "ghidra" to "ghidra", null), // not built for aarch64 Arch/BlackArch
        GuiApp("Armitage", "armitage" to "armitage", "armitage" to "armitage"),
        GuiApp("Firefox", "firefox-esr" to "firefox-esr", "firefox" to "firefox", "firefox" to "firefox"),
        GuiApp("Terminal (xterm)", "xterm" to "xterm", "xterm" to "xterm", "xterm" to "xterm"),
        // Package manager GUIs: Synaptic (apt), Shelly (pacman, built from the AUR), GNOME Software (apk).
        GuiApp("Package manager", "synaptic" to "synaptic", "shelly-ui" to "recipe:shelly", "ryu-software" to "recipe:gnome-software"),
    )

    /** One display per chroot (all share the phone's network): BlackArch :1, Kali :2, Alpine :3. */
    fun display(c: Chroot) = when (c) {
        Chroot.BLACKARCH -> 1
        Chroot.KALI -> 2
        Chroot.ALPINE -> 3
        Chroot.PARROT -> 4
    }
    fun port(c: Chroot) = 5900 + display(c)

    /** Termux:X11 server process name (matched against cmdline argv[0] via pgrep/pkill -f). */
    private fun x11Name(c: Chroot) = "tx11-${c.id}"

    fun x11Installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(X11_PKG, 0); true
    } catch (e: PackageManager.NameNotFoundException) { false }

    /** Well-known AOSP public testkey SHA-256 (anyone can sign arbitrary APKs with it). */
    private const val AOSP_TESTKEY_SHA256 =
        "a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc"

    private fun signingCertSha256s(pm: PackageManager, pkg: String): Set<String> {
        val rawSigs = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return@runCatching emptyList()
                (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory)?.toList().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures?.toList().orEmpty()
            }
        }.getOrDefault(emptyList())
        val md = MessageDigest.getInstance("SHA-256")
        return rawSigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    /**
     * Verify [X11_PKG] before loading its DEX/JNI into a root `app_process`.
     * Returns null if trusted, or a human-readable refusal reason.
     */
    fun verifyX11App(ctx: Context): String? {
        val pm = ctx.packageManager
        val appInfo = try {
            pm.getApplicationInfo(X11_PKG, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return NO_X11
        }
        val x11Signers = signingCertSha256s(pm, X11_PKG)
        if (x11Signers.isEmpty()) {
            return "Refusing to load $X11_PKG into root app_process: signing certificate could not be verified."
        }
        val ownSigners = signingCertSha256s(pm, ctx.packageName)
        if (AOSP_TESTKEY_SHA256 in x11Signers && AOSP_TESTKEY_SHA256 !in ownSigners) {
            return "Refusing to load $X11_PKG into root app_process: APK is signed with the public AOSP testkey. " +
                "Use the ROM-signed Termux:X11 or switch Display to VNC."
        }
        val src = appInfo.sourceDir.orEmpty()
        val onSystemPartition = src.startsWith("/system_ext/") || src.startsWith("/system/") || src.startsWith("/product/")
        val ownSystem = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        if (ownSystem && x11Signers.none { it in ownSigners } && !onSystemPartition) {
            return "Refusing to load untrusted $X11_PKG ($src) into root app_process: signer does not match ROM key."
        }
        return null
    }

    /** XFCE desktop, window manager, xterm, a font, keyboard data (Termux:X11 reads XKB from the chroot) and, on apt, Synaptic. */
    fun setupPackages(c: Chroot, b: GuiBackend): String {
        // XFCE is the desktop startGuiX11 opens; openbox + xterm stay as the fallback for single apps.
        val base = when {
            c.usesPacman -> "openbox xterm ttf-dejavu xkeyboard-config xorg-xrandr xorg-xdpyinfo xorg-xset xclip xfce4 xfce4-terminal thunar dbus"
            c.usesApk -> "openbox xterm font-dejavu xkeyboard-config xrandr xdpyinfo xset xclip xfce4 xfce4-terminal thunar dbus dbus-x11"
            else -> "openbox xterm fonts-dejavu-core xkb-data x11-xserver-utils x11-utils xclip xfce4 xfce4-terminal thunar dbus dbus-x11 synaptic"
        }
        val vnc = when {
            c.usesPacman || c.usesApk -> " tigervnc"
            else -> " tigervnc-standalone-server tigervnc-tools"
        }
        // Always install the VNC server so the Termux:X11 -> VNC fallback actually exists
        // (field use: connect from a computer over adb-forwarded localhost). [b] no longer
        // gates the package set; it only decides whether setupCommand also seeds a password.
        return base + vnc
    }

    /**
     * Packages that make [c]'s desktop look the way it does on that distro's own ISO: its
     * XFCE profile, GTK/WM theme, icon set, cursor, whisker menu, wallpaper, terminal, file
     * manager, and shell config. Alpine has no desktop ISO, so it gets clean dark themes/icons.
     */
    fun isoProfilePackages(c: Chroot): String = when (c) {
        Chroot.BLACKARCH -> "zsh ttf-liberation xfce4-whiskermenu-plugin xfce4-pulseaudio-plugin xfce4-notifyd " +
            "papirus-icon-theme adwaita-icon-theme blackarch-menus blackarch-config-xfce " +
            "blackarch-config-icons blackarch-config-cursor blackarch-wallpaper blackarch-config-zsh blackman bactl"
        Chroot.KALI -> "kali-desktop-xfce kali-themes kali-wallpapers-default kali-menu " +
            "xfce4-whiskermenu-plugin xfce4-terminal thunar"
        Chroot.PARROT -> "parrot-desktop-xfce parrot-themes parrot-wallpapers parrot-menu " +
            "xfce4-whiskermenu-plugin xfce4-terminal thunar papirus-icon-theme"
        Chroot.ALPINE -> "xfce4-whiskermenu-plugin adwaita-icon-theme papirus-icon-theme font-noto"
    }

    /**
     * Returns a shell test (exit 0 = ISO profile present, non-zero = missing) so tapping
     * "Start in GUI" detects chroots that only have bare stock XFCE and offers the ISO look.
     */
    fun isoProfileCheckScript(c: Chroot): String = when (c) {
        Chroot.KALI ->
            "dpkg-query -W -f='\${Status}' kali-desktop-xfce 2>/dev/null | grep -q 'ok installed' && " +
                "([ -d /usr/share/themes/Kali-Dark ] || [ -d /usr/share/backgrounds/kali ] || [ -d /usr/share/backgrounds/kali-16x9 ])"
        Chroot.PARROT ->
            "(dpkg-query -W -f='\${Status}' parrot-desktop-xfce 2>/dev/null | grep -q 'ok installed' || " +
                "[ -d /usr/share/themes/ARK-Dark ] || [ -d /usr/share/themes/Ara-Dark ] || [ -d /usr/share/backgrounds/parrot ])"
        Chroot.BLACKARCH ->
            "([ -d /usr/share/themes/blackarch-xfce ] || [ -d /usr/share/themes/BlackArch ]) && " +
                "([ -f /usr/share/backgrounds/blackarch.png ] || [ -f /usr/share/blackarch/wallpaper.png ])"
        Chroot.ALPINE ->
            "command -v xfce4-terminal >/dev/null 2>&1 && ([ -d /usr/share/icons/Papirus-Dark ] || [ -d /usr/share/icons/Adwaita ])"
    }

    /** Clears the one-shot ISO profile & scale markers so the next desktop start re-applies the ISO look. */
    fun reapplyIsoMarkerScript(): String =
        "rm -f /root/.config/ryuheart-iso-profile /root/.config/ryuheart-scale /root/.config/ryuheart-desktop-icons && echo RESET_OK"

    /**
     * Background job at each desktop start: every tool installed in [c] gets a menu entry.
     * The distros' menu packages only add entries from install hooks, so tools installed
     * before the menu package (or by a bootstrap) were missing. Cheap after the first run.
     */
    private fun menuSync(c: Chroot): String = when (c) {
        Chroot.BLACKARCH -> """
            apps=/usr/share/applications
            gen=/etc/pacman.d/scripts/ba-gen-desktop.sh
            [ -x "${'$'}gen" ] || exit 0
            # blackarch-menus' pacman hook only covers tools installed after it: add the rest.
            missing=${'$'}(pacman -Qg 2>/dev/null | awk '${'$'}1 ~ /^blackarch-/ && ${'$'}1 != "blackarch-config" {print ${'$'}2}' | sort -u |
                while read -r p; do
                    [ -e "${'$'}apps/ba-${'$'}p.desktop" ] || [ -e "${'$'}apps/${'$'}p.desktop" ] || echo "${'$'}p"
                done)
            [ -z "${'$'}missing" ] || printf '%s\n' "${'$'}missing" | "${'$'}gen" gen
            # Its generator only knows the categories it spells out (blackarch-code-audit never matches
            # its "Code-audit"). Write the entries it skipped; blackarch-config holds packages, not tools.
            pacman -Qg 2>/dev/null | awk '${'$'}1 ~ /^blackarch-/ && ${'$'}1 != "blackarch-config"' |
                while read -r group p; do
                    [ -e "${'$'}apps/ba-${'$'}p.desktop" ] || [ -e "${'$'}apps/${'$'}p.desktop" ] || echo "${'$'}group ${'$'}p"
                done |
                awk '{
                    n = split(substr(${'$'}1, 11), w, "-"); c = ""
                    for (i = 1; i <= n; i++)
                        c = c (i > 1 ? "-" : "") (w[i] == "ai" ? "AI" : toupper(substr(w[i], 1, 1)) substr(w[i], 2))
                    cats[${'$'}2] = cats[${'$'}2] "X-BlackArch-" c ";"
                } END { for (p in cats) print p, cats[p] }' |
                while read -r p cats; do
                    cat > "${'$'}apps/ba-${'$'}p.desktop" <<RYU_ENTRY
            [Desktop Entry]
            Name=${'$'}p
            Icon=utilities-terminal
            Comment=${'$'}(pacman -Qi "${'$'}p" 2>/dev/null | sed -n 's/^Description *: //p')
            TryExec=/usr/bin/${'$'}p
            Exec=sh -c '/usr/bin/${'$'}p;\${'$'}SHELL'
            StartupNotify=true
            Terminal=true
            Type=Application
            Categories=${'$'}cats
            RYU_ENTRY
                done
            mkdir -p /usr/local/bin
            cat > /usr/local/bin/ryuheart-tool-info.tmp <<'RYU_INFO'
            #!/bin/sh
            # RyuHeart menu entry for a tool whose command is not named after its package.
            p=${'$'}1
            desc=${'$'}(pacman -Qi "${'$'}p" 2>/dev/null | sed -n 's/^Description *: //p')
            files=${'$'}(pacman -Qlq "${'$'}p" 2>/dev/null)
            echo "${'$'}p: ${'$'}desc"
            echo
            cmds=${'$'}(printf '%s\n' "${'$'}files" | grep -E '^/usr/(local/)?s?bin/[^/]+${'$'}')
            if [ -n "${'$'}cmds" ]; then
                echo "Commands:"
                printf '%s\n' "${'$'}cmds" | sed 's#.*/#  #'
            else
                echo "No command on PATH. Installed files:"
                printf '%s\n' "${'$'}files" | grep -v '/${'$'}' | head -n 40
                if [ -d "/usr/share/${'$'}p" ]; then cd "/usr/share/${'$'}p" && echo && echo "(shell opened in /usr/share/${'$'}p)"; fi
            fi
            echo
            exec "${'$'}{SHELL:-/bin/sh}"
            RYU_INFO
            chmod 755 /usr/local/bin/ryuheart-tool-info.tmp &&
                mv /usr/local/bin/ryuheart-tool-info.tmp /usr/local/bin/ryuheart-tool-info
            # The generator assumes the command is /usr/bin/<package>; XFCE hides the entry otherwise.
            # Point it at the package's only working command, or at a terminal listing its commands/files.
            for f in "${'$'}apps"/ba-*.desktop; do
                [ -f "${'$'}f" ] || continue
                t=${'$'}(sed -n 's/^TryExec=//p' "${'$'}f")
                [ -n "${'$'}t" ] && [ ! -x "${'$'}t" ] || continue
                p=${'$'}{f##*/ba-}
                p=${'$'}{p%.desktop}
                # Only commands that run: some packages ship /usr/bin links into their build directory.
                bins=${'$'}(pacman -Qlq "${'$'}p" 2>/dev/null | grep -E '^/usr/bin/[^/]+${'$'}' |
                    while read -r b; do [ ! -x "${'$'}b" ] || echo "${'$'}b"; done)
                if [ "${'$'}(printf '%s\n' "${'$'}bins" | grep -c .)" = 1 ]; then
                    sed -i -e "s#^TryExec=.*#TryExec=${'$'}bins#" -e "s#^Exec=.*#Exec=sh -c '${'$'}bins;\\\${'$'}SHELL'#" "${'$'}f"
                else
                    sed -i -e '/^TryExec=/d' -e "s#^Exec=.*#Exec=/usr/local/bin/ryuheart-tool-info ${'$'}p#" "${'$'}f"
                fi
            done
            echo "menu sync: ${'$'}(ls "${'$'}apps"/ba-*.desktop 2>/dev/null | wc -l) BlackArch tool entries"
        """.trimIndent()
        Chroot.KALI -> "[ ! -x /usr/share/kali-menu/update-kali-menu ] || /usr/share/kali-menu/update-kali-menu"
        Chroot.PARROT -> "[ ! -x /usr/share/parrot-menu/update-launchers ] || /usr/share/parrot-menu/update-launchers"
        Chroot.ALPINE -> "" // Alpine packages ship their own .desktop files; there is no distro menu.
    }

    /** Shell run in the chroot just before a new desktop session starts; see [isoProfilePackages]. */
    private fun isoProfileApply(c: Chroot): String {
        val helpersAndIcons = """
            # Seed working default XFCE helpers (Terminal, File Manager, Browser) so panel & desktop launchers never error.
            mkdir -p /root/.config/xfce4 /root/Desktop
            if [ ! -f /root/.config/xfce4/helpers.rc ]; then
                term_h=xterm; command -v xfce4-terminal >/dev/null 2>&1 && term_h=xfce4-terminal
                fm_h=thunar
                web_h=firefox; command -v firefox-esr >/dev/null 2>&1 && web_h=firefox-esr
                printf 'TerminalEmulator=%s\nFileManager=%s\nWebBrowser=%s\n' "${'$'}term_h" "${'$'}fm_h" "${'$'}web_h" > /root/.config/xfce4/helpers.rc
            fi
            # Seed clean Desktop shortcuts once so the desktop feels immediately usable like an ISO live session.
            if [ ! -f /root/.config/ryuheart-desktop-icons ]; then
                seed_icon() {
                    src="${'$'}1"; dst="/root/Desktop/${'$'}2"
                    [ -f "${'$'}src" ] && [ ! -e "${'$'}dst" ] && cp "${'$'}src" "${'$'}dst" && chmod 755 "${'$'}dst" || true
                }
                for cand in /usr/share/applications/xfce4-terminal.desktop /usr/share/applications/org.xfce.terminal.desktop /usr/share/applications/xterm.desktop; do
                    [ -f "${'$'}cand" ] && { seed_icon "${'$'}cand" Terminal.desktop; break; }
                done
                for cand in /usr/share/applications/thunar.desktop /usr/share/applications/org.xfce.thunar.desktop; do
                    [ -f "${'$'}cand" ] && { seed_icon "${'$'}cand" Files.desktop; break; }
                done
                for cand in /usr/share/applications/firefox-esr.desktop /usr/share/applications/firefox.desktop /usr/share/applications/org.mozilla.firefox.desktop; do
                    [ -f "${'$'}cand" ] && { seed_icon "${'$'}cand" Browser.desktop; break; }
                done
                for cand in /usr/share/applications/synaptic.desktop /usr/share/applications/org.gnome.Software.desktop; do
                    [ -f "${'$'}cand" ] && { seed_icon "${'$'}cand" Packages.desktop; break; }
                done
                touch /root/.config/ryuheart-desktop-icons
            fi
            # Ensure GTK icon caches exist so distro icons render crisply instead of missing-icon placeholders.
            if command -v gtk-update-icon-cache >/dev/null 2>&1; then
                for idir in /usr/share/icons/Flat-Remix-Blue-Dark /usr/share/icons/Papirus-Dark /usr/share/icons/blackarch /usr/share/icons/maia /usr/share/icons/Adwaita; do
                    if [ -d "${'$'}idir" ] && [ ! -f "${'$'}idir/icon-theme.cache" ]; then
                        gtk-update-icon-cache -q -f "${'$'}idir" 2>/dev/null || true
                    fi
                done
            fi
        """.trimIndent()
        val distroBlock = when (c) {
            Chroot.BLACKARCH -> """
                # Apply the BlackArch ISO desktop profile: back up old XFCE settings and copy /etc/skel
                # (and /usr/share/blackarch/config/xfce4 if packaged there) before xfconfd starts.
                if ([ -d /etc/skel/.config/xfce4 ] || [ -d /usr/share/blackarch/config/xfce4 ] || [ -d /usr/share/themes/blackarch-xfce ]) && [ "${'$'}(cat /root/.config/ryuheart-iso-profile 2>/dev/null)" != blackarch-2 ]; then
                    mkdir -p /root/.config
                    if [ -d /root/.config/xfce4 ]; then
                        mv /root/.config/xfce4 "/root/.config/xfce4.before-iso-${'$'}(date +%Y%m%d-%H%M%S)"
                    fi
                    [ -d /etc/skel ] && cp -an /etc/skel/. /root/ 2>/dev/null || true
                    if [ ! -d /root/.config/xfce4 ] && [ -d /usr/share/blackarch/config/xfce4 ]; then
                        cp -a /usr/share/blackarch/config/xfce4 /root/.config/xfce4 2>/dev/null || true
                    fi
                    if [ ! -e /usr/share/backgrounds/blackarch.png ] && [ -f /usr/share/blackarch/wallpaper.png ]; then
                        mkdir -p /usr/share/backgrounds
                        ln -s /usr/share/blackarch/wallpaper.png /usr/share/backgrounds/blackarch.png
                    fi
                    if [ ! -f /root/.zshrc ] && [ -f /usr/share/blackarch/config/zsh/zshrc ]; then
                        cp /usr/share/blackarch/config/zsh/zshrc /root/.zshrc
                    fi
                    if [ -x /usr/bin/zsh ]; then
                        chsh -s /usr/bin/zsh root >/dev/null 2>&1 ||
                            sed -i 's#^\(root:[^:]*:[^:]*:[^:]*:[^:]*:[^:]*:\).*#\1/usr/bin/zsh#' /etc/passwd
                    fi
                    rm -f /root/.config/ryuheart-scale /root/.config/ryuheart-desktop-icons
                    echo blackarch-2 > /root/.config/ryuheart-iso-profile
                fi
            """.trimIndent()
            Chroot.KALI -> """
                if (dpkg-query -W -f='${'$'}{Status}' kali-desktop-xfce 2>/dev/null | grep -q 'ok installed' || [ -d /usr/share/themes/Kali-Dark ]) && [ "${'$'}(cat /root/.config/ryuheart-iso-profile 2>/dev/null)" != kali-2 ]; then
                    mkdir -p /root/.config
                    if [ -d /root/.config/xfce4 ]; then
                        mv /root/.config/xfce4 "/root/.config/xfce4.before-iso-${'$'}(date +%Y%m%d-%H%M%S)"
                    fi
                    [ -d /etc/skel ] && cp -an /etc/skel/. /root/ 2>/dev/null || true
                    rm -f /root/.config/ryuheart-scale /root/.config/ryuheart-desktop-icons
                    echo kali-2 > /root/.config/ryuheart-iso-profile
                fi
            """.trimIndent()
            Chroot.PARROT -> """
                if (dpkg-query -W -f='${'$'}{Status}' parrot-desktop-xfce 2>/dev/null | grep -q 'ok installed' || [ -d /usr/share/themes/ARK-Dark ] || [ -d /usr/share/themes/Ara-Dark ]) && [ "${'$'}(cat /root/.config/ryuheart-iso-profile 2>/dev/null)" != parrot-2 ]; then
                    mkdir -p /root/.config
                    if [ -d /root/.config/xfce4 ]; then
                        mv /root/.config/xfce4 "/root/.config/xfce4.before-iso-${'$'}(date +%Y%m%d-%H%M%S)"
                    fi
                    [ -d /etc/skel ] && cp -an /etc/skel/. /root/ 2>/dev/null || true
                    rm -f /root/.config/ryuheart-scale /root/.config/ryuheart-desktop-icons
                    echo parrot-2 > /root/.config/ryuheart-iso-profile
                fi
            """.trimIndent()
            Chroot.ALPINE -> """
                if [ "${'$'}(cat /root/.config/ryuheart-iso-profile 2>/dev/null)" != alpine-2 ]; then
                    mkdir -p /root/.config
                    rm -f /root/.config/ryuheart-scale /root/.config/ryuheart-desktop-icons
                    echo alpine-2 > /root/.config/ryuheart-iso-profile
                fi
            """.trimIndent()
        }
        return "$distroBlock\n$helpersAndIcons"
    }

    fun setupCommand(c: Chroot, b: GuiBackend): String {
        val pkgs = setupPackages(c, b)
        val iso = isoProfilePackages(c)
        val isoNote = "echo 'Note: some optional ${c.label} ISO profile packages were unavailable; installed all available theme/icon/wallpaper packages.'"
        val install = when {
            // -Syu, not -Sy: a refresh without upgrading is a partial upgrade, unsupported on Arch.
            // Try the full ISO profile list first; if one optional package is unavailable, install the rest one by one.
            c.usesPacman -> "pacman -Syu --noconfirm --needed $pkgs && " +
                "{ pacman -S --noconfirm --needed $iso || { for p in $iso; do pacman -S --noconfirm --needed \"\$p\" || true; done; $isoNote; }; }"
            c.usesApk -> "apk update && apk add $pkgs && " +
                "{ apk add $iso || { for p in $iso; do apk add \"\$p\" || true; done; $isoNote; }; }"
            // policy-rc.d keeps lightdm/NetworkManager from starting in the chroot.
            // NOTE: Do NOT pass --no-install-recommends to kali-desktop-xfce / parrot-desktop-xfce:
            // their GTK themes, icon packs, wallpapers, and whisker menu live in Recommends!
            else -> "export DEBIAN_FRONTEND=noninteractive; " +
                "rc_guard=; if [ ! -e /usr/sbin/policy-rc.d ]; then printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d && " +
                "chmod 755 /usr/sbin/policy-rc.d && rc_guard=1; fi; " +
                "apt-get update && apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold $pkgs && " +
                "{ apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold $iso || " +
                "{ for p in $iso; do apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold \"\$p\" || true; done; $isoNote; }; }; rc=\$?; " +
                "[ -z \"\$rc_guard\" ] || rm -f /usr/sbin/policy-rc.d; rm -f /root/.config/ryuheart-iso-profile; [ \$rc -eq 0 ]"
        }
        return install + if (b.usesVncServer) " && " + passwordCommand() else ""
    }

    fun passwordCommand() =
        "mkdir -p /root/.vnc && chmod 700 /root/.vnc && vncpasswd /root/.vnc/passwd && " +
            "chmod 600 /root/.vnc/passwd && echo 'VNC password saved.'"

    /** First word of a command, if it is a plain executable name we can check for. */
    private val SHELL_KEYWORDS = setOf("if", "for", "while", "until", "case", "export", "true", "false", "sh", "bash")
    private fun executable(cmd: String): String? =
        cmd.trim().split(Regex("\\s+")).firstOrNull()
            ?.takeIf { it !in SHELL_KEYWORDS && Regex("^[A-Za-z0-9._+-]+$").matches(it) }

    // ---------------------------------------------------------------- Termux:X11 (phone side)

    /**
     * Phone-side (init mount namespace, root): mount the chroot, then start Termux:X11's X server
     * on this chroot's display with TMPDIR/XKB pointing into it. Prints RUNNING, STARTED,
     * NO_X11_APP, X11_UNTRUSTED, NEED_SETUP, MOUNT_FAILED or X11_FAILED.
     */
    fun x11ServerScript(
        dir: String,
        c: Chroot,
        desktop: Boolean = false,
        prefs: GuiDisplayPrefs = GuiDisplayPrefs(),
    ): String {
        val n = display(c)
        val name = x11Name(c)
        val resArgs = if (prefs.externalMonitor1080p) {
            "--es displayResolutionMode exact --es displayResolutionExact 1920x1080 --es forceOrientation landscape"
        } else {
            "--es displayResolutionMode native --es forceOrientation ${prefs.orientation.x11Value}"
        }
        val x11PrefsBlock = if (desktop) """
            # Keep the desktop viewport clear of Android system bars and the camera cutout, and
            # apply the user's touch/clipboard/resolution/extra-keys ergonomics to Termux:X11.
            timeout 4 am broadcast --include-stopped-packages -a $X11_PKG.CHANGE_PREFERENCE \
                -n '$X11_PKG/com.termux.x11.LoriePreferences${'$'}Receiver' \
                --es fullscreen false --es hideCutout false \
                --es touchMode ${prefs.touchMode.x11Value} \
                --es clipboardEnable ${if (prefs.clipboardSync) "true" else "false"} \
                --es showAdditionalKbd ${if (prefs.showExtraKeys) "true" else "false"} \
                $resArgs >/dev/null 2>&1 || true
        """.trimIndent().prependIndent("            ") else ""
        return """
            CHROOT=${c.id}; . $dir/ba-common.sh
            sh $dir/ba-mount.sh >/dev/null 2>&1 || { echo MOUNT_FAILED; exit 2; }
            sock="${'$'}BA_MNT/tmp/.X11-unix/X$n"; log="${'$'}BA_DIR/$name.log"
            apk=${'$'}(/system/bin/pm path $X11_PKG 2>/dev/null | head -n 1 | cut -d: -f2)
            rel_hardened=${'$'}(getprop ro.kaeru.release_hardened 2>/dev/null)
            if [ "${'$'}rel_hardened" != 1 ]; then
                case "${'$'}apk" in
                    /system_ext/*) ;;
                    *)
                        for sys_apk in /system_ext/app/FroggerTermuxX11/FroggerTermuxX11.apk /system_ext/priv-app/FroggerTermuxX11/FroggerTermuxX11.apk; do
                            if [ -f "${'$'}sys_apk" ] && [ ! -L "${'$'}sys_apk" ]; then
                                apk="${'$'}sys_apk"; break
                            fi
                        done
                        ;;
                esac
            fi
            [ -n "${'$'}apk" ] || { echo NO_X11_APP; exit 3; }
            [ -f "${'$'}apk" ] && [ ! -L "${'$'}apk" ] || { echo X11_UNTRUSTED; exit 6; }
            real_apk=${'$'}(readlink -f "${'$'}apk" 2>/dev/null || echo "${'$'}apk")
            [ -f "${'$'}real_apk" ] && [ ! -L "${'$'}real_apk" ] || { echo X11_UNTRUSTED; exit 6; }
            if [ "${'$'}rel_hardened" = 1 ]; then
                case "${'$'}real_apk" in
                    /system_ext/*|/system/*|/product/*) ;;
                    *) echo X11_UNTRUSTED; exit 6 ;;
                esac
            fi
            apk="${'$'}real_apk"
            # ART's app_process linker namespace (clns-1) only permits dlopening JNI libs from
            # /data or /mnt/expand. When Termux:X11 is a preinstalled system_ext APK, copy it
            # into BA_DIR (/data/local/chroots/termux-x11.apk) so libXlorie.so loads cleanly.
            case "${'$'}apk" in
                /data/*|/mnt/expand/*) cp_apk="${'$'}apk" ;;
                *)
                    cp_apk="${'$'}BA_DIR/termux-x11.apk"
                    # Compare content, not mtime: system_ext files carry the fixed build timestamp,
                    # so -nt misses an OTA and the server keeps loading the old copy.
                    if [ ! -s "${'$'}cp_apk" ] || ! cmp -s "${'$'}apk" "${'$'}cp_apk"; then
                        cp -f "${'$'}apk" "${'$'}cp_apk" && chmod 644 "${'$'}cp_apk"
                    fi
                    ;;
            esac
$x11PrefsBlock
            # Arch/BlackArch xkeyboard-config 2.45+ puts XKB in /usr/share/xkeyboard-config-2 and makes
            # /usr/share/X11/xkb an ABSOLUTE symlink -> /usr/share/xkeyboard-config-2, which looks broken
            # outside the chroot! Resolve the real directory inside BA_MNT so both the check and
            # XKB_CONFIG_ROOT work for Arch, Kali, and Alpine.
            xkb=""
            for d in "${'$'}BA_MNT/usr/share/xkeyboard-config-2" "${'$'}BA_MNT/usr/share/X11/xkb"; do
                if [ -d "${'$'}d" ]; then xkb="${'$'}d"; break; fi
                if [ -L "${'$'}d" ]; then
                    tgt=${'$'}(readlink "${'$'}d" 2>/dev/null)
                    case "${'$'}tgt" in
                        /*) [ -d "${'$'}BA_MNT${'$'}tgt" ] && { xkb="${'$'}BA_MNT${'$'}tgt"; break; } ;;
                    esac
                fi
            done
            has_wm=0
            for bin in openbox startxfce4 xterm; do
                if [ -e "${'$'}BA_MNT/usr/bin/${'$'}bin" ] || [ -L "${'$'}BA_MNT/usr/bin/${'$'}bin" ] || [ -e "${'$'}BA_MNT/bin/${'$'}bin" ]; then
                    has_wm=1; break
                fi
            done
            if [ -z "${'$'}xkb" ] || [ "${'$'}has_wm" = 0 ]; then
                echo NEED_SETUP; exit 4
            fi
            mkdir -p "${'$'}BA_MNT/tmp/.X11-unix" && chmod 1777 "${'$'}BA_MNT/tmp" "${'$'}BA_MNT/tmp/.X11-unix" 2>/dev/null || true
            # Note: app_process --nice-name sets argv[0] in /proc/pid/cmdline, while /proc/pid/comm
            # remains "main", and toybox pgrep -f matches newlines inside sh -c scripts. Match argv[0]
            # directly in /proc/[0-9]*/cmdline and verify the socket is live in /proc/net/unix.
            tx11_pids() {
                for f in /proc/[0-9]*/cmdline; do
                    [ -r "${'$'}f" ] || continue
                    line=""
                    read -r line < "${'$'}f" 2>/dev/null || [ -n "${'$'}line" ] || continue
                    case "${'$'}line" in
                        "${'$'}1"*) p=${'$'}{f#/proc/}; echo "${'$'}{p%/cmdline}" ;;
                    esac
                done
            }
            if [ -S "${'$'}sock" ] && [ -n "${'$'}(tx11_pids $name)" ] && grep -q "${'$'}sock" /proc/net/unix 2>/dev/null; then
                echo RUNNING; exit 0
            fi
            # Stop any other chroot's Termux:X11 server (or a stale server whose /tmp was unmounted)
            # so port 7892 and Termux:X11's fullscreen MainActivity bind cleanly to this chroot.
            old_pids=${'$'}(tx11_pids tx11-)
            [ -n "${'$'}old_pids" ] && kill -9 ${'$'}old_pids 2>/dev/null || true
            # Restart the viewer too: its SurfaceView surface stays bound to the killed server, so
            # the new one gets "eglCreateWindowSurface: Cannot allocate resources" and the screen
            # stays black (or frozen on the old desktop). A fresh activity hands over a fresh surface.
            am force-stop $X11_PKG >/dev/null 2>&1 || true
            rm -f "${'$'}sock" "${'$'}BA_MNT/tmp/.X$n-lock"
            TMPDIR="${'$'}BA_MNT/tmp" XKB_CONFIG_ROOT="${'$'}xkb" CLASSPATH="${'$'}cp_apk" \
                setsid /system/bin/app_process / --nice-name=$name com.termux.x11.CmdEntryPoint :$n \
                -nolisten local -nolisten tcp </dev/null >"${'$'}log" 2>&1 &
            i=0; while [ ${'$'}i -lt 30 ] && [ ! -S "${'$'}sock" ]; do sleep 0.5; i=${'$'}((i + 1)); done
            if [ ! -S "${'$'}sock" ] || [ -z "${'$'}(tx11_pids $name)" ]; then
                echo X11_FAILED; tail -n 6 "${'$'}log"; exit 5
            fi
            echo STARTED
        """.trimIndent()
    }

    /** Phone side: disconnect Termux:X11, kill X11 server + WM, and reset /tmp/.X11-unix sockets. */
    fun x11StopScript(dir: String, c: Chroot): String {
        val n = display(c)
        return """
            CHROOT=${c.id}; . $dir/ba-common.sh
            am broadcast -a com.termux.x11.ACTION_STOP -p $X11_PKG >/dev/null 2>&1 || true
            am force-stop $X11_PKG >/dev/null 2>&1 || true
            for f in /proc/[0-9]*/cmdline; do
                [ -r "${'$'}f" ] || continue
                line=""
                read -r line < "${'$'}f" 2>/dev/null || [ -n "${'$'}line" ] || continue
                case "${'$'}line" in
                    tx11-*) p=${'$'}{f#/proc/}; kill -9 "${'$'}{p%/cmdline}" 2>/dev/null || true ;;
                esac
            done
            if [ -f "${'$'}BA_MNT/root/.vnc/openbox$n.pid" ]; then
                kill "${'$'}(cat "${'$'}BA_MNT/root/.vnc/openbox$n.pid" 2>/dev/null)" 2>/dev/null || true
                rm -f "${'$'}BA_MNT/root/.vnc/openbox$n.pid"
            fi
            rm -f "${'$'}BA_MNT/tmp/openbox$n.pid" 2>/dev/null || true
            umount "/data/local/kaeru/dark-overlay/${c.id}/merged/tmp/.X11-unix" 2>/dev/null || true
            rm -f "${'$'}BA_MNT/tmp/.X11-unix/X$n" "${'$'}BA_MNT/tmp/.X$n-lock" \
                  "${'$'}BA_MNT/tmp/.X11-unix/X"* "${'$'}BA_MNT/tmp/.X"*"-lock" 2>/dev/null || true
            mkdir -p "${'$'}BA_MNT/tmp/.X11-unix" && chmod 1777 "${'$'}BA_MNT/tmp" "${'$'}BA_MNT/tmp/.X11-unix" 2>/dev/null || true
            echo STOPPED
        """.trimIndent()
    }

    /** Stop native displays without mounting the chroot or force-stopping the Android viewer. */
    fun managedNativeStopScript(dir: String, c: Chroot): String {
        val n = display(c)
        return """
            CHROOT=${c.id}; . ${Root.q("$dir/ba-common.sh")} || exit 1
            [ -n "${'$'}BA_MNT" ] || exit 1
            cleanup_status=0
            if awk -v m="${'$'}BA_MNT" '${'$'}2 == m { found = 1 } END { exit !found }' /proc/mounts; then
                ba_run_in "${'$'}BA_MNT" /bin/sh -c ${Root.q(vncStopScript(c))} || cleanup_status=1
            fi
            for f in /proc/[0-9]*/cmdline; do
                [ -r "${'$'}f" ] || continue
                name=${'$'}(tr '\000' '\n' 2>/dev/null < "${'$'}f" | head -n 1)
                [ "${'$'}name" = ${Root.q(x11Name(c))} ] || continue
                p=${'$'}{f#/proc/}
                kill -KILL "${'$'}{p%/cmdline}" 2>/dev/null || [ ! -e "${'$'}f" ] || cleanup_status=1
            done
            rm -f "${'$'}BA_MNT/tmp/.X11-unix/X$n" "${'$'}BA_MNT/tmp/.X$n-lock" || cleanup_status=1
            exit "${'$'}cleanup_status"
        """.trimIndent()
    }

    /** Phone side: dismiss the Termux:X11 viewer app. Used by the global Clean / Kill all so the
     *  screen is left clear after every chroot's server has been torn down. */
    fun x11ViewerStopScript() = """
        am broadcast -a com.termux.x11.ACTION_STOP -p $X11_PKG >/dev/null 2>&1 || true
        am force-stop $X11_PKG >/dev/null 2>&1 || true
        echo STOPPED
    """.trimIndent()

    /** Bring up Termux:X11 fullscreen (no data URI / MainActivityTagged redirect, preventing PiP). */
    fun openX11(ctx: Context, c: Chroot): Boolean = try {
        ctx.startActivity(
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(X11_PKG, X11_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
        true
    } catch (e: Exception) {
        runCatching {
            val fallback = ctx.packageManager.getLaunchIntentForPackage(X11_PKG)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (fallback != null) { ctx.startActivity(fallback); true } else false
        }.getOrDefault(false)
    }

    // ---------------------------------------------------------------- VNC (inside the chroot)

    /** Inside the chroot: start Xvnc on this display if needed. Prints NEED_SETUP/NEED_PASSWORD/XVNC_FAILED on failure. */
    fun vncServerScript(c: Chroot, width: Int, height: Int): String {
        val n = display(c)
        return """
            command -v Xvnc >/dev/null || { echo NEED_SETUP; exit 3; }
            mkdir -p /root/.vnc && chmod 700 /root/.vnc
            # Fallback auto-seed: if no VNC password is set, generate a random one so the
            # X11 -> VNC fallback works unattended. The plaintext is saved to passwd.txt
            # (0600; the server binds -localhost only) so it can be retrieved for field use.
            if [ ! -s /root/.vnc/passwd ]; then
                if command -v vncpasswd >/dev/null; then
                    pw=${'$'}(tr -dc 'A-Za-z0-9' < /dev/urandom 2>/dev/null | head -c 10)
                    [ -n "${'$'}pw" ] || pw=ryukaeru
                    if printf '%s\n' "${'$'}pw" | vncpasswd -f > /root/.vnc/passwd 2>/dev/null; then
                        chmod 600 /root/.vnc/passwd
                        printf '%s\n' "${'$'}pw" > /root/.vnc/passwd.txt && chmod 600 /root/.vnc/passwd.txt
                    fi
                fi
                [ -s /root/.vnc/passwd ] || { echo NEED_PASSWORD; exit 4; }
            fi
            pid=${'$'}(cat /root/.vnc/xvnc$n.pid 2>/dev/null)
            if [ ! -S /tmp/.X11-unix/X$n ] || ! kill -0 "${'$'}pid" 2>/dev/null; then
                rm -f /tmp/.X11-unix/X$n /tmp/.X$n-lock
                setsid Xvnc :$n -nolisten local -nolisten tcp -localhost -rfbport ${port(c)} -rfbauth /root/.vnc/passwd -SecurityTypes VncAuth \
                    -geometry ${width}x$height -depth 24 -AlwaysShared </dev/null >/root/.vnc/xvnc$n.log 2>&1 &
                echo ${'$'}! > /root/.vnc/xvnc$n.pid
                i=0; while [ ${'$'}i -lt 20 ] && [ ! -S /tmp/.X11-unix/X$n ]; do sleep 0.5; i=${'$'}((i + 1)); done
                [ -S /tmp/.X11-unix/X$n ] || { echo XVNC_FAILED; tail -n 5 /root/.vnc/xvnc$n.log; exit 5; }
            fi
        """.trimIndent()
    }

    fun vncStopScript(c: Chroot): String {
        val n = display(c)
        return """
            cleanup_failed=0
            for proc in /proc/[0-9]*; do
                [ -r "${'$'}proc/environ" ] || continue
                tr '\000' '\n' 2>/dev/null < "${'$'}proc/environ" |
                    grep -Eq '^RYUHEART_(DESKTOP|DISPLAY_CLIENT)=${c.id}:$n$' || continue
                kill -KILL "${'$'}{proc##*/}" 2>/dev/null || [ ! -d "${'$'}proc" ] || cleanup_failed=1
            done
            pid=${'$'}(cat /root/.vnc/xvnc$n.pid 2>/dev/null)
            case "${'$'}pid" in
                ''|*[!0-9]*) ;;
                *) if [ "${'$'}pid" -gt 1 ] &&
                     [ "${'$'}(cat "/proc/${'$'}pid/comm" 2>/dev/null)" = Xvnc ] &&
                     tr '\000' '\n' 2>/dev/null < "/proc/${'$'}pid/cmdline" | grep -Fxq -- ':$n'; then
                       kill "${'$'}pid" 2>/dev/null || [ ! -d "/proc/${'$'}pid" ] || exit 1
                   fi ;;
            esac
            rm -f /root/.vnc/xvnc$n.pid /root/.vnc/ryuheart-desktop$n.pid /root/.vnc/openbox$n.pid \
                /tmp/.X11-unix/X$n /tmp/.X$n-lock || exit 1
            [ "${'$'}cleanup_failed" = 0 ] || exit 1
            echo STOPPED
        """.trimIndent()
    }

    /** Open this chroot's VNC display in a viewer. False if no installed app handles vnc://. */
    fun openVnc(ctx: Context, c: Chroot): Boolean = try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("vnc://127.0.0.1:${port(c)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** Desktop size for the phone held in landscape, scaled so text stays readable (VNC only). */
    fun size(ctx: Context): Pair<Int, Int> {
        val m = ctx.resources.displayMetrics
        val w = maxOf(m.widthPixels, m.heightPixels)
        val h = minOf(m.widthPixels, m.heightPixels)
        val even = { v: Double -> (v.toInt() / 2) * 2 }
        return even(w / 1.5) to even(h / 1.5)
    }

    // ---------------------------------------------------------------- client (inside the chroot)

    /**
     * Background job run once the desktop is up: replaces the stock XFCE wallpaper with the
     * chroot's own (or a generated branded SVG), leaving any wallpaper the user picked alone.
     */
    /** Android screen facts the in-chroot sizing job needs: density and physical pixel sides. */
    data class Screen(val dpi: Int, val longPx: Int, val shortPx: Int)

    fun screen(ctx: Context): Screen {
        val m = ctx.resources.displayMetrics
        return Screen(m.densityDpi, maxOf(m.widthPixels, m.heightPixels), minOf(m.widthPixels, m.heightPixels))
    }

    // Not trimIndent()ed: it keeps desktopWallpaper's 12-space indent so that function's own
    // trimIndent() still strips it and its RYU_WALLPAPER heredoc terminator lands in column 0.
    private fun desktopScale(s: Screen, prefs: GuiDisplayPrefs): String {
        val forcedPct = if (prefs.externalMonitor1080p) 100 else prefs.scale.percent
        val pctCalc = if (forcedPct != null) {
            "            pct=$forcedPct"
        } else {
            """
            if [ -n "${'$'}xw" ] && [ ${s.dpi} -gt 0 ]; then
                # Compare widths: the viewer's height loses the status bar and key rows, its width doesn't.
                if [ "${'$'}xw" -gt "${'$'}xh" ]; then aw=${s.longPx}; else aw=${s.shortPx}; fi
                pct=${'$'}(( ${s.dpi} * xw * 100 / (aw * 160) ))
            else
                pct=150
            fi
            """.trimIndent().prependIndent("            ")
        }
        return """
            # Proportional sizing: either user-selected scale preset or one XFCE design pixel per
            # Android dp (1/160 in), so panels, icons, text and cursor all scale cleanly together.
            xw=
            if command -v xdpyinfo >/dev/null; then
                dims=${'$'}(xdpyinfo 2>/dev/null | awk '${'$'}1 == "dimensions:" {print ${'$'}2; exit}')
                xw=${'$'}{dims%x*}; xh=${'$'}{dims#*x}
                case "${'$'}xw:${'$'}xh" in *[!0-9:]*|:*|*:) xw= ;; esac
            fi
$pctCalc
            [ "${'$'}pct" -ge 100 ] || pct=100
            [ "${'$'}pct" -le 400 ] || pct=400
            state=/root/.config/ryuheart-scale
            mkdir -p /root/.config && touch "${'$'}state"
            scale_prop() { # channel property type default-when-unset
                cur=${'$'}(xfconf-query -c "${'$'}1" -p "${'$'}2" 2>/dev/null) || cur=
                case "${'$'}cur" in *[!0-9]*|0) cur= ;; esac
                rec=${'$'}(awk -v c="${'$'}1" -v p="${'$'}2" '${'$'}1 == c && ${'$'}2 == p {print ${'$'}3 " " ${'$'}4}' "${'$'}state")
                if [ -n "${'$'}rec" ]; then
                    [ "${'$'}cur" = "${'$'}{rec#* }" ] || return 0
                    base=${'$'}{rec% *}
                else
                    base=${'$'}{cur:-${'$'}4}
                fi
                case "${'$'}base" in ''|0|*[!0-9]*) return 0 ;; esac
                new=${'$'}(( (base * pct + 50) / 100 ))
                if [ "${'$'}new" != "${'$'}cur" ]; then
                    xfconf-query -c "${'$'}1" -p "${'$'}2" -n -t "${'$'}3" -s "${'$'}new" >/dev/null 2>&1 || return 0
                fi
                awk -v c="${'$'}1" -v p="${'$'}2" '!(${'$'}1 == c && ${'$'}2 == p)' "${'$'}state" > "${'$'}state.tmp" &&
                    printf '%s %s %s %s\n' "${'$'}1" "${'$'}2" "${'$'}base" "${'$'}new" >> "${'$'}state.tmp" &&
                    mv "${'$'}state.tmp" "${'$'}state"
            }
            for panel in ${'$'}(xfconf-query -c xfce4-panel -p /panels 2>/dev/null | grep -E '^[0-9]+${'$'}'); do
                scale_prop xfce4-panel "/panels/panel-${'$'}panel/size" uint 28
                scale_prop xfce4-panel "/panels/panel-${'$'}panel/icon-size" uint 20
            done
            scale_prop xsettings /Xft/DPI int 96
            scale_prop xsettings /Gtk/CursorThemeSize int 24
            scale_prop xfce4-desktop /desktop-icons/icon-size uint 48
            # At phone scale the default four-workspace pager pushes the panel's right end (the
            # user menu) off a portrait screen. Drop to one workspace once from the XFCE default.
            ws=${'$'}(xfconf-query -c xfwm4 -p /general/workspace_count 2>/dev/null) || ws=4
            if [ ! -e /root/.config/ryuheart-workspaces ] && [ "${'$'}ws" = 4 ]; then
                xfconf-query -c xfwm4 -p /general/workspace_count -n -t int -s 1 >/dev/null 2>&1 &&
                    touch /root/.config/ryuheart-workspaces
            fi
            """
    }

    /** The phone's zone id (e.g. Europe/London), restricted to characters safe in a shell word. */
    private fun tzId(): String =
        java.util.TimeZone.getDefault().id.takeIf { it.matches(Regex("[A-Za-z0-9_+/-]+")) && ".." !in it } ?: "UTC"

    /** Fixed-offset POSIX TZ for chroots without tzdata (POSIX inverts the sign: UTC-5 is "<-05>5"). */
    private fun tzPosix(): String {
        val m = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000
        val a = kotlin.math.abs(m)
        val name = "%s%02d%s".format(if (m < 0) "-" else "+", a / 60, if (a % 60 != 0) "%02d".format(a % 60) else "")
        val off = "%s%d%s".format(if (m > 0) "-" else "", a / 60, if (a % 60 != 0) ":%02d".format(a % 60) else "")
        return "<$name>$off"
    }

    private fun desktopWallpaper(c: Chroot, n: Int, screen: Screen?, prefs: GuiDisplayPrefs = GuiDisplayPrefs()): String {
        val accent = when (c) {
            Chroot.BLACKARCH -> "#d73339"
            Chroot.KALI -> "#367bf0"
            Chroot.ALPINE -> "#31a6c8"
            Chroot.PARROT -> "#42cdb0"
        }
        val themeCands = when (c) {
            Chroot.KALI -> "Kali-Dark Kali-Light Arc-Dark Adwaita-dark"
            Chroot.PARROT -> "ARK-Dark Ara-Dark Parrot-Dark Arc-Dark Adwaita-dark"
            Chroot.BLACKARCH -> "blackarch-xfce BlackArch Arc-Dark Adwaita-dark"
            Chroot.ALPINE -> "Arc-Dark Adwaita-dark Adwaita"
        }
        val iconCands = when (c) {
            Chroot.KALI -> "Flat-Remix-Blue-Dark Flat-Remix-Blue-Light Papirus-Dark Adwaita"
            Chroot.PARROT -> "maia Papirus-Dark Parrot Adwaita"
            Chroot.BLACKARCH -> "blackarch Papirus-Dark Adwaita"
            Chroot.ALPINE -> "Papirus-Dark Adwaita"
        }
        val cursorCands = when (c) {
            Chroot.KALI -> "Bibata-Modern-Classic Kali-Dark Adwaita"
            Chroot.PARROT -> "Bibata-Modern-Ice Papirus-Dark Adwaita"
            Chroot.BLACKARCH -> "blackarch Adwaita"
            Chroot.ALPINE -> "Adwaita"
        }
        val wallpaperCands = when (c) {
            Chroot.KALI -> "/usr/share/backgrounds/kali-16x9/default /usr/share/backgrounds/kali/kali-layers-16x9.png /usr/share/backgrounds/kali/kali-metal-dark-16x9.png /usr/share/backgrounds/kali/kali-cubism-16x9.jpg /usr/share/desktop-base/kali-theme/wallpaper/contents/images/1920x1080.png /usr/share/backgrounds/kali.png"
            Chroot.PARROT -> "/usr/share/backgrounds/parrot-default.jpg /usr/share/backgrounds/parrot-default.png /usr/share/backgrounds/default.jpg /usr/share/backgrounds/default.png /usr/share/images/desktop-base/default /usr/share/backgrounds/parrot.png"
            Chroot.BLACKARCH -> "/usr/share/backgrounds/blackarch.png /usr/share/blackarch/wallpaper.png /usr/share/blackarch/wallpaper.jpg"
            Chroot.ALPINE -> "/usr/share/backgrounds/alpine.png /usr/share/backgrounds/alpine.jpg"
        }
        return """
            command -v xfconf-query >/dev/null || exit 0
            # Run against the desktop's D-Bus session, not the launching shell's bus.
            for attempt in 1 2 3 4 5 6 7 8 9 10; do
                for proc in /proc/[0-9]*; do
                    [ "${'$'}(cat "${'$'}proc/comm" 2>/dev/null)" = xfdesktop ] || continue
                    env_lines=${'$'}(tr '\000' '\n' 2>/dev/null < "${'$'}proc/environ")
                    printf '%s\n' "${'$'}env_lines" | grep -Fxq 'RYUHEART_DESKTOP=${c.id}:$n' || continue
                    bus=${'$'}(printf '%s\n' "${'$'}env_lines" | sed -n 's/^DBUS_SESSION_BUS_ADDRESS=//p')
                    if [ -n "${'$'}bus" ]; then
                        export DBUS_SESSION_BUS_ADDRESS="${'$'}bus"
                    fi
                    ready=yes
                    break
                done
                [ "${'$'}ready" = yes ] && break
                sleep 1
            done
            [ "${'$'}ready" = yes ] || exit 0
${if (screen == null) "" else desktopScale(screen, prefs)}
            # Prevent screen blanking, DPMS power-off, and unrecoverable root screensaver locks.
            command -v xset >/dev/null 2>&1 && xset s off -dpms s noblank >/dev/null 2>&1 || true
            if [ -x /usr/bin/xfce4-screensaver ]; then
                xfconf-query -c xfce4-screensaver -p /lock/enabled -n -t bool -s false >/dev/null 2>&1 || true
                xfconf-query -c xfce4-screensaver -p /saver/enabled -n -t bool -s false >/dev/null 2>&1 || true
            fi
            xfconf-query -c xfce4-power-manager -p /xfce4-power-manager/dpms-enabled -n -t bool -s false >/dev/null 2>&1 || true
            xfconf-query -c xfce4-power-manager -p /xfce4-power-manager/lock-screen-suspend-hibernate -n -t bool -s false >/dev/null 2>&1 || true
            # Disable software X11 compositing so Termux:X11 & VNC render crisply without black window shadows or lag.
            xfconf-query -c xfwm4 -p /general/use_compositing -n -t bool -s false >/dev/null 2>&1 || true
            # Show Desktop icons (Home, Filesystem, Trash + seeded launchers).
            xfconf-query -c xfce4-desktop -p /desktop-icons/style -n -t int -s 2 >/dev/null 2>&1 || true
            xfconf-query -c xfce4-desktop -p /desktop-icons/file-icons/show-home -n -t bool -s true >/dev/null 2>&1 || true
            xfconf-query -c xfce4-desktop -p /desktop-icons/file-icons/show-filesystem -n -t bool -s true >/dev/null 2>&1 || true
            # Enforce authentic distro GTK theme, window manager theme, icon set & cursor when still on stock XFCE defaults.
            pick_theme() {
                for t in $themeCands; do
                    [ -d "/usr/share/themes/${'$'}t" ] && { echo "${'$'}t"; return 0; }
                done
            }
            pick_icons() {
                for ic in $iconCands; do
                    [ -d "/usr/share/icons/${'$'}ic" ] && { echo "${'$'}ic"; return 0; }
                done
            }
            pick_cursor() {
                for cu in $cursorCands; do
                    [ -d "/usr/share/icons/${'$'}cu/cursors" ] && { echo "${'$'}cu"; return 0; }
                done
            }
            cur_theme=${'$'}(xfconf-query -c xsettings -p /Net/ThemeName 2>/dev/null || true)
            case "${'$'}cur_theme" in
                ''|Xfce|Default|Raleigh|Adwaita)
                    want_theme=${'$'}(pick_theme)
                    if [ -n "${'$'}want_theme" ]; then
                        xfconf-query -c xsettings -p /Net/ThemeName -n -t string -s "${'$'}want_theme" >/dev/null 2>&1 || true
                        if [ -d "/usr/share/themes/${'$'}want_theme/xfwm4" ]; then
                            xfconf-query -c xfwm4 -p /general/theme -n -t string -s "${'$'}want_theme" >/dev/null 2>&1 || true
                        fi
                    fi ;;
            esac
            cur_icons=${'$'}(xfconf-query -c xsettings -p /Net/IconThemeName 2>/dev/null || true)
            case "${'$'}cur_icons" in
                ''|Tango|Rodent|hicolor|Adwaita)
                    want_icons=${'$'}(pick_icons)
                    [ -n "${'$'}want_icons" ] && xfconf-query -c xsettings -p /Net/IconThemeName -n -t string -s "${'$'}want_icons" >/dev/null 2>&1 || true ;;
            esac
            cur_cursor=${'$'}(xfconf-query -c xsettings -p /Gtk/CursorThemeName 2>/dev/null || true)
            if [ -z "${'$'}cur_cursor" ] || [ "${'$'}cur_cursor" = "default" ]; then
                want_cursor=${'$'}(pick_cursor)
                [ -n "${'$'}want_cursor" ] && xfconf-query -c xsettings -p /Gtk/CursorThemeName -n -t string -s "${'$'}want_cursor" >/dev/null 2>&1 || true
            fi
            xfconf-query -c xsettings -p /Xft/Antialias -n -t int -s 1 >/dev/null 2>&1 || true
            xfconf-query -c xsettings -p /Xft/Hinting -n -t int -s 1 >/dev/null 2>&1 || true
            xfconf-query -c xsettings -p /Xft/HintStyle -n -t string -s hintslight >/dev/null 2>&1 || true
            # Locate authentic ISO wallpaper (follow symlinks via -L / -e so Debian alternatives like kali-16x9/default resolve!).
            wallpaper=
            for f in $wallpaperCands; do
                if [ -e "${'$'}f" ] && [ ! -d "${'$'}f" ]; then
                    wallpaper=${'$'}(readlink -f "${'$'}f" 2>/dev/null || echo "${'$'}f")
                    break
                fi
            done
            if [ -z "${'$'}wallpaper" ]; then
                wallpaper=${'$'}(find -L /usr/share/backgrounds /usr/share/desktop-base /usr/share/images/desktop-base /usr/share/blackarch /usr/share/wallpapers -maxdepth 4 -type f 2>/dev/null |
                    grep -Ei '/[^/]*${c.id}[^/]*(/|\.)' | grep -Ei '\.(png|jpe?g|webp|svg)$' |
                    grep -vi 'thumb\|preview\|login\|grub' | head -n 1)
            fi
            if [ -z "${'$'}wallpaper" ]; then
                wallpaper=/root/.vnc/ryuheart-${c.id}.svg
                cat > "${'$'}wallpaper" <<'RYU_WALLPAPER'
            <svg xmlns="http://www.w3.org/2000/svg" width="1920" height="1080" viewBox="0 0 1920 1080">
              <defs><linearGradient id="bg" x2="1" y2="1"><stop stop-color="#080d13"/><stop offset="1" stop-color="#141c28"/></linearGradient></defs>
              <path fill="url(#bg)" d="M0 0h1920v1080H0z"/>
              <path fill="none" stroke="$accent" stroke-width="3" opacity=".45" d="M760 1079 1310 0m-370 1079L1490 0m-370 1079L1670 0m-370 1079L1850 0"/>
              <text x="140" y="565" font-family="sans-serif" font-size="96" font-weight="bold" fill="$accent">${c.label}</text>
            </svg>
            RYU_WALLPAPER
            fi
            # Seed connected monitors (Termux:X11 "builtin", Xvnc "VNC-0", or xrandr output) and update stock XFCE/fallback wallpapers.
            monitors=${'$'}(xrandr --query 2>/dev/null | awk '${'$'}2 == "connected" {print ${'$'}1}')
            for monitor in ${'$'}{monitors:-builtin VNC-0}; do
                base_p="/backdrop/screen0/monitor${'$'}monitor/workspace0"
                cur_w=${'$'}(xfconf-query -c xfce4-desktop -p "${'$'}base_p/last-image" 2>/dev/null || true)
                case "${'$'}cur_w" in
                    ''|*/backgrounds/xfce/*|*/xfce-*.svg|*/xfce-*.png|/root/.vnc/ryuheart-*)
                        xfconf-query -c xfce4-desktop -p "${'$'}base_p/last-image" -n -t string -s "${'$'}wallpaper" >/dev/null 2>&1 || true ;;
                esac
                xfconf-query -c xfce4-desktop -p "${'$'}base_p/image-style" -n -t int -s 5 >/dev/null 2>&1 || true
                xfconf-query -c xfce4-desktop -p "${'$'}base_p/color-style" -n -t int -s 0 >/dev/null 2>&1 || true
            done
            paths=${'$'}(xfconf-query -c xfce4-desktop -l 2>/dev/null |
                grep -E '^/backdrop/.*/(last-image|image-path)$')
            for path in ${'$'}paths; do
                current=${'$'}(xfconf-query -c xfce4-desktop -p "${'$'}path" 2>/dev/null) || continue
                case "${'$'}current" in
                    ''|*/backgrounds/xfce/*|*/xfce-*.svg|*/xfce-*.png|/root/.vnc/ryuheart-*)
                        xfconf-query -c xfce4-desktop -p "${'$'}path" -s "${'$'}wallpaper" >/dev/null 2>&1 || true
                        xfconf-query -c xfce4-desktop -p "${'$'}{path%/*}/image-style" -n -t int -s 5 >/dev/null 2>&1 || true ;;
                esac
            done
            command -v xfdesktop >/dev/null 2>&1 && xfdesktop --reload >/dev/null 2>&1 || true
        """.trimIndent()
    }

    /**
     * Inside the chroot, once the display exists: openbox if it is not running, then [cmd] in
     * the background. Prints STARTED, NEED_TOOL or NO_DISPLAY.
     */
    fun clientScript(
        c: Chroot,
        cmd: String,
        desktop: Boolean = false,
        screen: Screen? = null,
        prefs: GuiDisplayPrefs = GuiDisplayPrefs(),
    ): String {
        val n = display(c)
        val exe = if (desktop) null else executable(cmd)
        val check = if (exe == null) "" else "command -v ${q(exe)} >/dev/null || { echo NEED_TOOL; exit 6; }\n"
        val run = when {
            cmd.isBlank() -> ""
            desktop -> """
                desktop_pid_file=/root/.vnc/ryuheart-desktop$n.pid
                desktop_pid=${'$'}(cat "${'$'}desktop_pid_file" 2>/dev/null)
                # Don't report STARTED (which foregrounds the viewer) until the desktop has
                # actually come up - otherwise the viewer shows a black X root while XFCE paints.
                # Scope readiness to THIS chroot+display: all chroots share Android's PID
                # namespace, so a bare pgrep would match another chroot's panel. Match the
                # inherited RYUHEART_DESKTOP marker instead (same key the restart check uses).
                desk_up() {
                    for d in /proc/[0-9]*/; do
                        case "${'$'}(cat "${'$'}{d}comm" 2>/dev/null)" in
                            xfce4-panel|xfwm4|xterm) ;;
                            *) continue ;;
                        esac
                        tr '\000' '\n' 2>/dev/null < "${'$'}{d}environ" |
                            grep -Fxq 'RYUHEART_DESKTOP=${c.id}:$n' && return 0
                    done
                    return 1
                }
                if ! desk_up && ! { [ -n "${'$'}desktop_pid" ] &&
                   tr '\000' '\n' 2>/dev/null < "/proc/${'$'}desktop_pid/environ" |
                       grep -Fxq 'RYUHEART_DESKTOP=${c.id}:$n'; }; then
                    if ! command -v startxfce4 >/dev/null && ! command -v xterm >/dev/null; then
                        echo NEED_SETUP
                        exit 4
                    fi
                    ${isoProfileApply(c).let { if (it.isEmpty()) ":" else "sh -c ${q(it)} || true" }}
                    # A D-Bus system bus: without it xfce4-power-manager and xfdesktop stall on
                    # failed connects during startup, which is most of the black-screen delay.
                    if command -v dbus-daemon >/dev/null && [ ! -S /run/dbus/system_bus_socket ]; then
                        command -v dbus-uuidgen >/dev/null && dbus-uuidgen --ensure >/dev/null 2>&1 || true
                        mkdir -p /run/dbus
                        dbus-daemon --system --fork >/dev/null 2>&1 || true
                    fi
                    RYUHEART_DESKTOP=${c.id}:$n setsid sh -c ${q(cmd)} </dev/null >/root/.vnc/gui-last.log 2>&1 &
                    desktop_pid=${'$'}!
                    echo "${'$'}desktop_pid" > "${'$'}desktop_pid_file"
                fi
                i=0
                while [ ${'$'}i -lt 40 ]; do
                    desk_up && break
                    if ! kill -0 "${'$'}desktop_pid" 2>/dev/null; then
                        rm -f "${'$'}desktop_pid_file"
                        echo 'Desktop exited before opening a window.'
                        tail -n 5 /root/.vnc/gui-last.log
                        exit 8
                    fi
                    sleep 0.5
                    i=${'$'}((i + 1))
                done
                if [ "${'$'}i" -eq 40 ]; then
                    echo 'Desktop is running but did not become ready within 20 seconds.'
                    tail -n 5 /root/.vnc/gui-last.log
                    exit 8
                fi
                RYUHEART_DISPLAY_CLIENT=${c.id}:$n setsid sh -c ${q(desktopWallpaper(c, n, screen, prefs))} \
                    </dev/null >>/root/.vnc/gui-last.log 2>&1 &
                ${menuSync(c).let { if (it.isEmpty()) ":" else "RYUHEART_DISPLAY_CLIENT=${c.id}:$n setsid sh -c ${q(it)} </dev/null >/root/.vnc/menu-sync.log 2>&1 &" }}
            """.trimIndent() + "\n"
            else -> "RYUHEART_DISPLAY_CLIENT=${c.id}:$n setsid sh -c ${q(cmd)} </dev/null >/root/.vnc/gui-last.log 2>&1 &\n"
        }
        val wantsFullDesktop = "startxfce4" in cmd || "xfce4-session" in cmd
        val wmBlock = if (wantsFullDesktop) {
            """
            if ! command -v startxfce4 >/dev/null 2>&1 && command -v openbox >/dev/null && ! wm_alive; then
                RYUHEART_DISPLAY_CLIENT=${c.id}:$n setsid openbox </dev/null >/root/.vnc/openbox$n.log 2>&1 &
                echo ${'$'}! > /root/.vnc/openbox$n.pid
            fi
            """.trimIndent()
        } else {
            """
            if command -v openbox >/dev/null && ! wm_alive; then
                RYUHEART_DISPLAY_CLIENT=${c.id}:$n setsid openbox </dev/null >/root/.vnc/openbox$n.log 2>&1 &
                echo ${'$'}! > /root/.vnc/openbox$n.pid
            fi
            """.trimIndent()
        }
        return """
            export DISPLAY=:$n HOME=/root USER=root XDG_RUNTIME_DIR=/tmp/runtime-root
            # The chroot has no idea of the phone's timezone: without this its clock reads UTC.
            if [ -f /usr/share/zoneinfo/${tzId()} ]; then export TZ=${tzId()}; else export TZ='${tzPosix()}'; fi
            mkdir -p "${'$'}XDG_RUNTIME_DIR" /root/.vnc && chmod 700 "${'$'}XDG_RUNTIME_DIR" /root/.vnc
            [ -S /tmp/.X11-unix/X$n ] || { echo NO_DISPLAY; exit 7; }
            # The pid file outlives a killed X server and the pid gets reused, so check the name too.
            wm_alive() {
                p=${'$'}(cat /root/.vnc/openbox$n.pid 2>/dev/null)
                [ -n "${'$'}p" ] && [ "${'$'}(cat /proc/${'$'}p/comm 2>/dev/null)" = openbox ]
            }
            $wmBlock
        """.trimIndent() + "\n" + check + run + "echo STARTED\n"
    }

    /** Phone-side script: collects recent Termux:X11 and in-chroot GUI desktop logs for troubleshooting. */
    fun guiLogScript(dir: String, c: Chroot): String {
        val name = x11Name(c)
        return """
            CHROOT=${c.id}; . ${q("$dir/ba-common.sh")} 2>/dev/null || true
            echo "=== ${c.label} Display Status ==="
            echo "Display: :${display(c)} · VNC port: ${port(c)}"
            [ -f "${'$'}BA_MNT/root/.config/ryuheart-iso-profile" ] && echo "ISO profile stamp: ${'$'}(cat "${'$'}BA_MNT/root/.config/ryuheart-iso-profile")" || echo "ISO profile stamp: (not applied yet)"
            echo
            echo "=== Termux:X11 Server Log (${'$'}BA_DIR/$name.log) ==="
            [ -f "${'$'}BA_DIR/$name.log" ] && tail -n 30 "${'$'}BA_DIR/$name.log" || echo "(no server log)"
            echo
            echo "=== Desktop Session Log (/root/.vnc/gui-last.log) ==="
            [ -f "${'$'}BA_MNT/root/.vnc/gui-last.log" ] && tail -n 45 "${'$'}BA_MNT/root/.vnc/gui-last.log" || echo "(no desktop log)"
            echo
            echo "=== Menu Sync Log (/root/.vnc/menu-sync.log) ==="
            [ -f "${'$'}BA_MNT/root/.vnc/menu-sync.log" ] && tail -n 15 "${'$'}BA_MNT/root/.vnc/menu-sync.log" || echo "(no menu sync log)"
        """.trimIndent()
    }

    /** In-chroot script: reads auto-seeded VNC password if present. */
    fun vncPasswordReadScript(): String =
        "if [ -s /root/.vnc/passwd.txt ]; then cat /root/.vnc/passwd.txt; else echo NO_SAVED_PASSWORD; fi"

    const val NO_VIEWER =
        "The display is running, but no app opens vnc:// links. Install a VNC viewer such as AVNC " +
            "(F-Droid), then connect to 127.0.0.1 port %d with your VNC password."

    const val NO_X11 =
        "Termux:X11 is not installed. Get termux-x11-universal-release.apk from the nightly release " +
            "at github.com/termux/termux-x11 (the Termux app itself is not needed), or switch Display to VNC."
}
