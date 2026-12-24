# Ryū KaeruOS System Security Suite (`/system_ext/bin`)

System-wide OS security tooling installed via `PRODUCT_PACKAGES += kaeru_mode` in `device.mk` and initialized at boot by `init.kaeru-security.rc`. Also controllable natively from **Android Settings → Security → Ryū KaeruOS Security** (and Settings → Privacy).

| Tool | Purpose |
|---|---|
| `kaeru-mode` | Switches OS postures (`ops`, `hardened`, `dark`, `lab`, `rf`), manages `iptables`/`ip6tables` fail-closed guards (`KAERU_HARDENED_IN`, `KAERU_DARK_OUT`, `KAERU_AIRGAP_IN/OUT`), RAM-only `tmpfs` workspaces, amnesic `overlayfs` chroots, Tor `NEWNYM`, RF adapters, USB ConfigFS gadgets, and Panic/Burn (`burn` runs `kaeru-burn`). |
| `kaeru-mode selinux-guard` | Service (`kaeru_selinux_guard`, every 30 s): restores SELinux Enforcing, puts the Hardened/Dark/Airgap firewall rules back if something removes them, restarts the `kaeru-bfu` watchdog if it died, and records foothold alerts. |
| `kaeru-mode usb-autoload` | Service (`kaeru_usb_autoload`) that loads the driver for a plugged-in USB Wi-Fi card, Bluetooth dongle, USB-serial bridge (Flipper, Proxmark, UART) or USB Ethernet adapter: Android's ueventd never modprobes on hotplug. Allowlisted adapter drivers only, matched via `modules.alias`; never while the phone is locked; on in `ops`/`lab`/`rf`, off in `hardened`/`dark` (`usb-autoload-set on\|off\|auto`, also in RyuHeart → Wireless & RF). `usb-autoload-check` shows read-only what each device would get. |
| `kaeru-burn` | Erases Android and Linux: arms the recovery wipe, deletes vaults, containers and `/data/media`, overwrites and discards `ryu_linux` / `ryu_rootfs`, destroys the storage keys, then reboots to recovery, where `recovery/kaeru-burn-wipe.sh` discards userdata and metadata. `kaeru-burn plan` only shows what it would do. Spare flash blocks can still hold old Linux data, because Linux is not encrypted; a USB backup drive is only locked. |
| `kaeru-vault` | Creates, unlocks, locks, and cryptographically shreds LUKS2 / `dm-crypt` encrypted ext4 vaults under `/data/local/kaeru/vaults/`, independent of Android's FBE unlock. Automatically closed on `kaeru-mode burn` and `kaeru-bfu` timeout. |
| `kaeru-bfu` | GrapheneOS-style **Auto-Reboot to BFU** (evicts FBE keys from RAM after `BFU_HOURS` continuously locked) and **Lock-Screen USB Data Lockdown** (charging-only while keyguard is locked). Follows the user on screen, so a locked Private Space or background compartment does not count as a locked phone. Reboots only a phone that was unlocked since boot. |
| `kaeru-compartment` | Qubes-style Android multi-user compartments (`create-dark` ephemeral user, `create-lab` isolated APK detonation user with proxy, `switch`, `wipe`, `wipe-ephemeral`). |
| `kaeru-glyph` | Drives Nothing Phone (4a) Pro's 13×13 Glyph Matrix (`/sys/class/leds/matrix-leds/`) for subtle physical hardware LED cues on security posture changes, warnings, and burn events. |
| `kaeru-button` | Native daemon (`kaeru_button`) listening on the hardware side button (`ai_button`, `gpio-keys` `EV_KEY 250`): short press cycles modes (unlocked), double press activates Dark + Tor guard + Lock + USB lockdown, and 4 s hold (with 1 s haptic/Glyph countdown, release to cancel) or 5× rapid press triggers Hardware Panic / Burn. |
| `kaeru-duress` | Provisions a salted PBKDF2-HMAC-SHA256 lock-screen Duress PIN/Password (`/data/system/kaeru_duress.hash`) verified in constant time by `LockSettingsService`. Entering the duress PIN rejects the unlock like a wrong PIN, locks USB, then by default runs `kaeru-burn`, keys first (`kaeru-duress factory-reset off` instead wipes only compartments, containers and vaults, then runs `kaeru-mode burn`). |

## What the firewall guards cover

| Guard | This phone's traffic | Hotspot, USB tethering and VM traffic |
|---|---|---|
| Hardened | Inbound: replies only. Outbound: open | Not filtered |
| Dark | Outbound only through Tor, a VPN tunnel (`tun`/`wg`), DHCP and, unless switched off, carrier voice (IMS) | Blocked |
| Lab airgap | Loopback only | Blocked |

While a Dark guard is rebuilt, outbound traffic is held, so nothing leaves on the clear network in between. If the rebuild fails in Dark mode, the phone stays offline until it succeeds or you leave Dark. An app's own Tor passes only for the packages in `TOR_APP_PKGS`: a process that merely calls itself `tor` does not.

Not covered: traffic between power-on and `boot_completed`, before `boot-init` has loaded the rules.

## Exploit protection switches

`kaeru-mode exploit-prot` sets properties that the zygote reads (framework patch 0026), so a change applies to apps started afterwards. What each one really does:

| Switch | Effect |
|---|---|
| `jit off` | No JIT compilation in apps. |
| `dcl strict` | Apps outside `/system` run without their precompiled (OAT) code. It does not stop an app from loading its own dex or native code. |
| `zero-init` | Zeroes native heap memory in 32-bit apps. 64-bit apps use `hardened_malloc`, which zeroes freed memory either way. |
| `native-debug off` | Default on user builds. Also stops `adb shell` profilers from attaching to apps that allow profiling. Apps built as debuggable stay debuggable; other apps are never debuggable, whatever the switch says. |

Per-app overrides and the `dcl` exemptions need patch 0108 (FroggerPro-build, `patches-gmscompat/`). Without it, an app can dodge them by choosing its own process name.

## Tests

`bash security-modes/tests/run-host-tests.sh` runs on a computer, without a phone. The firewall tests use real rules in a throwaway network namespace.

## Quick Examples (as root)

```sh
kaeru-mode status
kaeru-mode set dark
kaeru-mode tor-start kali && kaeru-mode tor-guard on
kaeru-mode dark-overlay-enter kali
kaeru-mode burn   # erases Android and the Linux system, then factory resets

kaeru-vault create engagement1 1024
kaeru-vault open engagement1
kaeru-vault close engagement1

kaeru-bfu set-hours 18
kaeru-bfu usb-lockdown on

kaeru-compartment create-dark
kaeru-compartment create-lab "APK Lab" 127.0.0.1:8080
kaeru-compartment list

kaeru-glyph status
```
