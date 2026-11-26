# FroggerPro From-Source Build — Turnover (for Antigravity)

**Device:** Nothing Phone 3a Pro · codename `FroggerPro` · SKU `kera` · SoC `sm7750` (sun platform)
**ROM:** LineageOS 24.0 (Android 17) · **source kernel 6.6.127** (NOT the prebuilt profile)
**Tree:** `/mnt/frogger/FroggerPro` (repo workspace). Device repo `device/nothing/FroggerPro` (branch `main`).

## STATUS: builds GREEN, does NOT boot (black screen). Blocker = display DTB.

### What works (from source)
Full from-source build **completes green** (`lineage-24.0-*-FroggerPro.zip`). Kernel + full QC audio
stack + display driver + glyph (`leds-aw20144`) + touch (`focaltech_fts`) + modem all compile & link.
All config work is committed: **device repo commit `db6d931`**, kernel config commit `f870ff57`.
Upstream-tree fixes are in `frogger-build/patches/` (0001-0004) + `apply-patches.sh` (run after any
`repo sync`). Flash/boot-test guide: `frogger-build/FLASH_AND_BOOTTEST.md`. Full history:
`frogger-build/FROGGERPRO_BUILD_ROADMAP.md`.

### THE BLOCKER (root cause, confirmed from pstore dmesg + DTB decompile)
Source 6.6.127 `msm_drm` can't bring up the panel with the **stock prebuilt DTB** (built for the
stock/6.6.139 kernel). Boot log:
```
[drm:dsi_display_dev_probe [msm_drm]] *ERROR* resources required for display probe not present: rc=-517  (EPROBE_DEFER)
OF: graph: no port node found in /soc/qcom,dsi-display-primary
dsi_phy ae95000: supply gdsc not found, using dummy regulator
```
Decompiling `device/nothing/FroggerPro/prebuilts/dtb/froggerpro.dtb` confirms: **0 `port` nodes**
under `qcom,dsi-display-primary`, and its display gdsc bindings don't match the 6.6.127 driver.
Panel is `rm69260` BOE AMOLED (from cmdline). User's own `SOURCE_BUILD_NOTES.md` documents this
("DTB/DTBO remain matched stock prebuilts"; source-kernel normal boot never verified).

### FIX IN FLIGHT (build id `buisiczyh`, running at handoff)
Switched source profile to build DTBs from source so bindings match. In `BoardConfig.mk` (after the
prebuilt-DTBO line), under `ifeq ($(FROGGER_KERNEL_PROFILE),source)`:
```
BOARD_USES_QCOM_MERGE_DTBS_SCRIPT := true
BOARD_PREBUILT_DTBIMAGE_DIR :=
BOARD_PREBUILT_DTBOIMAGE :=
TARGET_KERNEL_DTB := kera.dtb
```
Source DTS is at `…/android_kernel_msm-6.6_nothing_sm7750/arch/arm64/boot/dts/vendor/qcom-froggerpro/`
(`kera.dts` → `kera.dtsi`; Makefile has `KERA_BASE_DTB += kera.dtb` + `kera-*-overlay.dtbo`, gated on
`CONFIG_ARCH_SUN` which is in `vendor/sun_perf.config`). Retail = plain `kera` (NOT `kera_qrd`, which
is the QC reference design).

### NEXT STEPS for whoever continues
1. Check `buisiczyh` result (`scratchpad/source-build-15.log`). Verify it built `kera.dtb` (and that
   a dtb.img/dtbo.img got assembled) and produced a zip.
2. Flash + boot-test. Pull `/sys/fs/pstore/console-ramoops-0` after a boot attempt; confirm the DSI
   probe now finds its port node + gdsc.
3. If still black: the base `kera.dtb` likely needs the right **display overlay** merged (the shipping
   board variant). Identify it from the stock boot's board-id, or add the missing `dsi-display-primary`
   `port{}` + gdsc as a small overlay. This is device-specific and iterative.

### GOTCHAS
- **Never** mix 6.6.139 prebuilt modules into the 6.6.127 source kernel (vermagic).
- Deferred non-essential modules (ALLOW_MISSING): HDCP, IPA accel (gsim/ipam/ipanetm), btfm_slim.
- **Fallback that boots reliably:** `FROGGER_KERNEL_PROFILE=working brunch FroggerPro` (prebuilt
  kernel — how all shipped ROMs were built). Use for a known-good reference while debugging source.
- Working reference copies saved at `/mnt/frogger/frogger-drive-ref/`.
