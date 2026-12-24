# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Custom boot/recovery image rules for FroggerPro.
# Builds boot.img normally from source kernel and installs the selected prebuilt
# recovery image (OrangeFox or AERA, overlaid with source-built kernel modules and
# re-signed with the tree's AVB key when AVB is enabled).

ifeq ($(FROGGER_RECOVERY),aera)
FROGGER_PREBUILT_RECOVERY_IMAGE := device/nothing/FroggerPro/prebuilts/recovery-aera.img
else
FROGGER_PREBUILT_RECOVERY_IMAGE := device/nothing/FroggerPro/prebuilts/recovery-orangefox.img
endif

ifdef BUILDING_BOOT_IMAGE
$(foreach b,$(INSTALLED_BOOTIMAGE_TARGET), $(eval $(call add-dependency,$(b),$(call bootimage-to-kernel,$(b)))))

ifeq (true,$(BOARD_AVB_ENABLE))
define build_boot_board_avb_enabled
  $(eval kernel := $(call bootimage-to-kernel,$(1)))
  $(call build_boot_from_kernel_avb_enabled,$(1),$(kernel))
endef

$(INSTALLED_BOOTIMAGE_TARGET): $(MKBOOTIMG) $(AVBTOOL) $(INTERNAL_BOOTIMAGE_FILES) $(BOARD_AVB_BOOT_KEY_PATH)
	$(call pretty,"Target boot image: $@")
	$(call build_boot_board_avb_enabled,$@)

$(call declare-container-license-metadata,$(INSTALLED_BOOTIMAGE_TARGET),SPDX-license-identifier-GPL-2.0-only SPDX-license-identifier-Apache-2.0,restricted notice,$(BUILD_SYSTEM)/LINUX_KERNEL_COPYING build/soong/licenses/LICENSE,"Boot Image",boot)
$(call declare-container-license-deps,$(INSTALLED_BOOTIMAGE_TARGET),$(INTERNAL_BOOTIMAGE_FILES),$(PRODUCT_OUT)/:/)

UNMOUNTED_NOTICE_VENDOR_DEPS += $(INSTALLED_BOOTIMAGE_TARGET)

.PHONY: bootimage-nodeps
bootimage-nodeps: $(MKBOOTIMG) $(AVBTOOL) $(BOARD_AVB_BOOT_KEY_PATH)
	@echo "make $@: ignoring dependencies"
	$(foreach b,$(INSTALLED_BOOTIMAGE_TARGET),$(call build_boot_board_avb_enabled,$(b)))
else
define build_boot_novboot
  $(MKBOOTIMG) --kernel $(call bootimage-to-kernel,$(1)) $(INTERNAL_BOOTIMAGE_ARGS) $(INTERNAL_MKBOOTIMG_VERSION_ARGS) $(BOARD_MKBOOTIMG_ARGS) --output $(1)
  $(call assert-max-image-size,$1,$(call get-bootimage-partition-size,$(1),boot))
endef

$(INSTALLED_BOOTIMAGE_TARGET): $(MKBOOTIMG) $(INTERNAL_BOOTIMAGE_FILES)
	$(call pretty,"Target boot image: $@")
	$(call build_boot_novboot,$@)

$(call declare-container-license-metadata,$(INSTALLED_BOOTIMAGE_TARGET),SPDX-license-identifier-GPL-2.0-only SPDX-license-identifier-Apache-2.0,restricted notice,$(BUILD_SYSTEM)/LINUX_KERNEL_COPYING build/soong/licenses/LICENSE,"Boot Image",boot)
$(call declare-container-license-deps,$(INSTALLED_BOOTIMAGE_TARGET),$(INTERNAL_BOOTIMAGE_FILES),$(PRODUCT_OUT)/:/)

UNMOUNTED_NOTICE_VENDOR_DEPS += $(INSTALLED_BOOTIMAGE_TARGET)

.PHONY: bootimage-nodeps
bootimage-nodeps: $(MKBOOTIMG)
	@echo "make $@: ignoring dependencies"
	$(foreach b,$(INSTALLED_BOOTIMAGE_TARGET),$(call build_boot_novboot,$(b)))
endif
endif # BUILDING_BOOT_IMAGE

# Prebuilt recovery ramdisks (OrangeFox / AERA) carry their own /lib/modules
# (insmod'ed by init.recovery.qcom.rc and runatboot.sh), built for 6.6.92/6.6.127.
# Recovery boots our boot.img kernel (6.6.143), so those are rejected on vermagic:
# no touch, no haptics. Append one more lz4 cpio segment with the same paths built
# from our kernel; the kernel unpacks concatenated initramfs segments in order and
# later files overwrite earlier ones. ft3683g.ko is Nothing's FT3683G driver, which
# our tree builds as focaltech_fts. Also inject init.recovery.kaeru-touch.rc so the
# touch driver loads in `on early-boot` before recovery's gui_init/ev_init scans
# /dev/input.
# Entries: <module built by our kernel>[:<name inside recovery's lib/modules>]
FROGGER_RECOVERY_MODULES := \
    atmel_mxt_ts gpu_dump_skip_cdev haptic hapticdrv qts focaltech_fts:ft3683g
FROGGER_RECOVERY_TOUCH_RC := device/nothing/FroggerPro/recovery/init.recovery.kaeru-touch.rc
FROGGER_RECOVERY_PERF_RC := device/nothing/FroggerPro/recovery/init.recovery.kaeru-perf.rc
FROGGER_RECOVERY_PERF_SH := device/nothing/FroggerPro/recovery/kaeru-recovery-perf.sh
# Finishes a Burn: recovery alone would keep /data/media (see the script).
FROGGER_RECOVERY_BURN_RC := device/nothing/FroggerPro/recovery/init.recovery.kaeru-burn.rc
FROGGER_RECOVERY_BURN_SH := device/nothing/FroggerPro/recovery/kaeru-burn-wipe.sh
FROGGER_RECOVERY_OVERLAY_DIR := $(call intermediates-dir-for,PACKAGING,frogger_recovery_overlay)
# Recovery's KeyMint reports its boot header os_version/os_patch_level and its prop.default
# version/patch props to the TEE. Prebuilt OrangeFox ships 99.87.36 / 2099-12(-31): booting it
# upgrades the /data metadata key past the ROM's patch level and Android can never unlock
# /data again (INVALID_KEY_BLOB, 2026-11-20). Pin both to the ROM's values.
FROGGER_RECOVERY_PROPS_PY := device/nothing/FroggerPro/recovery/kaeru-recovery-props.py
FROGGER_RECOVERY_OS_VERSION := $(BOOT_OS_VERSION)
FROGGER_RECOVERY_SPL := $(PLATFORM_SECURITY_PATCH)
FROGGER_RECOVERY_VENDOR_SPL := $(or $(VENDOR_SECURITY_PATCH),$(PLATFORM_SECURITY_PATCH))

$(INSTALLED_RECOVERYIMAGE_TARGET): $(FROGGER_PREBUILT_RECOVERY_IMAGE) $(INSTALLED_KERNEL_TARGET) \
		$(FROGGER_RECOVERY_TOUCH_RC) $(FROGGER_RECOVERY_PERF_RC) $(FROGGER_RECOVERY_PERF_SH) \
		$(FROGGER_RECOVERY_BURN_RC) $(FROGGER_RECOVERY_BURN_SH) \
		$(FROGGER_RECOVERY_PROPS_PY) \
		$(MKBOOTIMG) $(UNPACK_BOOTIMG) $(LZ4) $(HOST_OUT_EXECUTABLES)/toybox \
		$(if $(filter true,$(BOARD_AVB_ENABLE)),$(AVBTOOL) $(BOARD_AVB_RECOVERY_KEY_PATH))
	@echo "Target prebuilt $(FROGGER_RECOVERY) recovery image (+ source kernel lib/modules, touch & perf overlay): $@"
	$(hide) rm -rf $(FROGGER_RECOVERY_OVERLAY_DIR) && mkdir -p \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/root/lib/modules \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/etc/init \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/bin $(dir $@)
	$(hide) cp -f $(FROGGER_RECOVERY_TOUCH_RC) $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/etc/init/init.recovery.kaeru-touch.rc
	$(hide) cp -f $(FROGGER_RECOVERY_PERF_RC) $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/etc/init/init.recovery.kaeru-perf.rc
	$(hide) cp -f $(FROGGER_RECOVERY_PERF_SH) $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/bin/kaeru-recovery-perf.sh && \
		chmod 0755 $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/bin/kaeru-recovery-perf.sh
	$(hide) cp -f $(FROGGER_RECOVERY_BURN_RC) $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/etc/init/init.recovery.kaeru-burn.rc
	$(hide) cp -f $(FROGGER_RECOVERY_BURN_SH) $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/bin/kaeru-burn-wipe.sh && \
		chmod 0755 $(FROGGER_RECOVERY_OVERLAY_DIR)/root/system/bin/kaeru-burn-wipe.sh
	$(hide) moddir=$(MODULES_INTERMEDIATES)/lib/modules/$$(cat $(KERNEL_RELEASE)); \
		for p in $(FROGGER_RECOVERY_MODULES); do \
			src=$${p%%:*}; dst=$${p##*:}; \
			f=$$(find $$moddir -type f -name "$$src.ko" | head -n 1); \
			if [ -z "$$f" ]; then echo "Frogger recovery: $$src.ko not built by this kernel" >&2; exit 1; fi; \
			cp -f $$f $(FROGGER_RECOVERY_OVERLAY_DIR)/root/lib/modules/$$dst.ko || exit 1; \
		done
	$(hide) $(UNPACK_BOOTIMG) --boot_img $(FROGGER_PREBUILT_RECOVERY_IMAGE) --out $(FROGGER_RECOVERY_OVERLAY_DIR)/unpack \
		--format=mkbootimg > $(FROGGER_RECOVERY_OVERLAY_DIR)/mkbootimg.args
	$(hide) $(LZ4) -dc $(FROGGER_RECOVERY_OVERLAY_DIR)/unpack/ramdisk > $(FROGGER_RECOVERY_OVERLAY_DIR)/prebuilt-ramdisk.cpio
	$(hide) python3 -I $(FROGGER_RECOVERY_PROPS_PY) $(FROGGER_RECOVERY_OVERLAY_DIR)/prebuilt-ramdisk.cpio \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/root $(FROGGER_RECOVERY_OS_VERSION) $(FROGGER_RECOVERY_SPL) \
		$(FROGGER_RECOVERY_VENDOR_SPL)
	$(hide) (cd $(FROGGER_RECOVERY_OVERLAY_DIR)/root && find . -type f | sed 's#^\./##' | LC_ALL=C sort | \
		$(abspath $(HOST_OUT_EXECUTABLES)/toybox) cpio -o -H newc -R 0:0) > $(FROGGER_RECOVERY_OVERLAY_DIR)/overlay.cpio
	$(hide) $(LZ4) -l -12 --favor-decSpeed -c $(FROGGER_RECOVERY_OVERLAY_DIR)/overlay.cpio > $(FROGGER_RECOVERY_OVERLAY_DIR)/overlay.cpio.lz4
	$(hide) cat $(FROGGER_RECOVERY_OVERLAY_DIR)/unpack/ramdisk $(FROGGER_RECOVERY_OVERLAY_DIR)/overlay.cpio.lz4 \
		> $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.lz4
	$(hide) eval $(MKBOOTIMG) $$(sed -e 's#--ramdisk [^ ]*#--ramdisk $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.lz4#' \
		-e 's#--os_version [^ ]*##' -e 's#--os_patch_level [^ ]*##' \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/mkbootimg.args) \
		--os_version $(FROGGER_RECOVERY_OS_VERSION) --os_patch_level $(FROGGER_RECOVERY_SPL) --output $@
ifeq (true,$(BOARD_AVB_ENABLE))
	$(call assert-max-image-size,$@,$(call get-hash-image-max-size,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)))
	$(AVBTOOL) add_hash_footer --image $@ $(call get-partition-size-argument,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)) --partition_name recovery $(INTERNAL_AVB_RECOVERY_SIGNING_ARGS) $(BOARD_AVB_RECOVERY_ADD_HASH_FOOTER_ARGS)
endif
