# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
#
# Nothing Phone (4a) Pro - FroggerPro
# Source-kernel bring-up configuration
#

DEVICE_PATH := device/nothing/FroggerPro

# Vendor service accounts, matching the FroggerPro vendor image.
TARGET_FS_CONFIG_GEN += $(DEVICE_PATH)/config.fs

# Proprietary vendor additions
-include vendor/nothing/FroggerPro/BoardConfigVendor.mk

# Architecture
TARGET_ARCH := arm64
TARGET_ARCH_VARIANT := armv8-a
TARGET_CPU_ABI := arm64-v8a
TARGET_CPU_VARIANT := generic

# Platform
TARGET_BOARD_PLATFORM := sun
TARGET_USES_VULKAN := true
TARGET_BOOTLOADER_BOARD_NAME := sun
TARGET_NO_BOOTLOADER := true
BOARD_ROOT_EXTRA_SYMLINKS += \
    /vendor/firmware_mnt:firmware \
    /vendor/bt_firmware:bt_firmware \
    /vendor/dsp:dsp

# Boot image format
BOARD_BOOT_HEADER_VERSION := 4
BOARD_INIT_BOOT_HEADER_VERSION := 4
BOARD_KERNEL_PAGESIZE := 4096

# Kernel built from source (Linux 6.6.143 + techpack modules + merged kera DTB/DTBO).
BOARD_INCLUDE_DTB_IN_BOOTIMG := true
# Kernel parameters only. androidboot.* go in BOARD_BOOTCONFIG (below), like stock: with
# header v4 + bootconfig, init reads them from there (same ro.boot.* properties).
BOARD_KERNEL_CMDLINE := firmware_class.path=/vendor/firmware,/vendor/firmware_mnt/image,/firmware/image log_buf_len=1M nosoftlockup sysctl.kernel.firmware_config.force_sysfs_fallback=1
# Release hardening defaults on for user builds (see the AVB section below and device.mk).
# Decided here so the diagnostics switch can't leak onto a hardened kernel cmdline:
# device.mk forces FROGGER_INIT_DIAGNOSTICS=false on hardened builds, and this file must agree.
ifeq ($(TARGET_BUILD_VARIANT),user)
KAERU_RELEASE_HARDEN ?= true
else
KAERU_RELEASE_HARDEN ?= false
endif
FROGGER_INIT_DIAGNOSTICS ?= false
ifeq ($(KAERU_RELEASE_HARDEN),true)
override FROGGER_INIT_DIAGNOSTICS := false
endif
ifeq ($(FROGGER_INIT_DIAGNOSTICS),true)
BOARD_BOOTCONFIG += androidboot.frogger.init_log=1
endif
BOARD_KERNEL_BASE := 0x00000000
BOARD_KERNEL_IMAGE_NAME := Image
BOARD_USES_GENERIC_KERNEL_IMAGE := true
TARGET_KERNEL_VERSION := 6.6
TARGET_KERNEL_CLANG_VERSION := r563880c
TARGET_KERNEL_SOURCE := device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750
TARGET_KERNEL_CONFIG := gki_defconfig vendor/sun_perf.config vendor/FroggerPro.config
# Private Nura kernel (DEVTMPFS, FHANDLE, release suffix -nura). Opt-in only:
# NURA_KERNEL=true is set by nura/build-nura-kernel.sh, which also uses a
# separate OUT_DIR. Unset (every LineageOS build) = no change.
ifeq ($(NURA_KERNEL),true)
TARGET_KERNEL_CONFIG += vendor/nura.config
endif
TARGET_KERNEL_EXT_MODULE_ROOT := device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750/vendor
TARGET_KERNEL_EXT_MODULES := qcom/opensource/mmrm-driver qcom/opensource/mm-drivers/hw_fence qcom/opensource/mm-drivers/msm_ext_display qcom/opensource/mm-drivers/sync_fence qcom/opensource/securemsm-kernel qcom/opensource/audio-kernel qcom/opensource/synx-kernel qcom/opensource/display-drivers qcom/opensource/graphics-kernel qcom/opensource/touch-drivers qcom/opensource/dsp-kernel qcom/opensource/video-driver qcom/opensource/camera-kernel qcom/opensource/data-kernel/drivers/smem-mailbox qcom/opensource/wlan/platform qcom/opensource/bt-kernel qcom/opensource/datarmnet-ext/mem qcom/opensource/dataipa/drivers/platform/msm qcom/opensource/datarmnet/core qcom/opensource/datarmnet-ext/sch qcom/opensource/datarmnet-ext/aps qcom/opensource/datarmnet-ext/offload qcom/opensource/datarmnet-ext/perf_tether qcom/opensource/datarmnet-ext/shs qcom/opensource/datarmnet-ext/perf qcom/opensource/datarmnet-ext/wlan qcom/opensource/wlan/qcacld-3.0 qcom/opensource/stm-nfc-ese qcom/opensource/spu-kernel qcom/opensource/eva-kernel

# Match the OEM project define used by build.config.nothing.FroggerPro.
TARGET_KERNEL_ADDITIONAL_FLAGS += NT_PROJECT=FroggerPro

# Inject per-module CONFIG_* for Qualcomm ext modules that this generic ext-module
# flow does not configure (QC's own build sets them via BT_SELECT / bazel config_opt).
# Passed on the ext-module make command line via KERNEL_MAKE_FLAGS (see kernel.mk).
# Covers the device modules the boot/vendor load lists require but weren't being built:
#   btpower (MSM_BT_POWER), btfmcodec (BTFM_CODEC), btfm_slim_codec (SLIM_BTFM_CODEC;
#   the sun-asoc-snd machine defers forever without it -> no sound card -> audio HAL
#   never registers -> system_server watchdog at boot), radio-i2c-rtc6226-qca (I2C_RTC6226_QCA),
#   focaltech_fts (MSM_TOUCH obj + TOUCH_FOCALTECH sources).
# IPA (CONFIG_GSI/CONFIG_IPA3) is configured directly by dataipa/drivers/platform/msm/Kbuild
# via dataipa_GKI.conf; do not override CONFIG_IPA3/CONFIG_GSI on the make line.
BOARD_KERNEL_EXTRA_MAKE_FLAGS += \
    CONFIG_MSM_BT_POWER=m \
    CONFIG_BTFM_CODEC=m \
    CONFIG_BTFM_SWR=m \
    CONFIG_SLIM_BTFM_CODEC=m \
    CONFIG_I2C_RTC6226_QCA=m \
    CONFIG_MSM_TOUCH=m \
    CONFIG_TOUCH_FOCALTECH=y \
    CONFIG_DISPLAY_BUILD=m \
    CONFIG_DRM_MSM=y \
    CONFIG_DRM_MSM_SDE=y \
    CONFIG_DRM_MSM_DSI=y \
    CONFIG_DRM_MSM_DP=y \
    CONFIG_DRM_MSM_DP_MST=y \
    CONFIG_DRM_MSM_REGISTER_LOGGING=y \
    CONFIG_DRM_SDE_WB=y \
    CONFIG_DRM_SDE_VM=y \
    CONFIG_DRM_SDE_CESTA=y \
    CONFIG_DSI_PARSER=y \
    CONFIG_QCOM_MDSS_PLL=y \
    CONFIG_QCOM_SPEC_SYNC=y \
    CONFIG_QCOM_WCD939X_I2C=y \
    CONFIG_QTI_HW_FENCE=y \
    CONFIG_MSM_MMRM=y \
    CONFIG_SMMU_PROXY=y \
    CONFIG_SYNC_FILE=y \
    CONFIG_AUDIO_BTFM_PROXY=m \
    CONFIG_AUDIO_PKT_ION=m \
    CONFIG_AUDIO_PKT=m \
    CONFIG_AUDIO_PRM=m \
    CONFIG_DIGITAL_CDC_RSC_MGR=m \
    CONFIG_LPASS_BT_SWR=m \
    CONFIG_LPASS_CDC_RX_MACRO=m \
    CONFIG_LPASS_CDC_TX_MACRO=m \
    CONFIG_LPASS_CDC_VA_MACRO=m \
    CONFIG_LPASS_CDC_WSA2_MACRO=m \
    CONFIG_LPASS_CDC_WSA_MACRO=m \
    CONFIG_MSM_ADSP_LOADER=m \
    CONFIG_MSM_CDC_PINCTRL=m \
    CONFIG_MSM_EXT_DISPLAY=y \
    CONFIG_MSM_QDSP6_GPR_RPMSG=m \
    CONFIG_MSM_QDSP6_NOTIFIER=m \
    CONFIG_MSM_QDSP6_PDR=m \
    CONFIG_MSM_QDSP6_SSR=m \
    CONFIG_PINCTRL_LPI=m \
    CONFIG_SND_EVENT=m \
    CONFIG_SND_SOC_AW882XX=m \
    CONFIG_SND_SOC_LPASS_CDC=m \
    CONFIG_SND_SOC_MSM_HDMI_CODEC_RX=m \
    CONFIG_SND_SOC_MSM_QDSP6V2_INTF=m \
    CONFIG_SND_SOC_MSM_STUB=m \
    CONFIG_SND_SOC_QMP=m \
    CONFIG_SND_SOC_SUN=m \
    CONFIG_SND_SOC_SWR_DMIC=m \
    CONFIG_SND_SOC_TFA98XX=m \
    CONFIG_SND_SOC_WCD9378=m \
    CONFIG_SND_SOC_WCD9378_SLAVE=m \
    CONFIG_SND_SOC_WCD938X=m \
    CONFIG_SND_SOC_WCD938X_SLAVE=m \
    CONFIG_SND_SOC_WCD939X=m \
    CONFIG_SND_SOC_WCD939X_SLAVE=m \
    CONFIG_SND_SOC_WCD9XXX_V2=m \
    CONFIG_SND_SOC_WCD_IRQ=m \
    CONFIG_SND_SOC_WCD_MBHC_ADC=m \
    CONFIG_SND_SOC_WCD_MBHC=m \
    CONFIG_SND_SOC_WSA883X=m \
    CONFIG_SND_SOC_WSA884X=m \
    CONFIG_SND_SWR_HAPTICS=m \
    CONFIG_SOUNDWIRE=m \
    CONFIG_SOUNDWIRE_MSTR_CTRL=m \
    CONFIG_SPF_CORE=m \
    CONFIG_SWRM_VER_2P0=m \
    CONFIG_WCD9XXX_CODEC_CORE_V2=m \
    CONFIG_MSM_SPCOM=m \
    CONFIG_MSM_SPSS_UTILS=m \
    CONFIG_MSM_EVA=m \
    SPU_ROOT=$(abspath $(TARGET_KERNEL_SOURCE)/vendor/qcom/opensource/spu-kernel) \
    EVA_ROOT=$(abspath $(TARGET_KERNEL_SOURCE)/vendor/qcom/opensource/eva-kernel) \
    KCFLAGS=-I$(abspath $(TARGET_KERNEL_SOURCE)/vendor/qcom/opensource/mm-drivers/msm_ext_display/include)

# qcacld-3.0: build with MULTI_IF_NAME="qca6750" like stock (stock .ko has pld_ipci_qca6750).
# Otherwise Kbuild falls back to CHIP_NAME ?= $(MODNAME) and the driver asks for
# wlan/qca_cld/qca_cld3_qca6750/WCNSS_qcom_cfg.ini, which stock vendor lacks (only qca_cld/qca6750/)
# -> icnss2 "Driver probe failed: -1", no wlan0. Not set in the qcacld Makefile: an uncommitted
# kernel-tree edit makes the kernelrelease -dirty and every module's vermagic stops matching boot.img.
# KBUILD_EXTRA is appended to KBUILD_OPTIONS only by qcacld-3.0 and datarmnet-ext/*, which don't use
# CHIP_NAME (audio-kernel and display-drivers do, but never see it).
BOARD_KERNEL_EXTRA_MAKE_FLAGS += KBUILD_EXTRA=CHIP_NAME=qca6750

BOARD_USES_VENDOR_DLKMIMAGE := true
BOARD_USES_SYSTEM_DLKMIMAGE := true

include $(DEVICE_PATH)/kernel-modules.mk

# Physical partition sizes
BOARD_BOOTIMAGE_PARTITION_SIZE := 100663296
BOARD_INIT_BOOT_IMAGE_PARTITION_SIZE := 8388608
BOARD_VENDOR_BOOTIMAGE_PARTITION_SIZE := 100663296
BOARD_PVMFWIMAGE_PARTITION_SIZE := 1048576
BOARD_DTBOIMG_PARTITION_SIZE := 52428800

# Build and merge the kera DTB/DTBO with techpack devicetrees from source
# so the display/audio/camera/wireless bindings match the source kernel.
BOARD_USES_QCOM_MERGE_DTBS_SCRIPT := true
BOARD_KERNEL_SEPARATED_DTBO := true
BOARD_PREBUILT_DTBOIMAGE := $(PRODUCT_OUT)/dtbo-pre.img
BOARD_CUSTOM_DTBIMG_MK := $(DEVICE_PATH)/dt_image.mk
TARGET_KERNEL_DTB := dtbs
TARGET_MERGE_DTBS_WILDCARD := *
TARGET_MERGE_DTBOS_WILDCARD := *
BOARD_RECOVERYIMAGE_PARTITION_SIZE := 104857600

# Stock recovery is a separate ramdisk-only image
BOARD_EXCLUDE_KERNEL_FROM_RECOVERY_IMAGE := true
BOARD_RAMDISK_USE_LZ4 := true

# A/B OTA
AB_OTA_UPDATER := true
AB_OTA_PARTITIONS += \
    boot \
    dtbo \
    init_boot \
    odm \
    product \
    pvmfw \
    recovery \
    system \
    system_dlkm \
    system_ext \
    vbmeta \
    vbmeta_system \
    vbmeta_vendor \
    vendor \
    vendor_boot \
    vendor_dlkm


# Metadata is mounted before the system root switch.
BOARD_USES_METADATA_PARTITION := true

# Dynamic partitions
BOARD_SUPER_PARTITION_SIZE := 9663676416
BOARD_SUPER_PARTITION_GROUPS := qualcomm_dynamic_partitions

BOARD_QUALCOMM_DYNAMIC_PARTITIONS_PARTITION_LIST := \
    system \
    system_ext \
    product \
    vendor \
    odm \
    system_dlkm \
    vendor_dlkm

BOARD_QUALCOMM_DYNAMIC_PARTITIONS_SIZE := 9659482112

# Filesystems / flash geometry
BOARD_FLASH_BLOCK_SIZE := 262144
TARGET_USERIMAGES_USE_EXT4 := true
TARGET_USERIMAGES_USE_F2FS := true

# Recovery
TARGET_RECOVERY_FSTAB := $(DEVICE_PATH)/recovery/recovery.fstab
TARGET_RECOVERY_PIXEL_FORMAT := RGBX_8888
TARGET_RECOVERY_DENSITY := xxhdpi
# Recovery selector: orangefox (default), aera, or lineage (stock Lineage recovery).
# Legacy FROGGER_USE_AERA_RECOVERY=false maps to lineage unless FROGGER_RECOVERY is set.
ifeq ($(FROGGER_USE_AERA_RECOVERY),false)
FROGGER_RECOVERY ?= lineage
else
FROGGER_RECOVERY ?= orangefox
endif
$(if $(filter-out orangefox aera lineage,$(FROGGER_RECOVERY)),\
    $(error Invalid FROGGER_RECOVERY='$(FROGGER_RECOVERY)'; expected orangefox, aera, or lineage))
ifneq ($(filter orangefox aera,$(FROGGER_RECOVERY)),)
BOARD_CUSTOM_BOOTIMG_MK := $(DEVICE_PATH)/bootimg.mk
# Ship the prebuilt recovery.img in target files too, so A/B OTA payloads (sideload/updater)
# keep it instead of the Lineage recovery add_img_to_target_files would rebuild
# (patches/0013-build-copy-recovery-image-to-target-files.patch).
BOARD_COPY_RECOVERY_IMAGE_TO_TARGET_FILES := true
endif
# The prebuilt OrangeFox reports ro.product.device=froggerPro (lowercase f); its OTA check
# compares that against the zip's pre-device (comma/|/: separated list) and refused
# "Package is for product FroggerPro but expected froggerPro". Accept both spellings.
TARGET_OTA_ASSERT_DEVICE := FroggerPro,froggerPro

# Ryū KaeruOS boot animation (branding/, generated by branding/make-branding.py). Lineage only
# uses a prebuilt TARGET_BOOTANIMATION when the screen size is set as well. Lineage's rule copies
# it by path without tracking the file, so make-branding.py publishes a content-named copy
# (bootanimation-<hash>.zip): a new animation is a new path and always gets rebuilt.
TARGET_SCREEN_WIDTH := 1260
TARGET_SCREEN_HEIGHT := 2800
TARGET_BOOTANIMATION := $(firstword $(wildcard $(DEVICE_PATH)/branding/bootanimation-*.zip) \
                                    $(DEVICE_PATH)/branding/bootanimation.zip)

# Stock recovery uses boot image header v4.
# Use the same header version for the generated boot images.
BOARD_RECOVERY_MKBOOTIMG_ARGS += --header_version $(BOARD_BOOT_HEADER_VERSION)
BOARD_MKBOOTIMG_ARGS += --header_version $(BOARD_BOOT_HEADER_VERSION)
BOARD_MKBOOTIMG_INIT_ARGS += --header_version $(BOARD_BOOT_HEADER_VERSION)

# Stock regional/SOC VINTF manifests, registered as SKU manifests.
ODM_MANIFEST_SKUS += JPN
ODM_MANIFEST_JPN_FILES += vendor/nothing/FroggerPro/proprietary/odm/etc/vintf/manifest_JPN.xml
DEVICE_MANIFEST_SKUS += kera sun tuna
# Device-owned SKU manifests let assemble_vintf inject BOARD_SEPOLICY_VERS.
DEVICE_MANIFEST_KERA_FILES += $(DEVICE_PATH)/vintf/manifest_kera.xml
DEVICE_MANIFEST_SUN_FILES += $(DEVICE_PATH)/vintf/manifest_sun.xml
DEVICE_MANIFEST_TUNA_FILES += $(DEVICE_PATH)/vintf/manifest_tuna.xml
DEVICE_MANIFEST_FILE += $(DEVICE_PATH)/vintf/power.xml

# GApps build selector:
#   none     (default) - vanilla Ryū KaeruOS (EROFS on all dynamic partitions, full AVB on user)
#   sideload           - writable ext4 on system/system_ext/product with reserved headroom +
#                        AVB --flags 3 so flashable GApps zips (NikGapps/MindTheGapps) can be
#                        sideloaded in recovery (vendor/odm/*_dlkm stay EROFS to fit in super)
#   gms                - bake GApps at build time via vendor/partner_gms (WITH_GMS=true in
#                        lineage_FroggerPro.mk); keeps EROFS and full AVB intact
#   sandboxed          - GrapheneOS-style sandboxed Google Play: ships the GmsCompat apps
#                        (device.mk); Play services/Store are installed by the user as ordinary
#                        apps. Keeps EROFS and full AVB (same partition setup as none).
FROGGER_GAPPS ?= none
$(if $(filter-out none sideload gms sandboxed,$(FROGGER_GAPPS)),\
    $(error Invalid FROGGER_GAPPS='$(FROGGER_GAPPS)'; expected none, sideload, gms, or sandboxed))

# Missing Images & Partitions Filesystems
BOARD_ODMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_SYSTEM_DLKMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_VENDORIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_VENDOR_DLKMIMAGE_FILE_SYSTEM_TYPE := erofs
ifeq ($(FROGGER_GAPPS),sideload)
BOARD_PRODUCTIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_SYSTEM_EXTIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_PRODUCTIMAGE_EXTFS_INODE_COUNT ?= -1
BOARD_SYSTEM_EXTIMAGE_EXTFS_INODE_COUNT ?= -1
BOARD_SYSTEMIMAGE_EXTFS_INODE_COUNT ?= -1
# Sized for the slim KaeruOS NikGapps-omni zip (~0.55 GiB product, nothing in system_ext) plus
# ~650 MB spare; leaves ~1.5 GB of super headroom. NikGapps-full (~2.52 GiB) needs ~2.7e9.
BOARD_PRODUCTIMAGE_PARTITION_RESERVED_SIZE ?= 1200000000
BOARD_SYSTEM_EXTIMAGE_PARTITION_RESERVED_SIZE ?= 67108864
BOARD_SYSTEMIMAGE_PARTITION_RESERVED_SIZE ?= 50331648
else
BOARD_PRODUCTIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_SYSTEM_EXTIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE := erofs
endif

TARGET_COPY_OUT_ODM := odm
TARGET_COPY_OUT_SYSTEM_DLKM := system_dlkm
TARGET_COPY_OUT_VENDOR_DLKM := vendor_dlkm

# SELinux
# include vendor/nothing/NanoGlyph/sepolicy/config.mk
# include hardware/nothing/config.mk
# Qualcomm system_ext and product SELinux policies
include device/qcom/sepolicy/SEPolicy.mk

# Qualcomm vendor SELinux policies
include device/qcom/sepolicy_vndr/SEPolicy.mk
BOARD_VENDOR_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/vendor
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/system_ext/private
BOARD_VENDOR_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/crdroid/vendor
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/crdroid/private
SYSTEM_EXT_PUBLIC_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/crdroid/public
include device/lineage/sepolicy/libperfmgr/sepolicy.mk

# Wi-Fi
BOARD_WLAN_DEVICE := qcwcn
BOARD_HOSTAPD_DRIVER := NL80211
BOARD_HOSTAPD_PRIVATE_LIB := lib_driver_cmd_$(BOARD_WLAN_DEVICE)
BOARD_WPA_SUPPLICANT_DRIVER := $(BOARD_HOSTAPD_DRIVER)
BOARD_WPA_SUPPLICANT_PRIVATE_LIB := $(BOARD_HOSTAPD_PRIVATE_LIB)
BOARD_WPA_SUPPLICANT_PRIVATE_LIB_EVENT := "ON"
WIFI_DRIVER_STATE_CTRL_PARAM := "/dev/wlan"
WIFI_DRIVER_STATE_OFF := "OFF"
WIFI_DRIVER_STATE_ON := "ON"
WIFI_FEATURE_HOSTAPD_11AX := true
WIFI_FEATURE_SUPPLICANT_11AX := true
WIFI_HIDL_FEATURE_AWARE := true
WIFI_HIDL_FEATURE_DUAL_INTERFACE := true
WIFI_HIDL_UNIFIED_SUPPLICANT_SERVICE_RC_ENTRY := true
WPA_SUPPLICANT_VERSION := VER_0_8_X
TARGET_COPY_OUT_VENDOR := vendor
TARGET_COPY_OUT_PRODUCT := product
TARGET_COPY_OUT_SYSTEM_EXT := system_ext
PRODUCT_SOONG_NAMESPACES += hardware/qcom-caf/wlan
PRODUCT_SOONG_NAMESPACES += hardware/qcom-caf/wlan/qcwcn
PRODUCT_SOONG_NAMESPACES += hardware/qcom-caf/sm8750

# Stock vendor prebuilts own these install paths; retain source variants for linking.
SOONG_CONFIG_NAMESPACES += froggerpro_stock
SOONG_CONFIG_froggerpro_stock += source_libraries
SOONG_CONFIG_froggerpro_stock_source_libraries := \
    libvmmem \
    libalsautils \
    libalsautilsv2 \
    libandroid_runtime_lazy \
    libar-acdb \
    libar-gpr \
    libar-gsl \
    libar-pal \
    libats \
    libaudio_aidl_conversion_common_ndk \
    libaudioaidlcommon \
    libaudiochargerlistener \
    libbatterylistener \
    libbluetooth_audio_session \
    libbluetooth_audio_session_aidl \
    libbundleaidl \
    libcamera2ndk_vendor \
    libcodec2_aidl \
    libcodec2_hal_common \
    libcppbor_external \
    libcustomva_intf \
    libdisplayconfig.qti \
    libdisplaydebug \
    libdownmixaidl \
    libdrmutils \
    libdynamicsprocessingaidl \
    libfilefinder \
    libflatbuffers-cpp \
    libfmpal \
    libgpu_tonemapper \
    libhfp_pal \
    libhistogram \
    libhotword_intf \
    libipanat \
    libloudnessenhanceraidl \
    liblx-ar_util \
    liblx-osal \
    libmapperutils \
    libmediautils_vendor \
    libpalclient \
    libpaleventnotifier \
    libpalipcservice \
    libpsi \
    libqcompostprocbundle \
    libqcomvisualizer \
    libqcomvoiceprocessing \
    libqti_vndfwk_detect \
    libreverbaidl \
    libsdedrm \
    libsdmclient \
    libsdmcore \
    libsdmdal \
    libsdmutils \
    libsndcardparser \
    libsoft_attestation_cert \
    libtinyalsav2 \
    libvibratorutils \
    libvisualizeraidl \
    libvndfwk_detect_jni.qti \
    libvolumelistener \
    libvui_intf \
    libwifi-hal-ctrl \
    libwifi-hal-qcom \
    qti-audio-types-aidl-V1-ndk \
    vendor.display.config@1.0 \
    vendor.display.config@1.1 \
    vendor.display.config@1.10 \
    vendor.display.config@1.11 \
    vendor.display.config@1.2 \
    vendor.display.config@1.3 \
    vendor.display.config@1.4 \
    vendor.display.config@1.5 \
    vendor.display.config@1.6 \
    vendor.display.config@1.7 \
    vendor.display.config@1.8 \
    vendor.display.config@1.9 \
    vendor.display.config@2.0 \
    vendor.qti.hardware.bluetooth.audio-V1-ndk \
    vendor.qti.hardware.bluetooth_audio@2.0 \
    vendor.qti.hardware.bluetooth_audio@2.1 \
    vendor.qti.hardware.camera.aon-V1-ndk \
    vendor.qti.hardware.camera.aon-V2-ndk \
    vendor.qti.hardware.camera.offlinecamera-V1-ndk \
    vendor.qti.hardware.camera.offlinecamera-V2-ndk \
    vendor.qti.hardware.display.allocator@1.0 \
    vendor.qti.hardware.display.allocator@3.0 \
    vendor.qti.hardware.display.allocator@4.0 \
    vendor.qti.hardware.display.composer@1.0 \
    vendor.qti.hardware.display.composer@2.0 \
    vendor.qti.hardware.display.mapper@1.0 \
    vendor.qti.hardware.display.mapper@1.1 \
    vendor.qti.hardware.display.mapper@2.0 \
    vendor.qti.hardware.display.mapper@3.0 \
    vendor.qti.hardware.display.mapper@4.0 \
    vendor.qti.hardware.display.mapperextensions@1.0 \
    vendor.qti.hardware.display.mapperextensions@1.1 \
    vendor.qti.hardware.display.mapperextensions@1.2 \
    vendor.qti.hardware.display.mapperextensions@1.3 \
    vendor.qti.hardware.paleventnotifier-V2-ndk \
    vendor.qti.hardware.perf@2.0 \
    vendor.qti.hardware.perf@2.1 \
    vendor.qti.hardware.perf@2.2 \
    vendor.qti.hardware.qspa-V1-ndk \
    vendor.qti.hardware.servicetracker@1.0 \
    vendor.qti.hardware.servicetracker@1.1 \
    vendor.qti.hardware.servicetrackeraidl-V1-ndk \
    vendor.qti.hardware.systemhelper@1.0 \
    vendor.qti.hardware.systemhelperaidl-V1-ndk \
    vendor.qti.hardware.wifi.supplicant-V1-ndk \
    wifi_legacy

# Preserve stock configuration files at destinations also provided by source modules.
# Evaluate after Android resolves the partition path placeholders in PRODUCT_COPY_FILES.
SOONG_CONFIG_froggerpro_stock += copy_destinations
SOONG_CONFIG_froggerpro_stock_copy_destinations = $(sort $(foreach stock_copy,\
    $(filter vendor/nothing/FroggerPro/proprietary/%,$(PRODUCT_COPY_FILES)),\
    $(word 2,$(subst :, ,$(stock_copy)))))

# Source-built kernel modules are installed by vendor/lineage/build/tasks/kernel.mk.
# Do not load modules from the stock 6.6.127 kernel into the rebuilt kernel.

# AVB partition split/rollback locations verified from the matched stock dump.
# Prefer the private RSA-4096 AVB key when present; fall back to AOSP testkey.
BOARD_AVB_ENABLE := true
# Release-hardened builds (KAERU_RELEASE_HARDEN=true, default on user builds) enable
# full AVB verification (--flags 0) alongside disabling baked host ADB keys.
# (KAERU_RELEASE_HARDEN is defaulted near the top of this file.)
ifeq ($(FROGGER_GAPPS),sideload)
ifeq ($(KAERU_RELEASE_HARDEN),true)
$(warning FROGGER_GAPPS=sideload disables AVB verification (vbmeta --flags 3) on a release-hardened build: the phone must stay unlocked and dm-verity is off)
endif
BOARD_AVB_MAKE_VBMETA_IMAGE_ARGS += --flags 3
else ifneq ($(KAERU_RELEASE_HARDEN),true)
BOARD_AVB_MAKE_VBMETA_IMAGE_ARGS += --flags 3
endif
BOARD_AVB_ROLLBACK_INDEX := $(PLATFORM_SECURITY_PATCH_TIMESTAMP)
ifeq ($(KAERU_RELEASE_HARDEN),true)
ifeq ($(wildcard vendor/lineage-priv/keys/avb_rsa4096.pem),)
$(error KAERU_RELEASE_HARDEN=true requires vendor/lineage-priv/keys/avb_rsa4096.pem; refusing silent fallback to AOSP testkey)
endif
BOARD_AVB_KEY_PATH := vendor/lineage-priv/keys/avb_rsa4096.pem
else
BOARD_AVB_KEY_PATH := $(if $(wildcard vendor/lineage-priv/keys/avb_rsa4096.pem),vendor/lineage-priv/keys/avb_rsa4096.pem,external/avb/test/data/testkey_rsa4096.pem)
endif
BOARD_AVB_ALGORITHM := SHA256_RSA4096
BOARD_AVB_BOOT_KEY_PATH := $(BOARD_AVB_KEY_PATH)
BOARD_AVB_BOOT_ALGORITHM := $(BOARD_AVB_ALGORITHM)
BOARD_AVB_BOOT_ROLLBACK_INDEX := $(PLATFORM_SECURITY_PATCH_TIMESTAMP)
BOARD_AVB_BOOT_ROLLBACK_INDEX_LOCATION := 3
BOOT_OS_VERSION := 17
INIT_BOOT_OS_VERSION := 17
BOOT_SECURITY_PATCH := $(PLATFORM_SECURITY_PATCH)
BOARD_AVB_RECOVERY_KEY_PATH := $(BOARD_AVB_KEY_PATH)
BOARD_AVB_RECOVERY_ALGORITHM := $(BOARD_AVB_ALGORITHM)
BOARD_AVB_RECOVERY_ROLLBACK_INDEX := $(PLATFORM_SECURITY_PATCH_TIMESTAMP)
BOARD_AVB_RECOVERY_ROLLBACK_INDEX_LOCATION := 1
BOARD_AVB_VBMETA_SYSTEM := system system_ext product
BOARD_AVB_VBMETA_SYSTEM_KEY_PATH := $(BOARD_AVB_KEY_PATH)
BOARD_AVB_VBMETA_SYSTEM_ALGORITHM := $(BOARD_AVB_ALGORITHM)
BOARD_AVB_VBMETA_SYSTEM_ROLLBACK_INDEX := $(PLATFORM_SECURITY_PATCH_TIMESTAMP)
BOARD_AVB_VBMETA_SYSTEM_ROLLBACK_INDEX_LOCATION := 2
BOARD_AVB_VBMETA_VENDOR := vendor odm system_dlkm vendor_dlkm
BOARD_AVB_VBMETA_VENDOR_KEY_PATH := $(BOARD_AVB_KEY_PATH)
BOARD_AVB_VBMETA_VENDOR_ALGORITHM := $(BOARD_AVB_ALGORITHM)
BOARD_AVB_VBMETA_VENDOR_ROLLBACK_INDEX := $(PLATFORM_SECURITY_PATCH_TIMESTAMP)
BOARD_AVB_VBMETA_VENDOR_ROLLBACK_INDEX_LOCATION := 4

# dm-verity hashtrees: SHA-256 like stock Nothing OS (the AVB default is SHA-1).
$(foreach p,SYSTEM SYSTEM_EXT PRODUCT VENDOR ODM SYSTEM_DLKM VENDOR_DLKM, \
    $(eval BOARD_AVB_$(p)_ADD_HASHTREE_FOOTER_ARGS += --hash_algorithm sha256))

# Enable shared Qualcomm display include paths and kernel UAPI dependencies.
$(call soong_config_set,qtidisplay,default,true)

# Fields required by the selected Qualcomm display allocator implementation.
$(call soong_config_set,qtidisplay,gralloc_handle_has_reserved_size,true)
$(call soong_config_set,qtidisplay,gralloc_handle_has_custom_content_md_reserved_size,true)

$(call soong_config_set,qtidisplay,gralloc_handle_has_ubwcp_format,true)
$(call soong_config_set,qtidisplay,mapper_ext,true)
$(call soong_config_set,qtidisplay,composer_version,v3_3)
DEVICE_FRAMEWORK_COMPATIBILITY_MATRIX_FILE += device/nothing/FroggerPro/framework_compatibility_matrix.xml
DEVICE_FRAMEWORK_COMPATIBILITY_MATRIX_FILE += $(DEVICE_PATH)/vintf/nanoglyph-framework-matrix.xml

# Match the existing metadata filesystem and stock vendor identity.
BOARD_BOOTCONFIG += \
    androidboot.hardware=qcom \
    androidboot.load_modules_parallel=true \
    androidboot.usbcontroller=a600000.dwc3 \
    androidboot.serialconsole=0 \
    androidboot.memcg=1 \
    androidboot.hypervisor.protected_vm.supported=true \
    androidboot.vendor.qspa=true \
    androidboot.product.vendor.sku=kera
VENDOR_SECURITY_PATCH := 2026-04-05

# Select the complete OEM audio core for this device while retaining source modules elsewhere.
FROGGER_USE_STOCK_AUDIO_CORE ?= true
SOONG_CONFIG_NAMESPACES += froggerpro
SOONG_CONFIG_froggerpro += stock_audio_core
SOONG_CONFIG_froggerpro_stock_audio_core := $(FROGGER_USE_STOCK_AUDIO_CORE)

# Keep display userspace ABI paired with the preserved proprietary extension.
$(call soong_config_set_bool,froggerpro,preserved_display,true)

# The qcom video-driver techpack creates in-tree symlinks + a generated header
# during its kernel-module build, which SISO's read-only source sandbox rejects.
# Allowlist that dir as writable. Lineage hard-sets BUILD_BROKEN_SRC_DIR_RW_ALLOWLIST
# (:= $(abspath .repo/manifests.git)) in vendor/lineage/config/BoardConfigLineage.mk
# AFTER this file is read, so setting the var here directly would be clobbered. We
# instead hand the path to Lineage via this hook var, which BoardConfigLineage.mk
# appends to its allowlist. Entries MUST be absolute (Lineage uses $(abspath ...)).
DEVICE_SRC_DIR_RW_ALLOWLIST += $(abspath device/nothing/FroggerPro-kernel/android_kernel_msm-6.6_nothing_sm7750/vendor/qcom/opensource/video-driver)

# Every module named in the load lists must be built: a missing one fails the build
# instead of being silently dropped from modules.load. Audited 2026-12-04: all
# 77/128/314/315/396 entries (system_dlkm, vendor_ramdisk, .recovery, recovery,
# vendor_dlkm) are built, including radio-i2c-rtc6226-qca, gsim, ipam and ipanetm,
# which once were not. awinic_haptic.ko is filtered out in kernel-modules.mk on purpose.
BOARD_KERNEL_MODULES_LOAD_ALLOW_MISSING := false
