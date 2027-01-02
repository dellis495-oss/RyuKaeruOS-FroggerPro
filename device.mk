# SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
# SPDX-License-Identifier: Apache-2.0
#
# Copyright 2014 The Android Open-Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

# Match the launch API level in stock C5.0-260902-1559 vendor/build.prop.
PRODUCT_SHIPPING_API_LEVEL := 36
# Our from-source kernel emits its own VINTF kernel-requirement (FCM 202404) that
# doesn't line up with the framework compatibility matrix (the working profile used a
# prebuilt kernel with matching VINTF data). Relax the kernel VINTF enforcement for this
# custom build — the kernel is correct for the device; this is build/make's documented remedy.
PRODUCT_OTA_ENFORCE_VINTF_KERNEL_REQUIREMENTS := false
# The stock vendor still depends on HIDL HALs past framework compatibility level 8.
PRODUCT_HIDL_ENABLED := true
# Match the real stock hardware feature declarations; these gate framework services.
# KeyMint already owns hardware_keystore.xml through its Soong module.
PRODUCT_COPY_FILES += $(filter-out %/android.hardware.hardware_keystore.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.hardware_keystore.xml,$(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/hardware-features,$(TARGET_COPY_OUT_VENDOR)/etc/permissions))
# Google eSIM LPA (default on for eSIM support; set KAERU_INCLUDE_EUICC=false for zero-Google builds).
KAERU_INCLUDE_EUICC ?= true
ifeq ($(KAERU_INCLUDE_EUICC),true)
PRODUCT_PACKAGES += FroggerEuiccGoogle
PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.telephony.euicc.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/permissions/android.hardware.telephony.euicc.xml \
    $(LOCAL_PATH)/configs/permissions/privapp-permissions-frogger-euicc.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/permissions/privapp-permissions-frogger-euicc.xml
endif

# Default runtime permission grants for RyuHeart (must not depend on KAERU_INCLUDE_EUICC).
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/permissions/default-permissions_org.froggerpro.ryuheart.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/default-permissions/default-permissions_org.froggerpro.ryuheart.xml \
    $(LOCAL_PATH)/configs/permissions/default-permissions_org.froggerpro.glyph.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/default-permissions/default-permissions_org.froggerpro.glyph.xml \
    $(LOCAL_PATH)/configs/permissions/default-permissions_org.froggerpro.clock.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/default-permissions/default-permissions_org.froggerpro.clock.xml \
    $(LOCAL_PATH)/configs/permissions/default-permissions_com.android.dialer.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/default-permissions/default-permissions_com.android.dialer.xml \
    $(LOCAL_PATH)/configs/sysconfig/org.froggerpro.clock.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/sysconfig/org.froggerpro.clock.xml

# Privileged permission allowlists must share the APKs' system_ext partition.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/permissions/privapp-permissions-frogger-telephony.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-frogger-telephony.xml
$(call inherit-product, device/nothing/FroggerPro/glyph.mk)
$(call inherit-product, device/nothing/FroggerPro/crdroid-settings.mk)

# Run the stock SoC detection before vendor HALs consume the QCV properties.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/init/init.qti.qcv.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qti.qcv.sh
PRODUCT_VENDOR_PROPERTIES += ro.vendor.init_dev_config.path=/vendor/bin/init.qti.qcv.sh

# Set KAERU_RELEASE_HARDEN=true for shareable/production Security OS builds
# (automatically defaults to true on `user` builds): enables full AVB (--flags 0),
# disables baked host ADB keys and early init diagnostics, omits adb-shell-readable
# pstore dump, and marks the build as release-hardened.
ifeq ($(TARGET_BUILD_VARIANT),user)
KAERU_RELEASE_HARDEN ?= true
else
KAERU_RELEASE_HARDEN ?= false
endif
ifeq ($(KAERU_RELEASE_HARDEN),true)
override FROGGER_BAKE_ADB_KEYS := false
override FROGGER_INIT_DIAGNOSTICS := false
PRODUCT_SYSTEM_PROPERTIES += ro.kaeru.release_hardened=1
endif

# Enable early userspace diagnostics only when explicitly requested (and never on hardened builds).
FROGGER_INIT_DIAGNOSTICS ?= false
ifeq ($(FROGGER_INIT_DIAGNOSTICS),true)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/init/init.frogger-diagnostics.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/init.frogger-diagnostics.rc
endif

# Non-hardened builds keep the last 3 boots' pstore logs in /data/misc/frogger_lastkmsg
# (readable from adb shell without root). Must be system_ext, not vendor: see the rc.
ifneq ($(KAERU_RELEASE_HARDEN),true)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/init/init.frogger-lastkmsg.rc:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/init/init.frogger-lastkmsg.rc
endif

# Bring-up builds may opt into a baked ADB key when the authorization UI is
# unavailable. Do not also set PRODUCT_ADB_KEYS, which installs the same path.
FROGGER_BAKE_ADB_KEYS ?= false
ifeq ($(FROGGER_BAKE_ADB_KEYS),true)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/prebuilts/adb_keys.pub:$(TARGET_COPY_OUT_PRODUCT)/etc/security/adb_keys
endif

# Preserve the verified on-device navigation, SystemUI, Launcher, branding, and telephony overlays.
PRODUCT_PACKAGES += \
    FroggerFrameworkOverlay \
    FroggerSystemUIOverlay \
    FroggerSettingsOverlay \
    FroggerWallpapers

# Ryū KaeruOS high-res SetupWizard animated hero & still artwork.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/branding/art/ronin-five-beat.gif:$(TARGET_COPY_OUT_PRODUCT)/etc/kaeru-branding/welcome-hero.gif \
    $(LOCAL_PATH)/wallpapers/res/drawable-nodpi/kaeru_ronin_rain.jpg:$(TARGET_COPY_OUT_PRODUCT)/etc/kaeru-branding/welcome-hero.jpg \
    $(LOCAL_PATH)/wallpapers/res/drawable-nodpi/kaeru_dragon_obsidian.jpg:$(TARGET_COPY_OUT_PRODUCT)/etc/kaeru-branding/wallpaper-preview.jpg \
    $(LOCAL_PATH)/branding/contributors-sri.jpg:$(TARGET_COPY_OUT_PRODUCT)/etc/kaeru-branding/contributors-sri.jpg

# Password-gated SELinux enforcing/permissive switch (selinux-switch/).
PRODUCT_PACKAGES += selinux-switch

# System-wide Ryū KaeruOS security posture & isolation controller (security-modes/).
PRODUCT_PACKAGES += kaeru_mode

# Turns the Updater app off while the other slot holds Linux, which an update would overwrite (ota-guard/).
PRODUCT_PACKAGES += kaeru_ota_guard

# Debloat: drops unneeded stock/LineageOS apps via overrides (see debloat/)
PRODUCT_PACKAGES += kaeru_debloat

# Image-based BlackArch chroot tooling + first-boot setup (chroots/). Pulls in the
# ba-*.sh tools via `required`; SELinux type in sepolicy/system_ext/private/frogger_chroot.te.
PRODUCT_PACKAGES += frogger_chroot_firstboot

# RyuHeart (apps/RyuHeart/, GPLv3): tool browser with tldr examples, chroot control,
# package management and an embedded Termux terminal for the BlackArch and Kali chroots.
PRODUCT_PACKAGES += RyuHeart bootctl

# Hardened File & Vault Manager (apps/KaeruFiles/, GPLv3): zero INTERNET permission,
# AES-256-GCM file encryption, cryptographic file shredder, EXIF/GPS stripper, LUKS2 vault browser.
PRODUCT_PACKAGES += KaeruFiles

# Kaeru Keyboard (apps/KaeruKeyboard/, forked LatinIME): zero INTERNET permission,
# automatic terminal mode + sticky modifiers, Kaeru panel & signature-guarded RyuHeart bridge.
PRODUCT_PACKAGES += KaeruKeyboard

# KaeruLauncher (apps/KaeruLauncher/, Launcher3 Quickstep fork): home, recents and gesture provider.
# Its `overrides` keep Trebuchet (Launcher3QuickStep) and Launcher3Overlay off the image.
PRODUCT_PACKAGES += KaeruLauncher

# Kaeru Assistant runs local diagnostics and observer-only inference.
PRODUCT_PACKAGES += KaeruAssistant kaeru_llama_completion

# Mode apps fully folded into RyuHeart (Role boards + launcher aliases): Red/Blue/DarkTor/RF/Lab.
# The standalone KaeruRedTeam/BlueTeam/DarkTor/RF/Lab apps are retired to
# frogger-build/pending/retired-apps. See HANDOFF_mode-apps-fold.md.

# Native Ryū KaeruOS OSINT, Wireless/RF/LAN Recon, Hardware Toolkit (KaeruDolphy), Offline
# Privacy Audit, Multi-Lens Privacy Camera (KaeruCamera), Dedicated QR Scanner (KaeruQR),
# Password/TOTP Vault (KaeruPass), Field Notes (KaeruNotes), Visual Firewall (KaeruNet),
# Offline P2P Share (KaeruDrop), Private Voice Memos (KaeruVoice), RF Spectrum (KaeruSDR),
# Private Browser (KaeruBrowser), Calculator/Vault (KaeruCalculator), Private Gallery (KaeruGallery),
# Fail-Closed VPN/Tor (KaeruVeil), Text/Picture Messages (KaeruMessages), Contacts (KaeruContacts),
# Phone (KaeruPhone; LineageOS's Dialer stays for emergency calls), Clock (KaeruClock),
# Tor-only Browser (KaeruOnion) and Phone-to-Phone Tor Messages (KaeruEcho).
PRODUCT_PACKAGES += \
    KaeruOSINT \
    KaeruDolphy \
    KaeruPrivacyAudit \
    KaeruCamera \
    KaeruQR \
    KaeruPass \
    KaeruNotes \
    KaeruNet \
    KaeruDrop \
    KaeruVoice \
    KaeruSDR \
    KaeruSDRDriver \
    KaeruBrowser \
    KaeruCalculator \
    KaeruGallery \
    KaeruVeil \
    KaeruMessages \
    KaeruContacts \
    KaeruPhone \
    KaeruClock \
    KaeruOnion \
    KaeruEcho

# F-Droid is the bundled store (Obtainium also ships). Default builds use Android's package
# installer for confirmation. The outdated 2019 NetHunter Store and its privileged extension
# were dropped.
PRODUCT_PACKAGES += FDroid
KAERU_PRIVILEGED_STORES ?= false
ifeq ($(KAERU_PRIVILEGED_STORES),true)
PRODUCT_PACKAGES += FDroidPrivilegedExtension
endif
# Termux:X11 fork (prebuilts/termux-x11): display for RyuHeart's graphical tools.
PRODUCT_PACKAGES += FroggerTermuxX11

# Static framework overlay (compiled into framework-res, not an RRO): keyboard bookmarks need the
# framework-private modifierState attribute. Adds Ctrl+Alt+T for the launcher's drop-down terminal.
PRODUCT_PACKAGE_OVERLAYS += device/nothing/FroggerPro/overlay-static
PRODUCT_ENFORCE_RRO_EXCLUDED_OVERLAYS += device/nothing/FroggerPro/overlay-static

# Optional prebuilt privacy, comms, media & recon apps staged by
# frogger-build/fetch-privacy-apps.sh into prebuilts/privacy/. No-op until fetched.
-include device/nothing/FroggerPro/prebuilts/privacy/privacy.mk

# GrapheneOS Vanadium System WebView + Config (overrides stock AOSP WebView).
# Updated and cert-pinned via frogger-build/fetch-vanadium.sh.
-include device/nothing/FroggerPro/prebuilts/vanadium/vanadium.mk

# Dynamic partition images are sized from their contents.
PRODUCT_USE_DYNAMIC_PARTITIONS := true
PRODUCT_USE_DYNAMIC_PARTITION_SIZE := true

# 8GB+ Dalvik heap tuning (overrides the 6GB ?= defaults in phone-xhdpi-6144-dalvik-heap.mk).
PRODUCT_VENDOR_PROPERTIES += \
    dalvik.vm.heapstartsize=16m \
    dalvik.vm.heapgrowthlimit=384m \
    dalvik.vm.heapsize=768m \
    dalvik.vm.heaptargetutilization=0.46 \
    dalvik.vm.heapminfree=8m \
    dalvik.vm.heapmaxfree=48m

$(call inherit-product, frameworks/native/build/phone-xhdpi-6144-dalvik-heap.mk)

PRODUCT_VENDOR_PROPERTIES += \
    ro.sf.lcd_density=480 \
    debug.renderengine.backend=skiavkthreaded

# Codec2: both stores (vendor-qti-media-c2-hal "default", swcodec "software") are AIDL-only.
# Android 17's IsCodec2AidlHalSelected() reads media.c2.hal.selection and defaults to "hidl",
# which left MediaCodecList with no encoders at all (scrcpy, screen/camera recording).
PRODUCT_VENDOR_PROPERTIES += media.c2.hal.selection=aidl
# Screen recording / scrcpy / casting: there is no OMX service, so CCodec must build the encoder's
# input surface in-process (AIDL GraphicBufferSource). Unset, createInputSurface() gets null and
# crashes (null deref in libsfplugin_ccodec, seen with scrcpy 2026-11-22).
PRODUCT_VENDOR_PROPERTIES += debug.stagefright.c2inputsurface=-1

# FRP / PersistentDataBlockService & Developer Options "OEM unlocking" toggle:
# lets Settings write the unlock-allowed bit to the frp partition (already 0600 system:system
# in ueventd.qcom.rc and labeled frp_block_device by sepolicy_vndr/sm8750 sun).
# Required before ever locking the bootloader so fastboot flashing unlock stays recoverable.
PRODUCT_VENDOR_PROPERTIES += \
    ro.frp.pst=/dev/block/bootdevice/by-name/frp \
    ro.oem_unlock_supported=1

# Nothing's charge HAL (vendor.noth.hardware.charge-service) logs "NtChgAidl: InGameStatus: 0"
# at ERROR every 6 s because Nothing OS's game-mode service is absent. Silence just that tag.
PRODUCT_SYSTEM_PROPERTIES += log.tag.NtChgAidl=S

# Inherit the platform's authenticated ADB and USB defaults. Production user
# builds already emit ro.adb.secure=1; a device override conflicts with it.


# Retain the working SKU audio policy and HAL registration configuration.
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/audio,$(TARGET_COPY_OUT_VENDOR)/etc/audio)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/audio-root,$(TARGET_COPY_OUT_VENDOR)/etc)
# ConfigManager uses audio_get_configuration_paths(), which searches /vendor/etc
# and the active SKU directory, but never the generic /vendor/etc/audio directory.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/audio/vendor_audio_interfaces.xml:$(TARGET_COPY_OUT_VENDOR)/etc/vendor_audio_interfaces.xml
# The physical KERA SKU must find the device's preserved audio effects config.
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/audio/sku_sun,$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kera)

# Recovery imports this script through androidboot.hardware=qcom.
PRODUCT_COPY_FILES += \
    device/nothing/FroggerPro/recovery/init.recovery.qcom.rc:root/init.recovery.qcom.rc \
    device/nothing/FroggerPro/init/init.qcom.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/hw/init.qcom.rc \
    device/nothing/FroggerPro/init/init.froggerpro.glyph.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/init.froggerpro.glyph.rc \
    device/nothing/FroggerPro/init/init.vendor.wlan.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/init.vendor.wlan.rc \
    device/nothing/FroggerPro/configs/wifi/qca6750/WCNSS_qcom_cfg.ini:$(TARGET_COPY_OUT_VENDOR)/firmware/wlan/qca_cld/qca_cld3_qca6750/WCNSS_qcom_cfg.ini \
    device/nothing/FroggerPro/init/ueventd.qcom.rc:$(TARGET_COPY_OUT_VENDOR)/etc/ueventd.rc \
    device/nothing/FroggerPro/init/init.qti.keymaster.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qti.keymaster.sh \
    device/nothing/FroggerPro/init/firmware-mountpoint:$(TARGET_COPY_OUT_VENDOR)/firmware_mnt/.placeholder \
    device/nothing/FroggerPro/init/firmware-mountpoint:$(TARGET_COPY_OUT_VENDOR)/bt_firmware/.placeholder \
    device/nothing/FroggerPro/init/firmware-mountpoint:$(TARGET_COPY_OUT_VENDOR)/dsp/.placeholder \
    device/nothing/FroggerPro/init/init.froggerpro.usb.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/hw/init.froggerpro.usb.rc \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR)/etc/fstab.qcom \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR)/etc/fstab.default \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR)/etc/fstab.emmc \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR_RAMDISK)/first_stage_ramdisk/fstab.qcom \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR_RAMDISK)/first_stage_ramdisk/fstab.default \
    device/nothing/FroggerPro/fstab.qcom:$(TARGET_COPY_OUT_VENDOR_RAMDISK)/first_stage_ramdisk/fstab.emmc

$(call inherit-product, vendor/nothing/FroggerPro/FroggerPro-vendor.mk)

# Runtime providers for the non-installable stock AIDL link modules.
# Product selection avoids a required edge that propagates mixed AIDL versions.
PRODUCT_PACKAGES += \
    vendor.qti.hardware.display.config-V5-ndk.vendor \
    android.hardware.graphics.allocator-V1-ndk.vendor \
    android.media.audio.common.types-V3-ndk.vendor \
    android.hardware.audio.core-V2-ndk.vendor \
    android.hardware.audio.effect-V2-ndk.vendor \
    android.hardware.audio.common-V3-ndk.vendor \
    android.hardware.audio.core.sounddose-V2-ndk.vendor

PRODUCT_PACKAGES += \
    android.hardware.graphics.common-V5-ndk.vendor \
    android.hardware.security.sharedsecret-V2-ndk.vendor

# Fastbootd must be present in the recovery image.  Without these modules,
# dynamic-partition fastbootd boots but has no USB fastboot transport.
PRODUCT_PACKAGES += \
    fastbootd \
    android.hardware.fastboot-service.example_recovery \
    frogger.boot-control.recovery

# Ryu Recovery's own programs. Its screens come in through TARGET_RECOVERY_UI_LIB (BoardConfig.mk).
PRODUCT_PACKAGES += ryu-slot

# QSEE's vendor HAL cannot load the system_ext copy across linker namespaces.
PRODUCT_PACKAGES += vendor.qti.hardware.qseecom-V1-ndk.vendor

# Export the source display AIDL runtime modules to Make.
PRODUCT_SOONG_NAMESPACES += vendor/qcom/opensource/commonsys-intf/display
PRODUCT_SOONG_NAMESPACES += vendor/qcom/opensource/audio-hal/st-hal-ar
$(call soong_config_set,qtiaudio,headers_namespace,hardware/qcom-caf/sm8750)
$(call soong_config_set,qtiaudio,libarpal_namespace,hardware/qcom-caf/sm8750)

# Source replacements for the stock HALs excluded from proprietary-files.txt.
PRODUCT_PACKAGES += \
    android.hardware.bluetooth.audio-impl \
    android.hardware.drm-service.clearkey \
    android.hardware.health-service.qti \
    android.hardware.health-service.qti_recovery \
    android.hardware.sensors-service.multihal \
    android.hardware.usb-service.qti \
    android.hardware.usb.gadget-service.qti \
    usb_compositions.conf \
    android.hardware.wifi-service \
    android.hardware.wifi-service.xml \
    android.hardware.wifi.hostapd.xml \
    android.hardware.wifi.supplicant.xml \
    audiohalservice.qti \
    libagmipcservice \
    libpalipcservice \
    libsoundtriggerhal.qti \
    libbundleaidl \
    libreverbaidl \
    libdownmixaidl \
    libloudnessenhanceraidl \
    libdynamicsprocessingaidl \
    libvisualizeraidl \
    libqcomvisualizer \
    libqcompostprocbundle \
    libqcomvoiceprocessing \
    libvolumelistener \
    libquasar \
    libAACeffect_NTaidl \
    hostapd \
    libaudiocorehal.qti \
    libaudioeffecthal.qti \
    mapper.qti \
    sensors.dynamic_sensor_hal \
    vendor.qti.hardware.display.allocator-service \
    vendor.qti.hardware.display.composer-service \
    vendor.qti.hardware.display.demura-service \
    vendor.qti.hardware.memtrack-service \
    vendor.qti.hardware.vibrator.service.nothing \
    wpa_supplicant \
    wpa_supplicant.conf \
    update_engine \
    update_engine_sideload \
    snapuserd \
    snapuserd_ramdisk \
    toolbox_ramdisk \
    update_verifier

# Qualcomm display services still publish legacy vendor Binder interfaces.
PRODUCT_PACKAGES += vndservicemanager hwservicemanager
PRODUCT_SYSTEM_PROPERTIES := $(filter-out hwservicemanager.always_sets_disabled=%,$(PRODUCT_SYSTEM_PROPERTIES))
PRODUCT_SYSTEM_PROPERTIES += hwservicemanager.always_sets_disabled=false

# Enable Virtual A/B OTA
$(call inherit-product, $(SRC_TARGET_DIR)/product/virtual_ab_ota/vabc_features.mk)

# Required by the vendor display concurrency manager.
PRODUCT_PACKAGES += vendor.qti.hardware.display.snapalloc-impl

# Explicitly install the audio declarations required by the core HAL.
PRODUCT_PACKAGES += manifest_audiocorehal_default.xml

# Stock display format, alignment, and panel calibration tables.
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/display,$(TARGET_COPY_OUT_VENDOR)/etc/display)
PRODUCT_VENDOR_PROPERTIES += vendor.gralloc.enable_snapalloc=1
include device/nothing/FroggerPro/configs/props/display-stock.mk
PRODUCT_VENDOR_PROPERTIES += vendor.usb.use_ffs_mtp=1

# Translator between Android's audio parameters and the QTI audio HAL. Without it the HAL never
# hears "call started" (vsid, call_state) and every phone call is silent in both directions.
PRODUCT_PACKAGES += qtiaudiohalvendorextn
PRODUCT_SYSTEM_EXT_PROPERTIES += ro.audio.ihaladaptervendorextension_enabled=true

# Required default audio HAL loaded by audiohalservice.qti.
PRODUCT_PACKAGES += libaudiocorehal.default

# Qualcomm telephony utility classes required by qcrilmsgtunnel (Registrant).
PRODUCT_PACKAGES += \
    qti-telephony-utils \
    qti-telephony-utils-prd \
    qti_telephony_utils_froggerpro.xml \
    nt-telephony-interface \
    nt_telephony_interface.xml \
    nt-features-stub \
    nt_features_stub.xml \
    qti_telephony_utils_prd.xml \
    qti-telephony-hidl-wrapper \
    qti-telephony-hidl-wrapper-prd \
    qti_telephony_hidl_wrapper.xml \
    qti_telephony_hidl_wrapper_prd.xml \
    ims-ext-common \
    ims_ext_common.xml

# Private stock XMLDocument ABI for the proprietary power parser.
PRODUCT_PACKAGES += libtinyxml2_nothing

ifeq ($(FROGGER_INIT_DIAGNOSTICS),true)
PRODUCT_COPY_FILES += device/nothing/FroggerPro/init/frogger-boot-state.sh:$(TARGET_COPY_OUT_VENDOR)/bin/frogger-boot-state.sh
endif

# PAL virtual card 100 uses the AGM tinyalsa plugins and sound-card parser.
PRODUCT_PACKAGES += \
    libagm_mixer_plugin \
    libagm_pcm_plugin \
    libagm_compress_plugin \
    libsndcardparser

# Complete PAL runtime plugin set referenced by the device resource-manager XML.
PRODUCT_PACKAGES += \
    libpaleventnotifier \
    lib_bt_bundle \
    lib_bt_aptx \
    lib_bt_ble \
    libhotword_intf \
    libcustomva_intf

# Optional Bluetooth SW registration uses this branch's current AIDL implementation.
PRODUCT_PACKAGES += android.hardware.bluetooth.audio_sw

# Stock QCA6750 configuration and firmware lookup links for the KERA WLAN driver.
# qcwcn already owns wpa_supplicant.conf through its Soong module.
PRODUCT_COPY_FILES += $(filter-out %/wpa_supplicant.conf:$(TARGET_COPY_OUT_VENDOR)/etc/wifi/wpa_supplicant.conf,$(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/wifi,$(TARGET_COPY_OUT_VENDOR)/etc/wifi))
PRODUCT_PACKAGES += frogger_qca6750_config_link frogger_qca6750_mac_link

# External USB Wi-Fi & Bluetooth adapter firmware for ath9k_htc, carl9170,
# rt2800usb, mt76*, mt7921u, rtw88, rtl8xxxu, btusb, and r8152 USB-Ethernet.
# Official external/linux-firmware Soong modules cover MT7921, RT2870, RTW8822C,
# RTL8761BU/8822CU BT, and RTL8152; configs/wifi-firmware/ supplies the rest.
PRODUCT_PACKAGES += \
    linux_firmware_mt7921 \
    linux_firmware_mt7921-bt \
    linux_firmware_rt2800usb \
    linux_firmware_rtw88-rtw8822c \
    linux_firmware_btusb-r8822cu \
    linux_firmware_btusb-rtl8761bu_config \
    linux_firmware_r8152
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/wifi-firmware,$(TARGET_COPY_OUT_VENDOR)/firmware)

# Match init.froggerpro.usb.rc's rndis.rndis configfs function for UsbGadget HAL.
PRODUCT_VENDOR_PROPERTIES += vendor.usb.rndis.func.name=rndis

# Match the stock dual-SIM default before the radio init triggers run.
PRODUCT_VENDOR_PROPERTIES += persist.radio.multisim.config=dsds
# Keep LTE and NR enabled on both slots after a clean install.
PRODUCT_SYSTEM_PROPERTIES += ro.telephony.default_network=26,26
# Stock declares two modem slots (system_ext/etc/build.prop). Without this telephony
# assumes one slot, ignores the second modem slot, and never enumerates the eUICC.
PRODUCT_SYSTEM_EXT_PROPERTIES += ro.telephony.sim_slots.count=2

# eSIM. Slot 2 is dual-mode (physical SIM2 or the eSIM in the ST54L) and the modem keeps the
# mode. Stock's nt-telephony-common forces it to eSIM at boot through Qualcomm's ExtTelephony
# (QtiTelephony); Lineage has neither, so the mode drifts to physical and the eUICC vanishes.
# FroggerEsimMode does the same check through extphonelib. persist.radio.nt.esim_switch uses
# stock's name and values: 1 = eSIM (default), 0 = physical SIM2, -1 = leave the modem alone.
PRODUCT_PACKAGES += \
    extphonelib \
    extphonelib.xml \
    FroggerEsimMode
PRODUCT_SYSTEM_EXT_PROPERTIES += persist.radio.nt.esim_switch=1

# IPA connection manager (tethering/data offload). Stock runs vendor.ipacm; ours had its rc
# but no binary. Built from CAF source like libipanat, which was already set up that way.
PRODUCT_SOONG_NAMESPACES += hardware/qcom-caf/sm8750/data-ipa-cfg-mgr
PRODUCT_PACKAGES += \
    ipacm \
    IPACM_cfg.xml \
    IPACM_Filter_cfg.xml

# Stock props our vendor blobs expect (data stack, radio, NFC, audio, Bluetooth, GLES, HWUI).
# Generated from the stock C5.0-261021-1625 diff by frogger-build/gen-stock-props.sh.
$(call inherit-product, device/nothing/FroggerPro/stock-props.mk)

# 120 Hz smoothness, hardware window blur, and faster app cold-starts.
# Stock vendor props disable client composition caching, disable HWC strategy prediction, enable
# GL backpressure, and ship 60 Hz SF work durations (24.17 ms total = ~3 frames at 120 Hz).
# Those three stock keys are dropped in gen-stock-props.sh and stock-props.mk (AOSP merges
# inherited PRODUCT_VENDOR_PROPERTIES after this file, so filter-out here cannot remove them).
PRODUCT_VENDOR_PROPERTIES += \
    ro.surface_flinger.supports_background_blur=1 \
    debug.sf.disable_client_composition_cache=0 \
    debug.sf.enable_gl_backpressure=0 \
    debug.sf.predict_hwc_composition_strategy=1 \
    debug.sf.late.sf.duration.120=5500000 \
    debug.sf.late.app.duration.120=8000000 \
    debug.sf.early.sf.duration.120=6500000 \
    debug.sf.early.app.duration.120=9000000 \
    debug.sf.earlyGl.sf.duration.120=7500000 \
    debug.sf.earlyGl.app.duration.120=9500000

# Pre-fork unspecialized app processes for snappier cold launches (overrides ?=false in runtime_libart.mk).
PRODUCT_SYSTEM_PROPERTIES += \
    dalvik.vm.usap_pool_enabled=true

# IMS / VoLTE, in three parts:
#  - FroggerTelephonyOverlay points Telephony at Qualcomm's ImsService (org.codeaurora.ims);
#    AOSP leaves config_ims_mmtel_package empty, so no ImsService was ever bound.
#  - FroggerFrameworkOverlay declares the device capable of VoLTE / VT / Wi-Fi calling.
#  - FroggerCarrierConfigOverlay (res/xml/vendor.xml) enables them per carrier. AOSP's carrier
#    config for Spectrum Mobile (carrierid 2126, a Verizon MVNO with no CS voice) sets no IMS
#    keys, while stock Nothing OS gets them from Google's carrier database.
# Other carriers get AOSP's carrier config unchanged (no global persist.dbg.*_avail_ovr forcing).
# The network and IMS registration still decide whether calls work.
PRODUCT_PACKAGES += FroggerTelephonyOverlay FroggerCarrierConfigOverlay

# Captive-portal / connectivity checks off Google (NetworkStack overlay).
PRODUCT_PACKAGES += FroggerNetworkStackOverlay

# Safety Center: declare Google Play services' AdvancedProtection source so sideloaded GMS
# doesn't crash posting it (overlay/FroggerSafetyCenterOverlay).
PRODUCT_PACKAGES += FroggerSafetyCenterOverlay

# Sandboxed Google Play (the only GApps mode): GrapheneOS-derived GmsCompat layer. Play
# services and the Play Store are installed by the user as ordinary, unprivileged apps.
# Needs frogger-build/patches-gmscompat/ applied and packages/apps/GmsCompat in place.
PRODUCT_PACKAGES += \
    GmsCompat \
    GmsCompatLib \
    GmsCompatConfig
# Keep compiled (OAT) code for the GMS packages when persist.kaeru.restrict_dcl is on
# (frameworks/base Zygote, patch 0026 + gmscompat DCL exemption). Default only; a
# "dcl=strict" line in /data/system/kaeru_exploit_prot.list still wins.
PRODUCT_SYSTEM_PROPERTIES += \
    persist.kaeru.dcl_exempt_pkgs=com.google.android.gms,com.android.vending,com.google.android.gsf

# KeyMint 3.0 feature (android.hardware.hardware_keystore version 300), as stock declares it.
# AOSP's module, not a copied blob: a PRODUCT_COPY_FILES copy collides with the
# android.hardware.hardware_keystore.xml module's install path (that one says 500).
PRODUCT_PACKAGES += android.hardware.hardware_keystore_V3.xml

# Active stock AIDL radio declarations; nested qspa fragments are not a substitute.
# Stock standard AIDL radio VINTF fragments
PRODUCT_PACKAGES += \
    frogger_radio_vintf_config \
    frogger_radio_vintf_data \
    frogger_radio_vintf_messaging \
    frogger_radio_vintf_modem \
    frogger_radio_vintf_network \
    frogger_radio_vintf_sap \
    frogger_radio_vintf_sim \
    frogger_radio_vintf_voice

# cryptsetup for kaeru-vault's LUKS2 vaults (Alpine v3.24 musl build, run through its own loader;
# fetched and pinned by frogger-build/fetch-cryptsetup.sh into prebuilts/cryptsetup/).
PRODUCT_PACKAGES += kaeru_cryptsetup

# iw switches Wi-Fi adapters to monitor mode and back (kaeru-mode rf-monitor, RyuHeart Arsenal).
PRODUCT_PACKAGES += iw

# RAM expansion: Android's mmd backs zram with a swap file under /data/per_boot/zram that idle
# compressed pages are written back to (stock Nothing OS "RAM Booster"; its default was 2 GB).
# 12 GiB by default; RyuHeart's Security Center picks Off/2/4/8/12 GB through
# `device_config put mmd_native zram.writeback.device_size` (persist.device_config.mmd_native.*,
# which mmd reads before these), applied at the next boot. mmd still keeps >= 1.5 GB of /data free.
#
# mmd must own zram: mmd_setup does nothing unless mmd.zram.enabled=true, and the mmd daemon only
# writes back to a device mmd_setup created (it reads mmd.status.zram.writeback.device_size).
# Nothing's vendor nt_zramwriteback.rc would otherwise swap on its own fixed 2 GB device at
# boot_completed (first_zramwriteback.fstab, /data/per_boot/zram_swap) that mmd never uses, so
# its first-boot path is marked done below. zram itself stays at the vendor's 75% of RAM and
# swap priority. The writeback_limit permission mmd needs is in init.qcom.rc.
PRODUCT_VENDOR_PROPERTIES += \
    mmd.zram.enabled=true \
    mmd.zram.size=75% \
    mmd.zram.device_priority=32758 \
    mmd.zram.writeback.enabled=true \
    mmd.zram.writeback.device_size=12884901888

# Tells nt_zramwriteback.rc the first-boot setup already ran (sets ro.vendor.sys_zram_init), so it
# does not swap on its 2 GB device. persist.sys.* is a system property: set from system_ext.
PRODUCT_SYSTEM_EXT_PROPERTIES += persist.sys.zramwriteback_first_boot=0

# Stock classic Bluetooth profiles; absent properties default to disabled.
PRODUCT_VENDOR_PROPERTIES += \
    bluetooth.profile.a2dp.source.enabled=true \
    bluetooth.profile.avrcp.target.enabled=true \
    bluetooth.profile.avrcp.controller.enabled=true \
    bluetooth.profile.hfp.ag.enabled=true \
    bluetooth.profile.gatt.enabled=true \
    bluetooth.profile.hid.host.enabled=true \
    bluetooth.profile.hid.device.enabled=true \
    bluetooth.profile.map.server.enabled=true \
    bluetooth.profile.opp.enabled=true \
    bluetooth.profile.pbap.server.enabled=true \
    bluetooth.profile.bas.client.enabled=true

# The rest of stock Nothing OS's profile set (stock getprop 2026-11-19): LE Audio (BAP unicast
# and broadcast, CSIP, VCP, MCP, CCP, HAP hearing aids), ASHA hearing aids, Bluetooth
# tethering (PAN NAP/PANU), SIM access and PBAP SIM. The stock BT audio provider
# (audiohalservice.qti, libbluetooth_audio_session_aidl) implements LE_AUDIO software and
# offload data paths, and the audio policy has the bt_ble_headset device. Stock's
# bluetooth.hfp.*aptx* properties are left out: only Qualcomm's own stack reads them.
PRODUCT_VENDOR_PROPERTIES += \
    bluetooth.device.class_of_device=90,2,12 \
    bluetooth.profile.asha.central.enabled=true \
    bluetooth.profile.bap.broadcast.assist.enabled=true \
    bluetooth.profile.bap.broadcast.source.enabled=true \
    bluetooth.profile.bap.unicast.client.enabled=true \
    bluetooth.profile.ccp.server.enabled=true \
    bluetooth.profile.csip.set_coordinator.enabled=true \
    bluetooth.profile.hap.client.enabled=true \
    bluetooth.profile.mcp.server.enabled=true \
    bluetooth.profile.pan.nap.enabled=true \
    bluetooth.profile.pan.panu.enabled=true \
    bluetooth.profile.pbap.sim.enabled=true \
    bluetooth.profile.sap.server.enabled=true \
    bluetooth.profile.vcp.controller.enabled=true
# Keep the stock vibrator service paired with its OEM implementation libraries.
$(call soong_config_set_bool,qti_vibrator,use_prebuilt_service,true)

# Stock vendor init scripts, display/media boot configuration, and public libraries.
PRODUCT_PACKAGES += \
    init.qti.display_boot.rc \
    init.qti.display_boot.sh

PRODUCT_COPY_FILES += \
    device/nothing/FroggerPro/init/init.qcom.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qcom.sh \
    device/nothing/FroggerPro/init/init.class_main.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.class_main.sh \
    device/nothing/FroggerPro/init/init.qcom.early_boot.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qcom.early_boot.sh \
    device/nothing/FroggerPro/init/init.qti.media.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qti.media.sh \
    device/nothing/FroggerPro/init/init.qti.media.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/init.qti.media.rc \
    device/nothing/FroggerPro/init/system_dlkm_modprobe.sh:$(TARGET_COPY_OUT_VENDOR)/bin/system_dlkm_modprobe.sh \
    device/nothing/FroggerPro/init/vendor_modprobe.sh:$(TARGET_COPY_OUT_VENDOR)/bin/vendor_modprobe.sh \
    device/nothing/FroggerPro/init/init.qti.kernel.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qti.kernel.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-kera.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-kera.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-kera_default_3_4_1.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-kera_default_3_4_1.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-kera_2_3_1.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-kera_2_3_1.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-kera_2_4_0.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-kera_2_4_0.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-kera_3_2_1.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-kera_3_2_1.sh \
    device/nothing/FroggerPro/init/init.kernel.init_boot-memory.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.init_boot-memory.sh \
    device/nothing/FroggerPro/init/init.kernel.post_boot-memory.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.kernel.post_boot-memory.sh \
    device/nothing/FroggerPro/init/init.qti.write.sh:$(TARGET_COPY_OUT_VENDOR)/bin/init.qti.write.sh \
    device/nothing/FroggerPro/configs/public.libraries.txt:$(TARGET_COPY_OUT_VENDOR)/etc/public.libraries.txt \
    device/nothing/FroggerPro/configs/gnss_antenna_info.conf:$(TARGET_COPY_OUT_VENDOR)/etc/gnss_antenna_info.conf \
    device/nothing/FroggerPro/configs/gps.conf:$(TARGET_COPY_OUT_VENDOR)/etc/gps.conf \
    device/nothing/FroggerPro/configs/izat.conf:$(TARGET_COPY_OUT_VENDOR)/etc/izat.conf

PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/media,$(TARGET_COPY_OUT_VENDOR)/etc)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/displayconfig,$(TARGET_COPY_OUT_VENDOR)/etc/displayconfig)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/lvacfs_params,$(TARGET_COPY_OUT_VENDOR)/etc/lvacfs_params)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*,device/nothing/FroggerPro/configs/camera_filter,$(TARGET_COPY_OUT_VENDOR)/etc/camera/filter)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/permissions/androidx.camera.extensions.impl.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/androidx.camera.extensions.impl.xml

# Stock RFS, Adreno, and WLAN OTA symlinks.
$(call inherit-product, hardware/qcom-caf/common/common.mk)
PRODUCT_PACKAGES += \
    frogger_symlink_firmware_wlanmdsp_otaupdate \
    frogger_symlink_lib64_libEGL_adreno_so \
    frogger_symlink_lib64_libGLESv2_adreno_so \
    frogger_symlink_lib64_libq3dtools_adreno_so

# KernelSU-Next manager (ksunext/): shipped in /system_ext/etc/froggerpro and installed into
# /data/app after boot, the only place KernelSU-Next accepts a manager from.
PRODUCT_PACKAGES += frogger_ksunext_manager
