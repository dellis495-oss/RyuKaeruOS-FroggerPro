# Ryū KaeruOS™ — Nothing Phone (4a) Pro (`FroggerPro`)

Copyright (C) 2026 ReapinOnline (`reaper@reapingonline.org`, https://reapingonline.org)

Official device tree, native Kaeru security applications, and system-wide hardening suite for
**Ryū KaeruOS™** on the **Nothing Phone (4a) Pro** (`A069P` / `FroggerPro`, Qualcomm SM7750 /
`kera`, Android 17 / LineageOS 24.0 base, Linux GKI 6.6).

## Highlights

- **Tier 1 Memory & Kernel Hardening:** GrapheneOS `hardened_malloc` (tuned for ARM64 39-bit VA
  with automatic Scudo fallback for vendor HALs and SurfaceFlinger), read-only page-aligned Bionic
  stack canaries, randomized `kmalloc` caches, `ZERO_CALL_USED_REGS`, SHA-256 module signing,
  TCP SYN cookies, and runtime 24-bit `mmap` ASLR.
- **Tier 2 & 3 Exploit Protections:** Pthread guard pages & secondary stack randomization,
  GrapheneOS Vanadium WebView, native heap zero-init, `PR_SET_DUMPABLE=0` ptrace lockdown,
  global + per-app Zygote overrides for ART JIT disable and strict DCL, and persistent per-app
  `iptables` network + `appops` sensor/clipboard sandboxing.
- **Physical Security Controls:** Hardware side-button daemon (`kaeru-button`, `EV_KEY 250`)
  for posture cycling, instant Dark + Tor + Lock + USB lockdown, and Hardware Panic / Burn;
  lock-screen Duress PIN (`kaeru-duress`, PBKDF2-HMAC-SHA256) with optional instant 16 MiB
  LUKS2 vault header shred; BFU auto-reboot and lock-screen USB data lockdown (`kaeru-bfu`).
- **Native Kaeru Suite (Kotlin / Compose):** `RyuHeart` (security center + Kali, BlackArch,
  Parrot, and Alpine chroot manager with Termux:X11/VNC), `KaeruPrivacyAudit`, `KaeruDolphy`,
  `KaeruFiles`, `KaeruRecon`, `KaeruOSINT`, and `KaeruGlyph`.

## Related Repositories

| Repository | Purpose | License |
|---|---|---|
| [`RyuKaeruOS-FroggerPro`](https://github.com/dellis495-oss/RyuKaeruOS-FroggerPro) | Device tree, Kaeru apps & security suite | Apache-2.0 & GPL-3.0-only |
| [`android_kernel_msm-6.6_nothing_sm7750`](https://github.com/dellis495-oss/android_kernel_msm-6.6_nothing_sm7750) | Linux GKI 6.6 kernel + `FroggerPro.config` | GPL-2.0-only |
| [`KernelSU-Next`](https://github.com/dellis495-oss/KernelSU-Next) | KernelSU-Next with releasekey manager | GPL-2.0-only / GPL-3.0-only |
| [`rtl8812au`](https://github.com/dellis495-oss/rtl8812au) | External USB Wi-Fi driver | GPL-2.0-only |
| [`FroggerPro-patches`](https://github.com/dellis495-oss/FroggerPro-patches) | Out-of-tree AOSP/LineageOS/GrapheneOS patches (26 patches, numbered `0001`–`0028`; `0003` & `0012` retired) | Apache-2.0 / MIT |
| [`FroggerPro-build`](https://github.com/dellis495-oss/FroggerPro-build) | Build, flash, release, OTA & site tooling | GPL-3.0-only |

## Building from Source

1. Sync `lineage-24.0` (Android 17) and clone the repositories above into:
   - `device/nothing/FroggerPro` (`ryukaeru-0.1`)
   - `device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750` (`ryukaeru-0.1`)
   - `external/hardened_malloc` (GrapheneOS `hardened_malloc`)
   - `patches/` (`FroggerPro-patches`)
2. Extract stock Nothing Phone (4a) Pro (`A069P`) vendor blobs via `extract-files.sh` and
   `setup-makefiles.sh`.
3. Apply out-of-tree patches: `./patches/apply-patches.sh`.
4. Place your signing keys in `vendor/lineage-priv/keys/` (including `avb_rsa4096.pem` for
   `user` builds with `KAERU_RELEASE_HARDEN=true`).
5. Build an official `RELEASE` package:
   ```sh
   source build/envsetup.sh
   lunch ryukaeruos_FroggerPro-cp2a-user
   RELEASE_TYPE=RELEASE m -j12 bacon
   ```

## Downloads, Licensing & Trademarks

- Official signed releases & verification: https://reapingonline.org/downloads (see [DOWNLOADS.md](DOWNLOADS.md))
- Licensing (`Apache-2.0` device tree / `GPL-3.0-only` Kaeru apps & tools): [LICENSE](LICENSE)
- Branding & trademark policy: [TRADEMARK.md](TRADEMARK.md)
- Upstream credits & compliance: [CREDITS.md](CREDITS.md)
