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
enum class GuiBackend(val label: String) { X11("Termux:X11"), VNC("VNC") }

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
            c.usesPacman -> "openbox xterm ttf-dejavu xkeyboard-config xfce4 dbus"
            c.usesApk -> "openbox xterm font-dejavu xkeyboard-config xfce4 xfce4-terminal dbus dbus-x11"
            else -> "openbox xterm fonts-dejavu-core xkb-data xfce4 dbus dbus-x11 synaptic"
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

    fun setupCommand(c: Chroot, b: GuiBackend): String {
        val pkgs = setupPackages(c, b)
        val install = when {
            // -Syu, not -Sy: a refresh without upgrading is a partial upgrade, unsupported on Arch.
            c.usesPacman -> "pacman -Syu --noconfirm --needed $pkgs"
            c.usesApk -> "apk update && apk add $pkgs"
            else -> "export DEBIAN_FRONTEND=noninteractive; apt-get update && apt-get install -y $pkgs"
        }
        return install + if (b == GuiBackend.VNC) " && " + passwordCommand() else ""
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
    fun x11ServerScript(dir: String, c: Chroot): String {
        val n = display(c)
        val name = x11Name(c)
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
            if awk -v m="${'$'}BA_MNT" '${'$'}2 == m { found = 1 } END { exit !found }' /proc/mounts; then
                chroot "${'$'}BA_MNT" /bin/sh -c ${Root.q(vncStopScript(c))} || exit 1
            fi
            for f in /proc/[0-9]*/cmdline; do
                [ -r "${'$'}f" ] || continue
                name=${'$'}(tr '\000' '\n' < "${'$'}f" 2>/dev/null | head -n 1)
                [ "${'$'}name" = ${Root.q(x11Name(c))} ] || continue
                p=${'$'}{f#/proc/}
                kill -KILL "${'$'}{p%/cmdline}" 2>/dev/null || [ ! -e "${'$'}f" ] || exit 1
            done
            rm -f "${'$'}BA_MNT/tmp/.X11-unix/X$n" "${'$'}BA_MNT/tmp/.X$n-lock"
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
            pid=${'$'}(cat /root/.vnc/xvnc$n.pid 2>/dev/null)
            case "${'$'}pid" in
                ''|*[!0-9]*) ;;
                *) if [ "${'$'}pid" -gt 1 ] &&
                     [ "${'$'}(cat "/proc/${'$'}pid/comm" 2>/dev/null)" = Xvnc ] &&
                     tr '\000' '\n' < "/proc/${'$'}pid/cmdline" 2>/dev/null | grep -Fxq -- ':$n'; then
                       kill "${'$'}pid" 2>/dev/null || [ ! -d "/proc/${'$'}pid" ] || exit 1
                   fi ;;
            esac
            rm -f /root/.vnc/xvnc$n.pid /tmp/.X11-unix/X$n /tmp/.X$n-lock && echo STOPPED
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
     * Inside the chroot, once the display exists: openbox if it is not running, then [cmd] in
     * the background. Prints STARTED, NEED_TOOL or NO_DISPLAY.
     */
    fun clientScript(c: Chroot, cmd: String, desktop: Boolean = false): String {
        val n = display(c)
        val exe = if (desktop) null else executable(cmd)
        val check = if (exe == null) "" else "command -v ${q(exe)} >/dev/null || { echo NEED_TOOL; exit 6; }\n"
        val run = when {
            cmd.isBlank() -> ""
            desktop -> """
                desktop_pid_file=/root/.vnc/ryuheart-desktop$n.pid
                desktop_pid=${'$'}(cat "${'$'}desktop_pid_file" 2>/dev/null)
                if [ -n "${'$'}desktop_pid" ] &&
                   tr '\000' '\n' < "/proc/${'$'}desktop_pid/environ" 2>/dev/null |
                       grep -Fxq 'RYUHEART_DESKTOP=${c.id}:$n'; then
                    echo STARTED
                    exit 0
                fi
                if ! command -v startxfce4 >/dev/null && ! command -v xterm >/dev/null; then
                    echo NEED_SETUP
                    exit 4
                fi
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
                # Don't report STARTED (which foregrounds the viewer) until the desktop has
                # actually come up - otherwise the viewer shows a black X root while XFCE paints.
                # Scope readiness to THIS chroot+display: all chroots share Android's PID
                # namespace, so a bare pgrep would match another chroot's panel. Match the
                # inherited RYUHEART_DESKTOP marker instead (same key the restart check uses).
                desk_up() {
                    for d in /proc/[0-9]*/; do
                        case "${'$'}(cat "${'$'}{d}comm" 2>/dev/null)" in
                            xfce4-panel|xfwm4|openbox) ;;
                            *) continue ;;
                        esac
                        tr '\000' '\n' < "${'$'}{d}environ" 2>/dev/null |
                            grep -Fxq 'RYUHEART_DESKTOP=${c.id}:$n' && return 0
                    done
                    return 1
                }
                i=0
                while [ ${'$'}i -lt 40 ]; do
                    if ! kill -0 "${'$'}desktop_pid" 2>/dev/null; then
                        rm -f "${'$'}desktop_pid_file"
                        echo 'Desktop exited before opening a window.'
                        tail -n 5 /root/.vnc/gui-last.log
                        exit 8
                    fi
                    desk_up && break
                    sleep 0.5
                    i=${'$'}((i + 1))
                done
            """.trimIndent() + "\n"
            else -> "setsid sh -c ${q(cmd)} </dev/null >/root/.vnc/gui-last.log 2>&1 &\n"
        }
        val wantsFullDesktop = "startxfce4" in cmd || "xfce4-session" in cmd
        val wmBlock = if (wantsFullDesktop) {
            """
            if ! command -v startxfce4 >/dev/null 2>&1 && command -v openbox >/dev/null && ! wm_alive; then
                setsid openbox </dev/null >/root/.vnc/openbox$n.log 2>&1 &
                echo ${'$'}! > /root/.vnc/openbox$n.pid
            fi
            """.trimIndent()
        } else {
            """
            if command -v openbox >/dev/null && ! wm_alive; then
                setsid openbox </dev/null >/root/.vnc/openbox$n.log 2>&1 &
                echo ${'$'}! > /root/.vnc/openbox$n.pid
            fi
            """.trimIndent()
        }
        return """
            export DISPLAY=:$n HOME=/root USER=root XDG_RUNTIME_DIR=/tmp/runtime-root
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

    const val NO_VIEWER =
        "The display is running, but no app opens vnc:// links. Install a VNC viewer such as AVNC " +
            "(F-Droid), then connect to 127.0.0.1 port %d with your VNC password."

    const val NO_X11 =
        "Termux:X11 is not installed. Get termux-x11-universal-release.apk from the nightly release " +
            "at github.com/termux/termux-x11 (the Termux app itself is not needed), or switch Display to VNC."
}
