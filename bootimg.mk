# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Custom boot/recovery image rules for FroggerPro.
# Builds boot.img normally from source kernel and packs Ryu Recovery, the only recovery.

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

FROGGER_RECOVERY_PERF_SH := device/nothing/FroggerPro/recovery/kaeru-recovery-perf.sh
# Finishes a Burn: recovery alone would keep /data/media (see the script).
FROGGER_RECOVERY_BURN_RC := device/nothing/FroggerPro/recovery/init.recovery.kaeru-burn.rc
FROGGER_RECOVERY_BURN_SH := device/nothing/FroggerPro/recovery/kaeru-burn-wipe.sh
FROGGER_RECOVERY_OVERLAY_DIR := $(call intermediates-dir-for,PACKAGING,frogger_recovery_overlay)
# Recovery's KeyMint reports its boot header os_version/os_patch_level and its prop.default
# version/patch props to the TEE. A recovery that reported 99.87.36 / 2099-12(-31) once
# upgrades the /data metadata key past the ROM's patch level and Android can never unlock
# /data again (INVALID_KEY_BLOB, 2026-11-20). Pin both to the ROM's values.
FROGGER_RECOVERY_PROPS_PY := device/nothing/FroggerPro/recovery/kaeru-recovery-props.py
FROGGER_RECOVERY_OS_VERSION := $(BOOT_OS_VERSION)
FROGGER_RECOVERY_SPL := $(PLATFORM_SECURITY_PATCH)
FROGGER_RECOVERY_VENDOR_SPL := $(or $(VENDOR_SECURITY_PATCH),$(PLATFORM_SECURITY_PATCH))

# Ryu Recovery (recovery/ryu): the ROM's own recovery with our screens, not a prebuilt. It holds no
# drivers; those of the vendor_boot in the slot that started fit that slot's kernel. Makefile's own
# argument list is not used: it would also put Android's kernel into the image.
FROGGER_RYU_FILES := $(wildcard device/nothing/FroggerPro/recovery/ryu/*.sh) \
    $(wildcard device/nothing/FroggerPro/recovery/ryu/*.rc) $(wildcard device/nothing/FroggerPro/recovery/ryu/res/*)

$(INSTALLED_RECOVERYIMAGE_TARGET): $(INTERNAL_RECOVERY_RAMDISK_FILES_TIMESTAMP) $(FROGGER_RYU_FILES) \
		$(FROGGER_RECOVERY_PERF_SH) $(FROGGER_RECOVERY_BURN_RC) $(FROGGER_RECOVERY_BURN_SH) \
		$(FROGGER_RECOVERY_PROPS_PY) $(MKBOOTFS) $(MKBOOTIMG) $(LZ4) \
		$(AVBTOOL) $(BOARD_AVB_KEY_PATH) $(BOARD_AVB_RECOVERY_KEY_PATH)
	@echo "Target Ryu Recovery image: $@"
	$(hide) rm -rf $(FROGGER_RECOVERY_OVERLAY_DIR) && mkdir -p $(FROGGER_RECOVERY_OVERLAY_DIR) $(dir $@)
	$(hide) $(AVBTOOL) extract_public_key --key $(BOARD_AVB_KEY_PATH) --output $(FROGGER_RECOVERY_OVERLAY_DIR)/avb.bin
	$(hide) device/nothing/FroggerPro/recovery/ryu/stage-ramdisk.sh $(TARGET_RECOVERY_ROOT_OUT) $(FROGGER_RECOVERY_OVERLAY_DIR)/root \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/avb.bin
	$(hide) $(MKBOOTFS) -d $(TARGET_OUT) $(FROGGER_RECOVERY_OVERLAY_DIR)/root > $(FROGGER_RECOVERY_OVERLAY_DIR)/first.cpio
	$(hide) python3 -I $(FROGGER_RECOVERY_PROPS_PY) $(FROGGER_RECOVERY_OVERLAY_DIR)/first.cpio \
		$(FROGGER_RECOVERY_OVERLAY_DIR)/root $(FROGGER_RECOVERY_OS_VERSION) $(FROGGER_RECOVERY_SPL) \
		$(FROGGER_RECOVERY_VENDOR_SPL)
	$(hide) $(MKBOOTFS) -d $(TARGET_OUT) $(FROGGER_RECOVERY_OVERLAY_DIR)/root > $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.cpio
	$(hide) $(LZ4) -l -12 --favor-decSpeed -c $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.cpio > $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.lz4
	$(hide) $(MKBOOTIMG) --ramdisk $(FROGGER_RECOVERY_OVERLAY_DIR)/ramdisk.lz4 \
		$(BOARD_RECOVERY_MKBOOTIMG_ARGS) \
		--os_version $(FROGGER_RECOVERY_OS_VERSION) --os_patch_level $(FROGGER_RECOVERY_SPL) --output $@
ifeq (true,$(BOARD_AVB_ENABLE))
	$(call assert-max-image-size,$@,$(call get-hash-image-max-size,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)))
	$(AVBTOOL) add_hash_footer --image $@ $(call get-partition-size-argument,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)) --partition_name recovery $(INTERNAL_AVB_RECOVERY_SIGNING_ARGS) $(BOARD_AVB_RECOVERY_ADD_HASH_FOOTER_ARGS)
endif
