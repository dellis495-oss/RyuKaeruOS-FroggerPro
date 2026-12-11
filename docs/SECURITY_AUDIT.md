# FroggerPro and RyuHeart security audit

## ROM release controls

- A FroggerPro `user` build defaults to release hardening in [BoardConfig.mk](../BoardConfig.mk) and [device.mk](../device.mk). Release hardening requires the local private AVB key and disables baked host ADB keys, early ADB diagnostics and the shell-readable panic dump. The rebuilt sandboxed-GApps OTA passed its SHA-256 check. The staged build reports `ro.debuggable=0` and `ro.adb.secure=1`. All three vbmeta images have flags of zero, and AVB verification of the target files passed against the build key, including the chained partition signatures and hashtrees.
- `FROGGER_GAPPS=sandboxed` is the only GApps mode. The `sideload` mode (writable ext4 system partitions and AVB flags 3) and the `none`/`gms` modes were removed, and any other value stops the build. The fstab no longer carries ext4 fallbacks for system, system_ext and product. Sandboxed builds package the GmsCompat layer and leave AVB enabled. Bootloader lock and the installed key still determine the phone's actual Verified Boot state.
- The selected app signing certificate and local platform certificate differ from their corresponding public AOSP certificates. This comparison checks certificate identity only.
- [fstab.qcom](../fstab.qcom) associates first-stage dynamic partitions with the chained system and vendor vbmeta images.
- USB HID gadget nodes (`/dev/hidg*`) are no longer world-writable (0660 root). KaeruDolphy writes them through root, so app access is unchanged.
- The connected phone exposed a root ADB session even though the installed user build reported `ro.debuggable=0` and `ro.secure=1`. The live `adbd` process had UID 0 in KernelSU's domain. The monitor now checks the daemon's effective UID independently of build properties.
- The ROM debloat list excludes Android’s Easter egg, the Basic Dreams and Photo Table screensavers, the built-in print service, the WAP push manager and the live wallpaper picker. The print spooler stays for apps that call Android’s print API, and Canvas stays as the screenshot editor. Standalone RyuHeart is packed separately with its own signing key. Its build output is stored outside the ROM partition staging tree.

## RyuHeart findings

- The ROM and standalone APK declared the same status-provider authority, which blocks installing them together. The standalone manifest generator now namespaces that authority with the standalone package.
- EXIF inspection accepts Android content-provider URIs. This prevents Android’s content resolver from opening raw file URIs with RyuHeart’s filesystem permissions when another app shares an image.
- Shared text is bounded before parsing. Invalid Android intent parcels and incompatible extra types show an error without closing RyuHeart.
- USB restore checksum verification now hashes the expected archive files and compares the result with the manifest. It declines symbolic-link inputs and checks an app archive before replacing the app’s data. Restore verifies the APK’s expected package through Android’s package manager and skips system packages. Checksums detect corruption and assume the user trusts the backup drive.
- The Kaeru bridge retains signature protection and the status provider retains its read-only interface. The existing bridge static checks passed. Chroot, radio, and standalone workflows still require functional tests on hardware.

## Intrusion monitoring

The ROM starts the monitor after Android completes boot. Security Center shows the monitor state and alerts from the current boot. Use its refresh action to reload the snapshot. The monitor samples ADB and SELinux every 30 seconds and checks the bootloader and Verified Boot state at startup. It detects a root ADB daemon in every posture and records ADB exposure in Dark and Hardened modes. It distinguishes an unauthorized SELinux change that was recovered successfully from a failed recovery.

Events are bounded to one record and one successful notification post per signal per boot. Event files under `/data/local/kaeru/intrusion` are root-only. The guard also writes a warning to the Android log and queues notifications until the owner’s credential-encrypted storage becomes available. It posts using the Android shell UID because Android cannot resolve UID 0 to a package. Security Center reads the records through its existing root status command. Android notification settings may suppress notifications.

These checks detect specific signs of weakened security. A transient state between samples or a change made by an attacker who already controls the kernel or root can escape detection. Hardware validation needs a boot of the updated ROM and access to its Security Center.

### Foothold monitoring

Beyond ADB and SELinux, the monitor watches where spyware and attackers persist:

| Signal | Check | Baseline |
| --- | --- | --- |
| `system_mount` | Mounts over system, system_ext, product, vendor or odm after boot | per boot |
| `root_grants` | KernelSU allowlist or Magisk database changed (hash only) | persistent |
| `accessibility`, `notification_listener`, `input_method` | New entries in the matching Settings.Secure lists | persistent |
| `device_admin` | New device admin, device owner or profile owner | persistent |
| `always_on_vpn` | Always-on VPN app changed | persistent |
| `user_ca` | User-installed CA certificate added | persistent |
| `new_user` | New user or work profile | persistent |
| `setuid_tmp` | setuid or setgid file in `/data/local/tmp` | none (any) |
| `instrumentation` | Frida server process or default ports 27042/27043 | none (any) |
| `net_listener` | New non-loopback TCP listener in Dark or Hardened mode | per boot |

The first sight of a list is stored silently, so installing the update does not raise alerts for existing apps. A later addition records one alert naming up to three added entries, then becomes the new baseline. Removals move the baseline without an alert. Persistent baselines also catch changes made while the phone was off. Mount, root-grant, setuid, Frida and listener checks run every 30 seconds; the Settings and package checks run every 2 minutes and whenever adbd starts. Security Center shows each alert with its detail line.

## Verification coverage

The first monitoring OTA booted on slot B. The daemon reported running, stored the boot-integrity event in a root-only file and logged it for the unlocked bootloader observed on the phone. A live validation of the follow-up detector recorded the running root ADB daemon and posted the alert under Android’s shell identity. The focused instrumentation run passed 24 checks covering the bridge, root helpers, format strings, OCI download integrity and privacy posture. USB backup shell checks used temporary regular and split gzip archives and checked package scoping, invalid manifests and symbolic links.

The debloated build `1796944341` booted on slot A and passed all 24 checks again. RyuHeart’s Security Center showed both live alerts and the running monitor. The four removed app APKs were absent on the phone. Both events were recorded before the first unlock. An isolated Android-shell check verified that the subsequent notification queue waits for owner storage, posts both alerts and records each successful post.

## Remaining bundled apps

The packaged target files contain 132 app APKs, including 68 under privileged app directories. The manifest review covered explicit debugging, backup, cleartext and exported-component declarations. Zero inspected APKs explicitly enable debugging. The review also checked selected source and bytecode for the ROM’s custom apps and store extensions. Android platform and vendor apps received manifest review.

| Area | Finding |
| --- | --- |
| KaeruLauncher | The privileged release APK exports the Compose preview activity through a tooling dependency. Production packaging should exclude that preview endpoint. The launcher’s customization provider separately enforces caller permissions or an allowed signer in code. |
| KaeruDolphy | The local HTTP server is user-started and serves plaintext on external interfaces; request input and queued clients are bounded. Android's HTTP stack refuses cleartext for the whole app (network security config, system CAs only). IPP printing, the only plain-HTTP client, uses a raw-socket POST that refuses non-LAN addresses and CR/LF in the path. A user plugin that declares the root permission runs only after the owner approves its exact SHA-256; any edit asks again. |
| Store extensions | The 2019 NetHunter Store and its privileged extension were removed. F-Droid's privileged extension is built only with `KAERU_PRIVILEGED_STORES=true`. F-Droid and NetHunter each included a privileged extension authorized to install and delete packages. APK signature verification passed. The service code checks the caller’s package and signer, and both bundled clients match their respective allowlists. Each extension is optional for a profile that uses Android’s installer prompts. |
| eSIM, keyboard and glyph | The eSIM boot receiver rejects actions other than Android’s protected boot broadcasts, and its service is private. The keyboard’s IME and glyph’s notification listener retain Android bind permissions. The glyph cue receiver requires its declared custom permission. |
| Offline and privacy apps | KaeruFiles, KaeruKeyboard and KaeruPrivacyAudit declare no Internet permission. KaeruFiles does request broad file access for its file-manager functions. Packaged Aegis, Fossify Gallery, Fossify Messages and WiFi Analyzer explicitly allow backup. Their individual data rules determine which files can be copied. |
| App overlap | KaeruRecon is now a library inside RyuHeart (Recon → Wireless / RF), not a separate app. The standalone KaeruRecon APK target remains. KaeruDolphy provides hardware and local-service features, including NFC and USB support. Termux:X11 provides RyuHeart’s graphical sessions. KaeruVanadiumWebView is the system WebView. These dependencies and the bundled app stores were retained. |

## December 2026 hardening round

- Intrusion monitor: init starts a one-shot `kaeru-mode intrusion-check` the moment `adbd` starts or an ADB TCP/TLS port is set, so ADB exposure is recorded without waiting for the 30-second sample. Event and receipt temp files are per-process to avoid races between the guard and the one-shot.
- SELinux `dontaudit` rules were reviewed. Each covers documented, non-functional noise (kmsg printk, debugfs probes, firmware loader on vfat mounts, platform log/property probes) and none hides a needed permission.
- `/dev/gunyah` stays 0666: it matches the stock vendor `ueventd.rc`, and SELinux restricts access.
- Debloat also removes AudioFX, Bluetooth MIDI and LineageOS Profiles.
- Kaeru apps share one root-shell helper, `KaeruRoot` in KaeruCommon, with quoting, bounded output, timeouts and stdin for secrets. KaeruFiles, KaeruPrivacyAudit and RyuHeart's quoting use it.
- New instrumentation tests: `KaeruDolphyTests` (LAN-only HTTP, cleartext policy, root-plugin approval) and `KaeruFilesTests` `RootQuotingTest`.
