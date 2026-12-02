# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
# Custom DTB image rule for FroggerPro (source kernel profile).
# Builds base kera DTBs/DTBOs and the Qualcomm techpack *-devicetree DTBOs,
# then merges them via Lineage's merge_dtbs.py.

FROGGER_TECHPACK_DEVICETREES := \
	display-devicetree \
	audio-devicetree \
	bt-devicetree \
	camera-devicetree \
	data-devicetree \
	dsp-devicetree \
	eSE-devicetree \
	graphics-devicetree \
	nfc-devicetree \
	synx-devicetree \
	video-devicetree \
	wlan/wlan-devicetree

$(DTB_OUT):
	mkdir -p $(DTB_OUT)

$(DTBS_BASE):
	mkdir -p $(DTBS_BASE)

$(DTBS_OUT):
	mkdir -p $(DTBS_OUT)

$(INSTALLED_DTBIMAGE_TARGET): $(HOST_OUT_EXECUTABLES)/fdtget $(HOST_OUT_EXECUTABLES)/fdtput $(HOST_OUT_EXECUTABLES)/fdtoverlay $(HOST_OUT_EXECUTABLES)/fdtoverlaymerge $(HOST_OUT_EXECUTABLES)/ufdt_apply_overlay $(DTBS_BASE) $(DTBS_OUT)
$(INSTALLED_DTBIMAGE_TARGET): $(DTC) $(DTB_OUT)
	@echo "Building dtb.img (with techpack devicetrees)"
	$(hide) find $(DTB_OUT)/arch/$(KERNEL_ARCH)/boot/dts -type f -name "*.dtb*" | xargs rm -f
	$(hide) find $(DTB_OUT)/vendor/qcom/opensource -type f -name "*.dtbo" 2>/dev/null | xargs rm -f
	$(call make-kernel-config,$(DTB_OUT),$(ALL_KERNEL_DEFCONFIG_SRCS))
	$(call make-dtb-target,$(TARGET_KERNEL_DTB))
	$(foreach tp,$(FROGGER_TECHPACK_DEVICETREES),\
		$(call internal-make-kernel-target,$(DTB_OUT),M=vendor/qcom/opensource/$(tp) KBUILD_EXTMOD_DTS=. MSM_ARCH=sun $(if $(filter audio-devicetree,$(tp)),KBUILD_DTC_INCLUDE=$(abspath $(KERNEL_SRC))/vendor/qcom/opensource/audio-kernel/include)$(if $(filter camera-devicetree,$(tp)),CAMERA_DEVICETREE_ROOT=$(abspath $(KERNEL_SRC))/vendor/qcom/opensource/camera-devicetree KBUILD_DTC_INCLUDE=$(abspath $(KERNEL_SRC))/vendor/qcom/opensource/camera-kernel MODNAME=camera-devicetree)$(if $(filter synx-devicetree,$(tp)),SYNX_DEVICETREE_ROOT=$(abspath $(KERNEL_SRC))/vendor/qcom/opensource/synx-devicetree KBUILD_DTC_INCLUDE=$(abspath $(KERNEL_SRC))/vendor/qcom/opensource/synx-kernel MODNAME=synx-devicetree) dtbs) &&) true
	$(hide) rm -rf $(DTB_OUT)/dtb_staging
	$(call internal-make-kernel-target,$(DTB_OUT),INSTALL_DTBS_PATH=$(abspath $(DTB_OUT))/dtb_staging DTB_TYPES="sun-overlays-" dtbs_install)
	$(hide) find $(DTBS_BASE) -type f -name "*.dtb*" | xargs rm -f
	$(hide) find $(DTBS_OUT) -type f -name "*.dtb*" | xargs rm -f
	find $(DTB_OUT)/dtb_staging -type f \( -name "*.dtb" -o -name "*.dtbo" \) -exec mv -t $(DTBS_BASE)/ {} +
	PATH=$(abspath $(HOST_OUT_EXECUTABLES)):$${PATH} python3 $(BUILD_TOP)/vendor/lineage/build/tools/merge_dtbs.py --base $(DTBS_BASE) --techpack $(DTB_OUT)/vendor/qcom/opensource --out $(DTBS_OUT)
	cat $(shell find $(DTBS_OUT) -type f -name "$(TARGET_MERGE_DTBS_WILDCARD).dtb" | sort) > $@
	$(hide) touch -c $(DTB_OUT)
