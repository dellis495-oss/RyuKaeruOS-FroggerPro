# FroggerPro Chroots

System app (`/system_ext/app/RyuHeart`, package `org.froggerpro.ryuheart`) for the
image-based chroots under `/data/local/chroots/`:

- **Chroots**: BlackArch and Kali status (image, mount, binds, space, packages), Shell,
  Mount / Unmount (Kali: Unbind only, its image stays mounted for NetHunter), Update.
- **Tools**: installed tools by category (BlackArch `blackarch-*` groups, Kali `kali-tools-*`
  metapackages) with descriptions and commands; run any command in a terminal. Each tool's
  dialog shows example command lines from tldr-pages (offline, tap one to load it into the
  command field with `<placeholders>` to fill in) and, for commands tldr does not cover, the
  tool's own `--help` / `-h` output read from the chroot (8 s timeout, stdin closed).
- **Packages**: update, install/remove by name, whole-category installs (BlackArch via
  `ba-resolve` + `ba-install`, Kali via `apt install kali-tools-*`), failure lists.
- **Terminal**: embedded terminal tabs (root, via `su`, inside the chroot) with an extra-keys
  row; a foreground service keeps sessions alive in the background.

- **Quick** (first tab): fast access to what you use most.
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
    Non-empty ones are exported into every command run from Tools, Quick and Share, so saved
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

Root comes from KernelSU-Next: allow root for "Chroots" in the manager's Superuser tab.
Every root command runs in init's mount namespace (`nsenter -t 1 -m`), like the chroot
scripts. It drives the scripts in `device/nothing/FroggerPro/chroots/` (`ba-*.sh` with
`CHROOT=blackarch|kali`), preferring `/system_ext/bin` and falling back to
`/data/local/chroots`.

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
