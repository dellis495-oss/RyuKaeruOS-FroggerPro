# Ryū KaeruOS System Security Suite (`/system_ext/bin`)

System-wide OS security tooling installed via `PRODUCT_PACKAGES += kaeru_mode` in `device.mk` and initialized at boot by `init.kaeru-security.rc`. Also controllable natively from **Android Settings → Security → Ryū KaeruOS Security** (and Settings → Privacy).

| Tool | Purpose |
|---|---|
| `kaeru-mode` | Switches OS postures (`ops`, `hardened`, `dark`, `lab`, `rf`), manages `iptables`/`ip6tables` fail-closed guards (`KAERU_HARDENED_IN`, `KAERU_DARK_OUT`, `KAERU_AIRGAP_IN/OUT`), RAM-only `tmpfs` workspaces, amnesic `overlayfs` chroots, Tor `NEWNYM`, RF adapters, USB ConfigFS gadgets, and Panic/Burn. |
| `kaeru-mode usb-autoload` | Service (`kaeru_usb_autoload`) that loads the driver for a plugged-in USB Wi-Fi card, Bluetooth dongle, USB-serial bridge (Flipper, Proxmark, UART) or USB Ethernet adapter: Android's ueventd never modprobes on hotplug. Allowlisted adapter drivers only, matched via `modules.alias`; never while the phone is locked; on in `ops`/`lab`/`rf`, off in `hardened`/`dark` (`usb-autoload-set on\|off\|auto`, also in RyuHeart → Wireless & RF). `usb-autoload-check` shows read-only what each device would get. |
| `kaeru-vault` | Creates, unlocks, locks, and cryptographically shreds LUKS2 / `dm-crypt` encrypted ext4 vaults under `/data/local/kaeru/vaults/`, independent of Android's FBE unlock. Automatically closed on `kaeru-mode burn` and `kaeru-bfu` timeout. |
| `kaeru-bfu` | GrapheneOS-style **Auto-Reboot to BFU** (evicts FBE keys from RAM after `BFU_HOURS` continuously locked) and **Lock-Screen USB Data Lockdown** (charging-only while keyguard is locked). |
| `kaeru-compartment` | Qubes-style Android multi-user compartments (`create-dark` ephemeral user, `create-lab` isolated APK detonation user with proxy, `switch`, `wipe`, `wipe-ephemeral`). |
| `kaeru-glyph` | Drives Nothing Phone (4a) Pro's 13×13 Glyph Matrix (`/sys/class/leds/matrix-leds/`) for subtle physical hardware LED cues on security posture changes, warnings, and burn events. |
| `kaeru-button` | Native daemon (`kaeru_button`) listening on the hardware side button (`ai_button`, `gpio-keys` `EV_KEY 250`): short press cycles modes (unlocked), double press activates Dark + Tor guard + Lock + USB lockdown, and 4 s hold (with 1 s haptic/Glyph countdown, release to cancel) or 5× rapid press triggers Hardware Panic / Burn. |
| `kaeru-duress` | Provisions a salted PBKDF2-HMAC-SHA256 lock-screen Duress PIN/Password (`/data/system/kaeru_duress.hash`) verified in constant time by `LockSettingsService`. Entering the duress PIN rejects the unlock like a wrong PIN, locks USB, then by default destroys the storage keys and factory resets (`kaeru-duress factory-reset off` instead wipes only compartments, containers and vaults, then runs `kaeru-mode burn`). |

## Quick Examples (as root)

```sh
kaeru-mode status
kaeru-mode set dark
kaeru-mode tor-start kali && kaeru-mode tor-guard on
kaeru-mode dark-overlay-enter kali
kaeru-mode burn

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
