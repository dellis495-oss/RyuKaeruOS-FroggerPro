# FroggerPro — Custom Pentest ROM Build Roadmap

> **Historical roadmap (marked 2026-12-22).** Build steps, versions and open items below are from
> November 2026. For the current build steps see [README.md](../README.md).

## ✅✅ GREEN — FIRST FROM-SOURCE BUILD (2026-11-16 21:09)

`out/target/product/FroggerPro/lineage-24.0-20261117-UNOFFICIAL-FroggerPro.zip` (3.8G, valid OTA
package) — the first FroggerPro ROM ever built from **kernel source** (not the `working` prebuilt
profile). `#### build completed successfully ####`. Kernel + full audio stack + display + glyph +
touch + modem all build from source. **Deferred, non-essential (via `ALLOW_MISSING`):** HDCP
(external-display DRM), IPA accel (`gsim`/`ipam`/`ipanetm`), `btfm_slim` (SLIMbus BT audio — SoundWire
BT path is enabled). **Next:** flash & boot-test (Phase 0 checklist); regenerate patch 0004 to match
final kernel.mk; then this source kernel is the foundation for NetHunter (Phase 3).



**Target:** Nothing Phone · codename `FroggerPro` · SoC `sm7750` · kernel `msm-6.6`
**Base:** LineageOS 24.0 (Android 17) · build backend: SISO · target: `ryukaeruos_FroggerPro` (`bacon`)
**Goal:** LineageOS + Kali NetHunter layer + BlackArch chroot

> Mental model: **NetHunter and BlackArch are not base OSes.** NetHunter is a *layer*
> (custom kernel + root + app + Kali chroot). BlackArch is just an *ARM64 chroot* with the
> blackarch repos added. You are building LineageOS, then stacking these on top:
>
> ```
> LineageOS 24 (FroggerPro)
>    └─ root (KernelSU-Next)
>         └─ NetHunter kernel patches   ← the real integration work lives here
>         └─ NetHunter app layer (app / store / KeX)
>              └─ Kali chroot (ARM64 rootfs on userdata)
>              └─ BlackArch chroot (ARM64 rootfs + blackarch strap)
> ```

---

## 🔑 Key realization (2026-11-16): source profile is pioneering work

The external drive's **working** FroggerPro tree (which built /e/OS 4.4.2, EvolutionX, crDroid,
PhotonMod, AERA) has `FROGGER_KERNEL_PROFILE ?= working` — i.e. **every shipped ROM used the
prebuilt kernel + modules, never a from-source kernel.** The `source` profile has never produced a
complete build; that's the frontier we're on, and it's the right foundation for NetHunter (a source
kernel you can patch). So the working tree offers no from-source HDCP fix — it never hit that path.

**Audio + display now BUILD from source** (full `sunauto.conf` + `gki_sundisp.conf` sets). The last
blocker is an HDCP symvers desync: `hdcp1_*`/`hdcp2_*` ARE exported in the built
`hdcp_qseecom_dlkm.ko` (confirmed via `nm`) but didn't propagate into display's modpost — stale/out-
of-order `Module.symvers` from incremental builds. Fix in flight: clean kernel rebuild (build-11) so
all symvers regenerate consistent. Fallback if it persists: disable HDCP in the display config
(`msm_drm` then stops referencing the symbols) — non-essential (external-display content protection).

Config reference saved to `/mnt/frogger/frogger-drive-ref/` (working BoardConfig + configs/kernel).

---

## 📋 Full module audit (2026-11-16) — "check everything remaining"

Cross-referenced the device's complete load list (464 modules) against what the source build
produces. A clean build (build-6) reported **45 missing**, now all accounted for:
- **~40 = the whole QC audio DLKM stack** (codecs wcd938x/939x/9378, wsa883x/884x, soundwire,
  lpass macros, q6 DSP, spf_core, machine_dlkm, hdmi…). Root cause: Lineage's generic flow never
  sources audio-kernel's per-SoC `config/*.conf`, so NONE were set. Piecemeal enabling 3 codecs
  caused `ld.lld: duplicate symbol slave_rxport/txport` (incoherent subset). **Fix:** injected the
  full coherent set from `config/sunauto.conf` (47 configs incl. `SND_SOC_SUN` machine variant)
  into `BOARD_KERNEL_EXTRA_MAKE_FLAGS` + `KCFLAGS` for the `msm_ext_display.h` cross-module include.
- `msm_drm` (display) → `DRM_MSM=m` ✓ · `btfm_slim_codec` → `BTFM_SLIM=m` ✓ · `smem-mailbox` is
  unconditional (`obj-m`) · `gsim`/`ipam`/`ipanetm` (IPA) deferred (6.6 `ipa_wdi3.h` port) via `ALLOW_MISSING`.
- In-tree kernel modules (~355) build from defconfig and were never the problem.

So the remaining gap is now **only the deferred IPA trio**; everything else has source + config.
Build cycles ~40 min (full kernel) or ~4 min (module-only incremental).

---

## ▶️ RESUME HERE (paused 2026-11-16 for a reboot)

Display/audio configs are applied in BoardConfig (`DRM_MSM`, `SND_SOC_TFA98XX/AW882XX/QMP`,
`BTFM_SLIM`). Last build (42 min, source profile) got **much** further — audio-kernel now compiles
its codecs — then failed on a **cross-module include**:
`audio-kernel/asoc/codecs/msm_hdmi_codec_rx.c:15: fatal error: 'msm_ext_display.h' file not found`.
The header lives at `mm-drivers/msm_ext_display/include/msm_ext_display.h`; Lineage's generic
ext-module flow doesn't wire that cross-module `-I`. **Next step:** inject the include path (e.g.
`KCFLAGS=-I<abspath>/mm-drivers/msm_ext_display/include` via `BOARD_KERNEL_EXTRA_MAKE_FLAGS`), or
disable the HDMI codec if the device has no HDMI audio. Expect possibly more cross-module header
fixes for audio, then `DRM_MSM` (display) still to be reached. Build cycles are now ~40 min.
**Resume build:** `source build/envsetup.sh && lunch ryukaeruos_FroggerPro-cp2a-user && m bacon`

---

## ⏳ Autonomous session note (2026-11-16, while you were out)

You prefer **from scratch** (source profile) — I briefly tried the `working` prebuilt profile,
then stopped it and went back to source per your preference. No files were left changed by that
detour. Here's what the source-profile wall actually was and the fix:

**Root cause of the 7 missing modules** (`focaltech_fts`, `btfmcodec`, `btpower`,
`radio-i2c-rtc6226-qca`, `gsim`/`ipam`/`ipanetm`): they're Qualcomm **external modules** whose
`CONFIG_*` flags Qualcomm's own build injects via `BT_SELECT` (Android.mk) / bazel `config_opt`.
LineageOS's generic `TARGET_KERNEL_EXT_MODULES` flow (`make -C … M=<mod>`) doesn't run that — it
builds against the kernel `.config`, where these flags are unset (and `MSM_TOUCH`/`TOUCH_FOCALTECH`
have **no Kconfig entry at all**, so a defconfig fragment can't set them). So the modules never built.

**Fix:** added a device hook `BOARD_KERNEL_EXTRA_MAKE_FLAGS` to `KERNEL_MAKE_FLAGS` (patch 0004),
set in BoardConfig (source branch) to pass the 7 modules' configs on the ext-module **make line**
(`CONFIG_MSM_BT_POWER=m CONFIG_BTFM_CODEC=m CONFIG_I2C_RTC6226_QCA=m CONFIG_MSM_TOUCH=m
CONFIG_TOUCH_FOCALTECH=y CONFIG_GSI=m CONFIG_IPA3=m`) — the same override mechanism QC uses.

**Where it stands after a clean rebuild (the honest picture):** a *truly clean* source build
revealed that the source profile has never produced a full module set — the original build's
display/audio modules came from the **working (prebuilt)** profile, not source. So completing a
100%-from-source build is a real device bring-up: every device ext-module needs its CONFIG wired
into the make-line (the `BOARD_KERNEL_EXTRA_MAKE_FLAGS` hook is built and proven), and the big
ones (display, audio, IPA) will likely need 6.6 source ports too. This part leans on device
knowledge (which audio codecs, display config) that you (the kernel's author) have.

**Done from source now:** kernel compiles; patches 0001–0003 fix real source bugs; the config
hook builds `focaltech_fts` (touch), `btpower`, `btfmcodec`, `radio-i2c-rtc6226-qca`.

**Remaining module → CONFIG map** (add to `BOARD_KERNEL_EXTRA_MAKE_FLAGS`, same as the 5 already there):
| Module | Config | Notes |
|---|---|---|
| `msm_drm` (display, BOOT) | `CONFIG_DRM_MSM=m` | large — may need 6.6 port |
| `aw882xx_dlkm` (audio) | `CONFIG_SND_SOC_AW882XX=m` | audio codec |
| `tfa98xx_dlkm` (audio) | `CONFIG_SND_SOC_TFA98XX=m`? | config gate not confirmed |
| `qmp_dlkm` (audio) | `CONFIG_SND_SOC_*` (qmp1000) | gate not confirmed |
| `btfm_slim_codec` | `CONFIG_BTFM_SLIM=m` | |
| `smem-mailbox` | (gate not found) | data-kernel |
| `gsim`/`ipam`/`ipanetm` (IPA) | `CONFIG_GSI=m CONFIG_IPA3=m` + `DATAIPADRVTOP=…` | compiles but fails on `ipa_wdi3.h:1107` (6.6 port) |

`BOARD_KERNEL_MODULES_LOAD_ALLOW_MISSING := true` covers vendor-list misses; **boot** modules
(`msm_drm`, `focaltech_fts`) must actually build. The `working` profile stays as the known-good
fallback. `patches/0004` needs regen to match the final kernel.mk (the ext-only scoping edit).

---

## Decisions to lock BEFORE Phase 2 (they ripple through everything)

- [ ] **Root solution:** Magisk ☐ or KernelSU ☐  → *recommended: KernelSU on the msm-6.6 GKI kernel*
- [ ] **SELinux policy:** permissive ☐ (fastest path) or enforcing + custom sepolicy ☐
      → *start permissive to get working, then tighten*
- [ ] **Chroot storage:** on `/data` (userdata) ☐ or dedicated partition ☐
      → *userdata is simplest; never bake multi-GB rootfs into `system.img`*
- [ ] **A/B or A-only slots** confirmed for this device (affects boot/flash steps): __________

---

## Phase 0 — Get a clean vanilla LineageOS booting (DO THIS FIRST)

Do not integrate anything until stock LOS boots and is stable.

- [x] Full source synced, device tree present (`device/nothing/FroggerPro`), vendor blobs build
- [x] **Build blocker fixed:** `-Werror=range-loop-construct` in the qcom audio HAL
      — `const auto cp` → `const auto& cp` at
      `hardware/qcom-caf/sm8750/audio/primary-hal/hal/core/Module.cpp:691`
- [ ] Resume the build after the current run errors out:
      ```bash
      source build/envsetup.sh && lunch ryukaeruos_FroggerPro-cp2a-user && m bacon
      ```
      (Incremental — rebuilds only `Module.o` → `libaudiocorehal.qti` → `vendor.img` → zip)
- [ ] Build completes, produces `out/target/product/FroggerPro/lineage-*.zip`
- [ ] Flash to device, **confirm it boots to setup**
- [ ] Sanity check: WiFi, mobile data, calls, camera, fingerprint, Glyph (Nothing-specific) all work
- [ ] Device stable for normal use for a day before layering anything on

---

## Phase 1 — Make your fixes durable (version control)

Your `.repo/local_manifests/` is empty and modified trees (`hardware/qcom-caf`, `device/nothing/*`,
kernel) are **not tracked** — a `repo sync` will silently revert fixes like the Module.cpp one above.

- [x] Create a `patches/` directory with the audio HAL fix captured as a `.patch` + an apply script
      (`patches/0001-qcom-audio-hal-fix-range-loop-construct.patch`, run `./patches/apply-patches.sh` after every sync)
- [ ] `git init` the specific trees you modify (`hardware/qcom-caf/...`, kernel, device tree) and commit
- [ ] Write a `local_manifest.xml` pinning your device/kernel/vendor repos to fixed revisions
- [ ] Document every out-of-tree change in this file's **Change Log** section at the bottom

---

## Phase 2 — Root

- [ ] Choose root (see Decisions above) and integrate:
  - **KernelSU:** add the KernelSU driver to the kernel tree, enable in defconfig, build boot.img
  - **Magisk:** patch the built `boot.img` with the Magisk app, or bake via addon.d
- [ ] Flash, confirm root (e.g. `su` in adb shell / root manager app lists itself)
- [ ] Verify SafetyNet/Play Integrity stance matches your intent (pentest device usually doesn't care)

---

## Phase 3 — NetHunter kernel (the core integration)

All the pentest capability lives in the kernel. Patch
`device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750`.

- [ ] **WiFi injection / monitor mode** — mac80211 injection enabled
- [ ] **External adapter drivers** (as loadable modules): RTL8812AU / RTL8814AU / RTL8188EUS / RT2800USB, etc.
- [ ] **USB gadget (ConfigFS)** for HID attacks, BadUSB, Ethernet:
  - `CONFIG_USB_CONFIGFS_F_HID`, `F_RNDIS`, `F_ECM`, `F_ACM` (CDC), `F_MASS_STORAGE`
- [ ] **Netfilter / nf_tables** extra modules enabled
- [ ] **CONFIG_WIRELESS** extras, cfg80211 vendor cmds
- [ ] Rebuild `boot.img` (much of the above is already upstream in 6.6 — mostly enabling configs
      + a few out-of-tree wifi modules)
- [ ] Flash, then **verify on-device:**
  - [ ] `airmon-ng` / `iw` can set an interface to monitor mode
  - [ ] Packet injection works (`aireplay-ng --test`)
  - [ ] USB gadget modes enumerate on a host (HID keystroke injection test)

---

## Phase 4 — NetHunter app layer

- [ ] Install the generic NetHunter installer zip, **or** build a device-specific NetHunter for FroggerPro
- [ ] NetHunter app + NetHunter Store + NetHunter-KeX installed
- [ ] App launches, reports kernel features green (monitor mode, HID, etc.)

---

## Phase 5 — Chroots (Kali, then BlackArch)

- [ ] **Kali** ARM64 rootfs deployed via the NetHunter app (`Chroot Manager`), mounted from `/data`
- [ ] Kali chroot boots (`bootkali`), VNC/terminal reachable, `apt update` works
- [ ] **BlackArch** ARM64 Arch rootfs bootstrapped manually alongside Kali:
  - [ ] Base Arch ARM64 rootfs unpacked in its own dir on `/data`
  - [ ] `pacman` working; add BlackArch via `strap.sh`
  - [ ] `pacman -Sgg | grep blackarch` lists the toolset
- [ ] Both chroots coexist without clobbering each other's mounts

---

## Phase 6 — Bake-in defaults & hardening

- [ ] Prebuilt APKs baked into ROM: NetHunter app, NetHunter Store, Termux, F-Droid
- [ ] **ProtonVPN APK** (NOT the `.deb` in the repo root — that's a Debian package for the *chroot*)
- [ ] Decide final SELinux posture (revisit Phase-2 decision; move toward enforcing + sepolicy if feasible)
- [ ] Full-disk encryption posture decided (pentest devices often disable or weaken — know the tradeoff)
- [ ] Final signed build, documented flash procedure

---

## Key paths

| What | Path |
|---|---|
| Device tree | `device/nothing/FroggerPro/` |
| Kernel tree | `device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750/` |
| Audio HAL (patched) | `hardware/qcom-caf/sm8750/audio/primary-hal/hal/core/Module.cpp` |
| Build output | `out/target/product/FroggerPro/` |
| Lineage makefile | `device/nothing/FroggerPro/ryukaeruos_FroggerPro.mk` |

## Build host notes

- 24 cores / 30 GB RAM / 31 GB swap. Build uses 26 local SISO jobs — **tight on RAM** (already deep in swap).
- If you hit non-deterministic/weird link failures, suspect an OOM-kill first: lower parallelism
  (`m -j18 bacon`) or add zram before blaming the tree.
- Resume an interrupted/failed build incrementally — ninja/SISO state persists; just re-run `lunch ryukaeruos_FroggerPro-cp2a-user && m bacon`.

---

## Change Log (record every out-of-tree modification here)

| Date | File | Change | Why |
|---|---|---|---|
| 2026-11-16 | `hardware/qcom-caf/sm8750/audio/primary-hal/hal/core/Module.cpp:691` | `const auto cp` → `const auto& cp` | `-Werror=range-loop-construct` with clang-r596125; loop copied a `pair<int,set<int>>` (captured in `patches/0001-...`) |
| 2026-11-16 | `device/nothing/FroggerPro/BoardConfig.mk` + `vendor/lineage/config/BoardConfigLineage.mk` (patch 0002) | Add video-driver dir to the RW allowlist via a `DEVICE_SRC_DIR_RW_ALLOWLIST` hook (abspath) | qcom video-driver writes in-tree symlinks + generated header during kernel-module build; RO source sandbox rejects it. Must be an **absolute** path, and appended through Lineage's allowlist (its `:=` at config.mk:502 runs after the device BoardConfig and would clobber a direct set). `IS_WRITABLE := true` was wrong — it conflicts with Lineage's allowlist. Requires a full reconfigure (`brunch`), not a bare ninja resume |
| 2026-11-16 | `.../configs/vendor/FroggerPro.config` | Added mac80211 base + external USB Wi-Fi drivers (ath9k_htc, rtl8xxxu, rt2800usb, mt76*), RNDIS gadget, commented `CONFIG_KSU` | NetHunter external-adapter support + staged KernelSU (keep kernel tree under git) |
| 2026-11-16 | `.../wlan/qcacld-3.0/Kbuild:1287` (patch 0003) | Gate `wlan_cfg80211_ftm.o` on `CONFIG_NL80211_TESTMODE` instead of the stale make var `QCA_WIFI_FTM_NL80211` | Pre-existing qcacld ordering bug: make var computed before kernel config loads → `n` → FTM def compiled out while HDD caller compiled in → `wlan_cfg80211_ftm_testmode_cmd/_rx_event` undefined at modpost. NOT caused by the config additions (resolved .config had testmode=y) |
| 2026-11-16 | `device/nothing/FroggerPro/BoardConfig.mk` | `BOARD_KERNEL_MODULES_LOAD_ALLOW_MISSING := true` | Vendor module load list (from working-6.6.139 prebuilt) names 4 modules this source config doesn't build: `radio-i2c-rtc6226-qca` (FM) + IPA aux `gsim`/`ipam`/`ipanetm`. Core rmnet/IPA built fine. **Superseded** by the ext-module config injection below (now building them properly) |
| 2026-11-16 | `vendor/lineage/build/tasks/kernel.mk` (patch 0004) + `device/nothing/FroggerPro/BoardConfig.mk` | `KERNEL_MAKE_FLAGS += $(BOARD_KERNEL_EXTRA_MAKE_FLAGS)`; set the 7 QC ext-module `CONFIG_*` flags | QC ext modules (bt-kernel, touch-drivers, dataipa) get configs from QC's `BT_SELECT`/bazel `config_opt`, which Lineage's generic ext-module flow doesn't run; some have no kernel Kconfig entry. Inject on the make line instead. Builds `btpower`/`btfmcodec`/radio/`focaltech_fts`/gsi/ipa from source |
