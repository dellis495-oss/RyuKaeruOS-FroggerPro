# FroggerPro Chroots

System app (`/system_ext/app/RyuHeart`, package `org.froggerpro.ryuheart`) for the
image-based chroots under `/data/local/chroots/`:

The bottom bar has five sections, each with its own pages:

- **Home**: environments with one-tap shells, ADB and terminal status, favorites, recent
  commands, security mode, device health.
- **Linux**
  - *Environments*: status, space, shell, desktop, mount, repair and removal for each chroot.
  - *Packages*: update, install/remove by name, whole-category installs (BlackArch via
    `ba-resolve` + `ba-install`, Kali via `apt install kali-tools-*`), broken packages.
  - *Desktop*: graphical apps on each chroot's own display (see below).
  - *Backup*: backups to a USB drive, checked after writing.
- **Tools**
  - *Workspace*: a role's settings, variables and tools (Red, Blue, Dark, OSINT, Mobile, ...).
    Under *Your tools* you can add a name, command and package of your own to any role.
  - *Recon* and *NetHunter*: recon from the phone itself; services, USB, MAC and exploit search.
  - *Installed*: tools by category (BlackArch `blackarch-*` groups, Kali `kali-tools-*`
    metapackages). Each tool's dialog shows example command lines from tldr-pages (offline, tap one
    to load it into the command field with `<placeholders>` to fill in) and, for commands tldr does
    not cover, the tool's own `--help` / `-h` output (8 s timeout, stdin closed).
- **Devices**
  - *This phone*: every way to debug it (USB, wireless, plain TCP), which computers are
    authorised, revoking one or all of them, and how long an authorisation lasts. TCP can listen
    on this phone only (`tcp:localhost:5555`) or on every network, which asks first.
  - *Connected*: devices found over USB or the network, pairing with a code, and actions for the
    selected one: shell, screenshot, install, sideload, crashes, typing text, restart.
  - *USB*: attached adapters and what the kernel sees.
- **Terminal**: embedded terminal tabs (root, via `su`, inside the chroot) with an extra-keys
  row; a foreground service keeps sessions alive in the background.

Shared pieces:

  - *Favorites*: star a command in a tool's Run dialog or in Recent (or Add one). Tap to run,
    pin to the home screen, reorder. The first three also show when you long-press the app icon.
  - *Graphical tools*: Burp Suite, Wireshark, Zenmap, ZAP, Ghidra, Armitage, Firefox, xterm, or
    any command via **Run on display** in a tool's dialog, with openbox as the window manager.
    Each chroot has its own display (BlackArch `:1`, Kali `:2`). Two display backends:
    - **Termux:X11** (default when `com.termux.x11` is installed): its X server is started as root
      in the phone's own namespace with `TMPDIR` = the chroot's `/tmp` and `XKB_CONFIG_ROOT` = the
      chroot's xkb data (`app_process … com.termux.x11.CmdEntryPoint :<n> -tag <chroot>`), so the
      socket lives in the chroot's `/tmp/.X11-unix`, under `/data/local`, out of other apps'
      reach; each chroot gets its own Termux:X11 window. SELinux stays enforcing; the upstream
      guide's `setenforce 0` is deliberately not used. Unmounting a chroot stops its X server first.
    - **VNC**: TigerVNC `Xvnc` inside the chroot on 127.0.0.1:5901/5902 with a VNC password,
      opened through `vnc://` in a viewer such as AVNC.
    **Setup…** installs openbox, xterm, a font and keyboard data (plus TigerVNC and the VNC
    password for VNC).
  - *Recent*: the last 40 commands, one tap to re-run, star to keep.
  - *Variables*: `TARGET`, `URL`, `DOMAIN`, `IFACE`, `LHOST`, `LPORT`, `WORDLIST` and your own.
    Non-empty ones are exported into every command run from Tools, Home and Share, so saved
    commands can use `"$TARGET"`; **Fill from variables** in the Run dialog swaps matching tldr
    `<placeholders>` for them.
- **Share to Chroots**: share a URL, hostname or IP from any app. It is validated (URL, DNS
  name, IPv4/CIDR or IPv6 only), shown with one-tap actions (nmap, whois, dig, sslscan,
  subfinder, curl, whatweb, nikto, nuclei, sqlmap, gobuster, ffuf, wpscan) in an editable,
  single-quoted command, and nothing runs until you tap Run.
- **Launcher shortcuts**: long-press the icon for *Kali shell* / *BlackArch shell* and the first
  three favorites. Favorite shortcuts carry a random per-install token; a favorite intent without
  it is ignored, so other apps cannot trigger root commands through Chroots.
- **Quick Settings tiles**: *Chroot shell* (root shell in the last-used chroot), plus *Blue Team*,
  *OSINT*, and *Mobile Analyst* tiles that jump straight to each role's quick settings and tools.
  On the lock screen all tiles ask you to unlock first.

ADB code: `AdbCore.kt` parses and builds commands without Android imports (`AdbCoreTest`),
`AdbController.kt` runs them in a chroot, `AdbDiscovery.kt` finds wireless debugging services, and
`AdbKeysMain.kt` is a small `app_process` entry that reads and revokes authorised computers.
Screens are built from the parts in `Ui.kt`; use those instead of new cards.

On Android 17 anything on the local network needs the runtime permission
`ACCESS_LOCAL_NETWORK`; `LanAccess.kt` asks for it where a page needs it.

Root comes from KernelSU-Next: allow root for "Chroots" in the manager's Superuser tab.
Every root command runs in init's mount namespace (`nsenter -t 1 -m`), like the chroot
scripts. It drives the scripts in `device/nothing/FroggerPro/chroots/` (`ba-*.sh` with
`CHROOT=blackarch|kali`), preferring `/system_ext/bin` and falling back to
`/data/local/chroots`.

## App access

Home > *App access* does Shizuku's job without another app: commands with ADB rights (uid 2000), for
RyuHeart itself and for the apps the user allows. Apps made for Shizuku work with it unchanged,
unless they insist on finding the package `moe.shizuku.privileged.api`.

- `AccessMain` is the service: a process of the shell user started through `app_process`, never part
  of the app process. It hands its Binder to RyuHeart and to every running app that requests
  `moe.shizuku.manager.permission.API_V23`, through their `<package>.shizuku` providers.
- `AccessShell` is the live shell: "ADB shell" in RyuHeart's terminal and, as `rish`, any other
  terminal app (Home > App access > Other terminals copies the setup). It runs as the terminal app,
  asks `AccessShellReceiver` for the service and then the user for permission like every other app.
  `native-pty/ryupty.c` is the real terminal at both ends; without one, `rish -c` uses plain pipes.
- Kaeru apps use `KaeruAccess` in `KaeruCommon`: Privacy Audit (freeze, force stop, app ops, wipe),
  Net (connections), Recon (neighbours) and Files (Android/data). It asks for App access first and
  falls back to root. Blocking single components, other apps' caches and firewall rules stay root only.
- Starting it: with root (it still runs as uid 2000, so allowed apps never get root), through this
  phone's own Wireless debugging with a one-time pairing code (`AccessSetupService`,
  `native-adb/`), or with a command typed on a computer. "Turn on by itself" repeats that after a
  restart; without root it grants RyuHeart `WRITE_SECURE_SETTINGS` for it.
- Every app starts without access. `AccessRequestActivity` asks; only the shell user and the system
  can open it, and it shows nothing unless the service confirms the question. Answers are kept in
  `/data/local/tmp/ryuheart-access/` by uid, package and signing certificate (`AccessGrants`).
  An allowed app is as powerful as ADB, so it could also change those answers.
- After an update of RyuHeart the service restarts itself from the new APK; after removal it ends.

## Standalone build (other phones)

`frogger-build/build-standalone-ryuheart.sh` builds **RyuHeartStandalone**: the same sources with
package `org.froggerpro.ryuheart.standalone` (so it never shadows this system app) and its own
signing key (`.android-certs/ryuheart-standalone`, not the ROM releasekey that also signs OTAs).
Its manifest is generated from this one (`ryuheart_standalone_manifest`), renaming the Shizuku
provider authority and AndroidX's `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` to the
`.standalone` package. Root-only ROM helpers such as `kaeru-compartment` name the system app,
`org.froggerpro.ryuheart`.

Until 2026-11-27 the system app was `FroggerChroots` / `org.froggerpro.chroots` and the standalone
app `org.froggerpro.ryuheart`; both IDs changed, so existing installs are new apps to Android.

## License

GPL-3.0-only. The embedded terminal is Termux's `terminal-emulator` and `terminal-view`
from termux-app **v0.118.3** (GitHub release tarball, SHA-256
`5511ed1b9470be051181173d7571b6b66faea56c79a5fe7e2fc613cc432dd394`), copied unmodified into
`third_party/termux/` (tests and Gradle files removed). termux-app is GPLv3; those two
libraries contain Apache-2.0 code from Jack Palevich's Android Terminal Emulator — see
`third_party/termux/LICENSE-termux.md`. If you distribute a ROM containing this app, provide
this source alongside it.

### tldr-pages

`assets/tldr/` holds the English `common` and `linux` pages of tldr-pages **v2.3**
(`tldr-pages.en.zip` from the GitHub release, SHA-256
`d44b373c5f5aff9268b3286790173f8dc97e78eebd50210994747b5762826ba0`), packed into one file by
`tools/pack-tldr.py <extracted-dir> v2.3 assets/tldr`. Copyright the tldr-pages team and
contributors, licensed CC BY 4.0 (`assets/tldr/LICENSE.md`); the app credits them under every
example list. To update, download a newer `tldr-pages.en.zip`, extract it to an empty directory
and rerun the script.
