# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Custom boot/recovery image rules for FroggerPro.
# Builds boot.img normally from source kernel and installs the prebuilt AERA
# recovery image (re-signed with the tree's AVB key when AVB is enabled).

FROGGER_AERA_RECOVERY_IMAGE := device/nothing/FroggerPro/prebuilts/recovery-aera.img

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

# AERA's ramdisk carries its own /lib/modules (insmod'ed by init.recovery.qcom.rc
# and runatboot.sh), built for 6.6.92/6.6.127. Recovery boots our boot.img kernel
# (6.6.143), so those are rejected on vermagic: no haptics, no touch fallback.
# Append one more lz4 cpio segment with the same paths built from our kernel; the
# kernel unpacks concatenated initramfs segments in order and later files
# overwrite earlier ones (AERA's ramdisk is already 7 segments). ft3683g.ko is
# Nothing's FT3683G driver, which our tree builds as focaltech_fts.
# Entries: <module built by our kernel>[:<name inside AERA's lib/modules>]
FROGGER_AERA_RECOVERY_MODULES := \
    atmel_mxt_ts gpu_dump_skip_cdev haptic hapticdrv qts focaltech_fts:ft3683g
FROGGER_AERA_PERF_RC := device/nothing/FroggerPro/recovery/init.recovery.kaeru-perf.rc
FROGGER_AERA_PERF_SH := device/nothing/FroggerPro/recovery/kaeru-recovery-perf.sh
FROGGER_AERA_OVERLAY_DIR := $(call intermediates-dir-for,PACKAGING,aera_recovery_overlay)

$(INSTALLED_RECOVERYIMAGE_TARGET): $(FROGGER_AERA_RECOVERY_IMAGE) $(INSTALLED_KERNEL_TARGET) \
		$(FROGGER_AERA_PERF_RC) $(FROGGER_AERA_PERF_SH) \
		$(MKBOOTIMG) $(UNPACK_BOOTIMG) $(LZ4) $(HOST_OUT_EXECUTABLES)/toybox \
		$(if $(filter true,$(BOARD_AVB_ENABLE)),$(AVBTOOL) $(BOARD_AVB_RECOVERY_KEY_PATH))
	@echo "Target prebuilt AERA recovery image (+ source kernel lib/modules & perf overlay): $@"
	$(hide) rm -rf $(FROGGER_AERA_OVERLAY_DIR) && mkdir -p \
		$(FROGGER_AERA_OVERLAY_DIR)/root/lib/modules \
		$(FROGGER_AERA_OVERLAY_DIR)/root/system/etc/init \
		$(FROGGER_AERA_OVERLAY_DIR)/root/system/bin $(dir $@)
	$(hide) cp -f $(FROGGER_AERA_PERF_RC) $(FROGGER_AERA_OVERLAY_DIR)/root/system/etc/init/init.recovery.kaeru-perf.rc
	$(hide) cp -f $(FROGGER_AERA_PERF_SH) $(FROGGER_AERA_OVERLAY_DIR)/root/system/bin/kaeru-recovery-perf.sh && \
		chmod 0755 $(FROGGER_AERA_OVERLAY_DIR)/root/system/bin/kaeru-recovery-perf.sh
	$(hide) moddir=$(MODULES_INTERMEDIATES)/lib/modules/$$(cat $(KERNEL_RELEASE)); \
		for p in $(FROGGER_AERA_RECOVERY_MODULES); do \
			src=$${p%%:*}; dst=$${p##*:}; \
			f=$$(find $$moddir -type f -name "$$src.ko" | head -n 1); \
			if [ -z "$$f" ]; then echo "AERA recovery: $$src.ko not built by this kernel" >&2; exit 1; fi; \
			cp -f $$f $(FROGGER_AERA_OVERLAY_DIR)/root/lib/modules/$$dst.ko || exit 1; \
		done
	$(hide) (cd $(FROGGER_AERA_OVERLAY_DIR)/root && find lib system -type f | LC_ALL=C sort | \
		$(abspath $(HOST_OUT_EXECUTABLES)/toybox) cpio -o -H newc -R 0:0) > $(FROGGER_AERA_OVERLAY_DIR)/overlay.cpio
	$(hide) $(LZ4) -l -12 --favor-decSpeed -c $(FROGGER_AERA_OVERLAY_DIR)/overlay.cpio > $(FROGGER_AERA_OVERLAY_DIR)/overlay.cpio.lz4
	$(hide) $(UNPACK_BOOTIMG) --boot_img $(FROGGER_AERA_RECOVERY_IMAGE) --out $(FROGGER_AERA_OVERLAY_DIR)/unpack \
		--format=mkbootimg > $(FROGGER_AERA_OVERLAY_DIR)/mkbootimg.args
	$(hide) cat $(FROGGER_AERA_OVERLAY_DIR)/unpack/ramdisk $(FROGGER_AERA_OVERLAY_DIR)/overlay.cpio.lz4 \
		> $(FROGGER_AERA_OVERLAY_DIR)/ramdisk.lz4
	$(hide) eval $(MKBOOTIMG) $$(sed 's#--ramdisk [^ ]*#--ramdisk $(FROGGER_AERA_OVERLAY_DIR)/ramdisk.lz4#' \
		$(FROGGER_AERA_OVERLAY_DIR)/mkbootimg.args) --output $@
ifeq (true,$(BOARD_AVB_ENABLE))
	$(call assert-max-image-size,$@,$(call get-hash-image-max-size,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)))
	$(AVBTOOL) add_hash_footer --image $@ $(call get-partition-size-argument,$(BOARD_RECOVERYIMAGE_PARTITION_SIZE)) --partition_name recovery $(INTERNAL_AVB_RECOVERY_SIGNING_ARGS) $(BOARD_AVB_RECOVERY_ADD_HASH_FOOTER_ARGS)
endif
